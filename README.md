<p align="center">
  <img src="docs/screenshots/pulse_logo.png" alt="PULSE Smart Gym Logo" width="96" />
</p>

<h1 align="center">PULSE — Smart Gym Performance Monitoring System</h1>

<p align="center">
  <strong>Android Performance Tracking &amp; BLE Telemetry Platform for Strength Training</strong><br/>
  Kotlin • Jetpack Compose • Navigation 3 • Room • DataStore • Android BLE GATT
</p>

---

## 1. Project Overview

**PULSE** is a modular Android smart-gym application designed to bridge traditional strength-training logging with ESP32-based 6-axis IMU (`PULSE-IMU-01`) telemetry. Athletes can plan workouts, execute sets manually or with Bluetooth Low Energy (BLE) sensor telemetry, track repetition quality (full vs. partial for angular/compound exercises), excursion/drive metrics, tempo, and peak acceleration, and analyze training progress over time.

> **Hardware Validation Notice (PULSE V2.1 Motion Engine & Production Acceptance):** All Android application features, Room v8 persistence with measurement & motion-strategy provenance, `PBKDF2WithHmacSHA256` local auth, analytics, `PULSE-IMU-01` BLE GATT transport, 100 Hz `0x81`/`0x89` packet decoding, V2.1 hardened multi-strategy motion engine (`ANGULAR_QUATERNION`, `COMPOUND_PRESS_PULL`, `LINEAR_CYCLE` covering 17 auto-tracked exercises + 1 manual-only), 3-step guided calibration (`Attach Sensor` → `Hold Still` → `Motion Check` with post-check runtime placement commit), and workout-first UX are implemented and software-verified. **Physical ESP32 motion-trial validation remains pending hardware-team execution** (`docs/V2_REAL_DATA_EVALUATION.md` & `docs/HARDWARE_TEAM_HANDOFF.md`).

---

## 2. Problem Statement & Proposed Solution

### Problem
Conventional gym apps count only sets, reps, and weight—offering no objective visibility into repetition quality, range of motion (ROM), concentric/eccentric tempo, or bar/limb acceleration. Meanwhile, many hardware-companion apps fail completely when Bluetooth hardware is unavailable or disconnected.

### Proposed Solution
PULSE provides a **dual-mode, offline-first architecture**:
1. **Manual-First Reliability**: Complete workout planning, 3 evidence-informed starter plans, live set execution, direct decimal weight entry, rest timers, Room persistence, and historical analytics work 100% independently without hardware.
2. **Modular BLE Telemetry Pipeline**: A dedicated `BleTransport` + `PulseImuPacketDecoder` + `RealBleDeviceDataSource` + `PhysicalMeasurementCoordinator` pipeline processes real BLE notifications (or deterministic raw-byte test fixtures) with packet length/sequence gap checks, ATT MTU negotiation, exercise capability gating, and strict separation between genuine `SENSOR_TELEMETRY` and `SIMULATED_TELEMETRY`.

---

## 3. Main Application Features

- **Onboarding & Local Authentication**: 3-page onboarding, local salted SHA-256 registration/login, guest mode, profile setup, and strict per-owner data isolation.
- **Home & Starter Workouts**: Greeting, weekly training progress, active session restoration, and 3 transactionally seeded starter plans (*Beginner Full Body*, *Upper Body Strength*, *Lower Body Foundation*).
- **Workout Planning & 18-Exercise Library**: Searchable/filterable exercise catalog with dedicated equipment-accurate photography, exercise setup/execution guides, custom plan builder, reordering, and per-set targets.
- **Redesigned Set Execution**: Unified repetition & weight card, direct decimal weight bottom sheet (`kg`/`lbs`, `0–500 kg` / `0–1100 lbs`), live workout & set elapsed timers, rest timer, connection-loss recovery, and integrated **Live Performance** per-repetition trend chart.
- **History, Session Details & Training Progress**: Repetition-weighted ROM, rep duration, peak acceleration, full/partial breakdown, weekly volume, personal records, and simulator-isolated analytics.
- **Device Center & Developer Diagnostics**: Reactive Bluetooth status, simulated demo mode (explicitly labeled), real BLE GATT transport, and debuggable-only **Hardware Diagnostics Mode** with raw hex inspection and clipboard export.

