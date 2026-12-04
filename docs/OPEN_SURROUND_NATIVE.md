# OpenSurround Node native lab

Experimental, finite single-node V3 sessions on a trusted isolated LAN. Existing Sendspin functionality and application ID are unchanged. No production playback or acoustic timing claim.

## Build
Install Rust, cargo-ndk, JDK 17, Android SDK 36, NDK 27.0.12077973 and CMake 3.22.1. The pinned OpenSurround Git dependency must be accessible to Cargo.
```sh
git submodule update --init --recursive
cargo install cargo-ndk --version 4.1.2 --locked
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.0.12077973"
export ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"
export ANDROID_NDK="$ANDROID_NDK_HOME"
./gradlew :app:assembleDebug -PopensurroundNative=true
```
The opt-in Gradle flag includes the Rust library for all three existing ABIs. Normal builds retain Sendspin without the Rust library; the Native Lab reports that it is unavailable. Use the existing signing identity for updates; do not uninstall a managed installation merely to install a debug APK.

## First physical test
Find the actual NUC AP IPv4 and phone IPv4. Start the server on the NUC:
```sh
rust/target/release/session_lab server NUC_AP_IP:5005 PHONE_IP:5006 60 5000 40
```
Open OpenSurround Native Lab, enter NUC_AP_IP, remote 5005, local 5006, leave sound unchecked, then Connect native V3. Keep the screen open. Copy JSON when done. Repeat with sound enabled only after a successful transport test; synthetic signal, reduced app volume, start with amplifier volume low. Do not run Sendspin playback simultaneously. Repeat at 2500 us/20 ms and 1000 us/10 ms only after baseline is stable.

The Rust receiver uses a frozen clock estimate, validates the session, hashes scheduled PCM and optionally copies it through a reusable direct buffer into a bounded Java queue. The AudioTrack writer is independent; its output buffer is not part of the 10/20/40 ms transport budget. AudioTrack starts before the first block in this prototype, so initial underruns may be reported. Physical synchronization is explicitly unverified. No reliable ready retransmission, live clock correction, multi-node negotiation or authentication yet.
