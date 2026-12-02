<p align="center">
  <img src="docs/screenshots/pulse_logo.png" alt="PULSE Smart Gym Logo" width="96" />
</p>

<h1 align="center">PULSE — Smart Gym Performance Monitoring System</h1>

<p align="center">
  <strong>Android Strength Training &amp; BLE IMU Telemetry Application</strong><br/>
  Kotlin • Jetpack Compose • Navigation 3 • Room (v9) • DataStore • Android BLE GATT
</p>

---

## 1. Project Overview

**PULSE** is a modular, offline-first Android smart-gym application built to connect strength-training workout tracking with ESP32-based 6-axis IMU (`PULSE-IMU-01`) telemetry. Athletes can plan custom workouts, follow animated 3D exercise demonstrations, log sets manually or with Bluetooth Low Energy (BLE) sensor tracking, receive low-latency repetition sound feedback, and inspect real sensor-based performance analytics and exercise notes.

> **Hardware Validation Status:** All Android application features—Room v9 persistence with measurement provenance and exercise notes, `PBKDF2WithHmacSHA256` local authentication, `PULSE-IMU-01` BLE GATT transport, 100 Hz `0x81`/`0x89` packet decoding, multi-strategy motion processing (`ANGULAR_QUATERNION`, `COMPOUND_PRESS_PULL`, `LINEAR_CYCLE`), in-workout sensor setup bottom sheets, and debug-only device simulation—are implemented and software-verified (**304/304** automated tests passing). **Physical ESP32 motion-trial validation remains pending hardware-team execution** (see [docs/HARDWARE_TEAM_HANDOFF.md](docs/HARDWARE_TEAM_HANDOFF.md)).

---

## 2. Problem Statement & PULSE Solution

### Problem
Conventional workout trackers only log sets, repetitions, and weight—providing no objective visibility into range of motion (ROM), repetition duration, concentric/eccentric tempo, or movement consistency. Conversely, sensor-dependent fitness apps often break when Bluetooth hardware is unavailable, disconnected, or mid-set interrupted.

### PULSE Solution
1. **Manual-First Offline Reliability**: Full workout planning, 3 seeded starter routines, live set execution, direct decimal weight input, rest timers, Room persistence, exercise notes, and historical analytics work 100% offline without a sensor.
2. **Modular BLE & Motion-Processing Pipeline**: A dedicated `AndroidBleTransport` → `PulseImuPacketDecoder` → `RealBleDeviceDataSource` → `PhysicalMeasurementCoordinator` → `PulseMotionProcessingEngine` pipeline processes 100 Hz IMU packets with sequence-gap detection, exercise capability gating, and strict provenance separation (`SENSOR_TELEMETRY`, `MANUAL_INPUT`, `MANUAL_CORRECTION`, and isolated `SIMULATED_TELEMETRY`).
3. **Contextual In-Workout Sensor Setup**: Before the first set of an exercise when a sensor is connected, an in-context **Exercise Setup Bottom Sheet** presents body-segment placement illustrations, mounting orientation, starting posture, and an optional test repetition—without forcing a disconnected standalone calibration flow.

---

## 3. Key Features

- **Onboarding, Local Auth & Profile**: 3-page onboarding, local `PBKDF2WithHmacSHA256` account registration/login, guest mode, profile setup, unit preferences (`kg`/`lbs`), and strict per-owner data isolation.
- **Home & Workout Library**: Daily greeting, weekly training summary, active session recovery banner, 3 seeded starter plans (*Beginner Full Body*, *Upper Body Strength*, *Lower Body Foundation*), and custom workout plan creation/editing/deletion.
- **18-Exercise Catalog with Animated Demonstrations**: Searchable/filterable exercise library featuring unified CC0 `forge-motion` 3D animated WebP demonstrations, step-by-step execution cues, and dedicated sensor-placement illustrations.
- **Live Set Execution & Rep Sound Feedback**:
  - Automatic sensor repetition counting, simulated reps (debug builds), and manual `+`/`-` adjustments.
  - Sequential set unlocking, live set & workout elapsed timers, automatic rest timer, and unexpected disconnect recovery (`ConnectionLostRecoverySheet`).
  - Subtle ~120 ms offline `SoundPool` tick feedback when a repetition is newly registered (respects Android media volume and the persisted **Rep Sound** toggle in Settings, enabled by default).
