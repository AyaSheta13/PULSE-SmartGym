# H2 Physical Validation Report

**Branch:** `feat/hardware-integration`  
**Status:** **DEFERRED — Physical ESP32 `PULSE-IMU-01` Hardware With Hardware Team**

## Evidence Boundary Separation

| Evidence Category | Status | Summary |
|---|---|---|
| **1. Firmware-Derived Fixtures** | **Verified** | 29 fixtures in `core/data/src/test/resources/ble_fixtures/pulse_imu_v1_fixtures.json` derived from `pulse_esp32_ble.ino` (SHA-256 `35876106eb3ff429156c740583faea57a6c0cbf019d59bcc01723ee46818ba24`). |
| **2. Automated Transport & Hardening Tests** | **Verified** | Unit & transport boundary tests (`PulseImuProtocolDecoderAndTransportTest`, `H2CorrectiveHardeningTest`, `H1PulseImuNoFakeRepTest`, `tools/test_analyze_h2_capture.py`). |
| **3. Android Emulator Instrumentation Tests** | **Verified on `Medium_Phone_API_36.0`** | Compose UI & Room integration tests (`H1PulseImuDiagnosticsUiTest`, `P11RawBlePipelineUiTest`, etc.). |
| **4. Genuine Physical BLE Captures** | **DEFERRED (Pending Hardware Team)** | Real `PULSE-IMU-01` + Android phone Gates B, C, D not yet executed; checklist provided in `docs/H2_EXECUTION_CHECKLIST.md`. |
