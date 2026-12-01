# PULSE V2 — Real Data Evaluation

## 1. Availability of Raw Physical Hardware Captures
- No raw physical BLE IMU capture log from `PULSE-IMU-01` was included in the repository or provided in this session.
- Accordingly, no fabricated physical-trial rep counts or hardware accuracy claims are made in this report.

## 2. Observed Issue & Mathematical Diagnosis
- Prior hardware-connected screenshots showed healthy `~100.2 Hz` IMU streaming during a physical Bicep Curl trial while the V1 automatic rep count remained `0`.
- Root cause identified in `AdaptiveComplementaryFilter.step()` and `StreamingRepetitionFsm`:
  1. Euler pitch clamping (`thetaSafe = pitchDeg.coerceIn(-80°, 80°)`) and `[-90°, +90°]` folding near vertical hanging-arm starting postures.
  2. Strict positive-`PITCH_DEG` gating rejecting negative or roll-axis excursions caused by mounting offsets.

## 3. Physical Hardware Evaluation Protocol (Ready for Hardware Team)
1. Connect `PULSE-IMU-01` via **My Device** -> verify `IMU_OK`, `STREAMING`, and `~100 Hz` rate.
2. Start a **Dumbbell Bicep Curl** set -> tap **Guided Sensor Setup** -> complete the 3-step setup (`Attach Sensor` -> `Hold Still` -> `Motion Check` with 1 practice rep).
3. If `Motion Check` reports reversed direction, select the matching orientation (`Upside Down`, `Face Down`, `Rotate Right`, `Rotate Left`) and retry.
4. Perform 5–10 controlled reps and verify live `Forearm Excursion (°)` waveform, rep count, `FULL`/`PARTIAL` classification, and persisted `QUATERNION_EXCURSION_DEG` provenance.
