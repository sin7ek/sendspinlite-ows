# OWS updates

Install a permanently signed release as the baseline. Debug APKs use a different key and cannot be upgraded to release APKs without uninstalling; this can lose app settings.

Generate and back up a dedicated key locally, never commit it:
```sh
keytool -genkeypair -v -keystore ows-release.jks -alias ows -keyalg RSA -keysize 3072 -validity 10000
```

Create GitHub environment `ows-release` with restricted deployment tags and, if available, required review. Add environment secrets OWS_KEYSTORE_BASE64 (base64 of the keystore), OWS_KEYSTORE_PASSWORD, OWS_KEY_ALIAS, OWS_KEY_PASSWORD. Keep an encrypted offline backup of the key and passwords. Never paste secrets into chat or logs.

After CI and device tests, increment versionCode for every release, set versionName e.g. 1.7-ows.2, commit to main, then tag the tested commit v1.7-ows.2. The signed release workflow publishes a prerelease with SendspinLite-OWS.apk and update.json. Promote it to stable only after device validation. The updater verifies checksum, package ID, versionCode and matching signing certificates; Android independently enforces package signature compatibility. No key rotation support yet.

The app can check when opened or manually, include beta releases, and download/install only when disconnected in the UI. Android requires user confirmation; on API 26+ enable installation from this app if prompted. Reopen/reconnect after installation if needed. No unattended installation, background polling, nightly channel or NUC-hosted updates yet. Internet access required for GitHub updates. For isolated networks, future central update distribution is planned.

Test on API 24/25 and 26+, ARM32 and ARM64, with signed consecutive releases. Verify offline errors, checksum mismatch, wrong package/signature, downgrade, playback/disconnect, and preservation of settings/client ID. Do not publish a stable release before testing.
