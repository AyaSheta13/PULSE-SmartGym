# H8-A Team-Test APK Delivery Report

**Phase:** H8-A — Final Physical Device UI Integration, Reactive Verification & Release Handoff  
**Branch:** `feat/hardware-integration`

---

## 1. Artifact Metadata

- **Artifact Path:** `app/build/outputs/apk/debug/app-debug.apk`
- **File Size:** `33,474,412` bytes (~31.92 MiB)
- **SHA-256:** `680510E3448ACF72FB4EAC6A33B00BC390F7A3D5D9B285C4AF0EED0C2DF2507D`
- **Release Unsigned Artifact:** Built and verified via `:app:assembleRelease` (`app/build/outputs/apk/release/app-release-unsigned.apk`).

## 2. Clean Install & Launch Verification

- **Target:** `Medium_Phone_API_36.0` (`emulator-5554`, API 36)
- **Install:** `adb install app/build/outputs/apk/debug/app-debug.apk` -> `Success`
- **Launch:** `adb shell monkey -p com.ayasheta.pulsesmartgym -c android.intent.category.LAUNCHER 1` -> running process verified (`pidof com.ayasheta.pulsesmartgym` = `5543`).
