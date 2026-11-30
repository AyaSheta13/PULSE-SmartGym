# H7.1 Persistence, Provenance & Draft Recovery Report

**Scope:** Room v7 (`PulseDatabase`), `SetDraftStore`, `SetDraftSavedStateCodec`, and `SetExecutionViewModel` recovery.

---

## 1. Room v7 Migration & Provenance
- `PulseDatabase` v7 (`MIGRATION_6_7`) adds 4 nullable provenance columns to `performed_sets` (`trackingWindowId`, `profileId`, `profileVersion`, `calibrationRevision`) and 9 nullable columns to `rep_records` (`eventId`, `trackingWindowId`, `connectionGeneration`, `streamEpoch`, `profileId`, `profileVersion`, `calibrationRevision`, `recordedAtEpochMs`, `metricDefinition`).
- Verified losslessly on `Medium_Phone_API_36.0(AVD) - 16` via `H4CalibrationPersistenceAndMigrationTest` (`5 -> 6 -> 7`) and `H7DatabaseMigrationTest` (`6 -> 7`), with `:core:data:connectedDebugAndroidTest` passing **38/38**.

## 2. Process-Death Draft Recovery (`SetDraftSavedStateCodec` `v2`) (F06)
- `SetDraftStore` is an in-memory `ConcurrentHashMap` for intra-process navigation; durable process-death recovery is backed by Android `SavedStateHandle` using `SetDraftSavedStateCodec` **`v2`**.
- `v2` serializes and validates all 9 Room v7 provenance fields per `RepMeasurement` plus `draft.revision`, while decoding legacy `v1` payloads cleanly without inventing missing provenance.
- `SetExecutionViewModel.restoreDraftIfNeeded()` selects between `SavedStateHandle` and `SetDraftStore` using **`revision`** (`fromStore.revision >= fromSaved.revision`), never `repRecords.size`, ensuring deliberately deleted repetitions do not reappear.
- Restored drafts never restore a previous physical BLE connection or tracking window as active; a new validated window is required before resuming physical tracking.
