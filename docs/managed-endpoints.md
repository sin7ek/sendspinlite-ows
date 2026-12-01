# Dedicated and managed audio endpoints

Keep screen awake and Dim screen are independent, persistent app-window settings.
Disable both to restore normal display behavior. Background playback uses the
existing foreground service. Battery optimization exemption is optional.

## Device Owner (experimental, opt-in)

First test on a spare device only. Back up the device. Do not factory reset
or remove accounts merely to force provisioning for this test.

After installing the signed OWS build, inspect existing device management:

```sh
adb shell dumpsys device_policy
adb shell dpm set-device-owner com.sendspinlite.ows/com.sendspinlite.system.OwsDeviceAdminReceiver
```

Android may refuse this on already provisioned devices or with accounts or
other users present. Stop if it refuses. Do not replace existing management.

In Settings > Dedicated audio endpoint, verify Device Owner: active.
Before relying on managed operation, use Remove Device Owner and confirm.
Verify Device Owner: not provisioned and check dumpsys device_policy again.
This uses the deprecated testing API clearDeviceOwnerApp; removal must be
validated per Android version and OEM. If removal fails, stop and investigate.
No wipe, kiosk restrictions, uninstall block or disabling ADB is implemented.

## Acceptance

- Keep screen awake persists across activity restart.
- Dim screen restores normal brightness when disabled or activity closes.
- Screen-off playback and reconnect are tested separately on physical devices.
- Provision and remove owner without erasing app settings, then reconnect.
- Repeat on each supported Android version before fleet deployment.

## Central updates (not yet implemented)

Use the existing signed release APK and update.json as the starting point.
A future local update endpoint should serve signed APKs, support explicit
opt-in, prevent downgrades, verify signer/package/hash and defer installation
while playing. Managed installation requires PackageInstaller result handling
and an independently reversible Device Owner setup. A normal app still requires
Android installation confirmation. Never accept arbitrary APK URLs or unsigned
remote commands. No remote installation, lock task or remote wipe in this build.
