# PULSE Smart Gym — Known Limitations

1. **Physical ESP32 BLE Hardware Validation Deferred (H0 / H2 / H6)**:
   - `BleProtocolConfig.pulseImuV1Config()` (`9a500001/2/3`) is configured in `PulseDataContainer` against the audited `pulse_esp32_ble.ino` firmware source (SHA-256 `35876106eb3ff429156c740583faea57a6c0cbf019d59bcc01723ee46818ba24`).
   - Physical over-the-air GATT discovery, notifications, command transitions, and 10-min/30-min H2 soak testing are deferred until hardware team handoff (`docs/H2_EXECUTION_CHECKLIST.md`).
   - `pulse_esp32_ble.ino` does **not** support battery telemetry (`0x180F`) or distance/ToF sensor values. H7 completes H5 corrective hardening, Room v7 measurement provenance, Curl + Squat E2E verification, full regression, and team-test APK preparation for `ex_bicep_curl` and `ex_back_squat`, while H6 physical human-trial accuracy validation remains deferred until hardware-team handoff.
   - `peakAccelerationMetersPerSecondSquared` in `DeviceRepEvent` / `RepRecordEntity` records the dynamic acceleration residual magnitude (`metricDefinition = "pitch_deg_dynamic_accel_residual"`).
   - `ex_db_shoulder_press` (`vertical_disp_cm`), `ex_tricep_pushdown`, `ex_leg_extension`, `ex_smith_squat`, and other unmapped exercises remain `MANUAL_ONLY` on physical hardware until vertical displacement estimation and physical validation are completed.
   - Host parity note: `pytest` and MinGW `g++` are not installed on the current Windows host, so H3 parity was verified against the archived `cpp_parity_trace.csv` and `parity_expected_outputs.json` outputs.
2. **Release Signing Credentials Not Configured**:
   - `app-release-unsigned.apk` and `app-release.aab` require signing with an authorized production keystore outside the repository.
3. **Local-Only Authentication**:
   - Accounts and sessions are stored locally in Room/DataStore using salted `PBKDF2WithHmacSHA256` (`PasswordHasher.kt`); there is no cloud sync or remote password recovery backend.
4. **Live Performance Waveform Scope**:
   - `LivePerformanceWaveformCard` supports **live 20 Hz IMU time-series rendering** (with `null` gap breaks across discontinuities and connection loss) during active `GENUINE` physical sets, and falls back to **per-repetition summary telemetry** (`Linear ROM cm`, `Angular ROM °`, `Peak Accel m/s²`, or `Rep Duration s`) for Demo/legacy/manual-fallback sets.
5. **Accessibility Walkthrough**:
   - Verified via Compose semantics and `1.3x` font-scale instrumentation tests; an interactive TalkBack audio walkthrough on a physical device was not performed.
6. **H8-A Pre-Merge Scope**:
   - Physical ESP32 validation (`H0-P` / `H2-P` / `H6`) remains deferred until hardware-team handoff; automatic physical tracking remains intentionally scoped to `ex_bicep_curl` and `ex_back_squat`.
