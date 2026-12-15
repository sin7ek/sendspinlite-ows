package com.sendspinlite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sendspinlite.BuildConfig
import com.sendspinlite.update.ManagedUpdates
import com.sendspinlite.update.ManagedNodeService
import com.sendspinlite.update.OwsUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val MAX_RELEASE_NOTES = 3000

// UI boundary: surface platform, network and validation failures; cancellation is rethrown.
@Suppress("TooGenericExceptionCaught", "LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun owsUpdatePanel(connected: Boolean) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ows_updates", 0) }
    val scope = rememberCoroutineScope()
    var localSource by remember { mutableStateOf(prefs.getString("local_source", "").orEmpty()) }
    var managedAuto by remember { mutableStateOf(prefs.getBoolean("managed_auto", false)) }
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
            release =
                withContext(Dispatchers.IO) {
                    if (localSource.isBlank()) OwsUpdater.check(beta) else OwsUpdater.checkLocal(localSource)
                }
            status = if (release == null) "No newer release found" else "Update available"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Check failed: ${e.message}"
        } finally {
            busy = false
        }
    }

    LaunchedEffect(Unit) { ManagedNodeService.refresh(context) }

    LaunchedEffect(autoCheck, beta) {
        if (autoCheck && !busy) checkRelease()
    }

    Text("Software updates", style = MaterialTheme.typography.h6)
    Text("Installed: ${BuildConfig.VERSION_NAME}")
    OutlinedTextField(
        value = localSource,
        onValueChange = {
            localSource = it
            prefs.edit().putString("local_source", it).apply()
            if (it.isBlank()) ManagedNodeService.refresh(context)
            release = null
            file = null
            status = "Not checked"
        },
        enabled = !busy,
        label = { Text("Local update server (optional)") },
        singleLine = true,
    )
    Text("Leave empty for GitHub. Local source is an explicit opt-in.")
    if (ManagedUpdates.isOwner(context)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Managed updates during maintenance", modifier = Modifier.weight(1f))
            Switch(
                checked = managedAuto,
                enabled = localSource.isNotBlank() || managedAuto,
                onCheckedChange = {
                    managedAuto = it
                    prefs.edit().putBoolean("managed_auto", it).remove("managed_last_attempt").apply()
                    ManagedNodeService.refresh(context)
                },
            )
        }
        Text("Independent background management; installs only while audio and labs are idle. Turn off to stop automatic installs.")
        Button(onClick = { ManagedNodeService.refresh(context) }, enabled = managedAuto && localSource.isNotBlank()) { Text("Activate managed maintenance") }
        Text(prefs.getString("managed_status", "No managed update attempted").orEmpty())
    }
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
        updateActions(
            available,
            file,
            !busy && !connected,
            onDownload = {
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
            },
            onInstall = { verified ->
                try {
                    status =
                        if (OwsUpdater.install(context, verified, available)) {
                            "Confirm installation in Android"
                        } else {
                            "Allow installation from this app, then tap Install again"
                        }
                } catch (e: Exception) {
                    status = "Install failed: ${e.message}"
                }
            },
        )
    }
    Divider(modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun updateActions(
    available: OwsUpdater.Release,
    file: File?,
    canUpdate: Boolean,
    onDownload: () -> Unit,
    onInstall: (File) -> Unit,
) {
    Text("Available: ${available.tag}")
    Text(available.notes.take(MAX_RELEASE_NOTES))
    Button(enabled = canUpdate && file == null, onClick = onDownload) {
        Text("Download update")
    }
    file?.let { verified ->
        Button(enabled = canUpdate, onClick = { onInstall(verified) }) {
            Text("Install verified update")
        }
    }
    if (!canUpdate) Text("Wait for the current operation or disconnect audio before updating.")
}
