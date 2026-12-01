package com.sendspinlite.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.sendspinlite.service.SendspinService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        // We use equals() to avoid a NullPointerException
        val boot = intent.action == Intent.ACTION_BOOT_COMPLETED
        val replaced = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (boot || replaced) {
            // Load saved settings from SharedPreferences
            val prefs = context.getSharedPreferences("SendspinPlayerPrefs", Context.MODE_PRIVATE)

            // A manual disconnect always wins over lifecycle-triggered reconnect.
            val endpointPrefs = context.getSharedPreferences("ows_endpoint", Context.MODE_PRIVATE)
            if (boot && !endpointPrefs.getBoolean("auto_connect_boot", true)) return
            if (!prefs.getBoolean("connection_enabled", true)) return
            val savedWsUrl = prefs.getString("ws_url", null)
            if (savedWsUrl.isNullOrBlank()) {
                // No saved server, don't auto-start
                return
            }

            val clientName =
                prefs.getString("client_name", null)?.takeIf { it.isNotBlank() }
                    ?: "${Build.MANUFACTURER} ${Build.MODEL}"

            // Get or retrieve hardware device ID
            var deviceId = prefs.getString("device_id", null)
            if (deviceId == null) {
                // Use hardware device identifier that's unique per device and persists across reinstalls
                // ANDROID_ID is the standard way for regular apps to get a stable device identifier
                deviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
                prefs.edit().putString("device_id", deviceId).apply()
            }

            val serviceIntent =
                Intent(context, SendspinService::class.java).apply {
                    putExtra("wsUrl", savedWsUrl)
                    putExtra("clientId", deviceId)
                    putExtra("clientName", clientName)
                    if (boot) putExtra("fromBoot", "1")
                }

            // On Android 12+, BOOT_COMPLETED cannot start a foreground service with media session
            // Use regular startService() instead - the service will run in background mode
            runCatching {
                if (boot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.startService(serviceIntent)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            }.onFailure {
                Log.w("OwsLifecycle", "Automatic service restart failed; open app to reconnect", it)
            }
        }
    }
}
