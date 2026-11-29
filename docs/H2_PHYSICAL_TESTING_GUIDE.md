# H2 Physical Android Testing Guide (`PULSE-IMU-01`)

**Target Build:** `app/build/outputs/apk/debug/app-debug.apk` (`versionName=1.0`, `versionCode=1`, SHA-256 `9c55099f7fd2a9d70f5f1af8c8e6d6e38f4254c481227b74cbc621345bb40a7c`)

---

## 1. APK Installation
1. Transfer `app-debug.apk` to the Android test phone (or install via USB):
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
2. Grant **Nearby Devices** (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`) on Android 12+ (or Location on Android 11 and below).

## 2. Step-by-Step H2 Physical Acceptance Tests
1. **Discovery & Connection:**
   - Open **PULSE** → **Profile** → **My Device** → select **Physical BLE** → **Scan**.
   - Select **`PULSE-IMU-01`** → **Connect**.
   - Open **Hardware Diagnostics (Dev)**.
   - Verify: `Connection State = CONNECTED`, `Ctrl=OK | IMU=OK`, `Discovered Service = 9a500001-...`, negotiated MTU (typically `247`, or fallback `23+`), and `WHO_AM_I = 0x68` (or device-specific ID).
2. **Stationary & Rotation Verification:**
   - Leave pod flat and stationary: verify `az` is ~`+9.81 m/s²` (`~16384` raw).
   - Rotate pod along each axis: verify `ax, ay, az, gx, gy, gz` update in real time and packet size matches MTU (`78 B / 5` samples at MTU 81+, or `20 B / 1` sample at MTU 23).
3. **Command Verification:**
   - Keep pod **completely still**, tap **Calibrate (CAL)**: verify `Calibration Phase` transitions `CALIBRATING` → `CALIBRATED`.
   - Tap **Calibrate (CAL)** while shaking the pod: verify `Calibration Phase = MOTION_REJECTED` (`CAL_MOTION_ERR`).
   - Test **RAW1** → **RAW0**, **Stop Stream** → **Start Stream**, and **Reset (RST)**.
4. **Lifecycle & Soak Tests:**
   - Disable Bluetooth mid-stream, re-enable Bluetooth, and reconnect.
   - Power-cycle the ESP32 pod while connected and verify clean `CONNECTION_LOST` recovery.
   - Run a **10-minute continuous streaming capture** and a **30-minute soak**: record `Device / Observed Rate`, `Observed Packet Gaps`, `Firmware Notify Drops`, `Android Queue Overflow`, and `I2C Errors` using **Copy Diagnostics Report**.
