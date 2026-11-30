# H3 Algorithm Source Audit

## 1. Audited Source Archive

- **Archive:** `Pulse Algo.rar` (extracted to `C:\Users\Ayash\Downloads\Pulse Algo`)
- **Primary Firmware C++ Reference:**
  - `firmware/esp32_gym_imu/include/imu_config.hpp`
  - `firmware/esp32_gym_imu/include/imu_core.hpp`
  - `firmware/esp32_gym_imu/src/imu_core.cpp`
- **Parity Harness & Config:**
  - `firmware/tests/parity_harness.cpp`
  - `config/default_config.json`
  - `tests/test_python_cpp_parity.py`
- **Reference Parity Fixtures (copied into `core/data/src/test/resources/motion_fixtures/`):**
  - `parity_reference_trace.csv` (1,200 samples at 100 Hz, columns `timestamp,ax,ay,az,gx,gy,gz`)
  - `cpp_parity_trace.csv` (1,200 rows, columns `idx,timestamp,ax_filt,ay_filt,az_filt,gx_filt,gy_filt,gz_filt,roll_deg,pitch_deg,adaptive_alpha,is_active,fsm_phase,rep_count`)
  - `parity_expected_outputs.json`

## 2. Verified Constants & Parameters

| Parameter | Source Value (`imu_config.hpp` / `parity_harness.cpp` / `imu_core.hpp`) |
| --- | --- |
| Gravity (`kGravityMps2`) | `9.80665` m/s^2 |
| Nominal Sampling Rate | `100.0` Hz (`dt = 0.01` s) |
| Butterworth LPF Cutoff | `5.0` Hz, 2nd-order causal Direct Form II Transposed |
| `kButterB0`, `kButterB1`, `kButterB2` | `0.02008336556421123562`, `0.04016673112842247124`, `0.02008336556421123562` |
| `kButterA1`, `kButterA2` | `-1.56101807580071816339`, `0.64135153805756317524` |
| `kButterZi0`, `kButterZi1` | `0.97991663443578876438`, `-0.62126817249335193962` |
| `AdaptiveComplementaryFilter` | `alphaBase = 0.96`, `alphaMax = 0.996`, `dynScale = 0.65` |
| Saturation Guards | `kAccelSaturationMps2 = 38.5`, `kGyroSaturationDps = 495.0` |
| `ActivityDetector` | `samplingHz = 100` |
| `OnlinePeakDetector` | `prominence = 45.0`, `minDistanceSec = 0.80`, `minHeight = -1e9`, `directionUp = true` |
| `ExerciseThresholdConfig` defaults | `enterExcursionDeg = 14.0`, `minValidRomDeg = 65.0`, `targetRomMinDeg = 90.0`, `returnExcursionDeg = 14.0`, `reversalHysteresisDeg = 10.0`, `exitApexMarginDeg = 8.0`, `minStartRateDps = 10.0`, `minRepDurationSec = 0.70`, `maxRepDurationSec = 9.0`, `maxHealthyGyroDps = 260.0` |
| Reference Parity Targets (`parity_expected_outputs.json`) | `n_samples = 1200`, `gyro_bias = [1.803639, -1.116832, 0.900524]`, `final_pitch_deg = -68.478109`, `final_roll_deg = 72.107385`, `online_peaks = 3`, `fsm_reps = 3`, `fsm_incomplete = 0` |

## 3. Host Tooling Audit

- Python `pytest` is not installed on this host (`No module named pytest` on Python 3.13.7).
- `C:\msys64\ucrt64\bin\g++.exe` is not installed on this host.
- Therefore, parity is verified directly against the archived C++ reference outputs (`cpp_parity_trace.csv` and `parity_expected_outputs.json`) produced by the firmware team.
