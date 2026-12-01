# PULSE V2 — Algorithm Verification

## 1. Reference Parity Preserved
- `H3MotionEngineParityAndRobustnessTest` verifies exact sample-by-sample parity for `MotionTrackingStrategyType.V1_H3_REFERENCE` (`MotionAlgorithmVersion.V1_H3_REFERENCE`) against the C++ `imu_core.cpp` reference.

## 2. Quaternion & Multi-Strategy Verification (`MotionFamilyAndEngineExpansionTest`)
- **Hanging-Arm Curl (`v2QuaternionEngine_countsHangingArmCurlNear86DegWithoutGimbalLock`)**:
  - Starts forearm at `+86°` (inside V1 Euler `±80°/±90°` clamping zone) and performs 2 full `+105°` curls.
  - Verifies 2 completed `FULL` reps under `MotionTrackingStrategyType.ANGULAR_QUATERNION`.
- **Expanded 15 Angular & Compound Profiles (`v2AngularAndCompoundStrategies_trackExpandedExercisesAcrossFamilies`)**:
  - Verifies 6-axis synthetic IMU sequences across `ex_bicep_curl`, `ex_db_preacher_curl`, `ex_tricep_pushdown`, `ex_back_squat`, `ex_smith_squat`, `ex_leg_press`, `ex_leg_extension` (`SensorPlacement.SHANK`), `ex_lateral_raise`, `ex_romanian_deadlift`, `ex_db_shoulder_press`, `ex_bench_press`, `ex_db_flat_press`, `ex_db_incline_press`, `ex_barbell_row`, and `ex_cable_fly`.
- **Linear Cycle Strategy (`v2LinearCycleStrategy_countsCableRowAndLatPulldownWithoutFakeDegrees`)**:
  - Verifies 2 linear push/pull-return cycles for `ex_cable_row` and `ex_lat_pulldown` with `romDeg == 0.0`, `signalUnitLabel == "m/s²"`, `supportsAngularRom == false`, `supportsFullPartial == false`, and `peakDynamicAccelMps2 >= 2.0`.
- **Safety, Saturation, Discontinuity & Calibration Reuse**:
  - Verified in `H4ProfileCalibrationAndFsmTest`, `H5CoordinatorAndCalibrationRegressionTest` (including `v2CalibrationReusePolicy_reusesCompatiblePlacementAndInvalidatesOnIncompatibleOrReconnect`), and `H7_1HardeningRegressionTest`.
