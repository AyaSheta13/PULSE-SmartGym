# PULSE V2 — Motion Engine Architecture

## 1. Root-Cause Diagnosis of V1 Physical Curl Zero-Rep Failure
1. **Euler ±80°/±90° Gimbal Clamping**: `AdaptiveComplementaryFilter.step()` uses Euler pitch `atan2(-ax, sqrt(ay^2 + az^2))` bounded to `[-90°, +90°]` and clamps `thetaSafe = pitchDeg.coerceIn(-80°, 80°)` with `tan(thetaSafe)` in `rollDot`/`yawDot`. A hanging-arm bicep curl starting near `±85°..±90°` hits gimbal clamping / angle folding near vertical.
2. **Mounting Polarity / Axis Mismatch**: Mounting offsets or reversed orientation can invert or split pitch/roll excursion while V1 `StreamingRepetitionFsm` gated strictly on `directionUp = true` on `PITCH_DEG`.
3. **No Raw Physical Capture Supplied**: No raw physical BLE capture log was present in the repository; the diagnosis is grounded mathematically and verified against synthetic 6-axis hanging-arm fixtures.

## 2. Quaternion Orientation Estimator (`QuaternionOrientationFilter`)
- 6-axis Mahony-style complementary quaternion estimator (`core/data/.../motion/QuaternionOrientationFilter.kt`) with exact axis-angle exponential integration, gravity-error feedback gated by acceleration norm confidence, and reference posture `q_ref` initialization.
- Outputs singularity-free 3D geodesic excursion angle `[0°, 180°]` from `q_ref`, signed anatomical-axis rotation `signedAxisAngleDeg(ux, uy, uz)`, and gravity-compensated world-frame linear acceleration (`worldLinearAccelX/Y/Z`, `linearAccelNormMps2`).

## 3. Multi-Strategy Engine (`MotionTrackingStrategyType`)
- `V1_H3_REFERENCE`: Preserves exact H3 C++ parity (`AdaptiveComplementaryFilter` + `ActivityDetector` + `OnlinePeakDetector` + `StreamingRepetitionFsm`).
- `ANGULAR_QUATERNION` (`AngularQuaternionTracker`): Uses `QuaternionOrientationFilter` geodesic excursion (immune to ±85° gimbal clamping) with `allowAutoPolarity` and signed-axis `invertedMotionDetected` monitoring.
- `COMPOUND_PRESS_PULL` (`CompoundPressPullTracker`): Fuses quaternion angular excursion with world-frame linear dynamic acceleration (`peakDynamicAccelMps2`).
- `LINEAR_CYCLE` (`LinearCycleTracker`): Uses gravity-compensated world-frame linear acceleration with leaky velocity integration and zero-velocity updates (ZUPT) to detect outbound/turnaround/return cycles without fabricating degree ROM or cm displacement.
