# H3 Corrective Patch Report (Executed in H4)

## 1. Exercise Profile Discrepancies Fixed
- **Squat (`ex_back_squat` -> `SQUAT_THIGH_CANDIDATE`):**
  - Replaced inherited Bicep Curl thresholds with exact `Pulse Algo/repetition/exercise_profiles.py` Squat values:
    - `directionUp`: `true` -> `false` (downward thigh pitch excursion)
    - `outboundIsConcentric`: `true` -> `false` (descending = eccentric, ascending = concentric)
    - `enterExcursionDeg`: `14f` -> `10f`
    - `minValidRomDeg`: `55f` -> `45f`
    - `targetRomMinDeg`: `80f` -> `62f`
    - `targetRomIdealDeg`: `75f`
    - `returnExcursionDeg`: `14f` -> `10f`
    - `reversalHysteresisDeg`: `10f` -> `7f`
    - `exitApexMarginDeg`: `8f` -> `6f`
    - `minStartRateDps`: `10f` -> `8f`
    - `topRateThreshDps`: `15f`
    - `minRepDurationSec`: `0.70f` -> `0.80f`
    - `maxRepDurationSec`: `9.0f` -> `12.0f`
    - `maxHealthyGyroDps`: `260f` -> `180f`
    - `peakProminenceDeg`: `45f` -> `32f`
    - `peakMinDistanceSec`: `0.80f` -> `0.90f`
    - `peakHeightThresholdDeg`: `42f`
- `ExerciseMotionProfile.REFERENCE_DEFAULT` was preserved unchanged so H3 C++ parity remains reproducible.

## 2. Measurement Quality & Signal Isolation Fixes
- Moved `saturated` (both `sample.quality.saturated` and physical bounds `|a| > 38.5 m/s^2`, `|g| > 495 deg/s`) and `non-finite` / `imuError` / `calibrating` / `rawMode` checks **before** `BiquadButterworthLpf` and `AdaptiveComplementaryFilter`.
- On unsafe samples, `PulseMotionProcessingEngine` invalidates any active FSM attempt, resets the signal pipeline (`resetSignalPipelineOnGap`), increments `rejectedSamples`, and records `MeasurementEligibility` + `lastRejectionReason`.

## 3. Repetition FSM & Phase Semantics Fixes
- In `StreamingRepetitionFsm` (`PHASE_2`), `(timestampSec - repStartT) > profile.maxRepDurationSec` is now checked **before** return-to-baseline completion.
- Isometric/non-repetitive profiles (`!isRepetitivelyTrackable || isIsometric`) are blocked in `START`.
- `concentricDurationMs` and `eccentricDurationMs` now respect `profile.outboundIsConcentric` (measured between algorithm detection boundaries).

## 4. Engine Concurrency & Reliable Event Delivery
- `PulseMotionPipelineAdapter` now serializes all lifecycle and sample-processing operations on a single `Dispatchers.Default.limitedParallelism(1)` context with explicit `windowId` and `connectionGeneration` guards.
- Completed reps are delivered via an unlimited `Channel<MeasurementEngineEvent.RepCompleted>` (`repCompletedEvents`) so slow UI collectors cannot drop completed repetitions.
