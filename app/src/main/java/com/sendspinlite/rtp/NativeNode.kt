package com.sendspinlite.rtp

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.ParcelFileDescriptor
import android.net.wifi.WifiManager
import android.os.Build
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import org.json.JSONObject
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/** Experimental playback sink. AudioTrack presentation timing is not yet synchronized. */
class NativeNode(private val context: Context) {
    private var networkInfo = JSONObject()
    private var targetHost = ""

    /** Called from JNI before UDP connect; transfer an independently owned fd to Rust. */
    fun openWifiSocket(port: Int): Int {
        return try {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val target = java.net.InetAddress.getByName(targetHost)
            val wifi = cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
            val network = wifi.firstOrNull { n -> cm.getLinkProperties(n)?.routes?.any { route -> !route.isDefaultRoute && route.matches(target) } == true }
                ?: error("No Wi-Fi network has a local route to the master")
            val lp = cm.getLinkProperties(network) ?: error("Wi-Fi link properties missing")
            val source = lp.linkAddresses.firstOrNull { it.address is Inet4Address && android.net.IpPrefix(it.address, it.prefixLength).contains(target) }?.address
                ?: error("Master not on selected Wi-Fi IPv4 subnet")
            networkInfo.put("network_handle", network.networkHandle).put("interface", lp.interfaceName).put("wifi_ipv4", source.hostAddress).put("default_network", cm.activeNetwork == network)
            // TCP reachability comparison: closed port is distinct from route timeout.
            val tcp = runCatching { network.socketFactory.createSocket().use { it.connect(InetSocketAddress(target, 8938), 800) }; "connected" }.getOrElse { it.javaClass.simpleName + ": " + it.message }
            networkInfo.put("tcp_8938", tcp)
            DatagramSocket(null).use { socket ->
                network.bindSocket(socket)
                socket.bind(InetSocketAddress(source, port))
                networkInfo.put("bound_udp", socket.localSocketAddress.toString())
                ParcelFileDescriptor.fromDatagramSocket(socket).use { original ->
                    ParcelFileDescriptor.dup(original.fileDescriptor).detachFd()
                }
            }
        } catch (e: Exception) {
            networkInfo.put("setup_error", e.javaClass.simpleName + ": " + e.message)
            -1
        }
    }

    private val queue = ArrayBlockingQueue<ByteArray>(64)
    private val pool = ArrayBlockingQueue<ByteArray>(65)
    private val failed = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    @Volatile private var sinkError: String? = null
    @Volatile private var framesWritten = 0L
    @Volatile private var underruns = 0

    external fun run(host: String, remote: Int, local: Int, play: Boolean): String
    external fun cancel()

    // Called synchronously by Rust. Never retain the native direct buffer.
    fun offerPcm(buffer: ByteBuffer, size: Int): Boolean {
        if (stopped.get() || failed.get() || size !in 4..1460 || size % 4 != 0) return false
        val slot = pool.poll() ?: return false
        // Fixed slot with length stored in its last two bytes.
        buffer.position(0)
        buffer.get(slot, 0, size)
        slot[1460] = (size shr 8).toByte()
        slot[1461] = size.toByte()
        if (queue.offer(slot)) return true
        pool.offer(slot)
        return false
    }

    fun stop() {
        stopped.set(true)
        cancel()
    }

    fun execute(host: String, remote: Int, local: Int, play: Boolean, lowLatency: Boolean = true): String {
        if (stopped.get()) return "{\"qualified\":false,\"error\":\"cancelled\"}"
        targetHost = host
        networkInfo = JSONObject()
        repeat(65) { pool.add(ByteArray(1462)) }
        val writer = if (play) Thread { writeAudio() }.also { it.start() } else null
        var wifiLock: WifiManager.WifiLock? = null
        val result = try {
            networkInfo.put("wifi_lock_requested", lowLatency)
            if (lowLatency) {
                try {
                    val wifi = context.getSystemService(WifiManager::class.java)
                    val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    wifiLock = wifi.createWifiLock(mode, "OpenSurround:NativeLab").apply {
                        setReferenceCounted(false)
                    }
                    wifiLock.acquire()
                    networkInfo.put("wifi_lock_mode", mode).put("wifi_lock_acquired", wifiLock.isHeld)
                } catch (e: Exception) {
                    networkInfo.put("wifi_lock_acquired", false).put("wifi_lock_error", e.toString())
                }
            }
            if (stopped.get()) "{\"qualified\":false,\"error\":\"cancelled\"}"
            else run(host, remote, local, play)
        } finally {
            try {
                finished.set(true)
                writer?.join()
            } finally {
                wifiLock?.let { lock -> if (lock.isHeld) lock.release() }
            }
        }
        return org.json.JSONObject(result).apply {
            put("android_network", networkInfo)
            put("audio_frames_written", framesWritten)
            put("audio_underruns", underruns)
            put("audio_error", sinkError ?: org.json.JSONObject.NULL)
            put("audio_timing_verified", false)
            if (sinkError != null) put("qualified", false)
        }.toString(2)
    }

    private fun writeAudio() {
        var track: AudioTrack? = null
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            val min = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            check(min > 0) { "AudioTrack minimum buffer unavailable" }
            val output = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(min, 3840))
                .build()
            track = output
            check(output.state == AudioTrack.STATE_INITIALIZED)
            output.setVolume(0.15f)
            output.play()
            while (!stopped.get() && (!finished.get() || queue.isNotEmpty())) {
                val slot = queue.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                val size = ((slot[1460].toInt() and 255) shl 8) or (slot[1461].toInt() and 255)
                var offset = 0
                val until = System.nanoTime() + 500_000_000L
                while (offset < size && !stopped.get()) {
                    val n = output.write(slot, offset, size - offset, AudioTrack.WRITE_NON_BLOCKING)
                    check(n >= 0) { "AudioTrack write error $n" }
                    if (n == 0) {
                        check(System.nanoTime() < until) { "AudioTrack stalled" }
                        Thread.sleep(1)
                    } else {
                        offset += n
                        framesWritten += n / 4
                    }
                }
                pool.offer(slot)
            }
            if (!stopped.get()) {
                val until = System.nanoTime() + 500_000_000L
                while ((output.playbackHeadPosition.toLong() and 0xffffffffL) < framesWritten && System.nanoTime() < until && !stopped.get()) {
                    Thread.sleep(5)
                }
            }
            underruns = output.underrunCount
        } catch (e: Exception) {
            sinkError = e.message ?: e.javaClass.simpleName
            failed.set(true)
            cancel()
        } finally {
            track?.release()
        }
    }

    companion object {
        init { System.loadLibrary("opensurround_node") }
    }
}
