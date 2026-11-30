# H1 BLE Protocol & Transport Test Report

**Test Suite Run:** `.\gradlew.bat :core:model:build :core:data:testDebugUnitTest :core:designsystem:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --console=plain`

## 1. Automated Unit & Transport Test Results

| Module | Suites | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| `:core:model` | 3 | 14 | 0 | 0 | 0 |
| `:core:data` | 5 | 16 | 0 | 0 | 0 |
| `:core:designsystem` | 1 | 4 | 0 | 0 | 0 |
| `:app` | 15 | 74 | 0 | 0 | 0 |
| **Total** | **24** | **108** | **0** | **0** | **0** |

## 2. H1 Protocol & Transport Coverage
- **`PulseImuProtocolDecoderAndTransportTest` (`:core:data`, 6 tests):**
  - Consumes `core/data/src/test/resources/ble_fixtures/pulse_imu_v1_fixtures.json` (29 firmware-derived fixtures, `pulse_esp32_ble.ino` SHA-256 `35876106eb3ff429156c740583faea57a6c0cbf019d59bcc01723ee46818ba24`).
  - Verifies exact decoding of 20B, 36B, 50B, 64B, and 78B IMU packets, min/max signed int16 axes, Control & Status all 8 flags, unsupported characteristic rejection, and malformed packet rejection (invalid version, sample count 0/6, invalid batch/single combinations, trailing bytes 21/37, non-monotonic `dt_us`).
  - Verifies intra-batch 32-bit timestamp rollover (`0xFFFFF000` -> `0x00001710` -> `0x00003E20`).
  - Verifies transport handshake requires both `9a500003` and `9a500002` subscriptions, MTU negotiation, initial status read, `CAL` motion rejection vs. success, `RST` sequence reset without false gaps, Bluetooth disabled error handling, and reconnect generation increments.
- **`H1PulseImuNoFakeRepTest` (`:app`, 1 test):**
  - Verifies raw `PULSE-IMU-01` payloads update `imuSamples`, `deviceStatus`, and `diagnostics`, while `detectedRepCount` remains `0` and zero `DeviceEvent.RepRecorded` events are emitted.
- **`H1PulseImuDiagnosticsUiTest` (`:app`, `androidTest`):**
  - Compiled cleanly (`:app:compileDebugAndroidTestKotlin`); execution pending an attached emulator or physical Android device (`adb devices` empty in this environment).
