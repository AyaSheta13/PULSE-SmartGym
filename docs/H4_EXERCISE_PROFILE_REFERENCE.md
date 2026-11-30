# H4 Exercise Profile Reference

## 1. Bicep Curl (`ex_bicep_curl` -> `bicep_curl_forearm` v2)
- **Source:** `Pulse Algo/repetition/exercise_profiles.py` -> `"Bicep Curl"`
- **Placement:** Forearm (`SensorPlacement.FOREARM`)
- **Signal:** `fused_pitch_deg`, `directionUp = true`, `outboundIsConcentric = true`
- **Thresholds:** `enterExcursionDeg = 14.0`, `minValidRomDeg = 65.0`, `targetRomMinDeg = 90.0`, `targetRomIdealDeg = 115.0`, `returnExcursionDeg = 14.0`, `reversalHysteresisDeg = 10.0`, `exitApexMarginDeg = 8.0`, `minStartRateDps = 10.0`, `topRateThreshDps = 18.0`, `minRepDurationSec = 0.70`, `maxRepDurationSec = 9.0`, `maxHealthyGyroDps = 260.0`, `peakProminenceDeg = 45.0`, `peakMinDistanceSec = 0.80`, `peakHeightThresholdDeg = 60.0`.
- **Durations:** Measured between algorithm detection boundaries (`repStartT` -> `peakT` = concentric, `peakT` -> `completionT` = eccentric).

## 2. Squat (`ex_back_squat` -> `squat_thigh` v2)
- **Source:** `Pulse Algo/repetition/exercise_profiles.py` -> `"Squat"`
- **Placement:** Thigh (`SensorPlacement.THIGH`)
- **Signal:** `fused_pitch_deg`, `directionUp = false`, `outboundIsConcentric = false`
- **Thresholds:** `enterExcursionDeg = 10.0`, `minValidRomDeg = 45.0`, `targetRomMinDeg = 62.0`, `targetRomIdealDeg = 75.0`, `returnExcursionDeg = 10.0`, `reversalHysteresisDeg = 7.0`, `exitApexMarginDeg = 6.0`, `minStartRateDps = 8.0`, `topRateThreshDps = 15.0`, `minRepDurationSec = 0.80`, `maxRepDurationSec = 12.0`, `maxHealthyGyroDps = 180.0`, `peakProminenceDeg = 32.0`, `peakMinDistanceSec = 0.90`, `peakHeightThresholdDeg = 42.0`.
- **Measurement Scope:** Measures **thigh sagittal pitch excursion** (depth proxy), NOT knee joint angle or barbell travel.

## 3. Peak Dynamic Acceleration & Form Score
- `peakDynamicAccelMps2` is computed as `|sqrt(ax^2 + ay^2 + az^2) - 9.80665|`; it is NOT full gravity-vector-compensated 3D linear acceleration.
- `formScore` remains internal/experimental and is NOT exposed as a validated user-facing metric.
