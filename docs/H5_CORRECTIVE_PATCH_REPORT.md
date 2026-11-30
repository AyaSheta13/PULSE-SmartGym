# H5 Corrective Patch Report (Executed in H7 Part A)

**Project:** PULSE Smart Gym  
**Branch:** `feat/hardware-integration`  
**Baseline:** `0e6a0ec23ce11c82899d87984e5de5d5c9d1ba7b` (H5)  
**Scope:** Hardening all H5 review findings in the measurement pipeline, coordinator lifecycle, ViewModel serialization, live chart rendering, and Room v7 provenance persistence.

---

## Summary of Corrective Changes

| # | Area | Finding / Defect | Corrective Fix | File(s) |
|---|---|---|---|---|
| 1 | **Explicit Ack Delivery** | `MutableSharedFlow` rep events could be dropped or unacknowledged across set finish/cancel boundaries | Replaced `_repEvents` with bounded `Channel<PendingCoordinatorRep>` (`repDeliveries: Flow<PendingCoordinatorRep>`) requiring explicit `ack: CompletableDeferred<Boolean>` (`ackTimeoutMs = 3_000L`) | `PhysicalMeasurementCoordinator.kt`, `SetExecutionViewModel.kt` |
| 2 | **Drain-on-Finish Guarantee** | Finishing a set could miss in-flight reps still queued in the motion pipeline | Added `PendingRepDelivery` tracking and `finishWindowAndAwaitPending(windowId, timeoutMs = 1500)` in `PulseMotionPipelineAdapter`; `finishSetWindow()` awaits pending deliveries before closing | `PulseMotionPipelineAdapter.kt`, `PhysicalMeasurementCoordinator.kt` |
| 3 | **Serialized Start & Window Guard** | Double-tapping Start or reconnecting could race window creation or leave orphan coordinator windows | Serialized `startSet()` via `startJob` + `isStartingPhysicalFlow` UI state (`"Starting Sensor..."` disabled button); `startSetWindow()` returns `StartWindowResult.Started(ctx)` or `Failed(reason)` under `Mutex`; `reconnectDevice()` restarts window cleanly; `onCleared()`, `continueManually()`, `confirmEndEarly()`, and unauthenticated state cancel owned windows | `SetExecutionViewModel.kt`, `SetExecutionUiState.kt`, `SetExecutionScreen.kt`, `PhysicalMeasurementCoordinator.kt` |
| 4 | **Authoritative Readiness & Invalidation** | `coordinatorAugmentedCapabilities()` workaround in ViewModel bypassed strict readiness checks | Removed `coordinatorAugmentedCapabilities()`; `PhysicalMeasurementCoordinator.resolveReadiness()` now enforces non-blank `ownerId`, `!rawMode`, `gyroCalApplied`, `streamEpoch`, firmware signature + profile + placement + mounting orientation compatibility, and calls `CalibrationRepository.invalidateIfIncompatible(...)` | `PhysicalMeasurementCoordinator.kt`, `SetExecutionViewModel.kt` |
| 5 | **Boundary Timestamp & Stream Epoch** | Window start did not capture boundary timestamp or stream epoch for sample filtering | Added `startBoundaryTimestampUs` and `streamEpoch` to `configureAndStartWindow()` and `TrackingWindowContext` | `PulseMotionPipelineAdapter.kt`, `PhysicalMeasurementCoordinator.kt` |
| 6 | **Authoritative Ledger Synchronization** | Concurrent rep arrival and set finish could cause count mismatch | `finishSet()` freezes the authoritative ledger under `synchronized(ledgerLock)` and derives `fullReps`/`partialReps` directly from the frozen ledger | `SetExecutionViewModel.kt` |
| 7 | **Live Chart Time-Series Rendering** | Live chart needed time-proportional X-axis (`elapsedSec`), `°` Y-axis unit, zero-line when crossing 0°, and accurate labels | Updated `SetExecutionComponents.kt` for time-proportional `elapsedSec` X-axis, `"0.0s"`..`"maxSec"` ticks, zero-line rendering, gap breaks on `null`, and `"Forearm Pitch (°)"` / `"Thigh Pitch (°)"` labels | `SetExecutionComponents.kt`, `PhysicalMeasurementCoordinator.kt` |
| 8 | **Measurement Provenance (Room v7)** | `RepRecordEntity` and `PerformedSetEntity` lacked window/calibration/profile/epoch provenance | Added 9 provenance fields on `RepRecordEntity` / `RepMeasurement` / `DeviceRepEvent` and 4 on `PerformedSetEntity` / `PerformedSet` / `RecordSetRequest` with Room `MIGRATION_6_7` (`7.json`) | `Entities.kt`, `PulseDatabase.kt`, `DataMappers.kt`, `RoomWorkoutSessionRepository.kt`, `DeviceContracts.kt`, `DeviceEvent.kt`, `WorkoutSessionModels.kt`, `DeviceEventNormalizer.kt` |
| 9 | **Legacy Consumer Guard** | Legacy `repCompletedEvents` shared flow could duplicate events when coordinator consumer is registered | `repCompletedEvents` now emits only when `!consumerRegistered.get()` | `PulseMotionPipelineAdapter.kt` |
| 10 | **Queue Drain on Reset** | Stale pending deliveries could leak across window resets | `drainPendingRepQueue()` clears `pendingDeliveries`; `drainWorkoutQueue()` drains `workoutRepChannel` | `PulseMotionPipelineAdapter.kt`, `PhysicalMeasurementCoordinator.kt` |
