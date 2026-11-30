package com.sendspinlite.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.sendspinlite.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

internal object OwsUpdater {
    private const val API = "https://api.github.com/repos/sin7ek/sendspinlite-ows/releases"
    private const val APK = "SendspinLite-OWS.apk"
    private const val LIMIT = 150L * 1024 * 1024

    data class Release(val tag: String, val notes: String, val code: Int, val sha: String, val url: String)

    private fun connection(url: String): HttpURLConnection {
        require(URL(url).protocol == "https")
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("User-Agent", "SendspinLite-OWS")
        }
    }

    private fun readText(url: String): String {
        val conn = connection(url)
        try {
            check(conn.responseCode == 200) { "GitHub HTTP ${conn.responseCode}" }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun check(beta: Boolean): Release? {
        val releases = org.json.JSONArray(readText("$API?per_page=20"))
        val candidates = mutableListOf<Release>()
        for (i in 0 until releases.length()) {
            val item = releases.getJSONObject(i)
            if (item.optBoolean("draft") || (!beta && item.optBoolean("prerelease"))) continue
            val tag = item.getString("tag_name")
            if (!tag.matches(Regex("v[0-9]+[.][0-9]+-ows[.][0-9]+"))) continue
            val base = "https://github.com/sin7ek/sendspinlite-ows/releases/download/$tag"
            val assets = item.getJSONArray("assets")
            val names = (0 until assets.length()).map { assets.getJSONObject(it).getString("name") }
            if (APK !in names || "update.json" !in names) continue
            val manifest = JSONObject(readText("$base/update.json"))
            require(manifest.getString("package") == BuildConfig.APPLICATION_ID)
            require(manifest.getString("version") == tag.removePrefix("v"))
            val code = manifest.getInt("versionCode")
            val sha = manifest.getString("sha256").lowercase()
            require(sha.matches(Regex("[0-9a-f]{64}")))
            if (code > BuildConfig.VERSION_CODE) {
                candidates.add(Release(tag, item.optString("body"), code, sha, "$base/$APK"))
            }
        }
        return candidates.maxByOrNull { it.code }
    }

    fun download(context: Context, release: Release): File {
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val tmp = File(dir, "pending.apk")
        val conn = connection(release.url)
        try {
            check(conn.responseCode == 200) { "Download HTTP ${conn.responseCode}" }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            conn.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= LIMIT) { "APK exceeds size limit" }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == release.sha) { "APK checksum mismatch" }
            verify(context, tmp, release.code)
            return tmp
        } catch (e: Exception) {
            tmp.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    @Suppress("DEPRECATION")
    fun verify(context: Context, file: File, expectedCode: Int) {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: error("Invalid APK")
        val installed = pm.getPackageInfo(context.packageName, flags)
        check(archive.packageName == context.packageName) { "Wrong package" }
        check(archive.versionCode == expectedCode && archive.versionCode > installed.versionCode) { "Invalid version or downgrade" }
        val actual = archive.signatures.orEmpty().map { it.toCharsString() }.toSet()
        val trusted = installed.signatures.orEmpty().map { it.toCharsString() }.toSet()
        check(trusted.isNotEmpty() && actual == trusted) { "APK signing certificate differs from installed app" }
    }

    fun install(context: Context, file: File, release: Release): Boolean {
        verify(context, file, release.code)
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        return true
    }
}
