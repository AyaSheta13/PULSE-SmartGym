# H8-A Team-Test APK Delivery Report

**Phase:** H8-A — Final Physical Device UI Integration, Reactive Verification & Release Handoff  
**Branch:** `feat/hardware-integration`

---

## 1. Artifact Metadata

- **Application ID:** `com.ayasheta.pulsesmartgym`
- **Version:** `1.0` (`versionCode = 1`)
- **Artifact Path:** `app/build/outputs/apk/debug/app-debug.apk`
- **File Size:** `33,481,243` bytes (~31.93 MiB)
- **SHA-256:** `0E9E7F76A5A9F062369A21433BE3F1B5A6F79F1C2CA602263A3A5E545ABAFEFF`
- **Release Unsigned Artifact:** Built and verified via `:app:assembleRelease` (`app/build/outputs/apk/release/app-release-unsigned.apk`, `15,972,594` bytes, SHA-256 `419BA845CB8DA90B57EFFCF6A7DA9C79D1A32C0F650C1F8C8BB50DDC8239B2EF`; unsigned — requires release signing before distribution/install).

## 2. Clean Install, Launch & P12 In-Place Upgrade Verification

- **Target:** `Medium_Phone_API_36.0` (`emulator-5554`, API 36)
- **P12 → H8-A In-Place Upgrade (`adb install -r`):** Built P12 (`a4c631fae1eb0c0c6635589e3bd7dd240b73445a`), clean-installed & launched (`PID 19363`), then upgraded in-place to H8-A (`PID 19453`) with preserved local data and zero `AndroidRuntime:E` crashes.
- **Install:** `adb install app/build/outputs/apk/debug/app-debug.apk` -> `Success`
- **Launch:** `adb shell monkey -p com.ayasheta.pulsesmartgym -c android.intent.category.LAUNCHER 1` -> running process verified (`pidof com.ayasheta.pulsesmartgym` = `5543`).
