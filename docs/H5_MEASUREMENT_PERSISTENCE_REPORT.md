# H5 Measurement Persistence Report

- **Room Storage:** Accepted reps in `SetExecutionViewModel.ledgerFlow` are persisted via `SetFinishHelper.submitSetAndStartRest(...)` -> `RoomWorkoutSessionRepository.recordSet(...)` into `PerformedSetEntity` + `RepRecordEntity` (`Room v6`).
- **Stored Fields per Rep:** `id`, `performedSetId`, `repIndex`, `classification` (`FULL` / `PARTIAL`), `totalDurationMs`, `concentricDurationMs`, `eccentricDurationMs`, `angularRomDegrees`, `linearRomCm = null` (unavailable for single-IMU angular profiles), `peakAccelerationMetersPerSecondSquared` (`abs(norm(filteredAccel) - g)`), `origin` (`SENSOR_TELEMETRY` vs `MANUAL_CORRECTION` vs `SIMULATED_TELEMETRY`).
- **Idempotency:** `SetExecutionViewModel` tracks `seenEventIds`, `SetFinishHelper` / `RoomWorkoutSessionRepository` rejects duplicate `setIndex` writes (`AlreadyCompleted`), and `SetDraftStore` + `SavedStateHandle` restore ledger state across process recreation without re-persisting.
- **Analytics:** `WorkoutPerformanceAnalytics` averages only eligible non-null sensor metrics, never substitutes 0 for missing metrics, and keeps `MANUAL_INPUT`/`MANUAL_CORRECTION` separate from sensor averages.