---

## 4. Smart Device & Sensor Integration

| Layer | Implementation Status | Notes |
| --- | --- | --- |
| **Android BLE Transport** (`AndroidBleTransport`) | Implemented & Hardened (H2) | Runtime permission checks, `BluetoothLeScanner`, `TRANSPORT_LE` GATT, `requestMtu(247)`, service/CCCD `0x2902` discovery, atomic session/token invalidation |
| **PULSE-IMU-01 Decoder** (`PulseImuPacketDecoder`) | Implemented & Unit Tested (H1–H3) | 100 Hz `0x81`/`0x89` batch & 20B status packets (`9a500001/2/3`), device microsecond timestamp unwrapping, sequence gap tracking |
| **Motion Engine & Calibration** (`PulseMotionProcessingEngine`, `QuaternionOrientationFilter`, `PhysicalMeasurementCoordinator`) | Implemented & Verified (V2) | Causal Butterworth LPF, quaternion & multi-strategy tracking (`ANGULAR_QUATERNION`, `COMPOUND_PRESS_PULL`, `LINEAR_CYCLE`), 3-step guided calibration, live strategy-aware waveform |
| **Simulated Demo Provider** (`FakeDeviceDataSource`) | Implemented & Labeled | Explicitly tagged `SIMULATED_TELEMETRY` / `Connected (Sim)` and excluded from genuine analytics |
| **Physical ESP32 + Sensors** | **Deferred to Hardware Handoff (H0-P / H2-P / H6)** | Team-test APK (`app-debug.apk`) ready for hardware team validation |

See [docs/HARDWARE_INTEGRATION_CONTRACT.md](docs/HARDWARE_INTEGRATION_CONTRACT.md), [docs/HARDWARE_TEAM_HANDOFF.md](docs/HARDWARE_TEAM_HANDOFF.md), and [docs/PHYSICAL_HARDWARE_TESTING_GUIDE.md](docs/PHYSICAL_HARDWARE_TESTING_GUIDE.md) for full protocol and 14-stage hardware bring-up details.

---

## 5. Technology Stack

- **Language & UI**: Kotlin `2.2.10`, Jetpack Compose (BOM `2025.09.00`), Material 3, custom `core:designsystem` tokens & components
- **Navigation**: AndroidX Navigation 3 (`1.2.2`) with Kotlinx Serialization (`1.9.0`)
- **Persistence**: Room (`2.8.5`, schema v8 with `MIGRATION_1_2`..`MIGRATION_7_8` and measurement/motion-strategy provenance), Jetpack DataStore Preferences (`1.3.0`)
- **Concurrency**: Kotlin Coroutines & Flow (`1.10.2`)
- **Connectivity**: Android BLE (`BluetoothLeScanner`, `BluetoothGatt`, `BluetoothGattCallback`)
- **Compatibility & Release**: `minSdk = 24`, `targetSdk = 36`, `compileSdk = 37`, `desugar_jdk_libs:2.1.5`, R8 minification & resource shrinking

---

## 6. System Architecture & Data Flow

### System Architecture

```mermaid
flowchart TB
    UI["app (Compose Screens, ViewModels, Navigation 3)"]
    DS["core:designsystem (Theme, Tokens, Reusable Components)"]
    DATA["core:data (Room DB v8, DataStore, Repositories, BLE Transport & Decoder)"]
    MODEL["core:model (Domain Models, Analytics, Tracking Catalog, Contracts)"]
    HW["ESP32 + IMU & Distance Sensors (Pending Physical Integration)"]

    UI --> DS
    UI --> MODEL
    UI --> DATA
    DATA --> MODEL
    HW -. "BLE GATT Notifications (Proposed v1)" .-> DATA
```

### Hardware-to-Android Data Flow

```mermaid
flowchart LR
    BLE["AndroidBleTransport\n(GATT Notify Raw Bytes)"] --> DEC["BlePacketDecoder\n(CRC-8, LE, 0xFFFF Sentinel)"]
    DEC --> SRC["RealBleDeviceDataSource\n(Seq Dedupe, Diagnostics)"]
    SRC --> REPO["DefaultDeviceRepository\n(events & linkState)"]
    REPO --> VM["SetExecutionViewModel\n(Tracking Window + Capability Gating)"]
    VM --> NORM["DeviceEventNormalizer\n(Provenance & Bounds Validation)"]
    NORM --> CHART["LivePerformanceWaveformCard\n& Rep Counter UI"]
    NORM --> ROOM["RoomWorkoutSessionRepository\n(RepRecordEntity)"]
    ROOM --> ANALYTICS["WorkoutPerformanceAnalytics\n(Results, History, Progress)"]
```

