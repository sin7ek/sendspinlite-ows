package com.sendspinlite.ui

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.layout.Row
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.sendspinlite.system.OwsDeviceAdminReceiver
import com.sendspinlite.system.SendspinSystemUtils

private const val DIM_BRIGHTNESS = 0.05f

internal class EndpointSettings(private val prefs: SharedPreferences) {
    var keepAwake by mutableStateOf(prefs.getBoolean("keep_awake", false))
        private set
    var autoConnectBoot by mutableStateOf(prefs.getBoolean("auto_connect_boot", true))
        private set
    var dim by mutableStateOf(prefs.getBoolean("dim_screen", false))
        private set

    fun updateKeepAwake(value: Boolean) {
        keepAwake = value
        prefs.edit().putBoolean("keep_awake", value).apply()
    }

    fun updateAutoConnectBoot(value: Boolean) {
        autoConnectBoot = value
        prefs.edit().putBoolean("auto_connect_boot", value).apply()
    }

    fun updateDim(value: Boolean) {
        dim = value
        prefs.edit().putBoolean("dim_screen", value).apply()
    }
}

@Composable
internal fun rememberEndpointSettings(): EndpointSettings {
    val context = LocalContext.current
    return remember(context) {
        EndpointSettings(context.getSharedPreferences("ows_endpoint", Context.MODE_PRIVATE))
    }
}

@Composable
internal fun applyEndpointDisplay(
    window: Window,
    settings: EndpointSettings,
) {
    DisposableEffect(window, settings.keepAwake, settings.dim) {
        val originalFlags = window.attributes.flags
        val originalBrightness = window.attributes.screenBrightness
        if (settings.keepAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (settings.dim) {
            window.attributes = window.attributes.apply { screenBrightness = DIM_BRIGHTNESS }
        }
        onDispose {
            if (originalFlags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON == 0) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            window.attributes = window.attributes.apply { screenBrightness = originalBrightness }
        }
    }
}

@Composable
@Suppress("LongMethod")
internal fun endpointSettingsPanel(settings: EndpointSettings) {
    val context = LocalContext.current
    val policy = context.getSystemService(DevicePolicyManager::class.java)
    var owner by remember { mutableStateOf(policy?.isDeviceOwnerApp(context.packageName) == true) }
    var confirmRemoval by remember { mutableStateOf(false) }
    var removalStatus by remember { mutableStateOf("") }
    Text("Dedicated audio endpoint", style = MaterialTheme.typography.h6)
    Row {
        Text("Keep screen awake (setup)", modifier = Modifier.weight(1f))
        Switch(checked = settings.keepAwake, onCheckedChange = settings::updateKeepAwake)
    }
    Row {
        Text("Dim screen", modifier = Modifier.weight(1f))
        Switch(checked = settings.dim, onCheckedChange = settings::updateDim)
    }
    Row {
        Text("Auto-connect after reboot", modifier = Modifier.weight(1f))
        Switch(checked = settings.autoConnectBoot, onCheckedChange = settings::updateAutoConnectBoot)
    }
    Text("Turn off Keep screen awake for screen-off endpoint operation.")
    Text(if (owner) "Device Owner: active" else "Device Owner: not provisioned")
    rebootDevicePanel(owner, settings.autoConnectBoot)
    if (owner) {
        Button(onClick = { confirmRemoval = true }) {
            Text("Remove Device Owner")
        }
    }
    if (removalStatus.isNotEmpty()) Text(removalStatus)
    if (confirmRemoval) {
        AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            title = { Text("Remove Device Owner?") },
            text = { Text("Release device management. Audio settings and app data are retained.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoval = false
                    removalStatus = releaseDeviceOwner(context)
                    owner = policy?.isDeviceOwnerApp(context.packageName) == true
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoval = false }) { Text("Cancel") }
            },
        )
    }
    Button(onClick = { SendspinSystemUtils.requestBatteryOptimizationExemption(context) }) {
        Text("Battery optimization exemption")
    }
}

@Suppress("DEPRECATION")
private fun releaseDeviceOwner(context: Context): String {
    val policy =
        context.getSystemService(DevicePolicyManager::class.java)
            ?: return "Device management unavailable"
    return runCatching {
        context.getSharedPreferences("ows_updates", Context.MODE_PRIVATE).edit()
            .putBoolean("managed_auto", false).apply()
        if (policy.isDeviceOwnerApp(context.packageName)) {
            policy.clearDeviceOwnerApp(context.packageName)
        }
        if (policy.isDeviceOwnerApp(context.packageName)) {
            "Device Owner still active"
        } else {
            "Device Owner removed"
        }
    }.getOrElse { "Removal failed: ${it.message}" }
}

@Composable
private fun rebootDevicePanel(
    owner: Boolean,
    autoConnectBoot: Boolean,
) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    if (owner) {
        Button(onClick = { confirm = true }) {
            Text("Reboot device")
        }
    }
    if (status.isNotEmpty()) Text(status)
    if (confirm && owner) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Reboot Android device?") },
            text = {
                Text(
                    "Playback will be interrupted. App data and Device Owner are retained. " +
                        if (autoConnectBoot) {
                            "Auto-connect after reboot is enabled."
                        } else {
                            "Auto-connect is disabled; reconnect manually after reboot."
                        },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    status = rebootDevice(context)
                }) { Text("Reboot") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text("Cancel") }
            },
        )
    }
}

private fun rebootDevice(context: Context): String {
    val policy =
        context.getSystemService(DevicePolicyManager::class.java)
            ?: return "Device management unavailable"
    if (!policy.isDeviceOwnerApp(context.packageName)) return "Device Owner required"
    return runCatching {
        policy.reboot(ComponentName(context, OwsDeviceAdminReceiver::class.java))
        "Reboot requested"
    }.getOrElse { "Reboot failed: ${it.message}" }
}
