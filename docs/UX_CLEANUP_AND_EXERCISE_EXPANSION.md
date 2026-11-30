# PULSE Smart Gym — Production UX Cleanup, Calibration Redesign & Scalable Exercise Expansion

## 1. Removed / Hidden Dev & Prototype Elements from Production Flow
- **My Device (`MyDeviceScreen.kt`, `PulseNavigationEntryProvider.kt`):**
  - Removed `Developer Hardware Diagnostics` entry card from the normal production `MyDevice` flow (`showDeveloperDiagnostics = false`).
  - Hid `Demo Simulator` vs `Physical BLE` provider toggle chips and `"Want to preview without hardware? Enter Device Simulation →"` from normal `REAL_BLE` user flow.
  - Replaced technical/prototype labels: `"Connected (BLE GATT)"` → `"Connected"`, `"Hardware Status (Prototype Demo Data)"` → `"Device Status (Demo)"`, `"Connected • Sensor Readiness Pending"` → `"Calibration Needed"`, `"Stationary Gyro Calibrated"` → `"Calibrated"`, `"IMU Calibration & Placement"` → `"Sensor Calibration"`.
- **Device Discovery (`DeviceDiscoveryScreen.kt`, `DeviceViewModel.kt`):**
  - Added permission/Bluetooth preflight guard in `DeviceViewModel.startScan()` and `DeviceDiscoveryScreen` `LaunchedEffect` so missing permissions or disabled Bluetooth route directly to `PERMISSION_OR_BLUETOOTH_BLOCKED` instead of triggering a false `"Connection Failed"` screen.
  - Replaced `"BLE GATT Connection"`, `"Calibrated (RAW0)"`, `"* Simulated failure scenario for prototype demonstration"`, and `"SIM_TIMEOUT_0x18"` with plain user-facing copy and specific timeout/GATT/permission recovery actions.
- **Calibration (`CalibrationWorkflowScreen.kt`, `CalibrationWorkflowViewModel.kt`):**
  - Removed `"Candidate profiles only — physical exercise accuracy pending H6 hardware-team trials."`, raw enum names (`IDENTITY`, `FLIPPED_180_Z`, `ROTATED_90_Z_CW`, `PITCH_DEG`, `CALIBRATED`), and technical metrics (`Gravity Norm`, `Pitch/Roll` degrees) from normal user steps.
  - Fixed `StatusRow` / `InfoBlock` width constraints to eliminate vertical letter-by-letter text wrapping.
- **Set Execution & Readiness (`PhysicalMeasurementCoordinator.kt`, `SetExecutionViewModel.kt`):**
  - Simplified `modeLabel` (`Auto-Tracking`, `Auto-Tracking (Demo)`, `Manual · Calibration Needed`, `Manual`) and readiness messages (`"Checking sensor health..."`, `"Calibrate your sensor..."`, `"Waiting for live sensor stream..."`).
  - Added a live-motion zero-rep hint when live waveform points arrive (`>= 25`) with `0` reps counted.

## 2. Redesigned 6-Step Calibration Flow
1. **Step 1 — Choose Exercise (`CHOOSE_EXERCISE`):** Separates Auto-Tracked Exercises (Ready & Beta) from Manual-Only Exercises, with clear manual-mode fallback and compact sensor connection banner if disconnected.
2. **Step 2 — Mount Sensor (`MOUNT_SENSOR`):** Full-width structured placement blocks (*Where to Strap*, *Position*, *Starting Posture*, *Tip*).
3. **Step 3 — Choose Orientation (`CHOOSE_ORIENTATION`):** Plain-language selectable cards (`Default`, `Upside Down`, `Face Down`, `Rotate Right`, `Rotate Left`).
4. **Step 4 — Calibrate Sensor (`FIRMWARE_CALIBRATION`):** Simplified zeroing command with clear `Ready` / `Calibrating...` / `Calibrated` / `Failed — Retry` states.
5. **Step 5 — Baseline Capture (`BASELINE_CAPTURE`):** Plain `"Hold still in your starting exercise position"` instruction with live sample progress.
6. **Step 6 — Summary (`CALIBRATION_SUMMARY`):** Shows Status, Exercise, Placement, Orientation, and clear CTAs (*Start Workout*, *Recalibrate*, *Back to Device*).

