# H7.1 Measurement Lifecycle Verification

**Scope:** End-to-end lifecycle of a physical measurement window from `Start Set` through `Finish Set`, `Reconnect`, `Manual Fallback`, `End Early`, and `onCleared()`.

---

## 1. Window Ownership & Consumer Binding (F03, F14, F15)
- `PhysicalMeasurementCoordinator.startSetWindow(...)` resolves `PhysicalReadinessResult.Ready` authoritatively (no caller overrides) and creates a unique `TrackingWindowContext` pinned to `(ownerId, sessionId, exerciseId, setIndex, windowId, connectionGeneration, streamEpoch, profileId, profileVersion, calibrationRevision)`.
- `SetExecutionViewModel` registers a single `WorkoutConsumerBinding` with a unique `consumerId`. Mismatched consumers, Demo ViewModels, and stale windows are rejected (`DeliveryTerminalOutcome.REJECTED`).
- Every `RepetitionMeasurement` is validated at the coordinator boundary against `ctx` before creating `DeviceRepEvent`.

## 2. Finalization State Machine & Timeout Handling (F01, F02)
1. User taps **Finish Set** → `SetExecutionViewModel.finishSet()` sets `finalizingWindowId = ownedWindowId` while keeping `phaseFlow` out of `Saving`.
2. `PhysicalMeasurementCoordinator.finishSetWindow(ownedWindowId)` calls `PulseMotionPipelineAdapter.finishWindowAndAwaitPending(ownedWindowId, timeoutMs = ackTimeoutMs + 500L)`.
3. Ingestion stops at the cutoff; already-completed reps in `repChannel` are delivered to the registered consumer and accepted into `ledgerFlow`.
4. Any pending delivery still unacknowledged after `timeoutMs` is atomically completed as `DeliveryTerminalOutcome.TIMED_OUT` so a late callback cannot mutate the frozen ledger.
5. If `FinishSetWindowResult.allAcknowledged == false`, `SetExecutionViewModel` transitions to `SetExecutionPhase.RecoverableError`, preserves all accepted reps in `ledgerFlow` + `SetDraftStore`, and prompts the user to retry **Finish Set**.
6. Once reconciled cleanly, `phaseFlow` transitions to `SetExecutionPhase.Saving`, freezes `authoritativeLedger` under `synchronized(ledgerLock)`, and persists transactionally to Room v7.
