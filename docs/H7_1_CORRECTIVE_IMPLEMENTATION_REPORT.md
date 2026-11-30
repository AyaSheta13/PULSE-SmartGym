# H7.1 Corrective Implementation Report

**Project:** PULSE Smart Gym  
**Branch:** `feat/hardware-integration`  
**Phase:** H7.1 — Comprehensive Independent Audit, Corrective Hardening & Pre-Merge Acceptance

---

## 1. Code Changes by Module

### `core:model`
- **`MotionEngineModels.kt`**: Added `allowRawModeSamples: Boolean = false` parameter to `MotionProcessingConfig.forProfile(...)` so all exercise-profile configurations in production default to compensated-only mode.
- **`ExerciseTrackingConfig.kt`**: Restricted `legacyLinearOnly` with `physicalEntry == null` so physical exercises (`ex_bicep_curl`, `ex_back_squat`) cannot advertise or accept unsupported linear ROM.

### `core:data`
- **`PulseImuStreamTracker.kt`**: Added `@Synchronized` to all state-mutating methods (`onNewConnectionGeneration`, `confirmSequenceReset`, `markExternalDiscontinuity`, `markModeTransition`, `onStatusObserved`, `trackPacket`).
- **`RealBleDeviceDataSource.kt`**:
  - Added `allowZeroTokenCompatibility: Boolean = true` (set to `false` in production `PulseDataContainer.kt`) and required `DeviceConnectionState.CONNECTING` before binding a non-zero `activeTransportToken` on `GattConnected`.
  - Separated optional `_imuSamples` overflow from authoritative `_measurementInputs` overflow; added `pendingMeasurementLoss` + `measurementLossGenCounter` so any overflow inside or between batches emits `ImuMeasurementInput.Discontinuity` and marks `discontinuityBefore = true` on the next sample before acceptance.
  - Fixed `latestSensorTimestampUs` to use `lastSample.unwrappedTimestampUs` (F09).
- **`PulseDataContainer.kt`**: Passed `allowZeroTokenCompatibility = false` for production `RealBleDeviceDataSource`.
- **`PulseMotionProcessingEngine.kt`**: Enforced explicit rejection of `sample.quality.conservativeTransition` (when `!allowRawModeSamples`), `sample.quality.rawMode`, and `!sample.quality.gyroCalApplied` (removing the `!calibration.isGyroCalibrated` bypass).
- **`PulseMotionPipelineAdapter.kt`**: Added `DeliveryTerminalOutcome`, `FinishWindowReport`, `WindowInvalidationEvent`, `recordedWindowOutcomes`, and `activeStreamEpoch` pinning.
- **`PhysicalMeasurementCoordinator.kt`**:
  - Replaced shared `repDeliveries` flow with single owner-scoped `registerWorkoutConsumer(WorkoutConsumerBinding, ...)` / `unregisterWorkoutConsumer(...)` + separate `diagnosticRepEvents`.
  - Removed override parameters from `startSetWindow(...)`.
  - Added `WindowHealthEvent.Suspended` + 250 ms `healthMonitorJob` + `awaitReconnectAndStartWindow(...)`.
  - Enforced non-null fresh compensated sample in `resolveReadiness()`, validated `RepetitionMeasurement` metadata at delivery boundary, and bound `LiveMotionChartState` to `windowId`.

### `app`
- **`SetDraftStore.kt`**: Upgraded `SetDraftSavedStateCodec` to `"v2"` preserving all 9 Room v7 provenance fields and `revision`, with backward-compatible `"v1"` decoding.
- **`SetExecutionViewModel.kt`**:
  - Separated `finalizingWindowId` cutoff from `SetExecutionPhase.Saving` (F01) and handled `FinishSetWindowResult` timeout/failure via `RecoverableError` without losing accepted reps (F02).
  - Registered single owner-scoped `WorkoutConsumerBinding` (F03), used `revision`-based draft selection (F06), `awaitReconnectAndStartWindow` (F07), `windowHealthEvents` suspension handling (F08), `windowId`-scoped chart filtering (F16), `diagKeyFlow` readiness refresh (F18), conditional `setActiveTrackingWindow("")` cleanup (§26), and `resolveActiveDeviceCapabilities()` (§27).
- **Unit & Instrumented Tests**: Fixed ViewModelStore cleanup in `P5*`, `P6*`, `P9*`, `SessionExerciseDetailsViewModelTest`, `PreP11SplashAndOnboardingTest`, `SetExecutionViewModelTest`; added `H7_1HardeningRegressionTest`, `H7_1SetExecutionLifecycleTest`, and `H7_1FullCalibrateAndWorkoutE2ETest`.
