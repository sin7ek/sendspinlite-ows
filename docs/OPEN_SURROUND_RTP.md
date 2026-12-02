# OpenSurround RTP node — experimental branch

This branch adds a separate foreground, receive-only Android activity. Existing Sendspin service, preferences, boot flow, application ID and audio output remain unchanged. No Rust library or audio output has been integrated yet.

Build with the existing Android toolchain (NDK 27.0.12077973, CMake 3.22.1):
```sh
git checkout feature/opensurround-rtp-node
git submodule update --init --recursive
./gradlew assembleDebug
```

A debug APK may not update a release-signed installation. Do not uninstall a managed node simply to test this branch. Use the existing release signing setup or a spare test device. No version bump or release publication has been performed.

Launch the separate RTP Probe launcher or use:
```sh
adb shell am start -n com.sendspinlite.ows/com.sendspinlite.rtp.RtpProbeActivity
```

Enter the sender IPv4 address, listening UDP port (default 5004), expected SSRC (default 1). Start a probe and transmit a controlled test stream. The probe listens for up to 60 seconds and stops when backgrounded. It accepts fixed RTP v2 headers, dynamic payload type 96, big-endian stereo L16 at the experimental 48 kHz profile. It reports observed sequence gaps, invalid/reordered packets, received frames, first/next timestamp, maximum interarrival interval and little-endian PCM SHA256. Initial and final missing packets are not inferred. No authentication, encryption, shared clock, jitter buffer or playback. Use only a trusted isolated network. The existing NUC RTP benchmark is loopback-only; a separate network sender must be added before testing a phone.

Next stages:
1. Add explicit unicast network sender with test session metadata (total frames, packet duration, SSRC, start/end).
2. Validate observed PCM on a physical Android node.
3. Build a reusable Rust RTP parser and bounded jitter buffer in the OpenSurround core, compile for Android ABIs using the NDK, connect via JNI.
4. Implement independent clock mapping, audio output calibration and scheduled playback using the existing AudioTrack wrapper where appropriate.
5. Integrate mutually exclusive Sendspin/RTP transport selection into the existing foreground service, retaining old Android compatibility and managed update behavior.

No APK build or device test has been performed yet.

## Network qualification update

The probe now accepts 60 or 300 source seconds, packet durations 1000/2500/3000/5000/7500 us, and an optional expected SHA256. Arm before starting the sender; wait for the Listening message. Startup timeout is 120 seconds; after first valid packet the receive window is source duration plus 5 seconds. Missing prefix and tail packets count against qualification. A PASS requires an entered matching hash, complete frame count and no missing or invalid/reordered packets. Copy JSON exports the report. Interarrival intervals are local measurements, not capture-to-play latency.

The companion OpenSurround branch `feature/reference-platform-512` now contains `opensurround.rtp_network_probe`. Example (substitute actual private addresses):

```sh
.venv/bin/python -m opensurround.rtp_network_probe --bind 192.168.4.1 --target 192.168.4.10:5004 --seconds 60 --packet-us 5000 --output benchmarks/wifi/one-node.json
```

Targets are ordered; SSRC is target index + 1. For 60 seconds, first endpoint reference SHA256 is `e073e450743a54b38fa3a3671ae74d528b146cb7c5cfc02d47f2fa6d2abdd137`. Stop any existing playback and keep probe foreground. Use a trusted isolated AP. Sender-side success alone cannot establish receiver qualification. These changes have not been built or device-tested.
