# H7.1 Calibration & Runtime Readiness Report

**Scope:** `CalibrationWorkflowViewModel`, `CalibrationQualityValidator`, `RoomCalibrationRepository`, `PhysicalMeasurementCoordinator.resolveReadiness()`, and `SetExecutionViewModel` readiness refresh.

---

## 1. Stored Configuration vs Live Readiness (F12, F13)
- `ScopedCalibrationRecord` in Room v7 stores reusable per-(owner, device, exercise) baseline & mounting configuration, tagged with `firmwareSignature = "PULSE_IMU_V1|whoAmI=<byte>"` (explicitly treated as a compatibility identifier, not a firmware source hash).
- `PhysicalMeasurementCoordinator.resolveReadiness()` requires **all** of:
  1. Non-blank `ownerId` and supported physical profile (`ex_bicep_curl` or `ex_back_squat`).
  2. `REAL_BLE` `CONNECTED` with `connectionGeneration > 0`.
  3. Validated `ImuDeviceStatus` with `imuOk == true`, `!calMotionErr`, `!rawMode`, `CalibrationPhase.CALIBRATED`, and `ImuStreamState.STREAMING`.
  4. Non-null `latestImuSample` matching `connectionGeneration`, `!imuError`, `!saturated`, `!conservativeTransition`, `!rawMode`, `gyroCalApplied == true`, and freshness `<= 3_000 ms`.
  5. Compatible `ScopedCalibrationRecord` (otherwise `CalibrationRepository.invalidateIfIncompatible(...)` is invoked).

## 2. Continuous Runtime Health Monitoring & Reactive Refresh (F08, F18)
- During an active window, `PhysicalMeasurementCoordinator` monitors link state, `imuOk`, `calMotionErr`, `rawMode`, `calibrationPhase`, `streamState`, `streamEpoch`, and sample staleness every 250 ms and on `WindowInvalidationEvent`, immediately suspending the window and notifying `SetExecutionViewModel` via `WindowHealthEvent.Suspended`.
- `SetExecutionViewModel` observes `diagKeyFlow` (`distinctUntilChanged()`) and cancels superseded readiness jobs (`readinessJob?.cancel()`), preventing stale async readiness results or per-frame DB polling.
