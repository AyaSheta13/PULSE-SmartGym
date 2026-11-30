# H0 Firmware & Hardware Archive Audit

**Source Audited:** `Pulse Algo.rar` (`C:\Users\Ayash\Downloads\Pulse Algo\`)  
**Audited Files:**
- `firmware/pulse_esp32_ble/pulse_esp32_ble.ino` (1,004 lines) — **Authoritative BLE Firmware**
- `firmware/pulse_esp32_ble/BLE_PROTOCOL.md` (139 lines)
- `firmware/esp32_gym_imu/src/main.cpp` (389 lines), `src/imu_core.cpp`, `include/imu_core.hpp`
- `ALGORITHM_REFERENCE.md`, `FINAL_ENGINEERING_STATUS.md`, `HARDWARE_VALIDATION.md`, `ESP32_RUNTIME_VALIDATION.md`, `FINAL_ROBUSTNESS_REPORT.md`

---

## 1. Two Distinct Firmwares in Archive

| Aspect | `firmware/pulse_esp32_ble/pulse_esp32_ble.ino` (**BLE Firmware**) | `firmware/esp32_gym_imu/src/main.cpp` (**Serial Firmware**) |
| --- | --- | --- |
| **Transport** | BLE GATT Server (`PULSE-IMU-01`) + USB Serial debug CLI | USB Serial CSV/Telemetry only (**no BLE**) |
| **I2C Config** | `Wire.h` direct register access (`100 kHz`, GPIO 21/22, addr `0x68`) | `Adafruit_MPU6050` (`400 kHz`, optional `DATA_RDY` GPIO 4) |
| **Sampling** | Deterministic `esp_timer_get_time()` polling @ `100 Hz` (`10,000 us`) | FreeRTOS `TaskAcquisition` / `TaskProcessing` / `TaskRecognition` |
| **On-Device DSP** | Stationary 1.5s gyro bias calibration (`OnlineCalibrator`, 150 samples) only | Butterworth LPF, complementary fusion, rep FSM, form score on ESP32 |
| **Role in Integration** | **Intended physical BLE firmware** for Android integration | Reference C++ DSP/FSM implementation for **H3 Android port** |

---

## 2. Verified `pulse_esp32_ble.ino` Capabilities & Limitations

- **Available Sensors**: 6-axis IMU (`MPU6050` / compatible `WHO_AM_I` `0x68`, `0x70..0x73`, `0x98`): `ax, ay, az` (`±2g`, `16384 LSB/g`, `1g = 9.80665 m/s²`), `gx, gy, gz` (`±250 °/s`, `131 LSB/(°/s)`), internal DLPF ~44 Hz (`DLPF_CFG=3`).
- **Unsupported / Absent in BLE Firmware**:
  - **No battery level** telemetry in `StatusPacket` or Battery Service (`0x180F`).
  - **No distance / ToF sensor** telemetry.
  - **No on-device rep counting, ROM, tempo, or ML** (explicitly delegated to mobile app per `pulse_esp32_ble.ino` lines 24–25).
- **Double Gyro-Bias Prevention**:
  - Default `g_rawMode = false` (`RAW0`). When `flags & 0x08` (`DATA_FLAG_GYRO_CAL`) is `1`, ESP32 has **already** subtracted `gyroBiasRaw[0..2]` from `gx, gy, gz`. Android **must not** subtract gyro bias again when `0x08` is set.
- **Specification Nuance (MTU Batching & Exact Valid Packet Sizes)**:
  - `BLE_PROTOCOL.md` describes binary fallback (`MTU >= 85` → 5 samples, `MTU < 85` → 1 sample).
  - Actual `pulse_esp32_ble.ino` `computeTargetBatchSize()` computes `fit = (maxPayload - 8) / 14` clamped to `1..5`, producing **exact** valid IMU packet lengths:
    - MTU `23–38` → `1` sample (**20 bytes**, `IS_BATCH = 0`)
    - MTU `39–52` → `2` samples (**36 bytes**, `IS_BATCH = 1`)
    - MTU `53–66` → `3` samples (**50 bytes**, `IS_BATCH = 1`)
    - MTU `67–80` → `4` samples (**64 bytes**, `IS_BATCH = 1`)
    - MTU `81+` → `5` samples (**78 bytes**, `IS_BATCH = 1`)
  - Arbitrary lengths between 20 and 78 bytes are invalid. The Android decoder supports all 5 valid packet lengths regardless of requested MTU.
- **Control & Status Flags (`9a500003-...`, byte 0 `status_flags`)**:
  - Bit 0 (`0x01`): `IMU_OK`
  - Bit 1 (`0x02`): `GYRO_CAL` (Note: an existing `GYRO_CAL` bit can remain set when a new `CAL` attempt begins or is rejected with `CAL_MOTION_ERR`; Android must not mistake a previous `GYRO_CAL` flag for successful completion of the latest `CAL` command.)
  - Bit 2 (`0x04`): `CALIBRATING`
  - Bit 3 (`0x08`): `CAL_MOTION_ERR`
  - Bit 4 (`0x10`): `STREAMING`
  - Bit 5 (`0x20`): `RAW_MODE`
  - Bit 6 (`0x40`): `NON_STD_WHOAMI`
  - Bit 7 (`0x80`): `SAT_SEEN`
- **Validation Status in Archive Reports**:
  - `FINAL_ENGINEERING_STATUS.md` and `HARDWARE_VALIDATION.md` confirm DSP/C++ parity and 60-min endurance were validated on **host simulation / GCC 14.2**, while **physical ESP32 bench timing & human trials remain pending**.

---

## 3. Device Commands (`9a500003-b5a3-f393-e0a9-e50e24dcca9e`, `WRITE`)

| Command | Opcode | ASCII | Behavior & Status Impact |
| --- | --- | --- | --- |
| `CAL` | `0x01` | `"CAL"` | Starts 1.5s (150-sample) stationary gyro bias calibration; sets `STAT_FLAG_CALIBRATING` (`0x04`); notifies status |
| `RST` | `0x02` | `"RST"` | Resets `g_packetSeq = 0`, `g_i2cErrorCount = 0`, `g_droppedPackets = 0`, `g_saturatedEver = false`, `g_batchCount = 0`; notifies status |
| `RAW1` | `0x03` | `"RAW1"` | Outputs raw uncompensated gyro ADC counts; sets `STAT_FLAG_RAW_MODE` (`0x20`), clears `DATA_FLAG_GYRO_CAL` |
| `RAW0` | `0x04` | `"RAW0"` | Outputs bias-compensated gyro counts (default); clears `STAT_FLAG_RAW_MODE` |
| `START` | `0x05` | `"START"` | Resumes IMU streaming (`g_streamingEnabled = true`), resets `g_nextSampleUs`; sets `STAT_FLAG_STREAMING` (`0x10`) |
| `STOP` | `0x06` | `"STOP"` | Pauses IMU streaming without disconnecting BLE; clears `STAT_FLAG_STREAMING` |

---

## 4. Firmware-Derived Byte Test Fixtures (`core/data/src/test/resources/ble_fixtures/pulse_imu_v1_fixtures.json`)

> All fixtures below are **firmware-derived** from `pulse_esp32_ble.ino` structs (not physical captures).

1. `single_stationary_calibrated` (20B): `09 01 01 00 40 42 0F 00 00 00 00 00 00 40 00 00 00 00 00 00`
2. `batch_2_samples_negative_axes` (36B): `89 02 2A 00 A0 25 26 00 00 00 00 E0 00 F0 6D 37 71 FD 89 01 E2 FA 10 27 00 C0 00 08 00 C0 1E 05 C4 F5 8F 02`
3. `batch_5_samples_mtu247` (78B): `89 05 64 00 40 4B 4C 00 00 00 64 00 38 FF 00 40 0A 00 EC FF 1E 00 10 27 C8 00 D4 FE AC 3F 19 00 D8 FF 3C 00 20 4E 2C 01 70 FE 48 3F 32 00 C4 FF 5A 00 30 75 90 01 0C FE E4 3E 4B 00 B0 FF 78 00 40 9C F4 01 A8 FD 80 3E 64 00 9C FF 96 00`
4. `status_ready_calibrated_streaming` (20B): `13 68 00 00 00 00 D3 FF 78 00 F1 FF 10 27 F7 00 3C 3C 00 00`
5. `status_calibrating_in_progress` (20B): `15 68 00 00 00 00 00 00 00 00 00 00 10 27 F7 00 B0 04 00 00`
6. `imu_error_and_saturation_flags` (20B): `31 01 C8 00 40 54 89 00 FF 7F 01 80 00 00 FF 7F 00 00 01 80`
7. `sequence_rollover_65535_to_0` (20B + 20B): `seq=65535` → `seq=0` (`09 01 FF FF 80 96 98 00 00 00 00 00 00 40 00 00 00 00 00 00`)
8. `timestamp_rollover_uint32` (20B + 20B): `t0_us=0xFFFFF000` → `0x00001710` (`unwrapped_dt_us = 10000`)
9. `malformed_truncated_10_bytes` (10B): `09 01 01 00 40 42 0F 00 00 00` (rejected)
10. `malformed_batch_count_mismatch` (20B): `89 03 01 00 40 42 0F 00 00 00 00 00 00 40 00 00 00 00 00 00` (rejected)