- **Progress Dashboard & Exercise Analytics**:
  - Main **Progress** dashboard with `Week`, `Month`, `3 Months`, and `All Time` period filters, completed workouts, training volume, total vs. sensor-tracked reps, interactive bar charts, and exercise progress list.
  - Dedicated 3-tab **Exercise Progress** screen (**Performance**, **History**, **Notes**) with interactive **Weight Progression** line chart, **Training Volume** bar chart, sensor ROM / rep duration progression, full/partial/unclassified rep distribution, per-session set breakdown, and Room-persisted exercise notes (also accessible via `+ Note` on the workout summary screen).
- **Device Center & Debug Isolation**: Real BLE scanning/connection (`MyDeviceScreen` & `DeviceDiscoveryScreen`) in all builds; simulated device provider, developer **Hardware Diagnostics**, and raw BLE capture writer are isolated to debug builds.

---

## 4. Hardware Components & Data Flow

### Hardware Components
- **Wearable Sensor Node (`PULSE-IMU-01`)**: ESP32 + 6-axis IMU streaming 100 Hz `0x81` / `0x89` motion batches and 20-byte status packets (`0x9a500001`–`0x9a500003`) over BLE GATT.
- **Android Host Application**: Processes notifications, enforces MTU/CCCD setup, runs causal filtering and quaternion/linear motion segmentation, and persists verified measurements locally.

### System Architecture

```mermaid
flowchart TB
    UI["app (Jetpack Compose, Navigation 3, ViewModels)"]
    DS["core:designsystem (Theme, Tokens, Reusable Components)"]
    DATA["core:data (Room v9, DataStore, Repositories, BLE & Motion Engine)"]
    MODEL["core:model (Domain Models, Analytics, Exercise Catalog)"]
    HW["PULSE-IMU-01 Hardware (ESP32 + 6-Axis IMU via BLE GATT)"]

    UI --> DS
    UI --> MODEL
    UI --> DATA
    DATA --> MODEL
    HW -. "BLE GATT 100 Hz Notifications" .-> DATA
```

### Hardware-to-Mobile Data Flow

```mermaid
flowchart LR
    BLE["AndroidBleTransport\n(GATT Notify Raw Bytes)"] --> DEC["PulseImuPacketDecoder\n(0x81/0x89 + Status)"]
    DEC --> SRC["RealBleDeviceDataSource\n(Sequence & Health Tracking)"]
    SRC --> COORD["PhysicalMeasurementCoordinator\n(Placement & Motion Engine)"]
    COORD --> VM["SetExecutionViewModel\n(DeviceEventNormalizer)"]
    VM --> SOUND["SoundPoolRepSoundPlayer\n(120ms Rep Tick)"]
    VM --> ROOM["RoomWorkoutSessionRepository\n(PerformedSet + RepRecord)"]
    ROOM --> ANALYTICS["ProgressAnalytics\n(Dashboard & Exercise Detail)"]
```

---

## 5. Sensor Measurement Capabilities & Limitations

| Metric | Unit | Source / Provenance | Support & Limitations |
| --- | --- | --- | --- |
| **Repetitions (Full / Partial / Unclassified)** | count | `SENSOR_TELEMETRY`, `MANUAL_INPUT`, `MANUAL_CORRECTION`, or `SIMULATED_TELEMETRY` | `COMPLETED_UNCLASSIFIED` reps are excluded from Full/Partial % denominators; simulated data is excluded from genuine progress by default. |
| **Angular Range of Motion (ROM)** | `°` | Motion engine (`ANGULAR_QUATERNION` / `COMPOUND_PRESS_PULL`) | Never fabricated for `LINEAR_CYCLE` exercises; incompatible calibration definitions are never aggregated together. |
| **Repetition / Concentric / Eccentric Duration** | `ms` / `s` | Motion-engine rep segmentation | Never inferred from manual button taps; omitted when unavailable rather than shown as zero. |
| **Peak Acceleration** | `m/s²` | IMU accelerometer telemetry | Validated finite and non-negative. |
| **Linear Travel Distance** | `cm` | Not measured by single 6-axis IMU | `LINEAR_CYCLE` tracks rep count, tempo, and drive acceleration (`m/s²`), not cable/bar travel in cm. |

---

## 6. Supported Exercises (18 Total) & Tracking Strategies

