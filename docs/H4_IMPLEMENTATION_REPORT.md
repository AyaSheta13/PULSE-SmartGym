# H4 Implementation Report

## Summary
Completed H4 — Exercise Profiles, Sensor Placement & Calibration Workflows, including all mandatory H3 corrective work.

## Key Deliverables
1. **H3 Corrective Work:** Fixed Squat profile thresholds, pre-filter quality/saturation gating, `PHASE_2` max-duration ordering, concentric/eccentric semantics, single-thread serialized `PulseMotionPipelineAdapter`, and reliable `repCompletedEvents` delivery.
2. **Typed Physical IMU Catalog & Capability Matrix:** Added `PhysicalImuExerciseCatalog` (`ex_bicep_curl`, `ex_back_squat`) and `PhysicalCapabilityState` in `ExerciseTrackingConfig.kt`, keeping unsupported/isometric/linear exercises manual-only on physical hardware while preserving `DEMO` simulator behavior.
3. **Placement & Coordinate Transformation:** Added `SensorPlacement`, `MountingOrientation` (`IDENTITY`, `FLIPPED_180_Z`, `FLIPPED_180_X`, `ROTATED_90_Z_CW`, `ROTATED_90_Z_CCW`), and `SensorCoordinateTransform` applied consistently to accel and gyro vectors.
4. **Calibration Quality Validation & Persistence:** Ported `CalibrationQualityValidator` from `calibration/calibration_manager.py`, added `CalibrationRecordEntity` + `CalibrationDao` + `RoomCalibrationRepository` + `PulseDatabase.MIGRATION_5_6`.
5. **Guided Calibration UI & Developer Tuning:** Implemented 5-step `CalibrationWorkflowScreen` + `CalibrationWorkflowViewModel` using genuine BLE `CAL` and stationary capture, plus H4 diagnostics and tuning controls in `HardwareDiagnosticsScreen`.
