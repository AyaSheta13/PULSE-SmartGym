# H7 Team-Test APK Delivery Report

**Project:** PULSE Smart Gym  
**Branch:** `feat/hardware-integration`  
**Phase:** H7 — Final Application Stabilization, H5 Corrective Hardening, Full QA & Team-Test APK

---

## 1. Build Artifacts

| Artifact | Path | SHA-256 | Notes |
|---|---|---|---|
| **Team-Test Debug APK** | `app/build/outputs/apk/debug/app-debug.apk` | `93B4E8AAA43DFA8D0EC0B1127CFDD30F5BE93F8CB807C930E23EA9544DD0EB6C` | Installable directly via `adb install -r`; includes **Hardware Diagnostics Mode** (`HardwareDiagnosticsScreen`) for hardware-team bring-up |
| **Release Unsigned APK** | `app/build/outputs/apk/release/app-release-unsigned.apk` | `C6F6B931C313AC8D750594C974692DBDDF652119852E946D640D59BD68AA1640` | R8-minified & resource-shrunk; requires authorized keystore signing before production distribution |

---

## 2. Emulator Install & Launch Verification
- **Target:** `Medium_Phone_API_36.0(AVD) - 16` (`emulator-5554`)
- **Install:** `adb install -r app/build/outputs/apk/debug/app-debug.apk` → `Performing Streamed Install` → `Success`
- **Launch:** `adb shell am start -W -n com.ayasheta.pulsesmartgym/.MainActivity` → `Status: ok`, `LaunchState: COLD`, `Complete`, running process `pidof com.ayasheta.pulsesmartgym = 7703`

---

## 3. Installation Instructions for Hardware Team
1. Enable **USB Debugging** on an Android 7.0+ (`minSdk = 24`) test phone (Android 12+ recommended for `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` runtime permissions).
2. Install the team-test APK:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   adb shell am start -n com.ayasheta.pulsesmartgym/.MainActivity
   ```
3. Grant Bluetooth & Location permissions when prompted, switch provider to **Real BLE** in **Device Center**, and follow `docs/PHYSICAL_HARDWARE_TESTING_GUIDE.md`.
