# PULSE V2 / V2.1 — Full Regression Report

## 1. Automated Test & Build Scope
Verified on branch `feat/pulse-v2-engine-and-ux` after final V2.1 edits:
- `:core:model:test` — **15/15 passed** (0 failed, 0 skipped)
- `:core:designsystem:testDebugUnitTest` — **4/4 passed** (0 failed, 0 skipped)
- `:core:data:testDebugUnitTest` — **62/62 passed** (0 failed, 0 skipped; includes `QuaternionOrientationFilterTest`, `H3MotionEngineParityAndRobustnessTest`, `H4ProfileCalibrationAndFsmTest`, `H5CoordinatorAndCalibrationRegressionTest`, `H7_1HardeningRegressionTest`, and `MotionFamilyAndEngineExpansionTest`)
- `:app:testDebugUnitTest` — **81/81 passed** (0 failed, 0 skipped)
- `python -m unittest tools.test_analyze_h2_capture -v` — **1/1 passed**
- `:app:lintDebug` — **Passed**
- `:app:assembleDebug` & `:app:assembleRelease` — **Passed**
- `:core:data:connectedDebugAndroidTest` (on `emulator-5554`, `Medium_Phone_API_36.0`) — **39/39 passed** (0 failed, 0 skipped; includes `V2_1DatabaseMigrationTest` for Room `7 -> 8`)

## 2. `:app:connectedDebugAndroidTest` (Emulator `Medium_Phone_API_36.0`)
- **Monolithic 92-test sweep:** **89/92 passed** in one process; near test #85 (`V2_1CompleteProductIntegrationTest`), the Android emulator test process hit a `HardwareRenderer$DestroyContextRunnable` `ReferenceQueueDaemon` timeout, causing `P6EditorRecreationUiTest.editPlanDraft_withMixedPerSetConfigSurvivesActivityRecreation`, `V2_1CompleteProductIntegrationTest.compoundStrategy_benchPress_rawBleToWorkoutToRoomAndAnalytics`, and `V2_1CompleteProductIntegrationTest.linearStrategy_cableRow_calibrationCommitOrdering_rawBleToWorkoutToRoomAndAnalytics` to fail/time out.
- **Targeted re-run of those 2 suites (`P6EditorRecreationUiTest` + `V2_1CompleteProductIntegrationTest`):** **5/5 passed** (0 failed, 0 skipped).
- **Large-font (`1.3x` `font_scale`) accessibility & E2E verification (`V2_1CompleteProductIntegrationTest` + `P12RegressionAndAccessibilityUiTest`):** **5/5 passed** (0 failed, 0 skipped).

## 3. Team-Test Debug APK
- **Path:** `app/build/outputs/apk/debug/app-debug.apk`
- **Size:** `33,202,564` bytes
- **SHA-256:** `4B6DCEB3B498647E2909520D26C40FB828E4D2CF66B2B7DA032211A9F9133D99`
