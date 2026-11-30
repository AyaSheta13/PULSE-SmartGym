# H4 Corrective Patch Report (Executed in H5)

## 1. Calibration Readiness & Invalidation (`CalibrationWorkflowViewModel`, `PhysicalMeasurementCoordinator`)
- Invalidates live `isReadyForMeasurement` immediately when BLE connection, `deviceStatus`, `imuOk`, `streamState`, or `calibrationPhase` degrades.
- Requires active physical BLE connection, validated initial status, healthy IMU, fresh `STREAMING` samples, firmware `CALIBRATED` state, compatible exercise profile, and matching owner/device/profile/orientation calibration record.
- Production lifecycle paths (`PhysicalMeasurementCoordinator.resolveReadiness`) actively call `calibrationRepository.invalidateIfIncompatible(...)` on firmware/profile/placement mismatches.

## 2. Stationary Calibration Validation (`CalibrationQualityValidator`)
- Added constant-rate rotation guard (`maxMeanGyroMagDps = 8.0 deg/s`), minimum capture duration (`minCaptureDurationUs = 250,000 us`), `connectionGeneration` & `streamEpoch` consistency checks, `conservativeTransition` rejection, and `gyroCalApplied` / `rawMode` homogeneity checks (mixed compensated/raw samples are rejected).

## 3. Capture Lifecycle, Storage & ViewModel Lifecycle
- `CalibrationWorkflowViewModel` now inherits `androidx.lifecycle.ViewModel` (`viewModelScope`, `onCleared()`), constructed via `viewModel(key = ...)` in `PulseNavigationEntryProvider`.
- Removed `"local_owner"` and `"unknown_device"` fallbacks; requires `AuthState.Authenticated` user ID and non-blank `selectedDevice.id`.
- Freezes `FrozenCaptureContext` at capture start, enforces `noDataTimeoutMs = 3_000L` and `maxCaptureTimeoutMs = 15_000L`, revalidates live state before persisting, and uses non-colliding `System.currentTimeMillis()` revisions.

## 4. Bounded Rep Delivery & Deterministic Window Lifecycle (`PulseMotionPipelineAdapter`)
- Replaced `Channel.UNLIMITED` with a bounded `Channel<PendingRepDelivery>(capacity = 64)` and single-consumer `attachAuthoritativeConsumer(...)` with explicit `CompletableDeferred<Boolean>` acknowledgement.
- Added deterministic `suspend` window operations: `configureAndStartWindow`, `stopWindow`, `finishWindow`, `cancelWindow`, `resetWindow`, draining stale queued deliveries on cancel/replace.
