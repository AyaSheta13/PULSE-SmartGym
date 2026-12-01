# PULSE V2 — Real Data Evaluation

## 1. Availability of Raw Physical Hardware Captures
- No raw physical BLE IMU capture log from `PULSE-IMU-01` was included in the repository or provided in this session.
- Accordingly, no fabricated physical-trial rep counts or hardware accuracy claims are made in this report.

## 2. Observed Issue & Mathematical Diagnosis
- Prior hardware-connected screenshots showed healthy `~100.2 Hz` IMU streaming during a physical Bicep Curl trial while the V1 automatic rep count remained `0`.
- Root cause identified in `AdaptiveComplementaryFilter.step()` and `StreamingRepetitionFsm`:
  1. Euler pitch clamping (`thetaSafe = pitchDeg.coerceIn(-80°, 80°)`) and `[-90°, +90°]` folding near vertical hanging-arm starting postures.
  2. Strict positive-`PITCH_DEG` gating rejecting negative or roll-axis excursions caused by mounting offsets.

## 3. Physical Hardware Evaluation Protocol (Ready for Hardware Team — V2.1)
1. **Preflight & BLE Link**: Connect `PULSE-IMU-01` via **My Device** → verify `IMU_OK`, `STREAMING`, and `~100 Hz` sample rate.
2. **Guided 3-Step Setup (Workout-Locked)**:
   - Open **Dumbbell Bicep Curl** (`ex_bicep_curl`) → tap **Guided Sensor Setup** (exercise selector is locked to Dumbbell Bicep Curl).
   - **Step 1 (`Attach Sensor`)**: Strap `PULSE-IMU-01` to the **Forearm** following the placement diagram.
   - **Step 2 (`Hold Still`)**: Keep forearm vertical and stationary for baseline gyro bias & gravity capture (`calibrating` → `gyroCal`). Note: runtime readiness remains `CalibrationRequired` until Step 3 passes.
   - **Step 3 (`Motion Check`)**: Perform **1 full practice curl** (`≥ 55°` excursion, confidence `≥ 0.45`).
     - If `Motion Check` flags reversed direction (`invertedMotionDetected`), select the matching orientation (`Upside Down`, `Face Down`, `Rotate Right`, `Rotate Left`) and retry Step 2/3.
     - Only after Step 3 succeeds is runtime placement committed for workout tracking.
3. **Physical Set Trial**:
   - Start Set 1 → perform **5–10 controlled Dumbbell Bicep Curls** (mix of full ROM `≥ 85°` and deliberate partial ROM `55°–80°`).
   - Verify live `Forearm Excursion (°)` waveform, live rep counter increments without app/screen recreation, and `FULL`/`PARTIAL` classification.
   - Finish set and inspect **Results** & **Session Details** for persisted `QUATERNION_EXCURSION_DEG` (`V2_QUATERNION_ANGULAR` / `ANGULAR_QUATERNION`) provenance.
4. **Capture & Reporting**:
   - If any rep is missed or misclassified on physical hardware, export the **Hardware Diagnostics** raw capture (`tools/analyze_h2_capture.py` compatible) and attach it with the actual `MountingOrientation` used on the forearm.
