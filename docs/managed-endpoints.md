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

## Central updates (experimental)

Set Local update server in Software updates to http://10.77.0.1:8938
for the dedicated OpenSurround network. Leave it empty for GitHub.
Stage the signed APK and update.json in a release-specific directory on the
NUC and run OpenSurround's tools/serve_endpoint_updates.py against it.
Do not expose the HTTP listener to an untrusted network.

For managed updates, provision Device Owner on one test device, explicitly
enable Managed updates during maintenance, and stop the audio server while
leaving the endpoint service running and reconnect enabled. Do not press
Disconnect in the app: that stops the service. The poll interval is 60 s.
The client verifies package, version, checksum and installed signer.
A failed or user-action-required install is not retried automatically for
the same version; toggle managed updates off/on to retry after investigation.
Turning off the switch or removing Device Owner blocks future commits;
an installation already committed to Android may still complete.

The package replacement receiver attempts to restore the saved connection
unless the user disconnected. Android background restrictions may prevent
service restart; verify with logcat and open the app if necessary.
Auto-connect after reboot is separately configurable and defaults to true.

Test with a newer signed release (e.g. 1.7-ows.3 after 1.7-ows.2).
Verify no installation during playback, successful offline installation,
preserved settings and identity, reconnect, removal of owner, and no
automatic updates after removal. These are physical acceptance tests,
not claims of validated behavior.
