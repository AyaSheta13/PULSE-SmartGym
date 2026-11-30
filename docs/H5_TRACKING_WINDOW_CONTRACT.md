# H5 Tracking Window Contract

## `TrackingWindowContext` Fields
- `ownerId`, `sessionId`, `exerciseId`, `sourceExerciseId`, `setIndex`
- `windowId` (monotonic, unique per attempt, never reused across restarts)
- `connectionGeneration`, `streamEpoch`, `profileId`, `profileVersion`, `calibrationRevision`, `origin` (`SENSOR_TELEMETRY`), `startedAtMs`

## Boundary Guarantees
- **Ready -> Start Set:** Sends `PulseImuCommand.START` if not streaming; configures `PulseMotionProcessingEngine` with `MotionProcessingConfig.forProfile(...)` and validated `ScopedCalibrationRecord` (`warmupSamples = 10`). Pre-set motion cannot enter the set.
- **In Progress:** Only `PendingRepDelivery` matching active `windowId` and `connectionGeneration` is emitted and validated by `DeviceEventNormalizer`.
- **Finish / Cancel / Connection Loss:** Calls `finishSetWindow()` or `cancelSetWindow()` immediately, stopping sample ingestion, invalidating incomplete attempts, retaining already-accepted ledger reps, and preventing delayed BLE packets from crossing into the next set.
