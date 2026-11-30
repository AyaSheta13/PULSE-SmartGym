# H8-A UI State Matrix Report

**Phase:** H8-A — Final Physical Device UI Integration, Reactive Verification & Release Handoff  
**Branch:** `feat/hardware-integration`

---

## 1. Device Center & Discovery Matrix (`H8_ADeviceCenterAndDiscoveryUiTest`)

| Test Case | Screen | State Verified | Assertions |
|---|---|---|---|
| `myDevice_disconnectedRealBle_hasNoCalibrationCtaAndNoSimulatorLeaks` | `MyDeviceScreenContent` | Disconnected `REAL_BLE` | Search CTA visible; no H2 copy; no calibration CTA when disconnected |
| `myDevice_connectedPhysicalHealthy_showsTruthfulReadinessAndCalibrationCta` | `MyDeviceScreenContent` | Connected `REAL_BLE` healthy | `"IMU healthy"`, `"Streaming (100 Hz)"`, `"Stationary Gyro Calibrated"`, `"Curl & Squat Auto-Tracking Supported"`, calibration CTA visible |
| `deviceDiscovery_connectedRealBle_showsTruthfulBleDetails` | `DeviceDiscoveryScreenContent` | `CONNECTED_SUCCESS` (`REAL_BLE`) | `"Connection Details (PULSE-IMU-01)"`, `"Connected (BLE GATT)"`, `"Healthy"`, no `"Simulated Link"` |
| `deviceDiscovery_connectionFailedRealBle_showsRealFailureWithoutSimulatorCode` | `DeviceDiscoveryScreenContent` | `CONNECTION_FAILED` (`REAL_BLE`) | Real GATT error displayed; no `SIM_TIMEOUT_0x18` |

## 2. Reactive Set Execution Matrix (`H8_AReactiveSetExecutionUiTest`)

| Test Case | State Verified | Assertions |
|---|---|---|
| `fullSquatFlow_calibrateFromRawBle_reactiveRepsAndChart_thenFinishSet` | `CAL` -> Squat `Ready` -> `Waiting for IMU` -> `Rep #1 • Live` -> `Rep #2 • Live` -> Manual `+1` -> Room v7 | Progressive UI recomposition without reload; `SENSOR_TELEMETRY` + `MANUAL_CORRECTION` provenance |
| `runtimeHealthSuspension_whileBleConnected_showsTrackingPausedAndAllowsManualContinue` | Sensor fault while BLE stays `CONNECTED` | `SetExecutionPhase.TrackingPaused`, `PulseBluetoothChipStatus.CONNECTED`, `set_execution_tracking_paused_card`, `Continue Manually` recovery |
| `reactiveCalibrationReadiness_updatesWithoutReloadingViewModel` | Missing calibration -> live Room calibration insert | `needsCalibrationForExerciseId` clears and `canStartDeviceAssisted` becomes `true` reactively |
