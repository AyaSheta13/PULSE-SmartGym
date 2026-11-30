# H7 Database Migration Report (Room v6 → v7)

**Database:** `PulseDatabase` (`core/data`)  
**Schema Version:** `6` → `7`  
**Schema Export:** `core/data/schemas/com.ayasheta.pulsesmartgym.core.data.local.database.PulseDatabase/7.json`

---

## 1. Purpose of Migration 6 → 7

H7 adds full **measurement provenance** to persisted sets and repetition records so every physical rep and set recorded in Room is traceable to the exact tracking window, BLE connection generation, stream epoch, exercise motion profile version, calibration revision, and metric definition.

---

## 2. Schema Changes (`MIGRATION_6_7`)

### `performed_sets` (+4 nullable columns)
- `trackingWindowId TEXT`
- `profileId TEXT`
- `profileVersion INTEGER`
- `calibrationRevision INTEGER`

### `rep_records` (+9 nullable columns)
- `eventId TEXT`
- `trackingWindowId TEXT`
- `connectionGeneration INTEGER`
- `streamEpoch INTEGER`
- `profileId TEXT`
- `profileVersion INTEGER`
- `calibrationRevision INTEGER`
- `recordedAtEpochMs INTEGER`
- `metricDefinition TEXT`

All 13 columns are nullable so pre-existing v6 rows (manual, demo, or H5 sets) migrate losslessly with `NULL` provenance values.

---

## 3. Verification

- **`PulseDataContainer`**: `MIGRATION_6_7` registered in both production `PulseDatabase` builder and `createIsolatedForTesting`.
- **Instrumented Migration Tests (`:core:data:connectedDebugAndroidTest`)**:
  - `H4CalibrationPersistenceAndMigrationTest.migration5To6_createsScopedCalibrationsAndPreservesExistingData` — updated to supply `MIGRATION_5_6` and `MIGRATION_6_7`, **PASSED**.
  - `H7DatabaseMigrationTest.migration6To7_addsProvenanceColumnsAndPreservesExistingData` — creates a v6 database with `workout_sessions`, `session_exercises`, `performed_sets`, and `rep_records`, runs `MigrationTestHelper.runMigrationsAndValidate(..., 7, true, MIGRATION_6_7)`, and verifies all v6 rows are preserved with `NULL` provenance fields, **PASSED**.
- **Full `:core:data:connectedDebugAndroidTest` result**: **38/38 PASSED** on `Medium_Phone_API_36.0(AVD) - 16`.
