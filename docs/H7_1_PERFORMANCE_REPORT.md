# H7.1 Performance & Streaming Benchmark Report

**Scope:** Measured software streaming benchmark (`H7_1HardeningRegressionTest.f22_sustained100HzBenchmark_measuresLatencyAndZeroDrops` and `H3MotionEngineParityAndRobustnessTest.performanceBenchmark_10000SamplesAt100Hz_withinLatencyBudget`).  
**Note:** Host JVM measurements; physical ESP32 OTA timing remains deferred to H2-P.

---

## 1. Measured Host JVM Benchmarks

| Benchmark | Samples | Reps | Mean Latency | P99 Latency | Rejected / Dropped | Status |
|---|---:|---:|---:|---:|---:|---|
| `H7_1HardeningRegressionTest.f22_...` (compensated 100 Hz curl) | 5,400 (54 s) | 15 | 6.303–9.740 µs | 18.699–48.000 µs | 0 | **PASS** (< 500 µs budget) |
| `H3MotionEngineParityAndRobustnessTest.performanceBenchmark_...` | 10,000 (100 s) | 24 | 1.184 µs | 2.501 µs | 0 | **PASS** |

## 2. Architecture & Bounded Buffers
- `PulseMotionPipelineAdapter`: bounded `Channel(capacity = 64, SUSPEND)` for workout-critical rep deliveries; `MutableSharedFlow(extraBufferCapacity = 256, DROP_OLDEST)` for diagnostic events.
- `PhysicalMeasurementCoordinator`: `chartThrottleMs = 50L` (20 Hz), `MAX_LIVE_CHART_POINTS = 240`, `ackTimeoutMs = 3_000L`.
- `RealBleDeviceDataSource`: 10 Hz diagnostics throttling; `PendingMeasurementLoss` continuity guard on `_measurementInputs` overflow.
