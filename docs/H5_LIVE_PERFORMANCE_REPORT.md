# H5 Live Performance Report

- **Physical Live Mode (`LivePerformanceWaveformCard`):** When `liveMotionChartState.isPhysicalLiveActive && points.size >= 2`, plots continuous processed `selectedSignal` (`Forearm Pitch Excursion (°)` for Curl, `Thigh Pitch Excursion (°)` for Squat) sampled at ~20 Hz (`chartThrottleMs = 50 ms`) into a bounded 240-point rolling buffer.
- **Gap & Discontinuity Honesty:** `LiveMotionChartPoint.isGapBreak` breaks the canvas polyline (`currentSegment = null`) across unsafe gaps/discontinuities rather than interpolating across missing data.
- **Fallback / Demo / Manual States:** Preserves `Manual • No telemetry`, `No measured reps`, `Rep #N • Sim`, and legacy per-rep trend plotting when `isPhysicalLiveActive == false`.
