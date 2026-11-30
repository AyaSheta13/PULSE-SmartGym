# H3 Reference Parity Report

## 1. Parity Verification Scope

- **Reference Inputs:** `core/data/src/test/resources/motion_fixtures/parity_reference_trace.csv` (1,200 samples @ 100 Hz)
- **Reference C++ Trace:** `core/data/src/test/resources/motion_fixtures/cpp_parity_trace.csv` (1,200 rows)
- **Reference Summary:** `core/data/src/test/resources/motion_fixtures/parity_expected_outputs.json`
- **Verification Test:** `H3MotionEngineParityAndRobustnessTest.butterworthCoefficients_matchFirmwareHeaderWithin1e12` & `H3MotionEngineParityAndRobustnessTest.full1200SampleTrace_matchesReferenceJsonAndCppTrace`

## 2. Observed Parity Metrics (1,200-Sample Reference Trace)

| Metric | Expected (`parity_expected_outputs.json` / `cpp_parity_trace.csv`) | Observed (Kotlin `PulseMotionProcessingEngine`) | Status |
| --- | --- | --- | --- |
| Butterworth `b0, b1, b2, a1, a2, zi0, zi1` | `imu_config.hpp` constants | Within `1e-12` | PASS |
| Stationary Gyro Bias (first 150 samples) | `[1.803639, -1.116832, 0.900524]` deg/s | Within `1e-4` deg/s | PASS |
| Filtered 6-Axis MAE (`ax..gz`) | `cpp_parity_trace.csv` | `0.000000` (all 6 axes) | PASS |
| Max Filtered 6-Axis Error | `< 5e-3` | `0.000001` | PASS |
| Roll / Pitch MAE | `cpp_parity_trace.csv` | `0.000003` deg / `0.000001` deg | PASS |
| Max Roll / Pitch Error | `< 5e-3` deg | `0.000031` deg | PASS |
| Adaptive Alpha MAE | `cpp_parity_trace.csv` | `0.000000` | PASS |
| Final Pitch / Roll | `-68.478109` / `72.107385` deg | Within `1e-2` deg | PASS |
| Activity Mismatches | `0` across 1,200 samples | `0` | PASS |
| FSM Phase Mismatches | `0` across 1,200 samples | `0` | PASS |
| Online Peaks | `3` | `3` | PASS |
| FSM Completed Reps / Incomplete | `3` / `0` | `3` / `0` | PASS |

## 3. Host Parity Tooling Note

- Python `pytest` and MinGW `g++` are not installed on this Windows host, so live Python/C++ subprocess re-execution did not run; parity was verified directly against the archived C++ reference outputs (`cpp_parity_trace.csv` and `parity_expected_outputs.json`).
