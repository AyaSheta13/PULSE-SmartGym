# H1 Corrective Patch Report (H2 Part A)

**Branch:** `feat/hardware-integration`  
**Prior H1 Commit:** `fa73e4b693a99fa5c42178a862021d018518eb4f`

## Summary of Fixed H1 Review Defects

| # | Defect | Fix Implemented | Regression Test |
|---|---|---|---|
| 1 | Duplicate, OOO, and backward-timestamp samples emitted to `imuSamples` | `PulseImuStreamTracker.trackPacket()` rejects duplicate/OOO/cross-packet backward/overlapping timestamps before updating baselines; `RealBleDeviceDataSource` only emits accepted samples and emits `ImuDiscontinuityEvent` on gaps/epochs. Also enforces `dt_us == 0` for first batch sample. | `H2CorrectiveHardeningTest` |
| 2 | Silent stream loss on `tryEmit()` | `AndroidBleTransport` uses guaranteed delivery for lifecycle/command events and emits `TransportOverflow` on notification drop; `_imuSamples` uses `BufferOverflow.SUSPEND` with `tryEmit` to count active slow-consumer drops (`imuSampleConsumerDroppedCount`) without counting 0-subscriber state as overflow. | `H2CorrectiveHardeningTest` |
| 3 | Missing connection generation at ingress | `QueuedNotification` captures `connectionGeneration` at ingress; stale/disconnected payloads are dropped; `connect()`, `disconnect()`, `cancelConnection()`, and `Error` drain queue, clear status/preview, and cancel pending commands with `CANCELED`. | `H2CorrectiveHardeningTest` |
| 4 | Premature `RST` sequence reset & local counter reset | `confirmSequenceReset()` runs ONLY after `RST` write + post-issue status confirmation; `resetDiagnosticsCounters()` clears local UI counters only; `onStatusObserved` distinguishes `uint32` uptime rollover from firmware reboot. | `H2CorrectiveHardeningTest` |
| 5 | Unmatched GATT callbacks after timeout | Extracted pure-Kotlin `GattOperationQueue` matching `token`, `GattOpKind`, `characteristicUuid`, and `descriptorUuid`; verifies `setCharacteristicNotification()` return value and characteristic properties; prevents overlapping `discoverServices()`. | `H2CorrectiveHardeningTest.gattOperationQueue_ignoresLateCallbacksAfterTimeoutAndMismatchedCharacteristics` |
| 6 | Conflated readiness states & no freshness watchdog | Added `INITIAL_STATUS_PENDING`, `STALLED`, `initialStatusValidated`, `imuHealthy`, and monotonic 1.5s freshness watchdog. | `RealBleDeviceDataSource` + `HardwareDiagnosticsScreen` |
| 7 | Stale status confirming commands / clearing calibration error | `PendingCommandExpectation` binds `connectionGeneration` and `statusSeqAtIssue`; `MOTION_REJECTED`/`TIMED_OUT`/`FAILED` stay visible until a new `CAL` or `RST`. | `PulseImuProtocolDecoderAndTransportTest` |
| 8 | Shared state in diagnostic replay | `replayRawPayloadForDiagnostics` uses isolated `replayTracker` and `replayDiag` snapshot, never mutating `internalDiag`, `streamTracker`, `_connectionState`, `_deviceStatus`, `captureWriter`, or `_imuSamples`; disabled during physical session/capture. | `H2CorrectiveHardeningTest` |
| 9 | `MyDeviceScreen` claiming `Auto-Tracking Ready` for raw IMU | Shows `"Raw IMU Telemetry Only (Auto-Tracking Disabled in H2)"`, gyro calibration state, and `"Start Manual Workout"` when `!link.isSimulated && !link.capabilities.automaticRepEvents`. | `H1PulseImuDiagnosticsUiTest.myDeviceScreen_realPulseImuDoesNotClaimAutoTrackingReady` |
| 10 | Unthrottled / stale UI diagnostics writes | Separated `internalDiag` from `_diagnostics` (published at <= 10 Hz during streaming with 110ms trailing flush job and immediate publish on state/error/first-sample transitions); added monotonic rate & `mean`/`p99` device-timestamp interval stats. | `H2CorrectiveHardeningTest.dataSource_sustained100HzBatchedStreaming_processes1000SamplesWithExactCounts` |
