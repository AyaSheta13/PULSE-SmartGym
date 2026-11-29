# PULSE Smart Gym — Known Limitations

1. **Physical ESP32 BLE Hardware Validation Deferred (H0 / H2 / H6)**:
   - `BleProtocolConfig.pulseImuV1Config()` (`9a500001/2/3`) is configured in `PulseDataContainer` against the audited `pulse_esp32_ble.ino` firmware source (SHA-256 `35876106eb3ff429156c740583faea57a6c0cbf019d59bcc01723ee46818ba24`).
   - Physical over-the-air GATT discovery, notifications, command transitions, and 10-min/30-min H2 soak testing are deferred until hardware team handoff (`docs/H2_EXECUTION_CHECKLIST.md`).
   - `pulse_esp32_ble.ino` does **not** support battery telemetry (`0x180F`) or distance/ToF sensor values. H3 implements the pure-Kotlin streaming motion-processing engine (`PulseMotionProcessingEngine`) with reference parity verified in software, while automatic SetExecution/Room workout wiring remains deferred to H4–H5 and physical accuracy trials to H6.
   - Host parity note: `pytest` and MinGW `g++` are not installed on the current Windows host, so H3 parity was verified against the archived `cpp_parity_trace.csv` and `parity_expected_outputs.json` outputs.
2. **Release Signing Credentials Not Configured**:
   - `app-release-unsigned.apk` and `app-release.aab` require signing with an authorized production keystore outside the repository.
3. **Local-Only Authentication**:
   - Accounts and sessions are stored locally in Room/DataStore (salted SHA-256); there is no cloud sync or remote password recovery backend.
4. **Live Performance Waveform Scope**:
   - `LivePerformanceWaveformCard` plots **per-repetition summary telemetry** (`Linear ROM cm`, `Angular ROM °`, `Peak Accel m/s²`, or `Rep Duration s`) rather than a continuous 50 Hz raw IMU waveform.
5. **Accessibility Walkthrough**:
   - Verified via Compose semantics and `1.3x` font-scale instrumentation tests; an interactive TalkBack audio walkthrough on a physical device was not performed.
