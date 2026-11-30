# PULSE Smart Gym — Hardware Team Handoff Guide

**Branch:** `feat/hardware-integration`  
**Target Firmware:** `pulse_esp32_ble.ino` (`PULSE-IMU-01`, SHA-256 `35876106eb3ff429156c740583faea57a6c0cbf019d59bcc01723ee46818ba24`)  
**Supported Physical Exercises (H7 Software Candidate):**
1. `ex_bicep_curl` — Forearm placement (`bicep_curl_forearm` v2)
2. `ex_back_squat` — Thigh placement (`squat_thigh` v2)

---

## 1. What Is Ready in Software
- Real BLE GATT transport (`9a500001/2/3-b5a3-f393-e0a9-e50e24dcca9e`), MTU 247 negotiation, CCCD subscription, and atomic session/token invalidation.
- Streaming motion processing engine (`PulseMotionProcessingEngine`) with causal filtering, sensor fusion, and repetition FSM.
- Guided calibration workflow (`CalibrationRepository`, Room v7) with firmware signature, profile, placement, and mounting orientation compatibility checks.
- Live 20 Hz IMU pitch chart, rep classification (`FULL` / `PARTIAL`), and Room v7 provenance persistence.
- Debuggable **Hardware Diagnostics** screen (`HardwareDiagnosticsScreen`) with live link/status inspection, raw packet capture, and clipboard export.

## 2. What the Hardware Team Needs to Validate (Deferred H0-P / H2-P / H6)
1. **H0-P:** Confirm flashed firmware matches audited `pulse_esp32_ble.ino` UUIDs, packet framing (`0x81` / `0x89`), status flags, and `whoAmI` byte.
2. **H2-P:** Verify BLE scan, connect, MTU 247, `CAL` / `RAW0` / `START` / `STOP` command transitions, and 10–30 min stream stability.
3. **H6:** Run human-trial accuracy validation for `ex_bicep_curl` (forearm) and `ex_back_squat` (thigh) against video/goniometer ground truth.
4. Report any protocol or accuracy discrepancies using `docs/HARDWARE_ISSUE_REPORT_TEMPLATE.md`.

See `docs/PHYSICAL_HARDWARE_TESTING_GUIDE.md` and `docs/H8_A_APK_DELIVERY_REPORT.md` for installation and step-by-step test procedures.

## 3. H8-A Pre-Merge Verification Summary
- Removed all simulator-only text leaks from `REAL_BLE` paths in `DeviceDiscoveryScreen` and `MyDeviceScreen`, and moved the `IMU Calibration & Placement` CTA into the connected physical branch.
- Verified reactive Squat (`ex_back_squat`) calibration-to-workout E2E, runtime `TrackingPaused` recovery while BLE stays `CONNECTED`, reactive calibration readiness, and `Dyn. Accel Residual` labeling consistency.