## 3. Motion Families & Engine Improvements
- **Motion Families (`ExerciseMotionFamily`):** `ELBOW_FLEXION`, `SQUAT_KNEE_HIP_FLEXION`, `SHOULDER_RAISE`, `PRESS`, `HIP_HINGE`, `ROW_PULL`, `ISOLATION_AND_CALF`.
- **Support Levels (`ExerciseSupportLevel`):** `AUTO_TRACKING_READY`, `AUTO_TRACKING_CANDIDATE`, `MANUAL_ONLY`.
- **Engine (`StreamingRepetitionFsm.kt`):**
  - Stationary noise-floor estimation (`noiseFloorDeg`) and adaptive start-threshold gating.
  - Rolling dynamic range estimation (`dynamicRangeEstimateDeg`).
  - Apex pause tolerance (`maxPauseToleranceSec`) to support controlled isometric holds without premature rep abort.
  - Sustained inverted-motion detection (`invertedMotionSamples`) to flag reversed sensor orientation.
  - Per-repetition confidence scoring (`0.0f..1.0f`) combining ROM completeness, angular rate clarity, return-to-baseline accuracy, and duration sanity.

## 4. Full 18-Exercise Support Matrix

| Exercise ID | Exercise Name | Support Level | Motion Family | Placement | UI Mode | Required Future Work |
|---|---|---|---|---|---|---|
| `ex_bicep_curl` | Dumbbell Bicep Curl | `AUTO_TRACKING_READY` | `ELBOW_FLEXION` | Forearm | Auto | Physical human trials (`H6`) |
| `ex_back_squat` | Barbell Back Squat | `AUTO_TRACKING_READY` | `SQUAT_KNEE_HIP_FLEXION` | Thigh | Auto | Physical human trials (`H6`) |
| `ex_db_preacher_curl` | DB Preacher Curl | `AUTO_TRACKING_CANDIDATE` | `ELBOW_FLEXION` | Forearm | Candidate (Beta) | Tune preacher bench ROM thresholds |
| `ex_smith_squat` | Smith Squat | `AUTO_TRACKING_CANDIDATE` | `SQUAT_KNEE_HIP_FLEXION` | Thigh | Candidate (Beta) | Guided bar path trials |
| `ex_leg_press` | Leg Press | `AUTO_TRACKING_CANDIDATE` | `SQUAT_KNEE_HIP_FLEXION` | Thigh | Candidate (Beta) | Sled angle baseline trials |
| `ex_lateral_raise` | Dumbbell Lateral Raise | `AUTO_TRACKING_CANDIDATE` | `SHOULDER_RAISE` | Upper Arm | Candidate (Beta) | Upper-arm abduction ROM trials |
| `ex_db_shoulder_press` | DB Shoulder Press | `AUTO_TRACKING_CANDIDATE` | `PRESS` | Upper Arm | Candidate (Beta) | Overhead press ROM & lock-out trials |
| `ex_bench_press` | Barbell Bench Press | `AUTO_TRACKING_CANDIDATE` | `PRESS` | Upper Arm | Candidate (Beta) | Horizontal bench press ROM trials |
| `ex_db_flat_press` | DB Flat Press | `AUTO_TRACKING_CANDIDATE` | `PRESS` | Upper Arm | Candidate (Beta) | Horizontal dumbbell press trials |
| `ex_db_incline_press` | DB Incline Press | `AUTO_TRACKING_CANDIDATE` | `PRESS` | Upper Arm | Candidate (Beta) | Incline bench angle trials |
| `ex_romanian_deadlift` | Romanian Deadlift | `AUTO_TRACKING_CANDIDATE` | `HIP_HINGE` | Upper Back | Candidate (Beta) | Torso hinge strap trials |
| `ex_barbell_row` | Bent-Over Barbell Row | `AUTO_TRACKING_CANDIDATE` | `ROW_PULL` | Upper Arm | Candidate (Beta) | Row pull excursion trials |
| `ex_cable_row` | Cable Row | `MANUAL_ONLY` | `ROW_PULL` | — | Manual | Multi-sensor / cable travel sensing |
| `ex_lat_pulldown` | Lat Pulldown | `MANUAL_ONLY` | `ROW_PULL` | — | Manual | Dual-sensor / cable travel sensing |
| `ex_tricep_pushdown` | Cable Tricep Pushdown | `MANUAL_ONLY` | `ISOLATION_AND_CALF` | — | Manual | Cable pushdown kinematic study |
| `ex_cable_fly` | Cable Fly | `MANUAL_ONLY` | `ISOLATION_AND_CALF` | — | Manual | Multi-plane fly kinematic study |
| `ex_leg_extension` | Leg Extension | `MANUAL_ONLY` | `ISOLATION_AND_CALF` | — | Manual | Requires shin (`SHANK`) IMU |
| `ex_calf_raise` | Standing Calf Raises | `MANUAL_ONLY` | `ISOLATION_AND_CALF` | — | Manual | Requires foot/shank IMU |

## 5. Remaining Limitations
- Physical ESP32 hardware validation (`H0-P` / `H2-P` / `H6`) remains deferred until hardware-team trials.
- `AUTO_TRACKING_CANDIDATE` family profiles are verified in software and await real human sensor trials for threshold fine-tuning.
