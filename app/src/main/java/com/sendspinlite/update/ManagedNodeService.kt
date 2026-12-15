package com.sendspinlite.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Dedicated, opt-in owner maintenance; independent of playback service lifecycle. */
class ManagedNodeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    companion object {
        private const val CHANNEL = "ows_node_management"
        private const val ID = 1002

        fun refresh(context: Context) {
            val intent = Intent(context, ManagedNodeService::class.java)
            if (!ManagedUpdates.enabled(context)) {
                context.stopService(intent)
                return
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            }.onFailure { Log.w("OwsManagement", "Cannot start managed node service", it) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "OpenSurround management", NotificationManager.IMPORTANCE_LOW))
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL)
            else Notification.Builder(this)
        startForeground(ID, builder.setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("OpenSurround Node management")
            .setContentText("Managed maintenance enabled")
            .setOngoing(true).build())
        scope.launch {
            ManagedUpdates.poll(this@ManagedNodeService) { ManagedUpdates.audioIdle() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!ManagedUpdates.enabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
