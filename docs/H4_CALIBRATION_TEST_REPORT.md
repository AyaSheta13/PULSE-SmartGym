# H4 Calibration Test Report

## 1. Automated Calibration & Persistence Tests

| Suite | Test | Scope | Result |
| --- | --- | --- | --- |
| `:core:data:testDebugUnitTest` | `H4ProfileCalibrationAndFsmTest.calibrationQualityValidator_enforcesStationarityNoiseGravityAndNoDoubleBias` | Valid 100-sample capture, insufficient samples (`< 30`), movement during capture, invalid gravity magnitude, duplicate bias-compensation prevention (`gyroCalApplied = true`) | PASS |
| `:core:data:testDebugUnitTest` | `H4ProfileCalibrationAndFsmTest.coordinateTransform_flipped180Z_recoversIdenticalCurlOrientation` | `FLIPPED_180_Z` accel + gyro transform parity | PASS |
| `:core:data:connectedDebugAndroidTest` | `H4CalibrationPersistenceAndMigrationTest.migration5To6_createsScopedCalibrationsAndPreservesExistingData` | Room v5 -> v6 migration (`MIGRATION_5_6`), owner/device/exercise scoping, invalidation on orientation change | PASS |
| `:app:connectedDebugAndroidTest` | `H4CalibrationWorkflowUiTest.calibrationWorkflow_endToEndBleCalAndBaselineCapture_succeedsAndHandlesMotionRejection` | Full 5-step Compose workflow (`CalibrationWorkflowScreen` + `CalibrationWorkflowViewModel` + `RealBleDeviceDataSource` + `RoomCalibrationRepository`), firmware `CAL`, motion rejection, retry -> `CALIBRATED`, 15-sample stationary capture -> `READY (CANDIDATE)` | PASS |

## 2. Verification Environment

- Unit tests: `132/132` passed across `:core:model` (`14`), `:core:designsystem` (`4`), `:core:data` (`40`), `:app` (`74`).
- Connected emulator (`Medium_Phone_API_36.0(AVD) - 16`): `:core:data:connectedDebugAndroidTest` (`37/37` passed), targeted `:app:connectedDebugAndroidTest` (`8/8` passed).
