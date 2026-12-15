package com.sendspinlite.rtp

import android.app.Activity
import android.os.Bundle
import android.content.ClipData
import android.content.ClipboardManager
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class NativeNodeActivity : Activity() {
    private var node: NativeNode? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        val host = EditText(this).apply { setText("10.77.0.1"); hint = "NUC private IPv4 address" }
        val remote = EditText(this).apply { setText("5005"); inputType = 2; hint = "Master UDP port" }
        val local = EditText(this).apply { setText("5006"); inputType = 2; hint = "Node UDP port" }
        val play = CheckBox(this).apply { text = "Experimental sound (low volume; synthetic test signal)" }
        val lowLatency = CheckBox(this).apply { text = "Low latency Wi-Fi lock"; isChecked = true }
        val start = Button(this).apply { text = "Connect native V3" }
        val stop = Button(this).apply { text = "Stop"; isEnabled = false }
        val copy = Button(this).apply { text = "Copy JSON"; isEnabled = false }
        val status = TextView(this).apply { text = "Start the master first. Keep this screen open. No verified physical synchronization." }
        var report = ""
        listOf(host, remote, local, play, lowLatency, start, stop, copy, status).forEach { panel.addView(it) }
        setContentView(ScrollView(this).apply { addView(panel) })
        start.setOnClickListener {
            val ip = host.text.toString().trim()
            val r = remote.text.toString().toIntOrNull()
            val l = local.text.toString().toIntOrNull()
            if (!ip.matches(Regex("[0-9.]+")) || r == null || l == null || r !in 1024..65535 || l !in 1024..65535) {
                status.text = "Enter private IPv4 and valid ports."
                return@setOnClickListener
            }
            if (node != null) return@setOnClickListener
            val receiver = try { NativeNode(applicationContext) } catch (e: LinkageError) {
                status.text = "Native library unavailable: ${e.message}"
                return@setOnClickListener
            }
            node = receiver
            val sound = play.isChecked
            val lockWifi = lowLatency.isChecked
            start.isEnabled = false
            stop.isEnabled = true
            copy.isEnabled = false
            status.text = "Negotiating clock and session (32–128 probes)..."
            com.sendspinlite.update.ManagedUpdates.beginLab()
            Thread {
                val result = try { receiver.execute(ip, r, l, sound, lockWifi) } catch (e: Exception) {
                    org.json.JSONObject().put("qualified", false).put("error", e.message ?: e.javaClass.simpleName).toString()
                } finally { com.sendspinlite.update.ManagedUpdates.endLab() }
                runOnUiThread {
                    node = null
                    if (!isDestroyed) {
                        report = result
                        status.text = result
                        start.isEnabled = true
                        stop.isEnabled = false
                        copy.isEnabled = true
                    }
                }
            }.start()
        }
        stop.setOnClickListener { node?.stop() }
        copy.setOnClickListener {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("OpenSurround V3", report))
        }
    }

    override fun onStop() {
        node?.stop()
        super.onStop()
    }
}
