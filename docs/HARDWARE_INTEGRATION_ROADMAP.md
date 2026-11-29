# PULSE — Hardware-to-Mobile Integration Roadmap

**Baseline:** P0–P12 Android implementation, merged into `main`  
**Next milestone:** H0–H8 — Physical integration, measurement validation and final delivery  
**Repository:** https://github.com/AyaSheta13/PULSE-SmartGym  
**Reviewed Android baseline:** [`a4c631f`](https://github.com/AyaSheta13/PULSE-SmartGym/commit/a4c631fae1eb0c0c6635589e3bd7dd240b73445a)  
**Hardware source:** `Pulse Algo.rar`, supplied by the hardware team  
**Roadmap date:** 2026-11-29

> **الهدف:** ربط الجهاز الذي انتهى الفريق من تنفيذه بتطبيق Android الموجود، واستقبال قراءات السينسور الحقيقية، وتشغيل خوارزميات العد والقياسات داخل التطبيق، ثم اختبار دورة التمرين كاملة على الموبايل. لا نعيد تصميم الجهاز أو التطبيق من البداية. نبدأ بإثبات الاتصال والقراءات الخام، ثم ننتقل للقياسات والاختبار الفعلي. كل مرحلة لها اختبار قبول مستقل.

---

## 1. Current state and source of truth

### What is already available

| Component | Current evidence | Remaining work |
|---|---|---|
| Android P0–P12 | Latest reviewed main includes P11/P12, README and application implementation. P12 report records 206 passing tests and release builds. | Re-run baseline and regression tests during integration. |
| Android BLE transport | GATT connection, MTU request, subscription, diagnostics, validation and existing rep-event pipeline. | Adapt to actual PULSE IMU profile and verify real phone communication. |
| Hardware | Team reports device implementation finished. BLE sketch and protocol provided. | Confirm exact flashed firmware, physical device and actual advertisement. |
| Motion algorithms | Python reference, C++ core, profiles, fixtures, parity harness and tests provided. | Integrate streaming implementation into Android, validate on real data. |
| Workout UI and Room | Existing counter, chart, manual fallback, results, history and analytics. | Connect actual measurements and verify end-to-end persistence. |
| Physical accuracy | Archive reports simulation/host C++ parity; bench and human validation pending in those reports. | Collect current physical evidence rather than assume accuracy. |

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

**Important:** The Android contract currently describes a proposed rep-summary protocol (`6e400...`, CRC-8, optional 50 Hz data). This is not the actual IMU protocol. Do not simply switch on `isProtocolConfirmed` or change UUIDs while retaining the incompatible decoder. The roadmap assumes the supplied BLE sketch is the intended deployed firmware; H0 must confirm that.

## 2. Target architecture

**Proposed decision:** preserve the working BLE firmware and perform motion processing on Android, in line with the supplied raw IMU protocol. Confirm this at H0. No cloud/backend is required for the integration.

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
| Batch | 2–5 | Header + N × (`dt_us:uint16` + six signed int16 axes) | 36–78 bytes |

Axis order: `ax, ay, az, gx, gy, gz`. Conversion: acceleration = raw × 9.80665 / 16384 (m/s²); gyro = raw / 131 (°/s). Use actual device timestamps (microseconds), not arrival time, for integration and rep timing.

**Specification nuance:** the BLE document describes single-sample fallback below MTU 85; the sketch's `computeBatchTarget` logic actually calculates how many samples fit in `MTU - 3` and can use intermediate batch sizes. Decode from flags, count and actual payload length; do not assume every MTU below 85 uses one sample. Confirm this on the physical device. No CRC field is specified in this protocol; do not apply the old CRC-8 decoder to it.

Flags: bit 3 gyro bias applied; bit 4 IMU error; bit 5 saturation; bit 6 calibration in progress; bit 7 batch. Track 16-bit sequence wrap and 32-bit microsecond timestamp wrap (~71.58 min). Distinguish delayed/out-of-order frames from actual rollover and intentional counter reset/reboot. Use separate connection epochs.

### Control / status

20-byte status structure contains status flags, WHO_AM_I, I2C errors, firmware-reported dropped notifications, signed gyro bias for each axis (centidegrees/s), sample rate (centihertz), MTU, uptime. Status flags: IMU_OK, GYRO_CAL, CALIBRATING, CAL_MOTION_ERR, STREAMING, RAW_MODE, NON_STD_WHOAMI, SAT_SEEN.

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

### H0 — Freeze baseline and verify the physical device

**Owner:** hardware team + Android developer. **Dependency:** finished device available.

- [ ] Record board, sensor, mounting, hardware revision, flashed firmware source/hash or version, and serial output if available. Do not reflash solely for this check.
- [ ] Confirm the actual advertised name, service, both characteristics and permissions using nRF Connect on the physical Android phone.
- [ ] Subscribe to Control & Status and IMU Data; capture initial status, stationary samples, movement samples and exact raw hex. Exercise both MTU 23 and a larger negotiated MTU where supported.
- [ ] Send CAL while stationary, check success/failure flags, then RAW0, START and STOP; confirm streaming transitions.
- [ ] Save a small anonymized real BLE capture with UUID, negotiated MTU, time, expected actions and observed values. Save device identity/firmware metadata.
- [ ] Confirm Android baseline from latest remote `main`; read `AGENTS.md`; create `feat/hardware-integration` from verified main. Keep original P12 version reproducible.

**Gate:** physical device advertises and emits correctly sized changing IMU packets in nRF Connect; firmware identity is confirmed. If not, isolate hardware/firmware before changing Android. Record failures rather than assuming which firmware is flashed.

### H1 — Implement the real protocol in Android

**Owner:** Antigravity / Android developer. **Dependency:** H0 contract and fixtures. Can begin implementation against source while H0 evidence is collected, but cannot mark physical acceptance before H0 passes.

- [ ] Create an explicit PULSE IMU v1 protocol configuration and dedicated decoder for data and status. Keep the previous protocol isolated as legacy/test-only if needed; do not weaken the existing simulator or genuine-data boundary.
- [ ] Configure the production dependency container to use confirmed device UUIDs and real BLE provider; retain manual mode and separately labeled simulator. Remove the unconfigured-protocol blocker only for the confirmed profile.
- [ ] Subscribe to both characteristics sequentially, read initial status, negotiate MTU 247 with fallback, verify actual MTU and descriptor results. Handle timeout, permission denial/revocation, Bluetooth off and stale callbacks.
- [ ] Add typed `ImuSample`, packet metadata and status models with units, device timestamps and connection generation. Decode all valid batch lengths; reject invalid counts, lengths and versions, handle unsigned values and signed axes correctly.
- [ ] Add wrap-aware timestamp/sequence tracking, duplicate detection, gap tracking, reset/reconnect/reboot handling and bounded queues with visible overflow metrics. No silent notification loss.
- [ ] Add commands, GATT status acknowledgements, and truthful connection states: scanning, connecting, subscribed, streaming, calibrating, tracking-ready, fault/disconnected.
- [ ] Preserve developer-only diagnostics and replay isolation. Display raw axes, decoded units, actual Hz, MTU, flags, missing/duplicate packets, uptime, WHO_AM_I and last error. Distinguish firmware notify failures from Android-observed gaps.
- [ ] Add byte fixtures for single, batches 2–5, negative axes, status, rollover, missing frames, malformed payload, reconnect, RST and command/subscription failures. Verify against independent byte fixtures from the firmware/capture, not only an encoder written alongside the decoder.

**Gate:** automated transport/decoder tests pass; production APK can scan, select and connect to the actual profile. No dependence on rep-summary packets for raw IMU reception. Deliver an installable debug APK for H2.

### H2 — Physical Android raw-data acceptance

**Owner:** hardware team + mobile tester. **Dependency:** H1 debug APK.

- [ ] Install on real phone; grant Nearby Devices/Bluetooth and legacy location permission only where required.
- [ ] Open My Device → Physical BLE → Scan → Connect. Verify both subscriptions and initial status in Diagnostics.
- [ ] Compare stationary axes and known rotation with the H0/nRF capture. Verify axis signs, units, timestamp interval and status.
- [ ] Exercise the CAL/RAW0/START/STOP paths, reconnect, turn Bluetooth off/on, and power-cycle device. No false Connected/Tracking Ready status.
- [ ] Run 10-minute continuous streaming capture and a 30-minute soak. Record actual sample rate, P99 interval from sensor timestamps, packet gaps, device notify errors, I2C faults, app queue overflow and memory trend.
- [ ] Use the archive's bench targets as initial engineering targets: mean interval 10.0 ± 0.2 ms; P99 < 12 ms; zero dropped/overflow samples under the tested conditions. Record actual BLE arrival jitter separately; batch delivery is not 100 notifications/s.

**Gate:** real phone receives and decodes stable physical IMU data; calibration commands and flags work; diagnostics are sufficient to isolate failures. This gate does not certify rep accuracy. If loss occurs, diagnose before H3; record tolerances and any revised acceptance criteria explicitly.

### H3 — Integrate motion-processing algorithms

**Owner:** Android developer + algorithm owner. **Dependency:** H1 typed sample pipeline; use H2 captures for real replay.

- [ ] Audit Python and C++ algorithm parity and choose implementation route: recommended Kotlin streaming port for maintainability, or reuse proven native C++ core via JNI if the audit demonstrates lower risk. Document the choice; no Python runtime or Streamlit inside production Android.
- [ ] Reproduce `datasets/parity_reference_trace.csv`, `datasets/cpp_parity_trace.csv`, `datasets/parity_expected_outputs.json` and `tests/test_python_cpp_parity.py`. Keep algorithm version and source provenance. Do not blindly import platform-specific binaries or `.pio` caches.
- [ ] Implement causal, stateful per-sample processing: calibration, coordinate transform, second-order Butterworth LPF (5 Hz at 100 Hz), adaptive complementary fusion, activity detection, optional displacement estimator and online peak detector. Use timestamp-derived dt and gap guards; reset/warm up correctly after discontinuities.
- [ ] Convert the reference FSM into a truly streaming step implementation. Python `RepetitionStateMachine.process()` resets at the beginning of its array processing; do not rerun it on every BLE batch. Preserve state across batches and avoid growing whole-session arrays.
- [ ] Reproduce calibration, filter initialization, coefficient values, thresholds and per-exercise profiles from the archive. Handle invalid, saturated and missing samples; no counting across unsafe gaps.
- [ ] Validate against reference outputs: 1,200-sample parity fixture expects 3 online peaks, 3 FSM reps, 0 incomplete attempts; compare roll/pitch, filtered values, timings and attempt boundaries with documented numerical tolerances derived from the implementation. The archive's reported Python/C++ errors are reference evidence, not automatic Android acceptance.
- [ ] Replay synthetic sample CSVs and H2 captured data; test slow/fast movements, noise, stationary periods, short interruptions, long gaps, partial attempts and changing orientation. Benchmark processing and memory on phone using bounded buffers, off the main thread.

**Gate:** deterministic replay matches approved reference outputs; streaming processing survives batch boundaries, invalid data and long runs; no duplicate reps. Actual human movement thresholds remain to be validated in H6.

### H4 — Exercise profiles, placement and calibration workflow

**Owner:** algorithm owner + hardware team + Android developer. **Dependency:** H3.

- [ ] Map stable Android exercise IDs to reference profiles and validated mounting positions; do not match solely by display name or silently use a generic profile.
- [ ] Use the reference placements: forearm for curls, shoulder press and triceps extension; thigh for squat, lunge and leg extension; upper back for push-up and plank. These are candidate mappings, not proof every equipment variant works.
- [ ] Start with Bicep Curl on forearm (angular) and Squat on thigh (angular segment signal). Confirm axis alignment, initial posture, movement direction, exercise profile and repeatability. Expand only after reference validation. Map a Barbell Back Squat to a thigh-segment metric only if actual setup confirms that it is appropriate; do not call it bar travel.
- [ ] Explicitly distinguish stationary firmware gyro calibration, Android placement/orientation baseline, and exercise-specific calibration. Invalidate calibration after relevant device/mount/exercise changes or sensor faults; use real status, not a static Boolean.
- [ ] Define which reference incomplete attempts become app PARTIAL reps. Python FSM records incomplete/rejected attempts separately; reject noise, invalid duration, gaps and aborted attempts rather than counting all as partials. Agree on minimum valid movement and Full/Partial rules with algorithm owner.
- [ ] Maintain per-exercise capability matrix: measurement signal, placement, calibration requirements, expected units, confidence, status and validation evidence. Unsupported exercises remain manual; plank is isometric and must not produce fake reps.

**Gate:** at least one selected angular exercise has verified placement/calibration and repeatable streaming detection. Unsupported metrics and exercise variants are explicitly unavailable. No claims of whole-body form or joint angles from unobserved segments.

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

**Gate:** raw transport fixtures and physical replay produce correct UI events, chart updates and persisted measurements; results survive restart and are visible in genuine analytics only when sourced from actual hardware. Automated replay data must never pollute genuine user workouts.

### H6 — Physical movement accuracy and robustness validation

**Owner:** hardware + algorithm + QA team. **Dependency:** H5 test build.

- [ ] Prepare controlled movement trials with safe light/no loads, a fixed placement guide and human/video reference timing. Start with supported curl/squat movements, then expand the approved profiles one by one.
- [ ] Record actual and predicted full reps, partials, false positives, false negatives, per-rep timing, segment ROM and uncertainty. Reference ROM requires a suitable reference instrument or validated video method; do not compare thigh tilt to knee joint ROM or bar travel.
- [ ] Test stationary, slow, normal and fast sets, partial ROM, pauses, sensor remount, unsupported exercises, calibration failure, disconnect mid-rep/set, manual fallback, reconnect, set transitions, app recreation and device power loss.
- [ ] Proposed initial demo acceptance targets (team must approve before collecting data): 10/10 full reps in a controlled ten-rep trial, zero false reps during 60 s stationary, no double count after reconnection, no stale cross-set readings. Repeat trials across participants/speeds; report per-exercise absolute count error, precision/recall and duration/ROM errors. Agree quantitative ROM/timing tolerance with the algorithm owner based on reference instruments before validation; do not claim clinical accuracy.
- [ ] Run complete workout → finish → History → Session Details → Progress → restart app. Compare stored values to captured measurements. Record actual on-device logs and screenshots with origin labels.
- [ ] Conduct longer 30–60 minute phone/device soak, measure battery impact, queue loss, memory growth and UI responsiveness. Record actual conditions and results.

**Gate:** approved demo exercises pass the agreed physical criteria on the actual ESP32 and at least one real Android phone. Record failed or unsupported profiles rather than marking the whole catalog hardware-validated. Broader human-subject validation remains separate if not performed.

### H7 — Final application regression and release candidate

**Owner:** Android developer + QA. **Dependency:** H6 physical acceptance or documented release blockers.

- [ ] Re-run all existing P12 unit, instrumentation, migration and UI tests plus new BLE, streaming and accuracy regression tests. Run lint and Debug/Release builds. Report actual failures/skips; do not weaken tests.
- [ ] Test clean install, upgrade from P12, permissions, Bluetooth off, manual-only mode, device-assisted mode, process recreation and owner isolation. Check visual/accessibility regressions on real phone and representative viewports.
- [ ] Verify debug diagnostics/replay not exposed accidentally in production; no secrets, raw personal captures, `.pio`, caches, build junk or private signing credentials committed.
- [ ] Prepare installable signed debug APK and authorized release artifact if signing configuration exists. Record version, commit, checksum, build type and installation instructions. Do not claim unsigned release APK is installable.
- [ ] Update README with actual hardware architecture, connection/setup steps, screenshots from real device and current validation scope. Update hardware contract, testing guide, limitations and exercise capability matrix; replace proposed contract with confirmed actual protocol while preserving historical reference appropriately.

**Gate:** clean install works, prior Android features pass, approved physical tests pass, and artifact/evidence links are reproducible. Do not publish or claim final release if physical blockers remain.

### H8 — Merge, handoff and demonstration

**Owner:** project lead + team. **Dependency:** H7 and review approval.

- [ ] Review branch diff and actual evidence; push `feat/hardware-integration`; obtain independent review and project-lead approval before merge.
- [ ] Merge verified changes into main without rewriting history. Verify remote main SHA and build/test from final main. Confirm README/gallery render and all code/config/assets required by another developer are present.
- [ ] Tag the approved integration release and attach APK if authorized. Maintain known limitations and physical validation coverage.
- [ ] Prepare demonstration checklist: power pod → open app → connect → calibrate → choose supported exercise → Start Set → perform reps → chart/counter update → Finish Set → results/history; demonstrate safe manual fallback.
- [ ] Handoff firmware source/version, Android commit, reference algorithm versions, wiring/placement documentation supplied by hardware team, validation evidence and troubleshooting guide.

**Gate:** evaluator can install and demonstrate the confirmed hardware/software workflow without needing previous chat history. If a gate is blocked, publish accurate status and retain previous stable main until authorized.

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
| Android owner / Antigravity | H1/H3/H5/H7 app integration, tests and APK | Reviewed code, debug builds, data-flow evidence |
| QA / project lead | Gate approval, independent physical checks, H8 merge and demonstration | Acceptance matrix, release record, blocker list |

Parallelize H0 capture, H1 decoder preparation and H3 reference audit. Do not block BLE connectivity testing on completing ML or form analysis. Do not optimize or expand unsupported exercises before first physical end-to-end proof.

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

> Start H0/H1 from the latest verified main. Read the actual `Pulse Algo.rar` BLE specification and sketch, inspect the current Android implementation, and replace the incompatible proposed profile with the confirmed raw IMU profile. Build a typed data/status decoder and real BLE transport integration with test fixtures. Preserve all P12 features. Deliver a debug APK and exact physical phone testing instructions for H2. Do not claim physical success without hardware evidence. Do not start implementing new ML or redesigning UI. After H2 passes, proceed with H3–H8 in order, recording acceptance evidence at each gate. Do not merge until the project lead approves verified work.

### Status reporting template (update after every gate)

> **Revised Execution Order (Physical Hardware Unavailable to Android Team):**  
> Because the physical ESP32 `PULSE-IMU-01` device is currently with the hardware team, software implementation proceeds in full before physical handoff:  
> 1. H0 — Firmware & Hardware Software Audit (**Software Complete**, Physical Deferred)  
> 2. H1 — Real BLE Protocol Implementation (**Software Complete**)  
> 3. H2 — BLE Corrective Hardening & Testing Infrastructure (**Software Complete — Ready for H3 — Physical Validation Deferred**)  
> 4. H3 — Motion Processing & Measurement Algorithm Integration  
> 5. H4 — Exercise Profiles & Calibration Workflows  
> 6. H5 — Workout UI, Live Performance, Persistence & Analytics Integration  
> 7. H7 — Full Application Regression, Stabilization & APK Preparation  
> 8. H8-A — Main Branch Synchronization & Hardware Team Handoff  
> 9. Deferred Physical H0/H2 Checks & H6 — Real Hardware Communication & Accuracy Validation  
> 10. H8-B — Physical Feedback Fixes & Final Validated Release

| Gate | Status | Evidence | Blocker / next action |
|---|---|---|---|
| H0 Firmware identity + nRF proof | **Software Audit Complete — Physical Deferred** | `docs/H0_FIRMWARE_AUDIT.md`, `docs/H0_VALIDATION_REPORT.md` | Deferred to hardware team handoff (`docs/H2_EXECUTION_CHECKLIST.md`) |
| H1 Android actual protocol | **Software Complete (Hardened in H2)** | `docs/H1_IMPLEMENTATION_REPORT.md`, `docs/H1_CORRECTIVE_PATCH_REPORT.md` | Proceed to H3 after review |
| H2 Real phone raw data | **Software Complete — Physical Deferred** | `docs/H2_STREAM_PERFORMANCE_REPORT.md`, `docs/H2_PHYSICAL_VALIDATION_REPORT.md` | Physical Gates B/C/D deferred to hardware team handoff |
| H3 Algorithm parity | Pending | — | Streaming implementation |
| H4 Profiles/calibration | Pending | — | Validate supported placements |
| H5 UI/persistence | Pending | — | Wire real events and chart |
| H6 Physical accuracy | Pending | — | Controlled human trials |
| H7 Release candidate | Pending | — | Regression and build |
| H8 Main + final handoff | Pending | — | Review and approval |

**Definition of done:** a real pod connects to a real Android phone using the confirmed BLE firmware, streams valid data, passes calibration, counts validated supported exercises, updates the waveform with measured data, stores records correctly and survives documented failure scenarios. Unsupported measurements remain unavailable and the final main branch contains the verified release source.

**Evidence boundary:** This roadmap is based on direct inspection of the archive's BLE specification, firmware code, algorithm references, profiles and engineering reports, and the previously verified Android main code/report. No APK was built, physical device tested, or algorithm tests rerun while preparing this roadmap. All H gates are pending verification, not claims that the hardware team's completed device is defective. Proposed engineering choices and demo thresholds require team approval. The archive contains two firmware implementations; the actual flashed version is a required confirmation.