| Strategy | Exercises Covered | Measured Sensor Signals |
| --- | --- | --- |
| **`ANGULAR_QUATERNION`** (6) | Dumbbell Bicep Curl, Dumbbell Lateral Raise, Dumbbell Shoulder Press, Preacher Curl, Leg Extension, Standing Calf Raise | Rep count, Full/Partial classification, Angular ROM (`°`), Concentric/Eccentric tempo |
| **`COMPOUND_PRESS_PULL`** (6) | Barbell Bench Press, Dumbbell Flat Press, Incline Barbell Press, Barbell Row, Romanian Deadlift, Cable Chest Fly | Rep count, Full/Partial classification, Angular excursion (`°`), Concentric/Eccentric tempo |
| **`LINEAR_CYCLE`** (5) | Barbell Back Squat, Smith Machine Squat, Leg Press, Cable Lat Pulldown, Cable Row | Rep count, Concentric/Eccentric tempo, Linear drive acceleration (`m/s²`); Angular ROM omitted |
| **Manual-Only** (1) | Cable Tricep Pushdown | Manual rep/load logging (auto-tracking disabled due to single-IMU ambiguity) |

See [docs/EXERCISE_CAPABILITY_MATRIX.md](docs/EXERCISE_CAPABILITY_MATRIX.md) for the full matrix.

---

## 7. Technology Stack & Repository Structure

- **Kotlin** `2.2.10` • **Jetpack Compose** (BOM `2025.09.00`) • **Material 3**
- **Navigation 3** (`1.2.2`) with Kotlinx Serialization (`1.9.0`)
- **Room** (`2.8.5`, schema **v9** with `MIGRATION_1_2` through `MIGRATION_8_9`) • **DataStore Preferences** (`1.3.0`)
- **Coroutines & Flow** (`1.10.2`) • **Android BLE GATT** • **Android `SoundPool`**
- **SDK Targets**: `minSdk = 24`, `targetSdk = 36`, `compileSdk = 37`, R8 minification + resource shrinking on release

| Module | Responsibility |
| --- | --- |
| `app` | Navigation 3 app shell, Compose screens & ViewModels, `SoundPool` wiring, instrumentation & unit tests |
| `core:model` | Pure-Kotlin domain models, repository contracts, `ProgressAnalytics`, `ExerciseNoteModels`, `HardwareDiagnosticsSnapshot` |
| `core:data` | Room database v9 (`1.json`–`9.json`), DAOs, DataStore preferences, `RepSoundPlayer`, BLE transport, packet decoder, motion engine |
| `core:designsystem` | PULSE colors, typography (`Plus Jakarta Sans`), buttons, top/bottom bars, loading indicators, and icons |
| `tools` | Python capture analyzer (`analyze_h2_capture.py`) for hardware packet captures |

---

## 8. Installation, Build & Debug Simulation

### Prerequisites
- Android Studio with JDK 17/21 JBR (`JAVA_HOME`)
- Android SDK (`compileSdk = 37`, `targetSdk = 36`, `minSdk = 24`)

### Build Commands
```bash
git clone https://github.com/AyaSheta13/PULSE-SmartGym.git
cd PULSE-SmartGym
./gradlew :app:assembleDebug :app:assembleRelease :app:bundleRelease
```

