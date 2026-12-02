package com.sendspinlite.rtp

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Receive-only laboratory probe. No AudioTrack, playback or cross-device deadline claims.
 * Explicit sender IP and SSRC isolate the expected test stream.
 */
class RtpProbeActivity : Activity() {
    private val running = AtomicBoolean(false)
    @Volatile private var socket: DatagramSocket? = null
    private var worker: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        val host = EditText(this).apply { hint = "Sender IPv4 address" }
        val port = EditText(this).apply { setText("5004"); inputType = 2 }
        val ssrc = EditText(this).apply { setText("1"); inputType = 2 }
        val status = TextView(this).apply { text = "Receive-only RTP probe; no sound." }
        val start = Button(this).apply { text = "Start 60 s probe" }
        val stop = Button(this).apply { text = "Stop"; isEnabled = false }
        listOf(host, port, ssrc, start, stop, status).forEach { panel.addView(it) }
        setContentView(panel)
        start.setOnClickListener {
            val ip = host.text.toString().trim()
            val p = port.text.toString().toIntOrNull()
            val id = ssrc.text.toString().toLongOrNull()
            if (!ip.matches(Regex("[0-9.]+")) || p == null || p !in 1024..65535 ||
                id == null || id !in 1..4294967295L
            ) {
                status.text = "Enter sender IPv4, UDP port and SSRC."
                return@setOnClickListener
            }
            if (!running.compareAndSet(false, true)) return@setOnClickListener
            start.isEnabled = false
            stop.isEnabled = true
            worker = Thread {
                val digest = MessageDigest.getInstance("SHA-256")
                var packets = 0L
                var frames = 0L
                var gaps = 0L
                var invalid = 0L
                var next = 0L
                var lastSeq: Int? = null
                var firstFrame: Long? = null
                var lastArrival = 0L
                var maxGapMs = 0.0
                var error = ""
                try {
                    val sender = InetAddress.getByName(ip)
                    DatagramSocket(p).use { udp ->
                        socket = udp
                        udp.soTimeout = 250
                        val bytes = ByteArray(2048)
                        val pcm = ByteArray(1460)
                        val datagram = DatagramPacket(bytes, bytes.size)
                        val header = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
                        val deadline = SystemClock.elapsedRealtime() + 60_000
                        runOnUiThread { status.text = "Listening on UDP $p for $ip / SSRC $id" }
                        while (running.get() && SystemClock.elapsedRealtime() < deadline) {
                            datagram.length = bytes.size
                            try {
                                udp.receive(datagram)
                            } catch (_: SocketTimeoutException) {
                                continue
                            }
                            if (datagram.address != sender) continue
                            val n = datagram.length
                            if (n !in 16..1472 || (n - 12) % 4 != 0 ||
                                bytes[0].toInt() and 255 != 128 || bytes[1].toInt() and 255 != 96 ||
                                header.getInt(8).toLong() and 0xffffffffL != id
                            ) {
                                invalid++
                                continue
                            }
                            val seq = header.getShort(2).toInt() and 65535
                            val frame = header.getInt(4).toLong() and 0xffffffffL
                            val count = (n - 12) / 4
                            val previous = lastSeq
                            if (previous != null) {
                                val delta = (seq - previous) and 65535
                                if (delta == 0 || delta >= 32768 || frame < next) {
                                    invalid++
                                    continue
                                }
                                gaps += delta - 1
                            }
                            if (firstFrame == null) firstFrame = frame
                            next = frame + count
                            lastSeq = seq
                            val now = SystemClock.elapsedRealtimeNanos()
                            if (lastArrival != 0L) maxGapMs = maxOf(maxGapMs, (now - lastArrival) / 1e6)
                            lastArrival = now
                            for (i in 0 until n - 12 step 2) {
                                pcm[i] = bytes[13 + i]
                                pcm[i + 1] = bytes[12 + i]
                            }
                            digest.update(pcm, 0, n - 12)
                            packets++
                            frames += count
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) error = e.message ?: e.javaClass.simpleName
                } finally {
                    socket = null
                    running.set(false)
                    val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                    val result = "Packets: $packets\nFrames: $frames\nFirst RTP frame: $firstFrame\n" +
                        "Next RTP frame: $next\nSequence gaps: $gaps\nInvalid/reordered: $invalid\n" +
                        "Max arrival interval: $maxGapMs ms\nPCM SHA256: $hash\n$error\nNo playback or clock sync."
                    runOnUiThread {
                        if (!isDestroyed) {
                            status.text = result
                            start.isEnabled = true
                            stop.isEnabled = false
                        }
                    }
                }
            }.also { it.start() }
        }
        stop.setOnClickListener { stopProbe() }
    }

    private fun stopProbe() {
        running.set(false)
        socket?.close()
    }

    override fun onStop() {
        stopProbe()
        super.onStop()
    }
}
