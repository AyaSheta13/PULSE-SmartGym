# H8-A Reactive Verification & Lifecycle Hardening Report

**Phase:** H8-A — Final Physical Device UI Integration, Reactive Verification & Release Handoff  
**Branch:** `feat/hardware-integration`

---

## 1. Pre-Window Consumer Registration (`PhysicalMeasurementCoordinator.kt`)

- Updated `startSetWindow(...)` and `awaitReconnectAndStartWindow(...)` to accept optional `consumerId` and `onDelivery` callback.
- When provided, `registerWorkoutConsumer(...)` is invoked **before** `pipelineAdapter.configureAndStartWindow(...)`, eliminating any race window where early IMU samples or reps could emit prior to consumer registration.

## 2. Reactive Calibration Readiness (`SetExecutionViewModel.kt`)

- Injected optional `calibrationRepository: CalibrationRepository?` into `SetExecutionViewModel` (wired in `PulseNavigationEntryProvider.kt`).
- Added `observeCalibrationChanges()` in `SetExecutionViewModel.init` to observe `calibrationRepository.observeCalibration(ownerId, deviceId, sourceExerciseId)` and automatically call `refreshPhysicalReadiness(ownerId, sourceExerciseId)` when calibration records are created, updated, or invalidated.

## 3. Runtime Health Suspension (`TrackingPaused`)

- Added `SetExecutionPhase.TrackingPaused` and `trackingPausedReason: String?` to `SetExecutionUiState.Active`.
- When `WindowHealthEvent.Suspended` arrives while BLE remains `CONNECTED`, `SetExecutionViewModel` transitions to `TrackingPaused` (persisted in `SavedStateHandle` and `SetDraftStore`).
- `SetExecutionScreen.kt` renders `set_execution_tracking_paused_card` with `Retry Tracking` (`retryTrackingAfterPause()`), `Recalibrate` (when `needsCalibrationForExerciseId != null`), and `Continue Manually` (`continueManually()`).

## 4. Thread Confinement, Manual Corrections & Finalization Safety

- **Thread confinement**: `SetExecutionViewModel.deliverRepEvent(...)` dispatches `applyIncomingRepEvent(...)` on `Dispatchers.Main.immediate`.
- **Safe manual rep corrections**: `canAdjustRepsManually` is enabled during `InProgress` and `TrackingPaused` (including active automatic tracking). Manual +/- updates `ledgerFlow` under `ledgerLock` with `MeasurementOrigin.MANUAL_CORRECTION` and null sensor metrics.
- **Unresolved finalization loss confirmation**: `unresolvedFinalizationLoss` in `SetExecutionUiState.Active` surfaces `"Save Retained Reps (N)"` (`confirmSaveRetainedReps()`) alongside `"Retry Finish Set"` in `RecoverableError`, preventing silent data loss or silent incomplete saves.
- **Process restoration**: If `SetExecutionViewModel` restores into `InProgress` for a genuine device-assisted set without an active coordinator window, it transitions safely to `TrackingPaused` (or `ConnectionLost` if disconnected).

## 5. Live Performance Chart States (`SetExecutionComponents.kt`)

- `LivePerformanceWaveformCard` now distinguishes:
  - `BLE Disconnected` (`ConnectionLost`)
  - `Tracking Paused` (`TrackingPaused`)
  - `Waiting for IMU` (`isPhysicalLiveActive && points.isEmpty()`)
  - `1st Sample • Live` (`isPhysicalLiveActive && points.size == 1`)
  - `Rep #N • Live` / `statusLabel` (`isPhysicalLiveActive && points.size >= 2`)
  - `Rep #N` / `Rep #N • Sim` (historical / post-rep)