### Install Debug APK
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.ayasheta.pulsesmartgym/.MainActivity
```

### Bluetooth & Debug Simulation
- **Physical Device**: Open **My Device** → **Search & Connect Device** → grant Bluetooth scan/connect permissions → select `PULSE-IMU-01`.
- **Debug Simulation (Debug builds only)**: Open **My Device** → select **Demo Simulator** → **Search & Connect Device** → connect `PULSE-001`. During workouts, simulated controls emit telemetry tagged `SIMULATED_TELEMETRY` and isolated from genuine user analytics.

> Release APK (`app/build/outputs/apk/release/app-release-unsigned.apk`) and AAB (`app/build/outputs/bundle/release/app-release.aab`) are R8-minified and resource-shrunk, with simulation, developer diagnostics, and raw BLE packet capture disabled. No release keystore is committed in the repository, so release artifacts are produced unsigned unless local signing credentials are configured.

### Generating a Signed Release APK
1. Generate a local upload/release keystore outside git tracking (e.g., `pulse-release.jks` — `*.jks`, `*.keystore`, and `keystore.properties` are ignored by `.gitignore`):
   ```bash
   keytool -genkey -v -keystore pulse-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias pulse-release
   ```
2. Create a local `keystore.properties` in the project root (or set `PULSE_KEYSTORE_PATH`, `PULSE_KEYSTORE_PASSWORD`, `PULSE_KEY_ALIAS`, `PULSE_KEY_PASSWORD` environment variables):
   ```properties
   storeFile=pulse-release.jks
   storePassword=YOUR_STORE_PASSWORD
   keyAlias=pulse-release
   keyPassword=YOUR_KEY_PASSWORD
   ```
3. Build the signed Release APK:
   ```bash
   ./gradlew :app:assembleRelease
   ```
   Output: `app/build/outputs/apk/release/app-release.apk`. See [docs/APP_INSTALLATION_GUIDE.md](docs/APP_INSTALLATION_GUIDE.md).

---

## 9. Application Screenshots

> Captured from the running Android application on `Medium_Phone_API_36.0` (`emulator-5554`). Simulated telemetry states are explicitly labeled.

### Onboarding & Authentication
| Onboarding | Welcome | Log In | Sign Up |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/onboarding.png" width="180" alt="Onboarding" /> | <img src="docs/screenshots/welcome.png" width="180" alt="Welcome" /> | <img src="docs/screenshots/login.png" width="180" alt="Log In" /> | <img src="docs/screenshots/signup.png" width="180" alt="Sign Up" /> |

### Home, Workouts & Exercise Demonstrations
| Home | My Workouts | Workout Details | Exercise Library | Exercise Details (Animated) |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.png" width="165" alt="Home" /> | <img src="docs/screenshots/my_workouts.png" width="165" alt="My Workouts" /> | <img src="docs/screenshots/workout_details.png" width="165" alt="Workout Details" /> | <img src="docs/screenshots/exercise_library.png" width="165" alt="Exercise Library" /> | <img src="docs/screenshots/exercise_details.png" width="165" alt="Exercise Details" /> |

### Active Workout, Sensor Setup & Device Connection
| My Device | Sensor Setup Sheet | Active Workout Execution | Workout Summary | Rest Timer |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/my_device.png" width="165" alt="My Device" /> | <img src="docs/screenshots/sensor_setup_sheet.png" width="165" alt="Sensor Setup Bottom Sheet" /> | <img src="docs/screenshots/active_workout_execution.png" width="165" alt="Active Workout Execution" /> | <img src="docs/screenshots/workout_summary.png" width="165" alt="Workout Summary" /> | <img src="docs/screenshots/rest_timer.png" width="165" alt="Rest Timer" /> |

### Results, History, Progress, Analytics & Settings
| History | Progress Dashboard | Exercise Analytics | Exercise Notes | Profile & Settings |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/history.png" width="165" alt="History" /> | <img src="docs/screenshots/training_progress.png" width="165" alt="Progress Dashboard" /> | <img src="docs/screenshots/exercise_performance_analytics.png" width="165" alt="Individual Exercise Performance Analytics" /> | <img src="docs/screenshots/exercise_notes.png" width="165" alt="Exercise Notes" /> | <img src="docs/screenshots/profile_settings.png" width="165" alt="Profile & Settings" /> |

---

## 10. Current Testing Status

All automated JVM unit tests, Android instrumentation tests (including Room migrations `1→9` and Compose UI / BLE integration suites), and Android Lint pass on `release/final-cleanup`:

| Suite | Tests | Failed | Skipped | Status |
| --- | :---: | :---: | :---: | :---: |
| `:core:model:test` | 15 | 0 | 0 | **PASS** |
| `:core:designsystem:testDebugUnitTest` | 4 | 0 | 0 | **PASS** |
| `:core:data:testDebugUnitTest` | 64 | 0 | 0 | **PASS** |
| `:app:testDebugUnitTest` | 86 | 0 | 0 | **PASS** |
| `:core:data:connectedDebugAndroidTest` | 41 | 0 | 0 | **PASS** |
| `:app:connectedDebugAndroidTest` | 94 | 0 | 0 | **PASS** |
| **Total** | **304** | **0** | **0** | **PASS** |

- **Android Lint (`:app:lintDebug`)**, **Debug APK (`:app:assembleDebug`)**, **Release APK (`:app:assembleRelease`)**, and **Release AAB (`:app:bundleRelease`)**: **PASS**.

---

## 11. Asset Attribution & Licenses

- **3D Exercise Demonstration Animations**: Derived from [forge-motion](https://github.com/Dante3750/forge-motion) under the **CC0 1.0 Universal (Public Domain)** license.
- **Typography**: *Plus Jakarta Sans* (SIL Open Font License 1.1).
- **Android Libraries**: Jetpack Compose, Navigation 3, Room, DataStore, and Kotlin Coroutines (Apache License 2.0).

---

## 12. Known Limitations

- Physical ESP32-S3 + 6-axis IMU (`PULSE-IMU-01`) field trials remain pending hardware-team execution; hardware integration tests use deterministic raw-byte BLE transport fixtures and the debug simulator.
- See [docs/KNOWN_LIMITATIONS.md](docs/KNOWN_LIMITATIONS.md) for detailed sensor and platform notes.
