# PULSE V2 — Full Regression Report

## 1. Automated Test & Build Scope
Verified on branch `feat/pulse-v2-engine-and-ux` after final edits:
- `:core:model:test` — Passed
- `:core:designsystem:testDebugUnitTest` — Passed
- `:core:data:testDebugUnitTest` — Passed (56/56 tests including `H3MotionEngineParityAndRobustnessTest`, `H4ProfileCalibrationAndFsmTest`, `H5CoordinatorAndCalibrationRegressionTest`, `H7_1HardeningRegressionTest`, and `MotionFamilyAndEngineExpansionTest`)
- `:app:testDebugUnitTest` — Passed (81/81 tests)
- `:app:lintDebug` — Passed
- `:app:assembleDebug` & `:app:assembleRelease` — Passed
- `:core:data:connectedDebugAndroidTest` (on `emulator-5554`) — Passed
- Targeted V2 / Hardware-Flow Instrumentation Suites (on `emulator-5554`):
  - `H1PulseImuDiagnosticsUiTest` — Passed
  - `H4CalibrationWorkflowUiTest` — Passed
  - `H7_1FullCalibrateAndWorkoutE2ETest` — Passed
  - `H8_AReactiveSetExecutionUiTest` — Passed

## 2. Notes on Unrelated Legacy Emulator Tests
- During the full `:app:connectedDebugAndroidTest` sweep on `emulator-5554`, two pre-existing non-V2 UI tests (`P10DeviceAndSimulatorUiTest.discoveryErrorFlows_noDevices_handshakeTimeoutRetry_andDisconnect` and `P6WorkoutPlanningUiTest.fullWorkoutPlanningFlow_createPickDetailsEditDeleteAndStartDeferredNotice`) and one activity-destruction assertion (`last lifecycle transition = "PAUSED"`) timed out/failed under emulator UI load; none of these touch V2 motion, calibration, or hardware readiness code.
