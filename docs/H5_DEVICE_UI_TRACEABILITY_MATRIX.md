# H5 Device UI Traceability Matrix

| Screen | UI Element | Data Source | Processing / Validation | Domain / Persistence | Physical vs Simulator / Missing |
| --- | --- | --- | --- | --- | --- |
| Home / My Device | Connection Chip & Device Card | `DeviceRepository.linkState` | `RealBleDeviceDataSource` / `FakeDeviceDataSource` | `DeviceLinkState` (not persisted) | `REAL_BLE` vs `SIMULATED`; battery/ToF hidden for `PULSE-IMU-01` |
| Calibration Workflow | 5-Step Readiness, Placement, `CAL`, Baseline | `DeviceRepository`, `CalibrationRepository` | `CalibrationQualityValidator` | `ScopedCalibrationRecord` (Room v6) | Physical BLE only; manual fallback always available |
| Ready / Set Execution | Mode Badge, Calibrate CTA, Primary CTA | `PhysicalMeasurementCoordinator.resolveReadiness` | `PhysicalImuExerciseCatalog`, `ExerciseTrackingCatalog` | `SetExecutionUiState.Active` | Curl/Squat auto-track when calibrated; unsupported -> Manual |
| Set Execution | Unified Rep Gauge & Ledger | `PhysicalMeasurementCoordinator.repEvents` | `DeviceEventNormalizer` + `ledgerLock` | `RepMeasurement` -> `RepRecordEntity` | `SENSOR_TELEMETRY` vs `MANUAL_CORRECTION` vs `SIMULATED_TELEMETRY` |
| Set Execution | Live Performance Chart | `PhysicalMeasurementCoordinator.liveChartState` | 20 Hz throttled rolling buffer (max 240 pts) | Ephemeral UI state | Continuous pitch (°) on physical; per-rep trend on Demo; unavailable on Manual |
| Connection Lost Sheet | Reconnect / Continue Manually | `DeviceLinkState` | `cancelSetWindow()` preserves completed reps | `SetExecutionDraft` | Retains accepted reps; switches cleanly to Manual |
| Hardware Diagnostics | H3/H4 Engine & Tuning Cards | `RealBleDeviceDataSource` + isolated `PulseMotionProcessingEngine` | Isolated from genuine workout Room DB | In-memory diagnostics | Debug builds only |
| Result / Details / History / Progress | ROM, Duration, Tempo, Peak Accel | `WorkoutSessionRepository` / `WorkoutHistoryRepository` | `WorkoutPerformanceAnalytics` | Room `PerformedSetEntity` / `RepRecordEntity` | Null metrics omitted; manual reps excluded from sensor averages |
