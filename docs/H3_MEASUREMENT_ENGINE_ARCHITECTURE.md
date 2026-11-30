# H3 Measurement Engine Architecture

## 1. End-to-End Streaming Data Flow

```text
AndroidBleTransport (connectionToken tagged)
  -> GattOperationQueue (atomic token invalidation on timeout / mismatch)
  -> RealBleDeviceDataSource
       - Token boundary validation (activeTransportToken)
       - PulseImuPacketDecoder -> PulseImuStreamTracker
       - Ordered _measurementInputs: Flow<ImuMeasurementInput> (Sample | Discontinuity)
  -> PulseMotionPipelineAdapter (off-main-thread CoroutineScope)
  -> PulseMotionProcessingEngine (MotionProcessingEngine)
       1. ConnectionGeneration / StreamEpoch / Discontinuity guard
       2. Timestamp monotonicity & maxSampleGapUs (100,000 us) guard
       3. Quality gate (NaN/Inf, imuError, calibrating, gyroCalApplied)
       4. Calibration application (never double-subtracts gyro bias when gyroCalApplied == true)
       5. BiquadButterworthLpf (6-axis 5 Hz @ 100 Hz)
       6. AdaptiveComplementaryFilter (rollDeg, pitchDeg, adaptiveAlpha)
       7. ActivityDetector + OnlinePeakDetector + StreamingRepetitionFsm
       -> StateFlow<MotionEngineSnapshot> + Flow<MeasurementEngineEvent>
```

## 2. H2 Follow-Up Safeguards Integrated for H3

1. **Atomic GATT Session Invalidation:** `GattOperationQueue.invalidateToken(token, reason)` marks the token invalidated atomically under lock on timeout or `AMBIGUOUS_LATE_OR_MISMATCHED`, rejecting any subsequent `enqueue()` for that token.
2. **Stale Connection Isolation:** `AndroidBleTransport` uses `gattCloseLock` + `closeGattOnly(expectedToken)` and tags every `BleTransportEvent` with `connectionToken`. `RealBleDeviceDataSource` validates `activeTransportToken` at the ingress boundary.
3. **Ordered Measurement Inputs:** `DeviceRepository.measurementInputs` emits `ImuMeasurementInput.Discontinuity` and `ImuMeasurementInput.Sample` on a single ordered flow so gaps are processed in exact sequence relative to samples.
4. **Truthful Stream Freshness:** Periodic `ControlStatus(streaming = true)` packets no longer clear `ImuStreamState.STALLED`; only real accepted IMU data restores `STREAMING`.

## 3. H3 Scope Boundary

- `PulseMotionPipelineAdapter` and `PulseMotionProcessingEngine` are **not** wired into `SetExecutionViewModel` or Room workout persistence in H3.
- An isolated `H3 Motion Engine Diagnostics (Dev / Isolated)` card in `HardwareDiagnosticsScreen` allows developer verification via synthetic 300-sample curl replay (`button_diag_replay_h3`).
