# H5 — Live Pipeline & UI Performance Report

## 1. Streaming & Chart Budget
- **IMU Input Rate**: `100 Hz` (`10,000 us` sample period, `1..5` samples per BLE notification).
- **Live Chart Decimation**: `PhysicalMeasurementCoordinator` samples the active motion channel at `50,000 us` (`20 Hz`) into a bounded `120`-point rolling window (`6.0 s` visible horizon) with throttled UI publication (`chartThrottleMs = 100 ms` in production; `20 ms` in test harness).
- **Gap Representation**: `null` break markers are inserted when `discontinuityBefore == true` or connection/window state interrupts, avoiding interpolated artifacts on Canvas.

## 2. Concurrency & Memory Bounds
- **Single Authoritative Consumer**: `PulseMotionPipelineAdapter` uses a bounded `Channel<PendingRepDelivery>(capacity = 64)` (`BufferOverflow.SUSPEND` / single consumer `receiveAsFlow()`), preventing unbounded queue growth if UI collection pauses.
- **Window & Lifecycle Isolation**: `CalibrationWorkflowViewModel` extends `androidx.lifecycle.ViewModel` with `viewModelScope` and `onCleared()` cancellation, plus a `maxCaptureTimeoutMs = 12_000 ms` / `noDataTimeoutMs = 3_000 ms` watchdog.
- **Ledger Thread Safety**: `SetExecutionViewModel` guards `seenEventIds` and `ledgerFlow` updates under `ledgerLock` (`synchronized`).

## 3. Emulator Verification Summary
- End-to-end `GENUINE` physical bicep curl streaming (`330` samples / `66` BLE batch notifications paced at `25 ms`, generating `69` live chart points and `1` full rep) completed and persisted to Room within the `5,000 ms` UI test assertion window on `Medium_Phone_API_36.0 (AVD - 16)`.
