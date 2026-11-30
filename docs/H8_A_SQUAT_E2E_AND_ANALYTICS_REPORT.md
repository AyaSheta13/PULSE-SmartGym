# H8-A Squat End-to-End & Analytics Report

**Phase:** H8-A — Final Physical Device UI Integration, Reactive Verification & Release Handoff  
**Branch:** `feat/hardware-integration`

---

## 1. Full Squat Calibration-to-Workout E2E (`H8_AReactiveSetExecutionUiTest`)

- Verified the complete `ex_back_squat` user journey without pre-seeded calibration:
  1. BLE scan, GATT connection, MTU negotiation, and status/IMU notification subscription.
  2. Guided `CalibrationWorkflowViewModel` flow (`CAL` opcode `0x01` -> stationary capture -> Room v7 `ScopedCalibrationRecord` persistence for `squat_thigh`).
  3. Reactive `SetExecutionViewModel` transition to `canStartDeviceAssisted = true`.
  4. `Start Set` -> `"Waiting for IMU"` live chart state -> progressive raw BLE packet injection.
  5. Live UI recomposition asserting `"Rep #1 • Live"` (FULL 50° squat) **before** injecting the PARTIAL (26°) squat and invalid wobble (5°).
  6. Safe manual rep correction (`+1` `MANUAL_CORRECTION` with null sensor metrics) during active automatic tracking.
  7. `Finish Set` -> Room v7 persistence verifying `2` full reps, `1` partial rep, `SENSOR_TELEMETRY` + `MANUAL_CORRECTION` provenance, and `profileId = "squat_thigh"`.

## 2. F17 Dynamic Acceleration Residual Labeling Audit

- Audited all UI and analytics usages of `peakAccelerationMetersPerSecondSquared` (`METRIC_DEFINITION_PITCH_DEG_DYNAMIC_ACCEL_RESIDUAL`):
  - `SetExecutionComponents.kt`: `PEAK_ACCEL("m/s²", "Dyn. Accel Residual (m/s²)")`
  - `TrainingProgressScreen.kt`: `"Rep Duration: $durText  •  Dyn. Accel Residual: $accelText"`
  - `SessionDetailsScreen.kt`: `"%.2f m/s² dyn. residual"`
- Confirmed consistent dynamic acceleration residual labeling across live execution, session details, and training progress analytics.
