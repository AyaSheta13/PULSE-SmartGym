# H7.1 Stream Integrity Report

**Scope:** `RealBleDeviceDataSource`, `PulseImuStreamTracker`, `PulseMotionPipelineAdapter`, `PulseMotionProcessingEngine`.

---

## 1. Connection & Token Isolation (§23)
- Production `PulseDataContainer` configures `RealBleDeviceDataSource(allowZeroTokenCompatibility = false)`.
- `isTokenValidForCurrentSession(eventToken)` rejects zero tokens in production and rejects non-zero tokens when `activeTransportToken == null` (only `GattConnected` during `DeviceConnectionState.CONNECTING` may establish `activeTransportToken`).

## 2. Timestamp Domain & Rollover Continuity (F09)
- `RealBleDeviceDataSource` updates `HardwareDiagnosticsSnapshot.latestSensorTimestampUs` from `lastSample.unwrappedTimestampUs` (64-bit monotonic unwrapped microseconds), eliminating raw 32-bit rollover mismatch after ~71.6 minutes.
- Verified in `H7_1HardeningRegressionTest.f02_...` across `0xFFFF_D8F0L` → `> 2^32`.

## 3. Buffer Overflow & Intra-Batch Continuity (F04)
- Optional diagnostic `_imuSamples` overflow no longer contaminates `_measurementInputs`.
- If `_measurementInputs.tryEmit(...)` fails, `pendingMeasurementLoss` is set and `measurementLossGenCounter` increments; the next sample (even within the same 5-sample BLE batch) is forced to `discontinuityBefore = true` and preceded by `ImuMeasurementInput.Discontinuity` before acceptance.
- `PulseImuStreamTracker` mutating methods are `@Synchronized`.

## 4. Stream Epoch & Unsafe Sample Gating (F05, F10–F11)
- `PulseMotionProcessingEngine` rejects `conservativeTransition`, `rawMode` (when `!allowRawModeSamples`), and `!gyroCalApplied` (when `requireGyroCalibratedForCounting`), resetting filters and invalidating any active rep attempt.
- `MotionProcessingConfig.forProfile()` defaults `allowRawModeSamples = false`.
- `PulseMotionPipelineAdapter` pins `activeStreamEpoch` and emits `WindowInvalidationEvent` if `input.streamEpoch != activeStreamEpoch` (e.g., firmware reboot or `RST`).
