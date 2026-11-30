package com.sendspinlite.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sendspinlite.BuildConfig
import com.sendspinlite.update.OwsUpdater
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun OwsUpdatePanel(connected: Boolean) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ows_updates", 0) }
    val scope = rememberCoroutineScope()
    var beta by remember { mutableStateOf(prefs.getBoolean("beta", false)) }
    var autoCheck by remember { mutableStateOf(prefs.getBoolean("auto_check", false)) }
    var release by remember { mutableStateOf<OwsUpdater.Release?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Not checked") }

    suspend fun checkRelease() {
        busy = true
        release = null
        file = null
        status = "Checking..."
        try {
            release = withContext(Dispatchers.IO) { OwsUpdater.check(beta) }
            status = if (release == null) "No newer release found" else "Update available"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Check failed: ${e.message}"
        } finally {
            busy = false
        }
    }

    LaunchedEffect(autoCheck, beta) {
        if (autoCheck && !busy) checkRelease()
    }

    Text("Software updates", style = MaterialTheme.typography.h6)
    Text("Installed: ${BuildConfig.VERSION_NAME}")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Include beta releases", modifier = Modifier.weight(1f))
        Switch(checked = beta, enabled = !busy, onCheckedChange = {
            beta = it
            release = null
            file = null
            status = "Not checked"
            prefs.edit().putBoolean("beta", it).apply()
        })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Check when opening app", modifier = Modifier.weight(1f))
        Switch(checked = autoCheck, enabled = !busy, onCheckedChange = {
            autoCheck = it
            prefs.edit().putBoolean("auto_check", it).apply()
        })
    }
    Text(status)
    Button(enabled = !busy, onClick = { scope.launch { checkRelease() } }) {
        Text("Check for updates")
    }
    release?.let { available ->
        Text("Available: ${available.tag}")
        Text(available.notes.take(3000))
        Button(enabled = !busy && !connected && file == null, onClick = {
            busy = true
            scope.launch {
                try {
                    status = "Downloading..."
                    file = withContext(Dispatchers.IO) { OwsUpdater.download(context, available) }
                    status = "Verified APK ready to install"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    status = "Download failed: ${e.message}"
                } finally {
                    busy = false
                }
            }
        }) { Text("Download update") }
        file?.let { verified ->
            Button(enabled = !busy && !connected, onClick = {
                try {
                    status = if (OwsUpdater.install(context, verified, available)) {
                        "Confirm installation in Android"
                    } else {
                        "Allow installation from this app, then tap Install again"
                    }
                } catch (e: Exception) {
                    status = "Install failed: ${e.message}"
                }
            }) { Text("Install verified update") }
        }
        if (connected) Text("Disconnect audio before downloading or installing.")
    }
    Divider(modifier = Modifier.padding(vertical = 8.dp))
}
