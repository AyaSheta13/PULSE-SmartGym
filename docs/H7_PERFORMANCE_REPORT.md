# H7 Performance & Streaming Stability Report

**Project:** PULSE Smart Gym  
**Scope:** 100 Hz BLE packet ingestion, 20 Hz UI chart throttling, and bounded-memory streaming buffers.

---

## 1. Pipeline & UI Throttling
- **Sensor Ingestion:** 100 Hz (10 ms sample interval) decoded from `PULSE-IMU-01` `0x81`/`0x89` batch notifications in `RealBleDeviceDataSource`.
- **Chart Throttling:** `PhysicalMeasurementCoordinator` throttles live chart emissions (`chartThrottleMs`, production default 50 ms / 20 Hz) to prevent Compose recomposition overload.
- **Bounded Delivery:** `workoutRepChannel` + explicit `CompletableDeferred<Boolean>` ack (`ackTimeoutMs = 3_000L`) and `finishWindowAndAwaitPending(timeoutMs = 1_500L)` prevent unbounded queuing and lost tail reps.
- **Ledger Synchronization:** `SetExecutionViewModel` protects the per-set rep ledger with `synchronized(ledgerLock)` and serializes `startSet()` via `startJob`.

## 2. Build & Binary Verification
- `:app:lintDebug` — **PASSED**
- `:app:assembleDebug` — **PASSED**
- `:app:assembleRelease` — **PASSED** (R8 minification & resource shrinking enabled)
