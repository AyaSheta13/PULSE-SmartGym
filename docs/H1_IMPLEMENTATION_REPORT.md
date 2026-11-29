# H1 Implementation Report — Real PULSE IMU BLE Protocol

**Branch:** `feat/hardware-integration`  
**Verified H0 Baseline:** `ae15058dd20d22b4edd0953a3a28116d1150f6c1`  
**Authoritative Firmware Source:** `firmware/pulse_esp32_ble/pulse_esp32_ble.ino` (SHA-256 `35876106eb3ff429156c740583faea57a6c0cbf019d59bcc01723ee46818ba24`)  
**Status:** **H1 SOFTWARE IMPLEMENTATION PASSED — READY FOR PHYSICAL H2 TESTING**

---

## 1. Summary of Implemented Changes
- **Explicit `PULSE-IMU-01` v1 Configuration (`BleProtocolConfig.pulseImuV1Config()`):**
  - Wired into `PulseDataContainer.realBleDeviceDataSource` for the installed Android application.
  - Service `9a500001-b5a3-f393-e0a9-e50e24dcca9e`, IMU Data `9a500002-...`, Control & Status `9a500003-...`, requested MTU `247`, target rate `100 Hz`, little-endian, no application CRC.
  - Legacy Nordic-UART rep-summary protocol isolated under `BleProtocolFamily.LEGACY_REP_SUMMARY` for pre-H1 regression tests only.
- **Dedicated Decoders (`PulseImuPacketDecoder.kt`):**
  - Dispatches strictly by characteristic UUID (never by length alone, since both single-sample IMU and Control & Status packets are 20 bytes).
  - Decodes all 5 valid IMU packet lengths (`20`, `36`, `50`, `64`, `78` bytes) with physical unit conversions (`m/s²` and `°/s`), raw ADC preservation, and per-sample `dt_us` monotonicity validation.
  - Decodes 20-byte Control & Status packets with all 8 status flags, `WHO_AM_I`, `i2cErrorCount`, `droppedPacketsFirmware`, 3-axis gyro bias, actual rate (Hz), negotiated MTU, and uptime (ms).
- **Serialized GATT Queue & Lifecycle (`AndroidBleTransport.kt`):**
  - Callback-driven serialized GATT operation queue with per-operation timeouts, MTU fallback to 23, sequential subscription of Control & Status then IMU Data, initial status read, stale-callback token guard, and Bluetooth state receiver.
- **Stream Integrity & Commands (`PulseImuStreamTracker.kt`, `RealBleDeviceDataSource.kt`):**
  - Tracks 16-bit sequence rollover, 32-bit microsecond timestamp rollover (including intra-batch rollover), duplicates, out-of-order frames, packet gaps, `RST` resets, firmware reboots (uptime drop), reconnection epochs, and bounded queue overflow accounting.
  - Implements serialized `CAL`, `RST`, `RAW1`, `RAW0`, `START`, `STOP` commands with status confirmation and `CAL_MOTION_ERR` rejection handling (never mistaking a prior `GYRO_CAL` flag for latest command completion).
- **Hardware Diagnostics (`HardwareDiagnosticsScreen.kt`):**
  - Displays live 6-axis IMU raw/physical values, bounded 6-axis preview, device health flags, stream integrity counters, and live `CAL`/`RST`/`RAW0`/`RAW1`/`START`/`STOP` command controls, with replay tools isolated.

## 2. Verification Summary
- **Unit Tests:** `108` tests passed, `0` failures, `0` errors, `0` skipped across `:core:model` (14), `:core:data` (16), `:core:designsystem` (4), and `:app` (74).
- **Android Lint (`:app:lintDebug`):** `0` errors, `50` warnings, `1` hint.
- **Builds:** `:app:assembleDebug` and `:app:assembleRelease` passed; `androidTest` sources compiled cleanly.
- **Instrumented Tests:** `connectedDebugAndroidTest` not executed in this environment (`adb devices` showed no attached emulator or physical device).
- **Installable Debug APK:** `app/build/outputs/apk/debug/app-debug.apk` (`versionName=1.0`, `versionCode=1`, SHA-256 `9c55099f7fd2a9d70f5f1af8c8e6d6e38f4254c481227b74cbc621345bb40a7c`).
