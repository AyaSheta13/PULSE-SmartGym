# H4 Visual QA Report

## 1. Scope

- Verified the new `CalibrationWorkflowScreen` (5-step guided flow: Device Readiness, Sensor Placement, Firmware Gyro Calibration, Placement & Baseline Capture, Calibration Result, plus Manual Workout fallback) and the updated `MyDeviceScreen` + `HardwareDiagnosticsScreen` (`H4 Developer Tuning` card).
- Verified via Compose UI instrumentation tests on `Medium_Phone_API_36.0(AVD) - 16`:
  - `H4CalibrationWorkflowUiTest` (PASS)
  - `H1PulseImuDiagnosticsUiTest` (PASS)
  - `P11RawBlePipelineUiTest` (PASS)
  - `P12RegressionAndAccessibilityUiTest` (PASS — `1.3x` font-scale and semantics preserved)
- Existing SetExecution, Home, Workouts, History, and Auth screens remain untouched.
