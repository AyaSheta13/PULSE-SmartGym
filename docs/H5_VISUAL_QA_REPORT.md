# H5 — Visual QA Report

## 1. Verified UI Components & States
- **`SetExecutionScreen` (`Ready` -> `InProgress` -> `ConnectionLost` -> `Saving`)**:
  - `SetExecutionTopBar`: Displays `PulseBluetoothChip` (`set_execution_connection_chip`) with real BLE `"Connected"` status (without `Sim` badge in `GENUINE` mode).
  - **Uncalibrated Physical Exercise Banner**: Displays `Calibrate` CTA (`button_set_calibrate_imu`) when `needsCalibrationForExerciseId != null`, navigating directly to `CalibrationWorkflow(initialExerciseId)`.
  - **`LivePerformanceWaveformCard`**: Displays live IMU signal label (`Live IMU (Forearm)` / `Live IMU (Thigh)`), `"Rep #N • Live"` badge, and gap-aware `Canvas` (`motion_trend_measured_canvas`) during active physical tracking, falling back to per-rep summary mode when inactive or in Demo/Manual mode.
  - **Unsupported Physical Exercises**: Display compatibility notice and remain in Manual mode without showing the physical Calibrate CTA.
- **`CalibrationWorkflowScreen`**:
  - Lifecycle-scoped `ViewModel` (`viewModel(key = ...)`), preserving 4-stage flow (`DEVICE_READINESS` -> `SENSOR_PLACEMENT` -> `FIRMWARE_GYRO_CAL` -> `BASELINE_CAPTURE` -> `CALIBRATION_RESULT`).
  - Pre-populates `selectedExerciseId` when launched via `CalibrationWorkflow(initialExerciseId)`.

## 2. Automated Visual & Layout Verification
- Verified via Compose UI instrumentation tests on `Medium_Phone_API_36.0 (AVD) - 16`:
  - `H5EndToEndWorkoutUiTest`: verified `"Connected"` chip, absence of `button_set_calibrate_imu` once calibrated, `performScrollTo()` + display of `"Rep #1 • Live"` and `motion_trend_measured_canvas`, and clickable bottom primary action (`button_set_execution_primary`).
  - `H4CalibrationWorkflowUiTest`: verified readiness, placement, BLE CAL, 15/15 baseline capture, `READY (CANDIDATE)`, and motion-rejection fallback.
  - `P12RegressionAndAccessibilityUiTest`: verified accessibility semantics and `1.3x` font-scale layout stability across core screens.
