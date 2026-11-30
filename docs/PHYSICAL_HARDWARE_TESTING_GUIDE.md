# PULSE Smart Gym — Physical Hardware Testing Guide (H7 Handoff)

Use this 14-stage checklist when connecting the physical ESP32 (`PULSE-IMU-01`) during deferred H0-P / H2-P / H6 validation. Test stages in order so any failure is isolated to its exact layer.

---

## Stage 1: ESP32 BLE Advertisement Verification (H0-P)
- **Expected Result**: ESP32 advertises BLE as `PULSE-IMU-01` with primary service UUID `9a500001-b5a3-f393-e0a9-e50e24dcca9e`.
- **How to Verify**: Check nRF Connect (or Android BLE scanner) on a test phone before opening PULSE.
- **Failure Attribution**: **Hardware / Firmware** if device does not appear in nRF Connect.

## Stage 2: Android Device Discovery
- **Expected Result**: `DeviceDiscoveryScreen` lists `PULSE-IMU-01` under `REAL_BLE` provider without permission errors.
- **How to Verify**: Switch provider to `Real BLE` in `MyDeviceScreen`, grant `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT`, tap Scan.
- **Failure Attribution**: **BLE Transport / Permissions** if nRF Connect sees the device but PULSE does not.

## Stage 3: GATT Connection & MTU Negotiation (H2-P)
- **Expected Result**: Selecting `PULSE-IMU-01` transitions `CONNECTING -> CONNECTED` within `connectTimeoutMs`, and `AndroidBleTransport` negotiates ATT MTU (`requestMtu(247)`).
- **How to Verify**: Observe `MyDeviceScreen` / `HardwareDiagnosticsScreen` (`Device Name`, `Device Address`, MTU log).
- **Failure Attribution**: **BLE Transport** (timeout/GATT status 133) or **Firmware** (device rejects connection).

## Stage 4: Service & Characteristic Discovery
- **Expected Result**: `ServicesDiscovered` finds `9a500001-b5a3-f393-e0a9-e50e24dcca9e`, Data char `9a500002-...`, Control/Status char `9a500003-...`, and CCCD `0x2902` notification writes succeed on both characteristics.
- **Failure Attribution**: **Firmware / Contract** if UUIDs mismatch or CCCD `0x2902` is missing.

## Stage 5: Raw Notification & Status Reception
- **Expected Result**: `Control & Status` emits 20-byte status packets (`whoAmI`, `flags`), and `IMU Data` samples at **nominal 100 Hz** (BLE notification rate depends on MTU batching: 1 sample = 20B at MTU 23–38; 2–5 samples = 36/50/64/78B at MTU 39–81+, e.g., ~20 notifications/s for 5-sample batches at MTU 247).
- **Physical Targets (Deferred H2-P)**: 10-minute capture and 30-minute soak targeting mean sample interval `10.0 ± 0.2 ms`, P99 `< 12 ms`, and zero unexpected sample loss/overflow.
- **How to Verify**: Inspect `HardwareDiagnosticsScreen` (`Incoming Packets`, `Data Rate`, `Last Packet Hex`) and run `python tools/analyze_h2_capture.py`.

## Stage 6: Packet Decoding & Timestamp Unwrapping
- **Expected Result**: `PulseImuPacketDecoder` decodes `t0_us`, `dt_us`, `ax/ay/az`, `gx/gy/gz` with `Invalid Packets == 0` and monotonic unwrapped timestamps.
- **Failure Attribution**: **Decoding / Firmware** if `Invalid Packets` increments.

## Stage 7: Control Commands (`CAL`, `RAW0`, `START`, `STOP`)
- **Expected Result**: Sending `CAL`, `RAW0`, `START`, and `STOP` via `9a500003-...` updates firmware status flags cleanly (`gyroCalApplied = true`, `rawMode = false`).

## Stage 8: Guided Calibration & Compatibility Guard (H4/H5)
- **Expected Result**: Guided calibration records gyro bias, reference roll/pitch, and `MountingOrientation` in Room (`ScopedCalibrationRecord`) for `ex_bicep_curl` (Forearm) and `ex_back_squat` (Thigh). Unsupported exercises remain `MANUAL_ONLY`.

## Stage 9: Repetition Detection (H6)
- **Expected Result**: Performing 1 physical rep of `ex_bicep_curl` or `ex_back_squat` increments `REPS DONE` on `SetExecutionScreen` by `1` with accurate `FULL`/`PARTIAL` classification and angular ROM (`°`).

## Stage 10: Live 20 Hz IMU Waveform Updates
- **Expected Result**: `LivePerformanceWaveformCard` renders `"Live IMU (Forearm)"` / `"Live IMU (Thigh)"`, time-proportional `elapsedSec` X-axis, `°` Y-axis, zero-line when crossing `0°`, and `null` gap breaks on connection loss.

## Stage 11: Workout Completion
- **Expected Result**: Tapping `Finish Set` awaits pending rep deliveries (`finishWindowAndAwaitPending`), freezes the authoritative ledger, and displays measured ROM, rep duration, dynamic acceleration residual, and full/partial breakdown on `WorkoutResultScreen`.

## Stage 12: Room v7 Database Persistence & Provenance
- **Expected Result**: Force-closing and relaunching preserves `PerformedSetEntity` and `RepRecordEntity` rows with `trackingWindowId`, `profileId`, `profileVersion`, `calibrationRevision`, `streamEpoch`, and `metricDefinition`.

## Stage 13: H8-A Runtime Health Suspension & Recovery
- **Expected Result**: If the IMU reports a hardware fault or stream stall while BLE remains `CONNECTED`, `PulseBluetoothChip` stays `CONNECTED`, `SetExecutionScreen` enters `Sensor Tracking Paused` with `Retry Tracking` and `Continue Manually`, and `LivePerformanceWaveformCard` displays `Tracking Paused`.

## Stage 13: History & Analytics Verification
- **Expected Result**: `TrainingProgressScreen` reflects `SENSOR_TELEMETRY` sessions and excludes `SIMULATED_TELEMETRY`.

## Stage 14: Connection Loss & Reconnection
- **Expected Result**: Powering off ESP32 mid-set transitions status to `CONNECTION_LOST`, triggers `ConnectionLostRecoverySheet` without phantom reps, and allows `Reconnect` (restarting the tracking window) or `Switch to Manual`.
