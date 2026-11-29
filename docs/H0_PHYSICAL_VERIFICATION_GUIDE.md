# H0 Physical BLE Verification Guide (nRF Connect)

This step-by-step guide lets the hardware team verify the flashed `PULSE-IMU-01` ESP32 device using an Android phone and **nRF Connect for Mobile**—no BLE coding required.

---

## Pre-Check: Record Hardware & Firmware Identity (Check 1)
1. Record in `docs/H0_VALIDATION_REPORT.md` (or a test log):
   - ESP32 board model (e.g., ESP32 DevKit 38-pin USB-C), IMU module (e.g., GY-521 MPU6050), mounting orientation, and flashed firmware source/commit/build date.
2. Connect USB Serial (`115200` baud) if available and verify `[BLE] Advertising as 'PULSE-IMU-01'` and `[IMU] MPU6050 ready`.

## Step-by-Step nRF Connect Verification (Checks 2–18)

1. **Power On (Check 2)**: Power on the ESP32 pod. Verify the built-in LED blinks slowly (`500 ms` = advertising). *Fast `150 ms` blink indicates an IMU I2C error.*
2. **Scan (Check 3–4)**: Open **nRF Connect** → **SCANNER** tab → tap **SCAN**. Confirm **`PULSE-IMU-01`** appears.
3. **Connect (Check 5)**: Tap **CONNECT** next to `PULSE-IMU-01`. Verify LED turns **solid ON**.
4. **Verify Service & Characteristics (Check 6)**: Confirm Primary Service `9a500001-b5a3-f393-e0a9-e50e24dcca9e` contains:
   - `9a500002-b5a3-f393-e0a9-e50e24dcca9e` (`READ`, `NOTIFY`) — IMU Data
   - `9a500003-b5a3-f393-e0a9-e50e24dcca9e` (`READ`, `WRITE`, `NOTIFY`) — Control & Status
5. **Read Initial Control & Status (Check 7)**: Tap the **Read (↓)** icon on `9a500003-...`. Capture the **20-byte** hex value (byte 0 = `status_flags`, byte 1 = `who_am_i`, e.g., `0x68`).
6. **Enable Notifications on Both Characteristics (Check 8)**: Tap the **Enable Notifications (↓↓↓)** icon on **both** `9a500003-...` and `9a500002-...`.
7. **Capture Stationary IMU Readings (Check 9)**: Leave the pod flat and still for 5 seconds. Verify `9a500002-...` notifications arrive and `az` (~`0x4000` = `16384`) reflects ~`+1g`. Save raw hex.
8. **Capture Movement Readings (Check 10)**: Rotate and lift the pod. Verify `ax/ay/az/gx/gy/gz` bytes change in real time. Save raw hex.
9. **Compare Default MTU 23 vs Negotiated MTU (Check 11)**:
   - Valid IMU packet lengths are **exactly** `20` (1 sample), `36` (2 samples), `50` (3 samples), `64` (4 samples), or `78` bytes (5 samples) per `computeTargetBatchSize()`:
     - MTU `23–38` → `1` sample (**20 bytes**, `flags` bit 7 = `0`)
     - MTU `39–52` → `2` samples (**36 bytes**, `flags` bit 7 = `1`)
     - MTU `53–66` → `3` samples (**50 bytes**, `flags` bit 7 = `1`)
     - MTU `67–80` → `4` samples (**64 bytes**, `flags` bit 7 = `1`)
     - MTU `81+` → `5` samples (**78 bytes**, `flags` bit 7 = `1`)
   - Open top-right menu `⋮` → **Request MTU** → enter **`247`** → **OK**. Verify notifications expand to **78 bytes** (`flags` bit 7 = `1`, `sample_count = 5`, ~20 notifications/sec).
10. **Stationary Calibration `CAL` (Check 12)**: Keep pod completely still. Tap **Write (↑)** on `9a500003-...`, choose **BYTE** `01` (or **TEXT** `CAL`) → **SEND**. Verify `status_flags` bit 2 (`CALIBRATING`, `0x04`) turns `1` for ~1.5s, then bit 1 (`GYRO_CAL`, `0x02`) turns `1` and bit 3 (`CAL_MOTION_ERR`, `0x08`) stays `0`. *(Note: if a prior calibration succeeded, `GYRO_CAL` may stay `1` even if a new `CAL` attempt is rejected by `CAL_MOTION_ERR`.)*
11. **Compensated Mode `RAW0` (Check 13)**: Write `04` (or text `RAW0`) to `9a500003-...`. Verify `9a500002-...` header byte 0 has bit 3 (`0x08`, `GYRO_CAL_APPLIED`) set and stationary gyro counts are near `0`.
12. **Streaming `START` / `STOP` / Restart (Checks 14–16)**:
    - Write `06` (or `STOP`) to `9a500003-...`: `9a500002-...` notifications pause while BLE stays connected and `9a500003-...` status bit 4 (`STREAMING`) clears.
    - Write `05` (or `START`) to `9a500003-...`: `9a500002-...` notifications resume immediately.
13. **Disconnect & Reconnect (Check 17)**: Tap **DISCONNECT**, wait 2s, tap **CONNECT** again, re-enable notifications, verify streaming resumes.
14. **Export Logs (Check 18)**: In nRF Connect, swipe right to open **LOG** → tap **Save** / **Share** and archive the anonymized capture + raw hex under `docs/captures/h0/` (outside test fixtures).

## Quick Failure Diagnosis
- **Not visible in Scan**: Check battery/USB power and LED blink; if LED is off, check power; if not `PULSE-IMU-01`, wrong firmware is flashed.
- **Fast LED blink (150 ms)**: IMU I2C wiring/address `0x68` fault (`SDA=GPIO21`, `SCL=GPIO22`).
- **20-byte packets stay 20B after `Request MTU 247`**: Phone/BLE stack kept MTU < 36 or MTU request failed; check `negotiated_mtu` in `9a500003-...` bytes 14–15.