---

## 7. Android Module Structure

| Module | Responsibility |
| --- | --- |
| `app` | Navigation 3 app shell, feature screens & ViewModels (Auth, Home, Workouts, Session, Execution, Results, History, Progress, Profile, Device, Diagnostics), instrumentation tests |
| `core:model` | Pure-Kotlin domain models, repository interfaces, `ExerciseTrackingCatalog`, `WorkoutPerformanceAnalytics`, `HardwareDiagnosticsSnapshot` |
| `core:data` | Room database (`PulseDatabase` v7 + exported schemas `1.json`–`7.json`), DAOs, DataStore preferences, repositories, `AndroidBleTransport`, `PulseImuPacketDecoder`, `QuaternionOrientationFilter`, `PulseMotionProcessingEngine`, `PhysicalMeasurementCoordinator`, `RealBleDeviceDataSource`, `FakeDeviceDataSource` |
| `core:designsystem` | PULSE typography, color tokens, buttons, cards, gauges, modals, and vector icons |

---

## 8. Measurement Capabilities

| Metric | Unit | Source / Provenance | Support & Validation |
| --- | --- | --- | --- |
| **Repetitions (Full / Partial)** | count | Manual input or `SENSOR_TELEMETRY` / `SIMULATED_TELEMETRY` | 999 manual cap; 100-rep detailed ledger per set |
| **Linear Range of Motion** | `cm` | Distance sensor / ToF (`0x01` packet) | Exercise-gated (`LINEAR` / `COMPOUND`); `0xFFFF` = unavailable |
| **Angular Range of Motion** | `°` | IMU gyroscope/orientation (`0x01` packet) | Exercise-gated (`ANGULAR` / `COMPOUND`); `0xFFFF` = unavailable |
| **Repetition / Concentric / Eccentric Duration** | `ms` / `s` | Firmware rep segmentation (`0x01` packet) | Never inferred from manual button taps |
| **Peak Acceleration** | `m/s²` | IMU accelerometer (`0x01` packet) | Validated finite & non-negative; persisted in Room v4+ |

---

## 9. Application Screenshots

> All screenshots below were captured directly from the Android application running on `Medium_Phone_API_36.0` (`emulator-5554`). Simulated hardware screens are explicitly labeled (`Connected (Sim)` / `Demo Mode`).

### Onboarding & Authentication

| Welcome | Onboarding | Log In | Sign Up |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/welcome.png" width="200" alt="Welcome" /> | <img src="docs/screenshots/onboarding.png" width="200" alt="Onboarding" /> | <img src="docs/screenshots/login.png" width="200" alt="Log In" /> | <img src="docs/screenshots/signup.png" width="200" alt="Sign Up" /> |

### Home & Workout Planning

| Home Dashboard | My Workouts (3 Starters) | Create Workout Plan | Exercise Library | Exercise Details |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.png" width="180" alt="Home" /> | <img src="docs/screenshots/my_workouts.png" width="180" alt="My Workouts" /> | <img src="docs/screenshots/create_workout_plan.png" width="180" alt="Create Plan" /> | <img src="docs/screenshots/exercise_library.png" width="180" alt="Exercise Library" /> | <img src="docs/screenshots/exercise_details.png" width="180" alt="Exercise Details" /> |

### Live Workout & Set Execution

| Workout Session | Set Execution — Ready | Set Execution — In Progress (`Sim` Telemetry) | Direct Weight Input | Rest Timer |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/workout_session.png" width="180" alt="Workout Session" /> | <img src="docs/screenshots/set_execution_ready.png" width="180" alt="Set Execution Ready" /> | <img src="docs/screenshots/set_execution_in_progress_live.png" width="180" alt="Set Execution In Progress" /> | <img src="docs/screenshots/direct_weight_input.png" width="180" alt="Direct Weight Input" /> | <img src="docs/screenshots/rest_timer.png" width="180" alt="Rest Timer" /> |

