# H5 — End-to-End Test & Verification Report

## 1. Unit & Host Test Suites
- **`:core:model:test`**: `14/14` passed (`0` failed, `0` skipped).
- **`:core:designsystem:testDebugUnitTest`**: `4/4` passed (`0` failed, `0` skipped).
- **`:core:data:testDebugUnitTest`**: `42/42` passed (`0` failed, `0` skipped), including `H5CoordinatorAndCalibrationRegressionTest` (Curl FULL/PARTIAL rep counting, Squat thigh-pitch counting, post-finish window gating, unsupported exercise rejection, connection-loss discontinuity, calibration invalidation on firmware/profile mismatch).
- **`:app:testDebugUnitTest`**: `74/74` passed (`0` failed, `0` skipped), including `CalibrationWorkflowViewModelTest` and `SetExecutionViewModelTest`.
- **Host Python Capture Analyzer (`python -m unittest tools/test_analyze_h2_capture.py -v`)**: `1/1` passed (`OK`).
- **Total Unit/Host Tests**: `135/135` passed.

## 2. Connected Android Instrumentation Tests (`Medium_Phone_API_36.0 (AVD) - 16`)
- **`:core:data:connectedDebugAndroidTest`**: `37/37` passed (`0` failed, `0` skipped), including Room v5->v6 calibration storage and migration tests.
- **`:app:connectedDebugAndroidTest` (5 H1/H4/H5/P11/P12 Suites)**: `9/9` passed (`0` failed, `0` skipped):
  - `H5EndToEndWorkoutUiTest.genuinePhysicalCurlAndConnectionLoss_updatesLiveChartAndPersistsToRoom` — verified BLE connection (`set_execution_connection_chip`), valid H4 calibration readiness (no `button_set_calibrate_imu`), live 20 Hz chart (`motion_trend_measured_canvas`), `"Rep #1 • Live"`, and Room persistence (`RepClassification.FULL`, `MeasurementOrigin.SENSOR_TELEMETRY`, `angularRomDegrees > 85.0`, `linearRomCm == null`).
  - `H4CalibrationWorkflowUiTest` — verified BLE `CAL` command, 2-packet mode-transition grace drain, 15/15 stationary baseline capture, `READY (CANDIDATE)`, and firmware motion-rejection fallback.
  - `P11RawBlePipelineUiTest`, `H1PulseImuDiagnosticsUiTest`, `P12RegressionAndAccessibilityUiTest` — all passed.

## 3. Lint & APK Builds
- **`:app:lintDebug`**: Passed (`0` errors).
- **`:app:assembleDebug` & `:app:assembleRelease`**: `BUILD SUCCESSFUL`.
- **Debug APK SHA-256 (`app/build/outputs/apk/debug/app-debug.apk`)**: `AF6A71DB2DA419294B9C3EE11548ECA64A046E7CB4BDAA584CF9F236F08DF6CE`.

## 4. Physical Validation Status
- **Physical ESP32 (`PULSE-IMU-01`) hardware testing**: **Deferred** until hardware-team handoff (post-H7 / H8-A). All connected and unit tests above used raw `PULSE_IMU_V1` binary packet fixtures at the `BleTransport` boundary.
