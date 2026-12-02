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
