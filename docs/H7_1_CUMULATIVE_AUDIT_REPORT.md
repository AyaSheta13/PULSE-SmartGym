# H7.1 Cumulative Audit Report

**Project:** PULSE Smart Gym  
**Branch:** `feat/hardware-integration`  
**Reviewed H7 Baseline:** `ac0abf6642fc879a62f7f4e34626a3f277a40c6b`  
**P12 Main Baseline:** `a4c631fae1eb0c0c6635589e3bd7dd240b73445a`  
**Scope:** Independent source, concurrency, lifecycle, persistence, security, and regression audit across H0–H7 (F01–F25).

---

## 1. Executive Summary

H7.1 audited every P0, P1, and P2 finding from the independent review against the actual codebase and executable tests. All confirmed software defects (F01–F25) were reproduced or verified in source, fixed, and covered by deterministic unit and instrumented regression tests. Physical ESP32 hardware validation (H0-P, H2-P, H6) remains intentionally deferred until hardware-team handoff.

---

## 2. Key Confirmed Defects & Root Causes Fixed

1. **F01 (`SetExecutionViewModel.kt`)**: `finishSet()` previously transitioned `phaseFlow` to `SetExecutionPhase.Saving` before awaiting `finishSetWindow()`, causing `applyIncomingRepEvent()` and `DeviceEventNormalizer` to reject in-flight completed reps. Fixed with an explicit `finalizingWindowId` cutoff distinct from `Saving`.
2. **F02 (`PulseMotionPipelineAdapter.kt`, `PhysicalMeasurementCoordinator.kt`)**: `finishWindowAndAwaitPending()` previously discarded timeout results via `withTimeoutOrNull()`. Replaced `CompletableDeferred<Boolean>` with `DeliveryTerminalOutcome` (`ACCEPTED`, `REJECTED`, `CANCELED`, `TIMED_OUT`, `RECOVERABLE_FAILURE`), `FinishWindowReport`, and `recordedWindowOutcomes` per-window tracking.
3. **F03 (`PhysicalMeasurementCoordinator.kt`, `SetExecutionViewModel.kt`)**: Replaced shared `repDeliveries` `receiveAsFlow()` channel with single owner-scoped `registerWorkoutConsumer(WorkoutConsumerBinding, ...)` and `unregisterWorkoutConsumer(consumerId, expectedWindowId)`.
4. **F04 (`RealBleDeviceDataSource.kt`, `PulseImuStreamTracker.kt`)**: Separated `_imuSamples` diagnostic overflow from `_measurementInputs` overflow, added `pendingMeasurementLoss` + `measurementLossGenCounter` propagation across intra-batch and inter-batch boundaries, and `@Synchronized` stream tracker mutations.
5. **F05 & F08 (`PulseMotionPipelineAdapter.kt`, `PhysicalMeasurementCoordinator.kt`)**: Bound windows to `streamEpoch` and `connectionGeneration`; added continuous 250 ms `healthMonitorJob` + `windowInvalidatedEvents` so firmware reboot, epoch change, `RAW1`, `imuOk=false`, `calMotionErr`, or stream stall immediately suspends the active window and updates UI.
6. **F06 (`SetDraftStore.kt`, `SetExecutionViewModel.kt`)**: Upgraded `SetDraftSavedStateCodec` to `"v2"` preserving all 9 Room v7 provenance fields (`eventId`, `trackingWindowId`, `connectionGeneration`, `streamEpoch`, `profileId`, `profileVersion`, `calibrationRevision`, `recordedAtEpochMs`, `metricDefinition`) and `revision`, with backward-compatible `"v1"` decoding (without inventing provenance) and `revision`-based draft selection.
7. **F07 (`PhysicalMeasurementCoordinator.kt`, `SetExecutionViewModel.kt`)**: Added `awaitReconnectAndStartWindow()` awaiting GATT `CONNECTED`, both subscriptions, `initialStatusValidated`, `imuOk`, `!rawMode`, fresh compensated samples, and valid calibration before initializing a new window.
8. **F09 (`RealBleDeviceDataSource.kt`)**: Fixed `latestSensorTimestampUs` to store `lastSample.unwrappedTimestampUs` instead of raw 32-bit `deviceTimestampUs`.
9. **F10–F11 (`PulseMotionProcessingEngine.kt`, `MotionEngineModels.kt`, `PhysicalMeasurementCoordinator.kt`)**: Rejected `conservativeTransition` and `rawMode` samples in production mode, removed the `!calibration.isGyroCalibrated` bypass when `!sample.quality.gyroCalApplied`, and fixed `MotionProcessingConfig.forProfile()` to default `allowRawModeSamples = false`.
10. **F13–F18 (`PhysicalMeasurementCoordinator.kt`, `SetExecutionViewModel.kt`)**: Enforced non-null fresh compensated sample in `resolveReadiness()`, removed profile/calibration override parameters on `startSetWindow()`, validated `RepetitionMeasurement` metadata at delivery boundary, bound `LiveMotionChartState` to `windowId`, and included `diagKeyFlow` (`distinctUntilChanged`) in `SetExecutionViewModel` readiness refresh.
11. **F19 (`P5HomeAndProfileUnitTest`, `P6WorkoutPlanningUnitTest`, `P9HistoryAndAnalyticsUnitTest`, `SessionExerciseDetailsViewModelTest`, `PreP11SplashAndOnboardingTest`, `SetExecutionViewModelTest`)**: Root cause was `ViewModel`s (`SharingStarted.WhileSubscribed(5_000)` and `flatMapLatest` `ProducerCoroutine`s) remaining active on `Dispatchers.Main` after `@After` called `Dispatchers.resetMain()` / closed `newSingleThreadContext`. Fixed by clearing `ViewModelStore` before `Dispatchers.resetMain()`.
12. **§23, §25, §26, §27**: Tightened `isTokenValidForCurrentSession` (`allowZeroTokenCompatibility = false` in production `PulseDataContainer`), guarded `ExerciseTrackingConfig.legacyLinearOnly` with `physicalEntry == null`, removed unconditional `setActiveTrackingWindow("")` from `SetExecutionViewModel.onCleared()`, and replaced `coordinatorAugmentedCapabilities()` with `resolveActiveDeviceCapabilities()`.
