# H4 Exercise Parity Report

## 1. H3 Reference Parity Preserved (1,200-Sample Trace)

- `H3MotionEngineParityAndRobustnessTest.butterworthCoefficients_matchFirmwareHeaderWithin1e12`: PASS
- `H3MotionEngineParityAndRobustnessTest.full1200SampleTrace_matchesReferenceJsonAndCppTrace`: PASS
  - `online_peaks = 3`, `fsm_reps = 3`, `fsm_incomplete = 0`
  - `maeAx..maeGz = 0.000000`, `maxFilterErr = 0.000001`, `maeRoll = 0.000003°`, `maePitch = 0.000001°`, `maxAngleErr = 0.000031°`, `activeMismatches = 0`, `fsmMismatches = 0`
- `H3MotionEngineParityAndRobustnessTest.performanceBenchmark_10000SamplesAt100Hz_withinLatencyBudget`: PASS (`meanUs = 2.260 us`, `p99Us = 8.500 us`, `maxUs = 2296.300 us`)

## 2. H4 Exercise-Specific & FSM Corrective Parity

- `H4ProfileCalibrationAndFsmTest.squatAndCurlProfiles_matchAuditedReferenceParameters`: PASS (verifies corrected Squat `directionUp = false`, `enterExcursionDeg = 10°`, `minValidRomDeg = 45°`, `targetRomMinDeg = 62°`, `targetRomIdealDeg = 75°`, `minRepDurationSec = 0.80s`, `maxRepDurationSec = 12.0s`, `outboundIsConcentric = false`).
- `H4ProfileCalibrationAndFsmTest.bicepCurlAndSquat_fullPartialIncompleteAndPhaseSemantics`: PASS (verifies `FULL` vs `PARTIAL` classification and opposite concentric/eccentric ordering between Bicep Curl and Squat).
- `H4ProfileCalibrationAndFsmTest.fsmEdgeCases_maxDurationOnReturnSampleAndIsometricRejected`: PASS
- `H4ProfileCalibrationAndFsmTest.midRepUnsafeSamples_invalidateAttemptAndResetFilterState`: PASS

## 3. Host Tooling Limitation

- `pytest` and MinGW `g++` remain absent on this Windows host, so live Python/C++ subprocess re-execution did not run; parity is verified against the archived `cpp_parity_trace.csv` and `parity_expected_outputs.json` fixtures.
