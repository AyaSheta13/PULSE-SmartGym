# H2 Consolidated Deferred Physical Validation Checklist

**Purpose:** Single actionable checklist for the hardware team to execute deferred physical **H0** and **H2 (Gates B, C, D)** tests once the physical `PULSE-IMU-01` ESP32 pod and Android phone are tested together.

---

## Phase 1 — Deferred H0 (nRF Connect Verification)
- [ ] Record ESP32 board model, IMU sensor model, mounting orientation, and flashed firmware source/hash.
- [ ] Verify `PULSE-IMU-01` advertises in **nRF Connect**, connects, and exposes service `9a500001-b5a3-f393-e0a9-e50e24dcca9e` with `9a500002` (`READ|NOTIFY`) and `9a500003` (`READ|WRITE|NOTIFY`).
- [ ] Read initial `9a500003` (20B) and record `WHO_AM_I` and `status_flags`.
- [ ] Enable notifications on both characteristics; capture stationary + movement hex at MTU 23 (20B) and MTU 247 (78B).
- [ ] Verify `CAL` (`0x01`), `RAW0` (`0x04`), `RAW1` (`0x03`), `STOP` (`0x06`), `START` (`0x05`), `RST` (`0x02`).
- [ ] **Disconnect nRF Connect** before opening PULSE.

## Phase 2 — H2 Gate B: Physical BLE Communication in PULSE
- [ ] Install the latest Debug APK (`app-debug.apk`).
- [ ] Grant Bluetooth / Nearby Devices permissions.
- [ ] Open **Profile → My Device → Physical BLE → Scan → Connect to `PULSE-IMU-01`**.
- [ ] Open **Hardware Diagnostics (Dev)**: verify `Connection State = CONNECTED`, `Ctrl=OK | IMU=OK`, `Init=true`, `Healthy=true`, negotiated MTU, and `WHO_AM_I`.
- [ ] Verify **My Device** shows `"Raw IMU Telemetry Only (Auto-Tracking Disabled in H2)"` (not Auto-Tracking Ready).

## Phase 3 — H2 Gate C: Physical Data Integrity & Commands
- [ ] **Stationary:** Verify accel magnitude ~`9.81 m/s²`, gravity axis matches physical orientation, gyro near `0 °/s` after `CAL`.
- [ ] **Axis Orientation (+/-):** Rotate pod through +X/-X, +Y/-Y, +Z/-Z; verify signs and units (`m/s²`, `°/s`) without axis swapping.
- [ ] **Commands:** Test `CAL` stationary (`CALIBRATED`), `CAL` while moving (`MOTION_REJECTED`), `RAW1` → `RAW0`, `STOP` → `START`, `RST`.
- [ ] **Recovery:** Test disconnect/reconnect, Bluetooth off/on, pod power-cycle, out-of-range, activity rotation, background/foreground, and force-close.

## Phase 4 — H2 Gate D: Continuous Streaming & Soak
- [ ] Tap **Start Capture**, run **10-minute continuous streaming capture**, tap **Stop Capture**, and **Export Capture (.zip)**.
- [ ] Run **30-minute physical streaming soak** and export capture / copy diagnostics report.
- [ ] Run `python tools/analyze_h2_capture.py <extracted_capture_dir> --source-label physical_capture` and verify against targets:
  - Target rate: `100 Hz`
  - Mean sensor interval: `10.0 ± 0.2 ms`
  - P99 sensor interval: `< 12 ms`
  - Zero unexpected packet/sample loss, zero Android queue overflow, zero capture writer overflow.

## Artifacts to Return
1. Screenshots of My Device + Hardware Diagnostics (connected, calibrated, streaming, capture recording).
2. Exported `.zip` captures (`samples.csv` + `events.jsonl`) and `analyze_h2_capture.py` JSON output.
3. Any observed failure logs or deviations from acceptance targets.
