# H3 Algorithm Mapping (`Pulse Algo` -> Kotlin)

| `Pulse Algo` C++ Symbol | Kotlin Symbol (`core/model` or `core/data`) | Notes |
| --- | --- | --- |
| `RawImuSample` | `ImuSample` (`core.model.device`) | Carries unwrapped `us`, `connectionGeneration`, `streamEpoch`, `ImuSampleQuality`, `discontinuityBefore` |
| `CalibrationParams` | `MotionCalibrationState` (`core.model.motion`) | Gyro bias, accel offset/scale, `isGyroCalibrated` |
| `ExerciseThresholdConfig` | `ExerciseMotionProfile` (`core.model.motion`) | Includes `REFERENCE_DEFAULT`, `BICEP_CURL_FOREARM_CANDIDATE`, `SQUAT_THIGH_CANDIDATE` (`isPhysicallyValidated = false` until H6) |
| `ProcessedImuSample` | `MotionSample` (`core.model.motion`) | Filtered 6-axis, `rollDeg`, `pitchDeg`, `adaptiveAlpha`, `accelConfidence`, `isActive`, `MeasurementQuality` |
| `RepCompletionInfo` | `RepetitionMeasurement` (`core.model.motion`) | `repNumber`, `classification` (`FULL`/`PARTIAL`), `romDeg`, durations, `peakGyroDps`, `formScore`, `origin` |
| `BiquadButterworth2` | `BiquadButterworthLpf` (`core.data.motion`) | 6-axis causal Direct Form II Transposed LPF with steady-state `zi` |
| `AdaptiveComplementaryFilter` | `AdaptiveComplementaryFilter` (`core.data.motion`) | Euler pitch/roll rates, exponential dynamic accel confidence, saturation penalty, `wrapAngle180` |
| `ActivityDetector` | `ActivityDetector` (`core.data.motion`) | Rolling activity state matching C++ `ActivityDetector(100)` |
| `OnlinePeakDetector` | `OnlinePeakDetector` (`core.data.motion`) | Causal prominence/distance peak detector |
| `RepetitionFSM` | `StreamingRepetitionFsm` (`core.data.motion`) | 5-state FSM (`START`, `PHASE_1`, `APEX`, `PHASE_2`, `REP_COMPLETED`) + `invalidateActiveAttempt()` |
| `parity_harness.cpp` loop + `estimate_stationary_gyro_bias` | `PulseMotionProcessingEngine` (`core.data.motion`) | Deterministic `MotionProcessingEngine` + `estimateStationaryGyroBias()` |
