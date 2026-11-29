# H3 Configuration Reference

## `MotionProcessingConfig` Defaults

| Field | Default | Source / Purpose |
| --- | --- | --- |
| `nominalSamplingHz` | `100.0f` | Nominal IMU sample rate (Hz) |
| `butterworthCutoffHz` | `5.0f` | 2nd-order Butterworth LPF cutoff (Hz) |
| `alphaBase` | `0.96f` | Base complementary filter gyro weight |
| `alphaMax` | `0.996f` | Maximum complementary filter gyro weight under dynamic acceleration |
| `dynScaleMps2` | `0.65f` | Exponential dynamic-accel confidence scale (m/s^2) |
| `maxSampleGapUs` | `100_000L` | Gaps > 100 ms reset filter/FSM and invalidate active rep |
| `warmupSamples` | `0` | Optional initial warmup samples |
| `peakProminenceDeg` | `45.0f` | `OnlinePeakDetector` prominence |
| `peakMinDistanceSec` | `0.80f` | `OnlinePeakDetector` minimum inter-peak interval |
| `peakMinHeightDeg` | `-1e9f` | `OnlinePeakDetector` minimum peak height |
| `accelSaturationMps2` | `38.5f` | Accel saturation threshold |
| `gyroSaturationDps` | `495.0f` | Gyro saturation threshold |
| `requireGyroCalibratedForCounting` | `false` | When `true`, rejects samples if neither firmware (`gyroCalApplied`) nor Android (`isGyroCalibrated`) is calibrated |
| `exerciseProfile` | `ExerciseMotionProfile.REFERENCE_DEFAULT` | Angular thresholds for FSM |

## `ExerciseMotionProfile` Candidates

- `REFERENCE_DEFAULT`: `imu_core.hpp` `ExerciseThresholdConfig` defaults (`enterExcursionDeg = 14.0f`, `minValidRomDeg = 65.0f`, `targetRomMinDeg = 90.0f`). `isPhysicallyValidated = false`.
- `BICEP_CURL_FOREARM_CANDIDATE`: `forearm` placement, `PITCH_DEG`, `directionUp = true`, `minValidRomDeg = 65.0f`, `targetRomMinDeg = 90.0f`, `classifyBelowTargetAsPartial = true`. `isPhysicallyValidated = false`.
- `SQUAT_THIGH_CANDIDATE`: `thigh` placement, `PITCH_DEG`, `directionUp = true`, `minValidRomDeg = 55.0f`, `targetRomMinDeg = 80.0f`, `classifyBelowTargetAsPartial = true`. `isPhysicallyValidated = false`.
