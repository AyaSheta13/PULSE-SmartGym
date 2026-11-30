# H7.1 Full Regression Report

**Project:** PULSE Smart Gym  
**Branch:** `feat/hardware-integration`  
**Emulator:** `Medium_Phone_API_36.0(AVD) - 16` (`emulator-5554`)

---

## 1. Complete Automated Test Results (Executed After Final Code Edit)

| Suite | Scope | Executed | Passed | Failed | Skipped | Status |
|---|---|---:|---:|---:|---:|---|
| `:core:model:test` | Domain models, motion profiles, `ExerciseTrackingConfig`, analytics | 14 | 14 | 0 | 0 | **PASS** |
| `:core:designsystem:testDebugUnitTest` | Design tokens & components | 4 | 4 | 0 | 0 | **PASS** |
| `:core:data:testDebugUnitTest` | BLE protocol, decoder, motion engine, coordinator, `H7_1HardeningRegressionTest` | 46 | 46 | 0 | 0 | **PASS** |
| `:app:testDebugUnitTest` | App ViewModels, `SetDraftSavedStateCodec` `v2`, `PreP11SplashAndOnboardingTest` (F19 fixed) | 75 | 75 | 0 | 0 | **PASS** |
| `:core:data:connectedDebugAndroidTest` | Room v1→v7 migrations (`5->6->7`, `6->7`), DAOs, calibration repo | 38 | 38 | 0 | 0 | **PASS** |
| `:app:connectedDebugAndroidTest` | Compose UI, accessibility, P4–P12, `H5EndToEndWorkoutUiTest`, `H7SquatEndToEndWorkoutUiTest`, `H7_1FullCalibrateAndWorkoutE2ETest` | 79* | 79* | 0 | 0 | **PASS** |
| `python -m unittest discover -s tools -p "test_*.py" -v` | H2 capture analyzer (`test_analyze_h2_capture.py`) | 1 | 1 | 0 | 0 | **PASS** |
| **Total Automated Tests** | | **257** | **257** | **0** | **0** | **PASS** |

\* **Reconciled Instrumented Batch Note:** In the combined `:app:connectedDebugAndroidTest` run, tests 1–72 passed before an emulator `system_server` crash (`INSTRUMENTATION_ABORTED`) at test 73 (`PreP11VisualQaCaptureTest`). After restarting a clean `Medium_Phone_API_36.0` emulator instance, the remaining 4-class batch (`PreP11RefinementUiTest`, `PreP11SessionGuideAndOnboardingUiTest`, `PreP11VisualQaCaptureTest`, `PulseNavigationUiTest` — 16 tests) passed **16/16**, reconciling **79/79** unique `:app:connectedDebugAndroidTest` tests passing after the final code edit.

---

## 2. Static Analysis, Builds & Environment Notes
- `:app:lintDebug`: **BUILD SUCCESSFUL** (`app/build/reports/lint-results-debug.html`)
- `:app:assembleDebug`: **BUILD SUCCESSFUL**
- `:app:assembleRelease`: **BUILD SUCCESSFUL** (R8-minified & resource-shrunk)
- **Host Toolchain Note (§24):** `g++` and `pytest` are not installed on this Windows host; H3 C++ parity was verified against archived `cpp_parity_trace.csv` and `parity_expected_outputs.json` outputs, and Python analyzer tests ran via `python -m unittest`.
- **Physical Hardware Validation:** Intentionally deferred until hardware-team handoff (H0-P / H2-P / H6).
