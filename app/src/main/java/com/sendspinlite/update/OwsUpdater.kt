package com.sendspinlite.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.sendspinlite.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

// Shared verification and transport boundary for both update sources.
@Suppress("TooManyFunctions")
internal object OwsUpdater {
    private const val API = "https://api.github.com/repos/sin7ek/sendspinlite-ows/releases"
    private const val APK = "SendspinLite-OWS.apk"
    private const val LIMIT = 150L * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val COPY_BUFFER_BYTES = 65_536

    data class Release(
        val tag: String,
        val notes: String,
        val code: Int,
        val sha: String,
        val url: String,
        val local: Boolean = false,
    )

    private fun connection(
        url: String,
        local: Boolean = false,
    ): HttpURLConnection {
        require(URL(url).protocol == "https" || (local && URL(url).protocol == "http"))
        return (URL(url).openConnection() as HttpURLConnection).apply {
            if (local) instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", "SendspinLite-OWS")
        }
    }

    private fun readText(
        url: String,
        local: Boolean = false,
    ): String {
        val conn = connection(url, local)
        try {
            check(conn.responseCode == HttpURLConnection.HTTP_OK) { "GitHub HTTP ${conn.responseCode}" }
            return conn.inputStream.bufferedReader().use { reader ->
                val chars = CharArray(COPY_BUFFER_BYTES)
                val result = StringBuilder()
                var count = reader.read(chars)
                while (count >= 0) {
                    check(!local || result.length + count <= COPY_BUFFER_BYTES) { "Update metadata too large" }
                    result.append(chars, 0, count)
                    count = reader.read(chars)
                }
                result.toString()
            }
        } finally {
            conn.disconnect()
        }
    }

    fun check(beta: Boolean): Release? {
        val releases = org.json.JSONArray(readText("$API?per_page=20"))
        return (0 until releases.length())
            .map { releases.getJSONObject(it) }
            .filter { isEligible(it, beta) }
            .map { readRelease(it) }
            .filter { it.code > BuildConfig.VERSION_CODE }
            .maxByOrNull { it.code }
    }

    fun checkLocal(server: String): Release? {
        val base = server.trim().trimEnd('/')
        val uri = java.net.URI(base)
        require(uri.scheme in listOf("http", "https") && uri.host != null)
        require(uri.userInfo == null && uri.query == null && uri.fragment == null)
        val manifest = JSONObject(readText("$base/update.json", local = true))
        require(manifest.getString("package") == BuildConfig.APPLICATION_ID)
        val version = manifest.getString("version")
        require(version.matches(Regex("[0-9]+[.][0-9]+-ows[.][0-9]+")))
        val code = manifest.getInt("versionCode")
        val sha = manifest.getString("sha256").lowercase()
        require(sha.matches(Regex("[0-9a-f]{64}")))
        if (code <= BuildConfig.VERSION_CODE) return null
        return Release("v$version", "Local OpenSurround release", code, sha, "$base/$APK", local = true)
    }

    private fun isEligible(
        item: JSONObject,
        beta: Boolean,
    ): Boolean {
        val tag = item.getString("tag_name")
        val assets = item.getJSONArray("assets")
        val names = (0 until assets.length()).map { assets.getJSONObject(it).getString("name") }
        val channelAllowed = !item.optBoolean("draft") && (beta || !item.optBoolean("prerelease"))
        val tagAllowed = tag.matches(Regex("v[0-9]+[.][0-9]+-ows[.][0-9]+"))
        val hasAssets = APK in names && "update.json" in names
        return channelAllowed && tagAllowed && hasAssets
    }

    private fun readRelease(item: JSONObject): Release {
        val tag = item.getString("tag_name")
        val base = "https://github.com/sin7ek/sendspinlite-ows/releases/download/$tag"
        val manifest = JSONObject(readText("$base/update.json"))
        require(manifest.getString("package") == BuildConfig.APPLICATION_ID)
        require(manifest.getString("version") == tag.removePrefix("v"))
        val code = manifest.getInt("versionCode")
        val sha = manifest.getString("sha256").lowercase()
        require(sha.matches(Regex("[0-9a-f]{64}")))
        return Release(tag, item.optString("body"), code, sha, "$base/$APK")
    }

    fun download(
        context: Context,
        release: Release,
    ): File {
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val tmp = File.createTempFile("ows-", ".apk", dir)
        val conn = connection(release.url, release.local)
        var verified = false
        try {
            check(conn.responseCode == HttpURLConnection.HTTP_OK) { "Download HTTP ${conn.responseCode}" }
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                tmp.outputStream().use { output -> copyAndDigest(input, output, digest) }
            }
            check(ApkChecksum.hex(digest.digest()) == release.sha) { "APK checksum mismatch" }
            verify(context, tmp, release.code)
            verified = true
            return tmp
        } finally {
            conn.disconnect()
            if (!verified) tmp.delete()
        }
    }

    private fun copyAndDigest(
        input: InputStream,
        output: OutputStream,
        digest: MessageDigest,
    ) {
        var total = 0L
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var count = input.read(buffer)
        while (count >= 0) {
            total += count
            check(total <= LIMIT) { "APK exceeds size limit" }
            digest.update(buffer, 0, count)
            output.write(buffer, 0, count)
            count = input.read(buffer)
        }
    }

    @Suppress("DEPRECATION")
    fun verify(
        context: Context,
        file: File,
        expectedCode: Int,
    ) {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: error("Invalid APK")
        val installed = pm.getPackageInfo(context.packageName, flags)
        check(archive.packageName == context.packageName) { "Wrong package" }
        check(archive.versionCode == expectedCode && archive.versionCode > installed.versionCode) {
            "Invalid version or downgrade"
        }
        val actual = archive.signatures.orEmpty().map { it.toCharsString() }.toSet()
        val trusted = installed.signatures.orEmpty().map { it.toCharsString() }.toSet()
        check(trusted.isNotEmpty() && actual == trusted) { "APK signing certificate differs from installed app" }
    }

    fun verifyDownload(
        context: Context,
        file: File,
        release: Release,
    ) {
        ApkChecksum.verifyChecksum(file, release.sha)
        verify(context, file, release.code)
    }

    fun install(
        context: Context,
        file: File,
        release: Release,
    ): Boolean {
        verifyDownload(context, file, release)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
            )
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
        )
        return true
    }
}

private object ApkChecksum {
    private const val BYTE_MASK = 0xff
    private const val BUFFER_BYTES = 65_536

    fun hex(bytes: ByteArray): String =
        bytes.joinToString("") {
            "%02x".format(it.toInt() and BYTE_MASK)
        }

    fun verifyChecksum(
        file: File,
        expected: String,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            var count = input.read(buffer)
            while (count >= 0) {
                digest.update(buffer, 0, count)
                count = input.read(buffer)
            }
        }
        check(hex(digest.digest()) == expected) { "APK checksum mismatch" }
    }
}