### Results, Analytics, Device & Profile

| Workout Results | History | Session Details | Training Progress | Device Connection (`Sim`) | Profile & Settings |
| :---: | :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/workout_results.png" width="165" alt="Workout Results" /> | <img src="docs/screenshots/history.png" width="165" alt="History" /> | <img src="docs/screenshots/session_details.png" width="165" alt="Session Details" /> | <img src="docs/screenshots/training_progress.png" width="165" alt="Training Progress" /> | <img src="docs/screenshots/device_connection.png" width="165" alt="Device Connection" /> | <img src="docs/screenshots/profile_settings.png" width="165" alt="Profile Settings" /> |

---

## 10. Figma Design Reference

- **Figma Project**: [PULSE — Smart Gym](https://www.figma.com/design/UvskyKTyxlIOd68wQkp5cQ/PULSE---Smart-Gym)

---

## 11. Installation, Build & Execution

### Prerequisites
- Android Studio (with JDK 17/21 JBR)
- Android SDK (`compileSdk = 37`, `targetSdk = 36`, `minSdk = 24`)

### Clone & Build
```bash
git clone https://github.com/AyaSheta13/PULSE-SmartGym.git
cd PULSE-SmartGym
./gradlew :app:assembleDebug :app:assembleRelease :app:bundleRelease
```

### Install Debug APK on Device / Emulator
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.ayasheta.pulsesmartgym/.MainActivity
```

> Release APK (`app/build/outputs/apk/release/app-release-unsigned.apk`) and AAB (`app/build/outputs/bundle/release/app-release.aab`) are R8-minified and require signing with an authorized keystore before production distribution. See [docs/APP_INSTALLATION_GUIDE.md](docs/APP_INSTALLATION_GUIDE.md).

---

## 12. Testing Results

Run full verification suite:
```bash
./gradlew :core:model:build :core:data:testDebugUnitTest :core:designsystem:testDebugUnitTest :app:testDebugUnitTest :core:data:connectedDebugAndroidTest :app:connectedDebugAndroidTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease
```

| Suite | Tests | Failures | Errors | Skipped | Status |
| --- | :---: | :---: | :---: | :---: | :---: |
| `:core:model:test` (JVM unit) | 14 | 0 | 0 | 0 | **PASS** |
| `:core:designsystem:testDebugUnitTest` (JVM unit) | 4 | 0 | 0 | 0 | **PASS** |
| `:core:data:testDebugUnitTest` (JVM unit) | 46 | 0 | 0 | 0 | **PASS** |
| `:app:testDebugUnitTest` (JVM unit) | 75 | 0 | 0 | 0 | **PASS** |
| `:core:data:connectedDebugAndroidTest` (Room v1–v7 + Migrations) | 38 | 0 | 0 | 0 | **PASS** |
| `:app:connectedDebugAndroidTest` (Compose UI + Curl/Squat/Calibrate BLE E2E + H8-A Matrix) | 86 | 0 | 0 | 0 | **PASS** |
| `tools/test_analyze_h2_capture.py` (Python analyzer) | 1 | 0 | 0 | 0 | **PASS** |

- **Android Lint (`:app:lintDebug`) & Builds (`:app:assembleDebug`, `:app:assembleRelease`)**: **PASS**

---

## 13. Current Project Status & Known Limitations

- **H8-A Final Device UI Integration, Reactive Verification & Team-Test APK**: **VERIFIED (PRE-MERGE)** (`app/build/outputs/apk/debug/app-debug.apk` verified on `emulator-5554`; **264/264** automated tests passing; see [docs/H8_A_PRE_MERGE_ACCEPTANCE.md](docs/H8_A_PRE_MERGE_ACCEPTANCE.md))
- **Physical Hardware Validation (H0-P / H2-P / H6)**: **DEFERRED** until hardware-team handoff
- **Known Limitations**: See [docs/KNOWN_LIMITATIONS.md](docs/KNOWN_LIMITATIONS.md) and [docs/H8_A_PRE_MERGE_ACCEPTANCE.md](docs/H8_A_PRE_MERGE_ACCEPTANCE.md).
