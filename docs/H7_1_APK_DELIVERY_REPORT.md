# H7.1 Team-Test APK Delivery Report

**Project:** PULSE Smart Gym  
**Branch:** `feat/hardware-integration`  
**Phase:** H7.1 — Comprehensive Independent Audit, Corrective Hardening & Pre-Merge Acceptance

---

## 1. Build & Artifact Metadata

| Field | Value |
|---|---|
| **Application ID** | `com.ayasheta.pulsesmartgym` |
| **Version Name / Code** | `1.0` (`1`) |
| **Min / Target SDK** | `minSdk = 24` / `targetSdk = 36` |
| **Team-Test Debug APK** | `app/build/outputs/apk/debug/app-debug.apk` |
| **Debug APK Size** | `33,548,902` bytes (~32.0 MB) |
| **Debug APK SHA-256** | `1EE1C350D69A847B6F91183849B054D5F29E4BBE22168DF3D072FCAE120AF68F` |
| **Release Unsigned APK** | `app/build/outputs/apk/release/app-release-unsigned.apk` (R8-minified, NOT installable without signing keystore) |
| **Release Unsigned Size** | `15,972,594` bytes (~15.2 MB) |
| **Release Unsigned SHA-256** | `5D00834784D0373C38646939BB384F79EF2DEFAB242946F2CD12FDC600B0DDC4` |

---

## 2. Clean Installation & Upgrade Verification (F23)
- **Clean Install (`emulator-5554`, Android 16)**:
  - Fresh `-no-snapshot-load` emulator instance (`com.ayasheta.pulsesmartgym` not present).
  - `adb install app/build/outputs/apk/debug/app-debug.apk` → `Performing Streamed Install` → `Success`.
  - `adb shell am start -W -n com.ayasheta.pulsesmartgym/.MainActivity` → `Status: ok`, `LaunchState: COLD`, `TotalTime: 1948 ms`, `pidof = 4198`.
- **Database Migration & Existing-User Upgrade**:
  - Room `5 -> 6 -> 7` and `6 -> 7` migrations verified on emulator (`H4CalibrationPersistenceAndMigrationTest`, `H7DatabaseMigrationTest` — **38/38 PASS** in `:core:data:connectedDebugAndroidTest`).
  - Note: Direct binary APK upgrade over P12 `a4c631fa` was not run separately because P12 was not pre-built into a separate APK; schema & data preservation across Room `5 -> 6 -> 7` is verified via `MigrationTestHelper`.

---

## 3. Hardware Team Install Instructions
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.ayasheta.pulsesmartgym/.MainActivity
```
Grant Bluetooth & Location permissions, select **Real BLE** in **Device Center**, and follow `docs/PHYSICAL_HARDWARE_TESTING_GUIDE.md`.
