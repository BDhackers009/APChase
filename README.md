# APChase

APChase is a fast, native Android companion app for students at Asia Pacific University (APU / APIIT).

## Features

- **Today dashboard** — the day's classes at a glance.
- **Timetable** — weekly timetable, including a room-mode view and free-gap highlighting.
- **Exams** — upcoming and past examinations for your intake.
- **Rooms** — classroom availability across campus, including room schedules.
- **Quick lookup** — look up a timetable by TP number or intake code, with saved intakes for repeat lookups.
- **Attendance** — attendance summary, with 3-digit OTP sign-in available in the authenticated tier.
- **Refresh** — pull-to-refresh, plus a hard refresh that forces data to be reloaded.

## Privacy and security

- The public features work without signing in. Signing in is only needed for the authenticated tier (attendance).
- The session token / API key is stored only in Keystore-backed encrypted storage.
- APChase does not process fees, APCard, or payments, and does not collect location or analytics data.
- Credentials are never stored in plain text and are never logged.

## Building from source

### Prerequisites

- JDK 17
- Android SDK platform 37 and build-tools 37.0.0
- Android NDK r28 or newer
- Rust (stable) with the `aarch64-linux-android` and `armv7-linux-androideabi` targets installed
- `cargo-ndk`
- `uniffi-bindgen` 0.32.2

### 1. Generate the native library and Kotlin bindings

The build script compiles the Rust engine for `arm64-v8a` and `armeabi-v7a`, generates the UniFFI Kotlin bindings into `android/app/src/main/java`, and places the native libraries in `android/app/src/main/jniLibs`.

On Linux or macOS:

```bash
bash scripts/build-android.sh
```

On Windows (PowerShell):

```powershell
.\scripts\build-android.ps1
```

### 2. Build and test the debug APK

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

On Windows, run `.\gradlew.bat` in place of `./gradlew`.

### GitHub Actions

The `android-apk` workflow builds in GitHub Actions. It runs only when started manually (`workflow_dispatch`) or when a `v*` tag is pushed. It produces a debug APK and an unsigned release APK and uploads both as workflow artifacts. The release artifact is unsigned; sign a release build with your own keystore before distributing it.

## Project structure

```text
android/            Android app (Kotlin, Jetpack Compose)
crates/apu-core/    Shared Rust engine (portal, timetable, campus data)
crates/apu-ffi/     UniFFI bindings exposing the Rust engine to Kotlin
crates/apu-snapshot/ Snapshot producer for the public timetable snapshots
scripts/            Native build scripts that generate bindings and jniLibs
```

## A separate terminal companion

A terminal companion for APU students is developed and maintained as a separate project, separately from APChase, and is not part of this repository. This repository contains the Android app only.
