# PULSE — Hardware-to-Mobile Integration Roadmap (Revised)

**Revision:** 29 November 2026 — software-first handoff strategy  
**Repository:** https://github.com/AyaSheta13/PULSE-SmartGym  
**Stable main / P0–P12:** [`a4c631fa`](https://github.com/AyaSheta13/PULSE-SmartGym/commit/a4c631fae1eb0c0c6635589e3bd7dd240b73445a)  
**Integration branch:** `feat/hardware-integration`  
**Latest observed H2 commit:** [`16cdb632`](https://github.com/AyaSheta13/PULSE-SmartGym/commit/16cdb63274eb187b162cbe7c1dc385372ed6dfef)  
**Hardware source:** `Pulse Algo.rar` (supply to the new agent)  
**Companion handoff:** `PULSE_ANTIGRAVITY_HANDOFF.md`

> **Owner decision:** The physical ESP32 is with the hardware team, not the Android developer. Complete all Android software, algorithm integration, UI, tests, and a distributable APK first. Defer real-device H0/H2 and H6 validation until hardware-team handoff. No physical gate may be falsely passed; a missing device is not a blocker for software phases. Review and correct actual software defects before advancing. This document supersedes the original roadmap's physical-first dependencies and the repository's older conflicting gate text.

## Execution order and status

| Order | Phase | Status at this checkpoint |
|---:|---|---|
| 1 | H0-S — Firmware/source audit and baseline | Complete; H0 physical deferred |
| 2 | H1 — Real BLE protocol | Implemented; corrective work in H2 |
| 3 | H2-S — BLE hardening, capture and analyzer | Complete (follow-up GATT token, ordered input, and freshness safeguards verified) |
| 4 | H3 — Streaming motion processing and algorithm parity | Complete (corrective work & parity verified in H4) |
| 5 | H4 — Exercise profiles and calibration | Complete (software profiles, transforms, calibration workflow & Room v6 verified; physical validation deferred) |
| 6 | H5 — Measurement UI and persistence | Complete (software workout integration, live 20 Hz waveform, Room persistence & analytics verified; physical validation deferred) |
| 7 | H7 / H7.1 — Software QA, cumulative audit & distributable APK | Complete (H7.1 audit closed F01–F25; 75/75 app unit, 46/46 data unit, 14/14 model unit, 4/4 designsystem unit, 38/38 data androidTest, full app androidTest, lint & builds verified; physical validation deferred) |
| 8 | H8-A — Reviewed main merge and hardware-team handoff | Pending; owner merge approval required |
| 9 | Deferred H0-P/H2-P, then H6 — Real device and motion accuracy | Deferred until handoff |
| 10 | H8-B — Physical feedback, fixes and final validated release | Pending real evidence |

Keep the original phase identifiers for continuity; H7 and H8-A intentionally precede H6. A software candidate may be delivered and merged with explicit validation limits, not represented as a physically validated product. For each phase report software implementation, automated verification, physical communication, physical measurement accuracy, and final product readiness separately. Phase completion requires source evidence and executed tests; compilation is not a passing instrumentation test.

---

## 1. Current state and source of truth

### What is already available

| Component | Current evidence | Remaining work |
|---|---|---|
| Android P0–P12 | Merged into main; P12 report claims 206 passing tests, lint and builds. README and screenshot gallery committed. | Preserve approved app, re-run regression tests. |
| H0 | Firmware audit, compatibility matrix, fixtures and physical test guide committed. | Confirm physical flashed firmware and nRF evidence at handoff. |
| H1 | Actual PULSE IMU profile, raw packet/status decoder, typed stream and commands implemented. | Preserve profile; resolve remaining H2 software findings. |
| H2 | Corrective patch, capture writer, analyzer and diagnostics pushed at `16cdb632`. Reports claim emulator/fixture verification; no actual physical evidence. | Review/correct remaining transport defects before H3. Rebuild and run tests. |
| Hardware | Hardware team reports device completed; archive provides firmware and reference algorithms. | Confirm flashed revision and real BLE behavior after handoff. |
| Motion algorithms | Python reference, C++ core, profiles, fixtures, parity harness and tests in archive. | H3 streaming port and independent parity; H4 profiles; H5 binding. |
| Workout UI / Room | Existing manual/simulator workflow, rep counter, chart, results, history and analytics. | Connect actual motion engine without duplicate pipelines; validate persistence. |
| Physical accuracy | Archive reports simulation/host validation; no current genuine BLE/human trial evidence. | Deferred H0-P/H2-P/H6; never infer physical accuracy from fixtures. |

### Authoritative inputs

Inside the supplied archive (`Pulse Algo/`):

- `firmware/pulse_esp32_ble/pulse_esp32_ble.ino` and `firmware/pulse_esp32_ble/BLE_PROTOCOL.md`: actual BLE implementation and its wire specification.
- `firmware/esp32_gym_imu/src/imu_core.cpp`, `include/imu_core.hpp`, `firmware/tests/parity_harness.cpp`: C++ processing reference. The separate `esp32_gym_imu/src/main.cpp` is a different, Serial-oriented firmware implementation, not automatically the BLE firmware running on the pod.
- `ALGORITHM_REFERENCE.md`, `FINAL_ENGINEERING_STATUS.md`, `HARDWARE_VALIDATION.md`, `ESP32_RUNTIME_VALIDATION.md`, `FINAL_ROBUSTNESS_REPORT.md`.
- `signal_processing/`, `calibration/`, `movement/`, `repetition/`, `placement/`, `pipeline/`, `form_analysis/`, `tests/`, `datasets/`, `config/default_config.json`.

Android files to inspect first:

- `core/data/.../device/ble/AndroidBleTransport.kt`, `BleProtocolConfig.kt`, `BlePacketDecoder.kt`, `BleTransport.kt`.
- `core/data/.../device/RealBleDeviceDataSource.kt`, `DefaultDeviceRepository.kt`, `DeviceEventNormalizer.kt`, `di/PulseDataContainer.kt`.
- `core/model/.../exercise/ExerciseTrackingConfig.kt` and current device/measurement domain models.
- `app/.../feature/session/execution/SetExecutionViewModel.kt`, `SetExecutionScreen.kt`, `SetExecutionComponents.kt`.
- `app/.../feature/device/diagnostics/HardwareDiagnosticsScreen.kt`, existing device discovery/connection and calibration UI.
- `docs/HARDWARE_INTEGRATION_CONTRACT.md`, `docs/PHYSICAL_HARDWARE_TESTING_GUIDE.md`, `docs/P12_IMPLEMENTATION_REPORT.md`.

**Important:** H1 superseded the old Nordic-UART rep-summary protocol (`6e400...`, CRC-8, 50 Hz proposed) with the actual audited PULSE IMU raw protocol. Keep the old profile isolated for legacy tests only. The audited sketch is the source-defined target, not yet proof of the physical flashed version. Confirm that at deferred H0-P. Firmware source SHA-256 reported by H1/H2: `35876106eb3ff429156c740583faea57a6c0cbf019d59bcc01723ee46818ba24`.

## 2. Target architecture

**Accepted integration direction:** preserve the existing BLE firmware and perform motion processing on Android, in line with the supplied raw IMU protocol. No cloud/backend is required for the integration.

```mermaid
flowchart TD
    A[ESP32 + six-axis IMU] -->|BLE notifications| B[Android GATT transport]
    B --> C[PULSE IMU v1 data/status decoder]
    C --> D[Timestamp and sequence tracking + sensor health]
    D --> E[Calibration and placement transform]
    E --> F[Causal filtering and sensor fusion]
    F --> G[Exercise-specific streaming FSM]
    F --> H[Bounded live motion signal]
    G --> I[Rep events and validated measurement records]
    I --> J[Existing DeviceEventNormalizer / workout state]
    J --> K[Rep counter and set UI]
    H --> K
    J --> L[Room persistence]
    L --> M[Results, History and Progress]
    C --> N[Debug diagnostics / capture]
    N -. commands .-> B
    B -. CAL / RAW0 / START / STOP .-> A
```

Keep one authoritative repetition engine. Peak detection may support validation but must not independently increment the same repetition count. Reuse the existing app's workout, navigation, manual, analytics and persistence logic. Do not move calculations into Compose UI.

---

## 3. Actual BLE contract to integrate

### Device and characteristics

| Item | Source-defined value |
|---|---|
| Advertised name | `PULSE-IMU-01` |
| Service | `9a500001-b5a3-f393-e0a9-e50e24dcca9e` |
| IMU Data (READ, NOTIFY) | `9a500002-b5a3-f393-e0a9-e50e24dcca9e` |
| Control & Status (READ, WRITE, NOTIFY) | `9a500003-b5a3-f393-e0a9-e50e24dcca9e` |
| CCCD | `00002902-0000-1000-8000-00805f9b34fb` |
| Target sampling | 100 Hz, 10 ms interval |
| Requested MTU | 247 bytes |
| Byte order | Little-endian |

### IMU notification framing

Header: `flags:uint8`, `sample_count:uint8`, `seq:uint16`, `t0_us:uint32` (8 bytes). Version is the low three flag bits, expected `1`.

| Mode | Samples | Layout | Total size |
|---|---:|---|---:|
| Single | 1 | Header + six signed int16 axes | 20 bytes |
| Batch | 2–5 | Header + N × (`dt_us:uint16` + six signed int16 axes) | 36, 50, 64 or 78 bytes |

Axis order: `ax, ay, az, gx, gy, gz`. Conversion: acceleration = raw × 9.80665 / 16384 (m/s²); gyro = raw / 131 (°/s). Use actual device timestamps (microseconds), not arrival time, for integration and rep timing.

**Specification nuance:** the BLE document describes single-sample fallback below MTU 85; the sketch's `computeTargetBatchSize()` logic actually calculates how many samples fit in `MTU - 3` and can use intermediate batch sizes. Decode from flags, count and actual payload length; do not assume every MTU below 85 uses one sample. Confirm this on the physical device. MTU 23–38 → 1 sample (20 B), 39–52 → 2 (36 B), 53–66 → 3 (50 B), 67–80 → 4 (64 B), 81+ → 5 (78 B). Batch first `dt_us` is zero and later offsets strictly increase. No application CRC field is specified in this protocol; do not apply the old CRC-8 decoder to it.

Flags: bit 3 gyro bias applied; bit 4 IMU error; bit 5 saturation; bit 6 calibration in progress; bit 7 batch. Track 16-bit sequence wrap and 32-bit microsecond timestamp wrap (~71.58 min). Distinguish delayed/out-of-order frames from actual rollover and intentional counter reset/reboot. Use separate connection epochs.

### Control / status

20-byte status structure contains status flags, WHO_AM_I, I2C errors, firmware-reported dropped notifications, signed gyro bias for each axis (centidegrees/s), sample rate (centihertz), MTU, uptime. Status flags bits 0–7 respectively: IMU_OK, GYRO_CAL, CALIBRATING, CAL_MOTION_ERR, STREAMING, RAW_MODE, NON_STD_WHOAMI, SAT_SEEN. A previous GYRO_CAL flag can remain set while a new CAL fails; observe the new transition and failure flags.

| Command | Opcode | Purpose |
|---|---:|---|
| CAL | `0x01` | 1.5 s stationary gyro calibration (150 samples) |
| RST | `0x02` | Reset counters; explicitly reset Android sequence expectations |
| RAW1 | `0x03` | Raw uncompensated gyro |
| RAW0 | `0x04` | Bias-compensated gyro (default) |
| START | `0x05` | Resume IMU streaming |
| STOP | `0x06` | Pause streaming without disconnecting |

Use a serialized GATT command/descriptor/read queue and verify status changes after commands. The commands do not carry an app set ID. Do not treat write success alone as proof of device readiness. Do not subtract gyro bias twice when the GYRO_CAL_APPLIED flag is set.

---

## 4. Execution roadmap and acceptance gates

### H0-S / H0-P — Freeze baseline and verify the physical device (split gates)

**Owner:** hardware team + Android developer. **Dependency:** archive and repository for H0-S; finished device only for deferred H0-P. H0-S is complete. The physical checklist below remains mandatory at handoff.

- [ ] Record board, sensor, mounting, hardware revision, flashed firmware source/hash or version, and serial output if available. Do not reflash solely for this check.
- [ ] Confirm the actual advertised name, service, both characteristics and permissions using nRF Connect on the physical Android phone.
- [ ] Subscribe to Control & Status and IMU Data; capture initial status, stationary samples, movement samples and exact raw hex. Exercise both MTU 23 and a larger negotiated MTU where supported.
- [ ] Send CAL while stationary, check success/failure flags, then RAW0, START and STOP; confirm streaming transitions.
- [ ] Save a small anonymized real BLE capture with UUID, negotiated MTU, time, expected actions and observed values. Save device identity/firmware metadata.
- [ ] Confirm Android baseline from latest remote `main`; read `AGENTS.md`; create `feat/hardware-integration` from verified main. Keep original P12 version reproducible.

**H0-S gate (complete):** audited source, baseline, compatibility matrix and fixtures. **H0-P gate (deferred):** physical device advertises and emits correctly sized changing IMU packets in nRF Connect; firmware identity is confirmed. If not, isolate hardware/firmware before changing Android. Record failures rather than assuming which firmware is flashed.

### H1 — Implement the real protocol in Android

**Owner:** Antigravity / Android developer. **Dependency:** H0-S contract and fixtures. Implemented at `fa73e4b6`; H2-S hardening follows. H0-P is not a software dependency.

- [ ] Create an explicit PULSE IMU v1 protocol configuration and dedicated decoder for data and status. Keep the previous protocol isolated as legacy/test-only if needed; do not weaken the existing simulator or genuine-data boundary.
- [ ] Configure the production dependency container to use confirmed device UUIDs and real BLE provider; retain manual mode and separately labeled simulator. Remove the unconfigured-protocol blocker only for the confirmed profile.
- [ ] Subscribe to both characteristics sequentially, read initial status, negotiate MTU 247 with fallback, verify actual MTU and descriptor results. Handle timeout, permission denial/revocation, Bluetooth off and stale callbacks.
- [ ] Add typed `ImuSample`, packet metadata and status models with units, device timestamps and connection generation. Decode all valid batch lengths; reject invalid counts, lengths and versions, handle unsigned values and signed axes correctly.
- [ ] Add wrap-aware timestamp/sequence tracking, duplicate detection, gap tracking, reset/reconnect/reboot handling and bounded queues with visible overflow metrics. No silent notification loss.
- [ ] Add commands, GATT status acknowledgements, and truthful connection states: scanning, connecting, subscribed, streaming, calibrating, tracking-ready, fault/disconnected.
- [ ] Preserve developer-only diagnostics and replay isolation. Display raw axes, decoded units, actual Hz, MTU, flags, missing/duplicate packets, uptime, WHO_AM_I and last error. Distinguish firmware notify failures from Android-observed gaps.
- [ ] Add byte fixtures for single, batches 2–5, negative axes, status, rollover, missing frames, malformed payload, reconnect, RST and command/subscription failures. Verify against independent byte fixtures from the firmware/capture, not only an encoder written alongside the decoder.

**Software gate:** automated transport/decoder tests pass; installed application is configured to scan/select/connect to the audited profile. Actual physical connection is deferred. No dependence on rep-summary packets for raw IMU reception. Deliver an installable debug APK for H2.

### H2-S — BLE corrective hardening, capture and analyzer

**Owner:** Android developer / Antigravity. **Dependency:** H1; no physical device required. **Status:** H2 commit `16cdb632` pushed; not yet unconditionally accepted by independent reviewer.

- [ ] Review H1 corrective patch report against source and tests: reject duplicate/out-of-order/overlapping samples, account for buffer loss and stream discontinuity, isolate replay, prevent stale-generation data, separate local diagnostics reset from real RST, truthful initial status/health/freshness/calibration readiness.
- [ ] Resolve remaining queue defects identified in the handoff: operation ID must be assigned before synchronous dispatch; on ambiguous GATT operation timeout invalidate/close session rather than dispatching another indistinguishable operation; caller timeout/cancellation must remove queued operation or terminate in-flight session. Regression-test same-characteristic late callbacks and queued cancellation, not just different-characteristic mismatch.
- [ ] Check command status freshness, failed/ambiguous RST, ingress generation and ordering, and discontinuity delivery under actual slow-consumer pressure. Avoid unrelated rewrites; patch reproducible defects only. Do not allow later H3 engine to consume stale or silently missing data.
- [ ] Preserve bounded raw capture + export (`PulseCaptureWriter.kt`, `samples.csv`, `events.jsonl`, ZIP share) and `tools/analyze_h2_capture.py` with fixture tests. Verify data integrity, status/lifecycle evidence, writer overflow accounting and analyzer timestamps. Hardware captures are not required now.
- [ ] Run fresh unit, instrumentation (emulator where available), lint and builds, Python analyzer tests. Report real totals, failures and unavailable tests. Preserve installable debug APK path and checksum.
- [ ] Update roadmap, H2 corrective report/checklist and known limitations; commit/push and verify remote. Review before H3. Do not fabricate a physical test result.

**Software gate:** H2-S transport/capture code robust against identified failures; tested against fixtures and automated transport/emulator evidence. Physical communication remains deferred. Passing this gate allows H3; physical absence alone is not a blocker.

### H3 — Integrate motion-processing algorithms

**Owner:** Android developer + algorithm owner. **Dependency:** H2-S corrected typed sample pipeline and review. No physical captures required; use archive reference datasets, firmware-derived fixtures and synthetic data. Real captures are replayed later if available.

- [ ] Audit Python and C++ algorithm parity and choose implementation route: recommended Kotlin streaming port for maintainability, or reuse proven native C++ core via JNI if the audit demonstrates lower risk. Document the choice; no Python runtime or Streamlit inside production Android.
- [ ] Reproduce `datasets/parity_reference_trace.csv`, `datasets/cpp_parity_trace.csv`, `datasets/parity_expected_outputs.json` and `tests/test_python_cpp_parity.py`. Keep algorithm version and source provenance. Do not blindly import platform-specific binaries or `.pio` caches.
- [ ] Implement causal, stateful per-sample processing: calibration, coordinate transform, second-order Butterworth LPF (5 Hz at 100 Hz), adaptive complementary fusion, activity detection, optional displacement estimator and online peak detector. Use timestamp-derived dt and gap guards; reset/warm up correctly after discontinuities.
- [ ] Convert the reference FSM into a truly streaming step implementation. Python `RepetitionStateMachine.process()` resets at the beginning of its array processing; do not rerun it on every BLE batch. Preserve state across batches and avoid growing whole-session arrays.
- [ ] Reproduce calibration, filter initialization, coefficient values, thresholds and per-exercise profiles from the archive. Handle invalid, saturated and missing samples; no counting across unsafe gaps.
- [ ] Validate against reference outputs: 1,200-sample parity fixture expects 3 online peaks, 3 FSM reps, 0 incomplete attempts; compare roll/pitch, filtered values, timings and attempt boundaries with documented numerical tolerances derived from the implementation. The archive's reported Python/C++ errors are reference evidence, not automatic Android acceptance.
- [ ] Replay archive sample CSVs and synthetic sample sequences; replay genuine H2-P captures later when available; test slow/fast movements, noise, stationary periods, short interruptions, long gaps, partial attempts and changing orientation. Benchmark processing and memory in JVM/emulator now using bounded buffers, off the main thread; repeat on physical phone during H6.

**Software gate:** deterministic replay matches approved reference outputs; streaming processing survives batch boundaries, invalid data and long runs; no duplicate reps. Actual human movement thresholds remain to be validated in H6.

### H4 — Exercise profiles, placement and calibration workflow

**Owner:** algorithm owner + hardware team + Android developer. **Dependency:** H3.

- [ ] Map stable Android exercise IDs to reference profiles and validated mounting positions; do not match solely by display name or silently use a generic profile.
- [ ] Use the reference placements: forearm for curls, shoulder press and triceps extension; thigh for squat, lunge and leg extension; upper back for push-up and plank. These are candidate mappings, not proof every equipment variant works.
- [ ] Start with Bicep Curl on forearm (angular) and Squat on thigh (angular segment signal). Define and test axis alignment, initial posture, movement direction, exercise profile and repeatability with fixtures; confirm actual placement in H6. Expand only after reference/fixture validation, label physical validation pending. Map a Barbell Back Squat to a thigh-segment metric only if actual setup confirms that it is appropriate; do not call it bar travel.
- [ ] Explicitly distinguish stationary firmware gyro calibration, Android placement/orientation baseline, and exercise-specific calibration. Invalidate calibration after relevant device/mount/exercise changes or sensor faults; use real status, not a static Boolean.
- [ ] Define which reference incomplete attempts become app PARTIAL reps. Python FSM records incomplete/rejected attempts separately; reject noise, invalid duration, gaps and aborted attempts rather than counting all as partials. Agree on minimum valid movement and Full/Partial rules with algorithm owner.
- [ ] Maintain per-exercise capability matrix: measurement signal, placement, calibration requirements, expected units, confidence, status and validation evidence. Unsupported exercises remain manual; plank is isometric and must not produce fake reps.

**Software gate:** at least Bicep Curl and Squat candidate profiles have explicit placement instructions, calibration states, stable IDs and repeatable fixture-based streaming detection where reference evidence permits. Real mounting and accuracy are pending H6. Unsupported metrics and exercise variants are explicitly unavailable. No claims of whole-body form or joint angles from unobserved segments.

### H5 — Connect the algorithms to the existing application

**Owner:** Android developer. **Dependency:** H3–H4.

- [ ] Publish genuine, validated rep events into the existing repository/normalizer pipeline, using immutable session/exercise/set/connection context and unique event IDs. Reuse current `RepMeasurement` and domain model where possible.
- [ ] Define safe tracking-window start/stop: serialize commands and confirmation, reset baseline/rep engine, bind window only after fresh post-start samples, stop accepting old data immediately on Finish Set; flush or discard incomplete buffered movement according to defined policy. The firmware has no on-wire set ID, so explicitly test delayed frames and reconnect boundaries.
- [ ] Bind the existing rep gauge to real completed/partial events, with manual correction retaining separate origin. Maintain existing count caps and avoid double-counting.
- [ ] Compute validated angular ROM, duration and phase timing; peak acceleration only when gravity compensation and measurement quality are established. Linear ROM from IMU displacement is an estimate and must remain unavailable unless sufficiently validated and labeled. Use nullable values for unsupported or invalid metrics; never convert missing to zero.
- [ ] Connect Live Performance to a bounded stream of actual processed signal. Use seconds on x-axis for continuous motion, and appropriate units on y-axis. Preserve approved visual design (smooth curve/area fill), update UI at a controlled rate independently of 100 Hz processing. Preserve gaps; no synthetic waves labeled as real. If per-rep trends are retained, label them as such.
- [ ] Store measured reps through existing Room paths; retain provenance, calibration/profile identity and unit/quality metadata as needed with non-destructive migrations. Keep simulated/replayed data out of genuine history, PRs and trends.
- [ ] Verify Workout Results, Session Details, History and Progress receive actual valid data. Preserve manual load, volume, manual fallback, workout/rest timing, recovery and direct weight input. No unrelated screen redesign.
- [ ] Audit every device-related UI element: actual source, processing, binding, persistence, unsupported behavior and automated/physical evidence. Remove or hide unsupported battery/distance display if the firmware cannot provide it.

**Software gate:** raw transport fixtures and reference replay produce correct UI events, chart updates and persisted measurements in isolated test data; results survive restart. Genuine production analytics require actual hardware provenance. Physical confirmation is deferred. Automated replay data must never pollute genuine user workouts.

### H7 — Final application regression and release candidate

**Owner:** Android developer + QA. **Dependency:** H5 software acceptance. Physical validation is deferred; produce a software candidate, not a physically validated release.

- [ ] Re-run all existing P12 unit, instrumentation, migration and UI tests plus new BLE, streaming and accuracy regression tests. Run lint and Debug/Release builds. Report actual failures/skips; do not weaken tests.
- [ ] Test clean install, upgrade from P12, permissions, Bluetooth off, manual-only mode, device-assisted mode, process recreation and owner isolation. Check visual/accessibility regressions on emulator and representative viewports; defer physical phone/device checks when unavailable.
- [ ] Verify debug diagnostics/replay not exposed accidentally in production; no secrets, raw personal captures, `.pio`, caches, build junk or private signing credentials committed.
- [ ] Prepare installable signed debug APK and authorized release artifact if signing configuration exists. Record version, commit, checksum, build type and installation instructions. Do not claim unsigned release APK is installable.
- [ ] Update README with actual hardware architecture, connection/setup steps, fresh emulator/application screenshots with evidence labels and current validation scope; actual physical screenshots follow H6. Update hardware contract, testing guide, limitations and exercise capability matrix; replace proposed contract with confirmed actual protocol while preserving historical reference appropriately.

**Software gate:** clean install works on emulator/available Android target, prior Android features and new end-to-end fixture tests pass, artifact/evidence links reproducible. Produce an installable team-test APK; label physical validation pending. No public production release.

### H8-A — Main synchronization and hardware-team handoff (software candidate)

**Owner:** project lead + Android developer. **Dependency:** H7 and independent review/owner approval for merge.

- [ ] Review all hardware-integration commits, run full regression, verify no unrelated changes, push and obtain approval to merge.
- [ ] Merge verified H0–H7 software work into `main` without rewriting history. Verify remote main SHA and build/test from final main. Confirm README/gallery render, source, assets, configs and migrations available from clean clone.
- [ ] Provide installable debug/team-test APK with commit, checksum, version and download/delivery path. Do not require private signing keys or commit binaries unless authorized; tag candidate only with approval.
- [ ] Deliver firmware identity checklist, supported/candidate exercise matrix, mounting diagrams/instructions, app connection/calibration/measurement demo workflow, capture/analyzer and consolidated deferred physical checklist. Ensure the developer-only diagnostic tooling is accessible in the designated team-test build, not publicly exposed in release.
- [ ] Hardware team should install APK, connect, calibrate, select exercise, perform sets, inspect results/history and export logs. Provide issue template with phone/API, firmware hash, build SHA, placement, expected/actual behavior, screenshots, capture ZIP and reproducible steps.

**Gate:** complete software candidate and verified source available for team testing; all outstanding physical gates clearly documented. Do not label candidate as final validated release.

### H2-P — Physical Android raw-data acceptance (deferred after H8-A)

**Owner:** hardware team + mobile tester. **Dependency:** final H8-A handoff APK, deferred H0-P evidence.

- [ ] Install on real phone; grant Nearby Devices/Bluetooth and legacy location permission only where required.
- [ ] Open My Device → Physical BLE → Scan → Connect. Verify both subscriptions and initial status in Diagnostics.
- [ ] Compare stationary axes and known rotation with the H0/nRF capture. Verify axis signs, units, timestamp interval and status.
- [ ] Exercise the CAL/RAW0/START/STOP paths, reconnect, turn Bluetooth off/on, and power-cycle device. No false Connected/Tracking Ready status.
- [ ] Run 10-minute continuous streaming capture and a 30-minute soak. Record actual sample rate, P99 interval from sensor timestamps, packet gaps, device notify errors, I2C faults, app queue overflow and memory trend.
- [ ] Use the archive's bench targets as initial engineering targets: mean interval 10.0 ± 0.2 ms; P99 < 12 ms; zero dropped/overflow samples under the tested conditions. Record actual BLE arrival jitter separately; batch delivery is not 100 notifications/s.

**Gate:** real phone receives and decodes stable physical IMU data; calibration commands and flags work; diagnostics are sufficient to isolate failures. This gate does not certify rep accuracy. If loss occurs, diagnose before physical measurement acceptance and final validated release; record tolerances and any revised acceptance criteria explicitly.

### H6 — Physical movement accuracy and robustness validation

**Owner:** hardware + algorithm + QA team. **Dependency:** H8-A final software handoff APK plus deferred H0-P/H2-P physical communication acceptance.

- [ ] Prepare controlled movement trials with safe light/no loads, a fixed placement guide and human/video reference timing. Start with supported curl/squat movements, then expand the approved profiles one by one.
- [ ] Record actual and predicted full reps, partials, false positives, false negatives, per-rep timing, segment ROM and uncertainty. Reference ROM requires a suitable reference instrument or validated video method; do not compare thigh tilt to knee joint ROM or bar travel.
- [ ] Test stationary, slow, normal and fast sets, partial ROM, pauses, sensor remount, unsupported exercises, calibration failure, disconnect mid-rep/set, manual fallback, reconnect, set transitions, app recreation and device power loss.
- [ ] Proposed initial demo acceptance targets (team must approve before collecting data): 10/10 full reps in a controlled ten-rep trial, zero false reps during 60 s stationary, no double count after reconnection, no stale cross-set readings. Repeat trials across participants/speeds; report per-exercise absolute count error, precision/recall and duration/ROM errors. Agree quantitative ROM/timing tolerance with the algorithm owner based on reference instruments before validation; do not claim clinical accuracy.
- [ ] Run complete workout → finish → History → Session Details → Progress → restart app. Compare stored values to captured measurements. Record actual on-device logs and screenshots with origin labels.
- [ ] Conduct longer 30–60 minute phone/device soak, measure battery impact, queue loss, memory growth and UI responsiveness. Record actual conditions and results.

**Physical gate:** approved demo exercises pass the agreed physical criteria on the actual ESP32 and at least one real Android phone. Record failed or unsupported profiles rather than marking the whole catalog hardware-validated. Broader human-subject validation remains separate if not performed.

### H8-B — Physical feedback, correction and final validated release

**Owner:** project lead + hardware/algorithm/Android teams. **Dependency:** actual physical results from H0-P, H2-P and H6.

- [ ] Triage hardware-team evidence at the correct boundary (firmware, BLE, processing, calibration/profile, UI, persistence). Patch verified defects on a focused branch; re-run relevant software and physical regression tests. Preserve unrelated behavior.
- [ ] Tune documented profile/placement thresholds from actual evidence, keep source/algorithm version and validation records. Do not weaken criteria to hide failures; obtain approval for any explicit tolerance revision.
- [ ] Confirm approved physical gates and exercise accuracy matrix. Re-run full final QA and build from reviewed main after approved merge. Verify actual supported demo workflow, recovery, and analytics persistence.
- [ ] Finalize README, installation, evidence, release notes and known limitations. Provide authorized signed release artifact if credentials exist; otherwise report unsigned release blocker and distribute signed debug/team-test APK as appropriate. No unauthorized public publishing.
- [ ] Final report: main SHA, APK checksum, firmware hash, physical evidence, passed/failed exercise profiles, residual limitations and approval status.

**Gate:** actual real pod + real phone validation passed for documented supported scope; verified final main source and tested artifact delivered. Unvalidated profiles remain explicitly limited/manual.

---

## 5. Metric acceptance matrix

| UI / metric | Actual intended source | Required proof / limitation |
|---|---|---|
| Bluetooth indicator | GATT lifecycle + subscription | Real scan/connect/disconnect; connection alone ≠ sensor readiness |
| Calibration readiness | Firmware status + Android placement baseline | Stationary success, moving failure, remount invalidation |
| Raw axes / Hz | IMU data + sensor timestamps/status | Match nRF capture and known motion |
| Reps | Streaming exercise-specific FSM | Physical reference count; no phantom reps |
| Full/Partial | Explicit attempt classification | Distinguish valid partial from rejected/noise |
| Live waveform | Valid processed sample stream | Real motion changes signal; gaps preserved; no fabricated motion |
| Angular ROM | Validated segment orientation | Label degrees and segment scope; not arbitrary joint angle |
| Linear ROM | Validated displacement estimator or future distance sensor | IMU integration can drift; null if insufficient confidence |
| Total/phase duration | Device sample timestamps and FSM boundaries | Compare to reference timing, not phone packet-arrival timing |
| Peak acceleration | Validated gravity-compensated acceleration | Document method and units; null if unsupported |
| Load / volume | Existing user-entered load × applicable reps | Not automatically inferred from IMU |
| Battery | Not in supplied BLE status packet | Hide / unavailable until real battery telemetry is implemented |
| Distance sensor | No distance data in supplied BLE sketch/protocol | Future hardware contract and testing only if hardware actually supports it |
| Form / fatigue / ML | Additional validated algorithms | Optional after core acceptance; no fabricated scores or clinical claims |
| History / progress | Room records with genuine measurement origin | Reopen DB, verify per-exercise trends, exclude replay/simulation |

## 6. Required testing evidence and troubleshooting

| Symptom | Check first | Likely boundary to investigate |
|---|---|---|
| Device absent in nRF Connect | Power, advertising, firmware identity | Hardware / firmware |
| Visible in nRF but absent in PULSE | App permissions, provider, service filter | Android discovery |
| Connects but notifications absent | CCCDs, GATT queue, START, status flags | Subscription / firmware streaming |
| Bytes arrive but invalid packets rise | UUID dispatch, version, payload size, signedness | Protocol decoder |
| Valid raw samples but no movement signal | Sensor health, calibration, coordinate mapping, filter state | Processing |
| Signal changes but no reps | Profile/placement, FSM thresholds, active window | Detection / workout binding |
| Reps in engine but not UI | Generation, event origin, capability policy, ViewModel | Domain / UI |
| UI correct but History wrong | Save transaction, records, units, provenance | Persistence / analytics |
| Reps duplicate or cross into next set | Sequence wrap, pending callbacks, tracking epochs | Transport / lifecycle |

For each failing stage record phone model/API, firmware version, Android SHA, operation, timestamp, expected and actual outcome, raw/decoded log, and reproduction steps. Treat attribution as a diagnostic starting point, not proof of root cause.

## 7. Work allocation and dependencies

| Role | Main responsibility | Handoff |
|---|---|---|
| Hardware owner | H0/H2/H6 device setup, captures, calibration and firmware behavior | Exact firmware, BLE traces, placement guide |
| Algorithm owner | H3/H4/H6 parity, profiles, measurement definitions and thresholds | Reference outputs, profile matrix, accuracy report |
| Android owner / Antigravity | H1/H2-S/H3/H4/H5/H7 app integration, tests and APK | Reviewed code, debug builds, data-flow evidence |
| QA / project lead | Gate approval, independent physical checks, H8 merge and demonstration | Acceptance matrix, release record, blocker list |

Software-first execution: H2-S review/corrections → H3 → H4 → H5 → H7 → H8-A. Hardware team performs deferred H0-P/H2-P/H6 afterward. Physical unavailability is not a software blocker. Use reference fixtures now; only physical evidence establishes real-world accuracy. No unnecessary expansion into unsupported exercises, ML or form scoring.

## 8. Required repository deliverables

- `docs/HARDWARE_INTEGRATION_CONTRACT.md` — updated actual wire contract and confirmed firmware version.
- `docs/HARDWARE_INTEGRATION_ROADMAP.md` — this plan, updated with gate results.
- `docs/EXERCISE_CAPABILITY_MATRIX.md` — stable exercise IDs, placement, signal, metrics and evidence.
- `docs/PHYSICAL_HARDWARE_TESTING_GUIDE.md` — connection, calibration and troubleshooting.
- `docs/HARDWARE_VALIDATION_REPORT.md` — physical trials, capture summaries, actual accuracy, limitations.
- `docs/HARDWARE_INTEGRATION_REPORT.md` — architecture, modified files, test results, APK, commit SHA and gate status.
- Minimal licensed/source-attributed algorithm reference fixtures and raw BLE test fixtures (sanitized); no caches, model binaries or redundant datasets unless justified.
- Updated README, screenshots and installation guide.

### Out of scope until core gates pass

ML exercise recognition, automated form scoring, fatigue scoring, distance sensor integration not present in the wire protocol, cloud sync, new UI redesigns and hardware redesign. These are not prerequisites to showing real BLE IMU data or demonstrating validated supported reps. If subsequently required, plan them as independent enhancements with their own data/validation gates.

## 9. Immediate Antigravity instruction

Read `PULSE_ANTIGRAVITY_HANDOFF.md` and this revised roadmap completely; fetch and verify latest remote state. Continue the existing `feat/hardware-integration` branch from the H2 checkpoint, not from main or from P0. First close the targeted H2-S corrective review findings and run relevant regressions. After review approval, execute H3 against the archived reference algorithms and fixtures, then H4/H5/H7/H8-A one approved phase at a time. Do not wait for the physical device. Do not automatically merge or advance beyond an authorized phase. Update repository roadmap and reports to reflect this revised sequence, including removal of any stale physical-first dependency text.

### Status reporting template (update after every gate)

| Gate | Current status | Evidence / next action |
|---|---|---|
| H0-S audit | Complete | `docs/H0_FIRMWARE_AUDIT.md`, `docs/H0_VALIDATION_REPORT.md` |
| H1 protocol | Implemented | `docs/H1_IMPLEMENTATION_REPORT.md`, H1 commit `fa73e4b6` |
| H2-S hardening | **Software Complete — Ready for H3 — Physical Validation Deferred** | `docs/H1_CORRECTIVE_PATCH_REPORT.md`, `docs/H2_PHYSICAL_VALIDATION_REPORT.md` |
| H3 algorithm parity | Pending | Next after H2-S corrections/review |
| H4 profiles/calibration | Pending | Fixture-based calibration/placement acceptance |
| H5 UI/persistence | Pending | End-to-end raw fixture → metrics → Room |
| H7 candidate | Complete | Full software regression, installable APK |
| H8-A handoff/main | Verified (Pre-Merge) | Software, Device UI, Squat E2E, Visual QA & APK verified; awaiting independent merge approval |
| H0-P firmware/nRF | Deferred | Hardware team verifies exact flashed firmware |
| H2-P physical raw | Deferred | Real phone capture and soak |
| H6 physical accuracy | Deferred | Controlled human trials with reference |
| H8-B final validation | Pending | Physical feedback, fixes, approval |

**Software definition of done:** application has fully implemented sensor-to-workout processing against the audited firmware, deterministic parity and end-to-end tests, honest measurement provenance, robust failure recovery, a verified installable APK and documented hardware-team handoff. Physical absence does not prevent this gate.

**Final validated-product definition of done:** real pod and real Android phone pass H0-P/H2-P/H6, supported movement accuracy and stored measurements are verified, feedback corrections are complete, and final reviewed main matches delivered artifact. Unsupported measurements remain unavailable.

**Evidence boundary:** revised from the original supplied roadmap and GitHub H0–H2 reports/source excerpts. The hardware team's device is unavailable; no physical BLE capture, test run, build, fresh Figma inspection or APK verification was performed by the handoff author. H2 agent-reported results are not independent execution. Exact flashed firmware and real-world placement/accuracy remain pending. Treat GitHub head as a snapshot; fetch again before implementation.
