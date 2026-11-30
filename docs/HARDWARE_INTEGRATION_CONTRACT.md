# PULSE Smart Gym — Hardware–Android Communication Contract

**Active Target Profile:** `PULSE-IMU-01` v1 (Confirmed from `Pulse Algo/firmware/pulse_esp32_ble/pulse_esp32_ble.ino`)  
**Physical Verification Status:** Confirmed in firmware source; **physical over-the-air verification pending (H0 Gate)**.  
*(Note: The earlier P11/P12 Nordic-UART rep-summary `6e400001-...` contract was a pre-hardware placeholder and is superseded by the actual `PULSE-IMU-01` v1 raw IMU protocol below.)*

---

## 1. Device, Advertising & GATT Characteristics

| Property | Confirmed Firmware Source Value |
| --- | --- |
| **Advertised Name** | `PULSE-IMU-01` |
| **Primary Service UUID** | `9a500001-b5a3-f393-e0a9-e50e24dcca9e` |
| **IMU Data Characteristic** | `9a500002-b5a3-f393-e0a9-e50e24dcca9e` (`READ`, `NOTIFY`, CCCD `0x2902`) |
| **Control & Status Characteristic** | `9a500003-b5a3-f393-e0a9-e50e24dcca9e` (`READ`, `WRITE`, `NOTIFY`, CCCD `0x2902`) |
| **Target Sampling Rate** | `100 Hz` (`10,000 us` period via `esp_timer_get_time()`) |
| **Requested MTU** | `247` bytes (graceful fallback down to `23` bytes) |
| **Byte Order** | Little-Endian (LE) |
| **Integrity Check** | BLE Link-Layer CRC only (**no application-level CRC-8**) |

---

## 2. IMU Data Stream Framing (`9a500002-...`)

### 2.1 Header (8 bytes, `ImuPacketHeader`)
- `0` (`uint8`): `flags` — bits `2..0`: version (`1`); bit `3` (`0x08`): `GYRO_CAL_APPLIED`; bit `4` (`0x10`): `IMU_ERROR`; bit `5` (`0x20`): `SATURATED`; bit `6` (`0x40`): `CALIBRATING`; bit `7` (`0x80`): `IS_BATCH`
- `1` (`uint8`): `sample_count` (`1` single mode, `2..5` batch mode)
- `2..3` (`uint16` LE): `seq` (`0..65535` wrap)
- `4..7` (`uint32` LE): `t0_us` (low 32 bits of `esp_timer_get_time()`, wraps every ~71.58 min)

### 2.2 Payloads (Authoritative `pulse_esp32_ble.ino`)
Valid IMU packet lengths are **exactly**:
- **Single-Sample (`IS_BATCH = 0`, 1 sample)**: **20 bytes** (`8B header` + `ax, ay, az, gx, gy, gz` `6 × int16 LE` = `12B`).
- **Batched (`IS_BATCH = 1`, 2–5 samples)**: `8B header` + `sample_count × (dt_us: uint16 LE + 6 × int16 LE)` (`14B/sample`):
  - **2 samples**: **36 bytes**
  - **3 samples**: **50 bytes**
  - **4 samples**: **64 bytes**
  - **5 samples**: **78 bytes**
- Arbitrary lengths between 20 and 78 bytes (or trailing bytes) are **invalid** and must be rejected.
- *`computeTargetBatchSize()` MTU mapping*:
  - MTU `23–38` → `1` sample (`20` bytes)
  - MTU `39–52` → `2` samples (`36` bytes)
  - MTU `53–66` → `3` samples (`50` bytes)
  - MTU `67–80` → `4` samples (`64` bytes)
  - MTU `81+` → `5` samples (`78` bytes)
  - The Android decoder supports all 5 valid packet lengths regardless of requested MTU.

### 2.3 Physical Unit Conversions
- **Accel (`m/s²`)**: `raw * 9.80665 / 16384.0` (`±2g`)
- **Gyro (`°/s`)**: `raw / 131.0` (`±250 °/s`). **Do not subtract gyro bias on Android if `flags & 0x08` is set.**

---

## 3. Control & Status (`9a500003-...`)

### 3.1 Status Packet (20 bytes, LE)
`status_flags: uint8`, `who_am_i: uint8`, `i2c_error_count: uint16`, `dropped_packets: uint16`, `gyro_bias_x/y/z_cdps: 3 × int16` (`0.01 °/s`), `actual_rate_chz: uint16` (`0.01 Hz`), `negotiated_mtu: uint16`, `uptime_ms: uint32`.

Status flag bits (`status_flags`):
- Bit 0 (`0x01`): `IMU_OK`
- Bit 1 (`0x02`): `GYRO_CAL`
- Bit 2 (`0x04`): `CALIBRATING`
- Bit 3 (`0x08`): `CAL_MOTION_ERR`
- Bit 4 (`0x10`): `STREAMING`
- Bit 5 (`0x20`): `RAW_MODE`
- Bit 6 (`0x40`): `NON_STD_WHOAMI`
- Bit 7 (`0x80`): `SAT_SEEN`

> **Important Calibration Semantics:** An existing `GYRO_CAL` (`0x02`) bit can remain set from an earlier calibration when a new `CAL` command begins (`CALIBRATING`) or is rejected (`CAL_MOTION_ERR`). Android must **not** mistake a pre-existing `GYRO_CAL` flag for successful completion of the latest `CAL` command.

### 3.2 Commands (`WRITE`, 1-byte hex or ASCII)
`0x01`/`CAL` (1.5s gyro cal), `0x02`/`RST` (reset counters & seq), `0x03`/`RAW1` (raw gyro), `0x04`/`RAW0` (bias-compensated gyro, default), `0x05`/`START` (resume stream), `0x06`/`STOP` (pause stream).

---

## 4. ESP32 vs. Android Responsibility Split
- **ESP32**: 100 Hz MPU6050 acquisition, stationary 1.5s gyro bias calibration, BLE GATT transport, and health/status reporting.
- **Android**: Packet decoding, wrap-aware seq/timestamp tracking, Butterworth LPF, adaptive complementary fusion, exercise-specific rep FSM, ROM/tempo calculations, Live Performance chart, Room persistence, and analytics.
- **Not Supported by Current Firmware**: Battery level telemetry and distance/ToF sensor telemetry.

---

## 5. H5 Coordinator Capability Augmentation
- `RealBleDeviceDataSource` reports `BleProtocolFamily.PULSE_IMU_V1` with `automaticRepEvents = false` at the transport layer because raw BLE firmware does not emit rep-summary packets.
- In `GENUINE` physical workout sessions with `PhysicalMeasurementCoordinator` attached, `SetExecutionViewModel.coordinatorAugmentedCapabilities()` enables Android-computed `automaticRepEvents`, `fullPartialClassification`, `angularRom`, `repDuration`, `concentricDuration`, `eccentricDuration`, and `peakAcceleration` for mapped physical profiles (`ex_bicep_curl`, `ex_back_squat`), while keeping `linearRom = false`, `velocity = false`, and `batteryTelemetry = false`.
- **H8-A Readiness & Consumer Contract**: `PhysicalMeasurementCoordinator.startSetWindow` and `awaitReconnectAndStartWindow` register the authoritative `WorkoutConsumerBinding` prior to configuring the streaming pipeline, and `SetExecutionViewModel` observes `CalibrationRepository.observeCalibration` reactively while surfacing runtime sensor faults via `SetExecutionPhase.TrackingPaused` without misreporting BLE link loss.
