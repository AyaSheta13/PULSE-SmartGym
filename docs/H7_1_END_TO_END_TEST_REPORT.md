# H7.1 End-to-End Test Report

**Environment:** `Medium_Phone_API_36.0(AVD) - 16` (`emulator-5554`), automated `FakeRawBleTransport` / `FakeCalibratingBleTransport` + `RealBleDeviceDataSource` + `PhysicalMeasurementCoordinator` + `SetExecutionViewModel` + `SetExecutionScreen` + Room v7.  
**Physical Hardware Status:** Deferred until hardware-team handoff.

---

## 1. Full Flow Without Pre-Seeded Calibration (`H7_1FullCalibrateAndWorkoutE2ETest`)
- **Test:** `fullFlow_calibrateFromRawBle_thenExecuteFullAndPartialCurl_persistsProvenance`
- **Verified Steps:**
  1. BLE discovery, GATT connect, MTU 247, service & characteristic subscriptions.
  2. `CalibrationWorkflowViewModel`: `ex_bicep_curl` selected, `CAL` opcode (`0x01`) written, status transitions (`calibrating` → `CALIBRATED`), 2-packet transition grace window drained, 45 stationary samples captured & validated, `ScopedCalibrationRecord` saved in Room.
  3. `SetExecutionScreen`: `"Live IMU (Forearm)"` active, 1 `FULL` curl (`110°`) + 1 `PARTIAL` curl (`78°`) injected as raw `0x89` BLE batch packets.
  4. UI badge `"Rep #2 • Live"` displayed with `fullReps == 1`, `partialReps == 1`.
  5. `Finish Set` persisted 1 `FULL` + 1 `PARTIAL` rep to Room v7 with `profileId = "bicep_curl_forearm"`, `metricDefinition = "PITCH_DEG_DYNAMIC_ACCEL_RESIDUAL"`, and non-blank `trackingWindowId`.

## 2. Curl & Squat E2E Suites
- **`H5EndToEndWorkoutUiTest`**: `ex_bicep_curl` (`bicep_curl_forearm` v2, Forearm) — **PASSED**.
- **`H7SquatEndToEndWorkoutUiTest`**: `ex_back_squat` (`squat_thigh` v2, Thigh, negative direction `-75°` pitch, `"Live IMU (Thigh)"`) — **PASSED**.
