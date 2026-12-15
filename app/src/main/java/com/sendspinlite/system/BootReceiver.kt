package com.sendspinlite.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.sendspinlite.service.SendspinService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val boot = intent.action == Intent.ACTION_BOOT_COMPLETED
        val replaced = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!boot && !replaced) return
        com.sendspinlite.update.ManagedNodeService.refresh(context)
        val serviceIntent = connectionIntent(context, boot) ?: return
        runCatching {
            startEndpoint(context, serviceIntent, boot)
        }.onFailure {
            Log.w("OwsLifecycle", "Automatic service restart failed; open app to reconnect", it)
        }
    }

    private fun connectionIntent(
        context: Context,
        boot: Boolean,
    ): Intent? {
        val prefs = context.getSharedPreferences("SendspinPlayerPrefs", Context.MODE_PRIVATE)
        val endpointPrefs = context.getSharedPreferences("ows_endpoint", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean("connection_enabled", true)
        val bootAllowed = !boot || endpointPrefs.getBoolean("auto_connect_boot", true)
        val savedWsUrl = prefs.getString("ws_url", null)
        if (!enabled || !bootAllowed || savedWsUrl.isNullOrBlank()) return null

        val clientName =
            prefs.getString("client_name", null)?.takeIf { it.isNotBlank() }
                ?: "${Build.MANUFACTURER} ${Build.MODEL}"

        return Intent(context, SendspinService::class.java).apply {
            putExtra("wsUrl", savedWsUrl)
            putExtra("clientId", resolveDeviceId(context, prefs))
            putExtra("clientName", clientName)
            if (boot) putExtra("fromBoot", "1")
        }
    }

    private fun resolveDeviceId(
        context: Context,
        prefs: SharedPreferences,
    ): String {
        return prefs.getString("device_id", null)
            ?: (Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown")
                .also { prefs.edit().putString("device_id", it).apply() }
    }

    private fun startEndpoint(
        context: Context,
        intent: Intent,
        boot: Boolean,
    ) {
        // Preserve the existing boot path on Android 12+.
        if (boot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.startService(intent)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }
}
