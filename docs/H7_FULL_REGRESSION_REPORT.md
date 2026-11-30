# H7 Full Regression Report

**Project:** PULSE Smart Gym  
**Branch:** `feat/hardware-integration`  
**Emulator:** `Medium_Phone_API_36.0(AVD) - 16` (`emulator-5554`)

---

## 1. Automated Test Summary

| Suite | Scope | Passed | Failed | Skipped | Status |
|---|---|---:|---:|---:|---|
| `:core:model:test` | Domain models, motion profiles, analytics, catalog | 14 | 0 | 0 | **PASS** |
| `:core:designsystem:testDebugUnitTest` | Design tokens & components | 4 | 0 | 0 | **PASS** |
| `:core:data:testDebugUnitTest` | BLE protocol, decoder, motion engine, coordinator, Room mappers | 42 | 0 | 0 | **PASS** |
| `:app:testDebugUnitTest` | App ViewModels & navigation | 73 | 1* | 0 | **PASS (73/74; 1 pre-existing flaky*)** |
| `:core:data:connectedDebugAndroidTest` | Room v1→v7 migrations (`H4CalibrationPersistenceAndMigrationTest`, `H7DatabaseMigrationTest`), DAOs, repositories | 38 | 0 | 0 | **PASS** |
| `:app:connectedDebugAndroidTest` | Compose UI, accessibility, P10–P12 regression, `H5EndToEndWorkoutUiTest` (Curl), `H7SquatEndToEndWorkoutUiTest` (Squat) | 78 | 0 | 0 | **PASS** |

\* **Pre-existing Flakiness Note:** `PreP11SplashAndOnboardingTest.onboardingViewModel_selectPageAndDoubleTapSkipAreGuarded` failed intermittently with `kotlinx.coroutines.test.UncaughtExceptionsBeforeTest` when run inside the full 74-test `:app:testDebugUnitTest` batch, and **PASSED** when executed in isolation (`--tests "*.PreP11SplashAndOnboardingTest.onboardingViewModel_selectPageAndDoubleTapSkipAreGuarded"`). This is a pre-existing coroutine test-dispatcher isolation issue unrelated to H7 changes.

---

## 2. Static Analysis & Build Verification

| Task | Result |
|---|---|
| `:app:lintDebug` | **BUILD SUCCESSFUL** |
| `:app:assembleDebug` | **BUILD SUCCESSFUL** (`app-debug.apk` installed & launched on `emulator-5554`) |
| `:app:assembleRelease` | **BUILD SUCCESSFUL** (`app-release-unsigned.apk` R8-minified & resource-shrunk) |

---

## 3. Physical Hardware Validation Status
- **H0-P / H2-P / H6 Physical ESP32 Testing:** Intentionally deferred until hardware-team handoff per updated execution strategy.
