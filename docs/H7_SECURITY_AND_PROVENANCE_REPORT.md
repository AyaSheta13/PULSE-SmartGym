# H7 Security, Data Isolation & Measurement Provenance Report

**Project:** PULSE Smart Gym  
**Scope:** Local auth isolation, BLE telemetry provenance, calibration scoping, and Room v7 audit trail.

---

## 1. Local Authentication & Owner Isolation
- Accounts are stored locally using salted SHA-256 password hashes (`core:data`).
- All workout plans, sessions, performed sets, rep records, and scoped calibrations are keyed by `ownerId`.
- On sign-out / unauthenticated state transition in `SetExecutionViewModel`, any owned physical tracking window is immediately cancelled via `cancelOwnedCoordinatorWindow()`.

## 2. Telemetry Provenance & Simulator Separation
- Genuine physical telemetry is tagged `MeasurementOrigin.SENSOR_TELEMETRY`; simulator telemetry is tagged `MeasurementOrigin.SIMULATED_TELEMETRY` and isolated from genuine workout history and analytics (`WorkoutPerformanceAnalytics`).
- Every persisted `RepRecordEntity` in Room v7 records:
  - `eventId`, `trackingWindowId`, `connectionGeneration`, `streamEpoch`
  - `profileId`, `profileVersion`, `calibrationRevision`
  - `recordedAtEpochMs`, `metricDefinition` (`"pitch_deg_dynamic_accel_residual"`)
- Every `PerformedSetEntity` records `trackingWindowId`, `profileId`, `profileVersion`, and `calibrationRevision`.

## 3. Calibration & Firmware Compatibility Guard
- `PhysicalMeasurementCoordinator.resolveReadiness()` refuses physical tracking if:
  - `ownerId` is blank
  - `rawMode == true` or `!gyroCalApplied`
  - firmware signature, `profileId`, `profileVersion`, `placement`, or `mountingOrientation` fails compatibility against the connected pod (`CalibrationRepository.invalidateIfIncompatible()`).

## 4. Build & Repository Hygiene
- No credentials, API keys, or production signing keystores are committed to the repository.
- Debug diagnostics (`HardwareDiagnosticsScreen`) remain gated to debuggable builds.
