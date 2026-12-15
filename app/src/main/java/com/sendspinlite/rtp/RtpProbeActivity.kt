package com.sendspinlite.rtp

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.content.ClipData
import android.content.ClipboardManager
import org.json.JSONObject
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        val host = EditText(this).apply { hint = "Sender IPv4 address" }
        val port = EditText(this).apply { setText("5004"); inputType = 2 }
        val ssrc = EditText(this).apply { setText("1"); inputType = 2 }
        val duration = EditText(this).apply { setText("60"); inputType = 2; hint = "Source seconds" }
        val packetUs = EditText(this).apply { setText("5000"); inputType = 2; hint = "Packet microseconds" }
        val expectedHash = EditText(this).apply { hint = "Expected SHA256 (optional)" }
        var report = ""
        val copy = Button(this).apply { text = "Copy JSON"; isEnabled = false }
        val status = TextView(this).apply { text = "Receive-only RTP probe; no sound." }
        val start = Button(this).apply { text = "Arm probe" }
        val stop = Button(this).apply { text = "Stop"; isEnabled = false }
        listOf(host, port, ssrc, duration, packetUs, expectedHash, start, stop, copy, status).forEach { panel.addView(it) }
        setContentView(android.widget.ScrollView(this).apply { addView(panel) })
        copy.setOnClickListener {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("RTP result", report))
        }
        start.setOnClickListener {
            val ip = host.text.toString().trim()
            val p = port.text.toString().toIntOrNull()
            val id = ssrc.text.toString().toLongOrNull()
            val seconds = duration.text.toString().toIntOrNull() ?: 0
            val us = packetUs.text.toString().toIntOrNull() ?: 0
            val expected = expectedHash.text.toString().trim().lowercase(java.util.Locale.ROOT)
            if (seconds !in listOf(60, 300) || us !in listOf(1000, 2500, 3000, 5000, 7500) ||
                (expected.isNotEmpty() && !expected.matches(Regex("[0-9a-f]{64}")))
            ) {
                status.text = "Invalid duration, packet size or SHA256."
                return@setOnClickListener
            }
            val step = 48000L * us / 1000000L
            val total = 48000L * seconds
            if (!ip.matches(Regex("[0-9.]+")) || p == null || p !in 1024..65535 ||
                id == null || id !in 1..4294967295L
            ) {
                status.text = "Enter sender IPv4, UDP port and SSRC."
                return@setOnClickListener
            }
            if (!running.compareAndSet(false, true)) return@setOnClickListener
            copy.isEnabled = false
            start.isEnabled = false
            stop.isEnabled = true
            com.sendspinlite.update.ManagedUpdates.beginLab()
            worker = Thread {
                val digest = MessageDigest.getInstance("SHA-256")
                var packets = 0L
                var frames = 0L
                var gaps = 0L
                var invalid = 0L
                var next = 0L
                var completed = false
                var firstFrame: Long? = null
                var lastArrival = 0L
                var maxGapMs = 0.0
                var error = ""
                try {
                    val sender = InetAddress.getByName(ip)
                    DatagramSocket(p).use { udp ->
                        socket = udp
                        udp.soTimeout = 250
                        udp.receiveBufferSize = 262144
                        val bytes = ByteArray(2048)
                        val pcm = ByteArray(1460)
                        val datagram = DatagramPacket(bytes, bytes.size)
                        val header = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
                        var deadline = SystemClock.elapsedRealtime() + 120_000L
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
                                (bytes[0].toInt() and 255) != 128 || (bytes[1].toInt() and 255) != 96 ||
                                (header.getInt(8).toLong() and 0xffffffffL) != id
                            ) {
                                invalid++
                                continue
                            }
                            val seq = header.getShort(2).toInt() and 65535
                            val frame = header.getInt(4).toLong() and 0xffffffffL
                            val count = (n - 12) / 4
                            if (count.toLong() != step || frame % step != 0L || frame >= total ||
                                frame < next || seq != ((frame / step) and 65535L).toInt()
                            ) {
                                invalid++
                                continue
                            }
                            if (firstFrame == null) {
                                firstFrame = frame
                                deadline = SystemClock.elapsedRealtime() + seconds * 1000L + 5000L
                            }
                            gaps += (frame - next) / step
                            next = frame + count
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
                            if (next == total) {
                                completed = true
                                break
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) error = e.message ?: e.javaClass.simpleName
                } finally {
                    socket = null
                    running.set(false)
                    com.sendspinlite.update.ManagedUpdates.endLab()
                    val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                    val missing = gaps + (total - next) / step
                    val match = expected.isNotEmpty() && hash == expected && frames == total
                    val qualified = completed && missing == 0L && invalid == 0L && match && error.isEmpty()
                    val result = JSONObject().apply {
                        put("transport", "rtp_l16")
                        put("qualified", qualified)
                        put("completed", completed)
                        put("source_seconds", seconds)
                        put("packet_us", us)
                        put("ssrc", id)
                        put("packets", packets)
                        put("expected_packets", total / step)
                        put("frames", frames)
                        put("missing_packets", missing)
                        put("invalid_or_reordered", invalid)
                        put("first_frame", firstFrame ?: JSONObject.NULL)
                        put("max_arrival_interval_ms", maxGapMs)
                        put("sha256", hash)
                        put("expected_sha256", expected)
                        put("pcm_match", match)
                        put("error", error)
                        put("scope", "Receive-only; no playback or clock sync")
                    }.toString(2)
                    runOnUiThread {
                        if (!isDestroyed) {
                            report = result
                            copy.isEnabled = true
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
