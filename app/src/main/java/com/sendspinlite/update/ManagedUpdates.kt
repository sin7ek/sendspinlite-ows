package com.sendspinlite.update

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

internal object ManagedUpdates {
    private const val PREFS = "ows_updates"
    private const val INTERVAL_MS = 10_000L
    private const val TAG = "OwsManagedUpdates"
    private const val LAST_ATTEMPT = "managed_last_attempt"

    fun isOwner(context: Context): Boolean =
        context.getSystemService(DevicePolicyManager::class.java)?.isDeviceOwnerApp(context.packageName) == true

    @Volatile private var playbackIdle: (() -> Boolean)? = null
    private val labCount = java.util.concurrent.atomic.AtomicInteger(0)

    fun setPlaybackGuard(guard: (() -> Boolean)?) { playbackIdle = guard }
    fun beginLab() { labCount.incrementAndGet() }
    fun endLab() { labCount.decrementAndGet() }
    fun audioIdle(): Boolean = labCount.get() == 0 && (playbackIdle?.invoke() ?: true)
    fun enabled(context: Context): Boolean = source(context) != null

    private fun source(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!isOwner(context) || !prefs.getBoolean("managed_auto", false)) return null
        return prefs.getString("local_source", null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    // Network, filesystem and Android installer failures must not stop audio service.
    @Suppress("TooGenericExceptionCaught")
    suspend fun poll(
        context: Context,
        isOffline: () -> Boolean,
    ) {
        while (true) {
            delay(INTERVAL_MS)
            try {
                withContext(Dispatchers.IO) {
                    source(context)?.let { reportStatus(context, it) }
                    if (isOffline()) checkAndInstall(context, isOffline)
                    source(context)?.let { reportStatus(context, it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Managed update check failed", e)
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("managed_status", "Check failed: " + (e.message ?: e.javaClass.simpleName)).apply()
            }
        }
    }

    private fun reportStatus(context: Context, endpoint: String) {
        runCatching {
            val url = java.net.URL(endpoint.trimEnd('/') + "/status")
            require(url.protocol == "http" || url.protocol == "https")
            val conn = url.openConnection() as java.net.HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val body = org.json.JSONObject()
                    .put("package", context.packageName)
                    .put("versionCode", com.sendspinlite.BuildConfig.VERSION_CODE)
                    .put("version", com.sendspinlite.BuildConfig.VERSION_NAME)
                    .put("owner", isOwner(context))
                    .put("status", prefs.getString("managed_status", "Ready"))
                    .toString().toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }
    }

    // Guard clauses deliberately keep the maintenance safety checks explicit.
    @Suppress("ReturnCount")
    private fun checkAndInstall(
        context: Context,
        isOffline: () -> Boolean,
    ) {
        val endpoint = source(context) ?: return
        val release = OwsUpdater.checkLocal(endpoint) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(LAST_ATTEMPT, 0) >= release.code) return
        val installer = context.packageManager.packageInstaller
        if (installer.mySessions.isNotEmpty()) return
        prefs.edit().putString("managed_status", "Downloading " + release.tag).apply()
        reportStatus(context, endpoint)
        val file = OwsUpdater.download(context, release)
        try {
            if (!isOffline() || source(context) != endpoint) return
            OwsUpdater.verifyDownload(context, file, release)
            install(context, file, release, endpoint, isOffline)
        } finally {
            file.delete()
        }
    }

    private fun install(
        context: Context,
        file: File,
        release: OwsUpdater.Release,
        endpoint: String,
        isOffline: () -> Boolean,
    ) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(id).use { session ->
                writeApk(session, file)
                if (!isOffline() || source(context) != endpoint) return
                val result = resultIntent(context, id)
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                check(
                    prefs.edit().putInt(LAST_ATTEMPT, release.code)
                        .putString("managed_status", "Installing " + release.tag).commit(),
                ) { "Could not persist update attempt" }
                reportStatus(context, endpoint)
                if (!isOffline() || source(context) != endpoint) {
                    prefs.edit().remove(LAST_ATTEMPT).putString("managed_status", "Deferred: audio active").apply()
                    return
                }
                session.commit(result.intentSender)
                committed = true
            }
        } finally {
            if (!committed) installer.abandonSession(id)
        }
    }

    private fun resultIntent(
        context: Context,
        id: Int,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            id,
            Intent(context, ManagedUpdateReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0),
        )

    private fun writeApk(
        session: PackageInstaller.Session,
        file: File,
    ) {
        session.openWrite("base.apk", 0, file.length()).use { output ->
            file.inputStream().use { input -> input.copyTo(output) }
            session.fsync(output)
        }
    }
}

/** Explicit, non-exported result target for our own PackageInstaller sessions. */
class ManagedUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message =
            when (status) {
                PackageInstaller.STATUS_SUCCESS -> "Managed update installed"
                PackageInstaller.STATUS_PENDING_USER_ACTION -> "Android requires confirmation; use manual update"
                else -> "Managed update failed: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            }
        context.getSharedPreferences("ows_updates", Context.MODE_PRIVATE).edit()
            .putString("managed_status", message).apply()
        Log.i("OwsManagedUpdates", message)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
            if (id >= 0) runCatching { context.packageManager.packageInstaller.abandonSession(id) }
        }
    }
}
