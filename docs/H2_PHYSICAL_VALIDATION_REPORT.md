# H2 Physical Validation Report

**Branch:** `feat/hardware-integration`  
**Status:** **DEFERRED — Physical ESP32 `PULSE-IMU-01` Hardware With Hardware Team**

## Evidence Boundary Separation

| Evidence Category | Status | Summary |
|---|---|---|
| **1. Firmware-Derived Fixtures** | **Verified** | 29 fixtures in `core/data/src/test/resources/ble_fixtures/pulse_imu_v1_fixtures.json` derived from `pulse_esp32_ble.ino` (SHA-256 `35876106eb3ff429156c740583faea57a6c0cbf019d59bcc01723ee46818ba24`). |
| **2. Automated Transport & Hardening Tests** | **Verified** | **115** JVM unit tests passed (`:core:model` 14, `:core:data` 23, `:core:designsystem` 4, `:app` 74), `tools/test_analyze_h2_capture.py` (1/1 passed), `:app:lintDebug` (0 errors, 50 warnings, 1 hint), `:app:assembleDebug` & `:app:assembleRelease` passed. |
| **3. Android Emulator Instrumentation Tests** | **Verified on `Medium_Phone_API_36.0`** | `:core:data:connectedDebugAndroidTest` (36/36 Room tests passed); targeted `:app:connectedDebugAndroidTest` (`H1PulseImuDiagnosticsUiTest`, `P11RawBlePipelineUiTest`, `P12RegressionAndAccessibilityUiTest` — 6/6 passed). *(Note: an earlier full 74-test `:app:connectedDebugAndroidTest` run hit an emulator system crash at 29/74; the 6 BLE/Diagnostics/P12 tests were verified cleanly after emulator reboot.)* |
| **4. Genuine Physical BLE Captures** | **DEFERRED (Pending Hardware Team)** | Real `PULSE-IMU-01` + Android phone Gates B, C, D not yet executed; checklist provided in `docs/H2_EXECUTION_CHECKLIST.md`. |
