# H3 Streaming Robustness Report

## 1. Motion Engine Streaming Guards Verified (`H3MotionEngineParityAndRobustnessTest`)

- **Batch vs Single-Sample Invariance:** Feeding the 1,200-sample reference trace 1 sample at a time, in 5-sample batches, and in mixed batch sizes (`1, 3, 5, 7, 2, 10`) produces identical `completedReps`, `onlinePeaks`, `pitchDeg`, and `rollDeg` (within `1e-6`).
- **Unsafe Gap Handling (`> 100 ms`):** Injecting a `250 ms` timestamp jump mid-rep cleanly cancels the active attempt, emits `AttemptRejected` and `EngineReset`, increments `incompleteAttempts` and `discontinuityResets`, resets `fsmPhase` to `START`, and produces `0` phantom reps.
- **Explicit `ImuDiscontinuityEvent`:** Calling `handleDiscontinuity(...)` mid-rep invalidates the active attempt, resets the filter/FSM state, and emits `EngineReset`.
- **Quality & Calibration Gates:**
  - `imuError = true` and `saturated = true` samples are rejected cleanly without advancing rep state.
  - `gyroCalApplied = true` bypasses Android software gyro bias subtraction so firmware-calibrated samples are never double-subtracted.
  - `requireGyroCalibratedForCounting = true` with uncalibrated samples (`gyroCalApplied = false`, `isGyroCalibrated = false`) blocks rep counting (`0` reps, all samples counted in `rejectedSamples`).
- **Stationary & Window-Stop Guards:**
  - 500 stationary samples produce `0` reps and `0` peaks.
  - `stopWindow()` mid-rep invalidates the incomplete attempt and resets `fsmPhase` to `START`.
- **Raw BLE End-to-End Pipeline:** Encoding a synthetic bicep curl into 5-sample `PULSE-IMU-01` binary packets (`0x89` header) through `RealBleDeviceDataSource` -> `measurementInputs` -> `PulseMotionPipelineAdapter` -> `PulseMotionProcessingEngine` produces `1` `FULL` rep (`romDeg > 90.0`).

## 2. H2 Follow-Up Safeguards Verified (`H2CorrectiveHardeningTest`)

- `gattOperationQueue_invalidatedTokenRejectsSubsequentEnqueuesAtomically`: PASS
- `dataSource_rejectsStaleTransportTokenEventsAfterReconnect`: PASS
- `dataSource_periodicControlStatusStreamingTrue_doesNotClearStalledStreamState`: PASS
