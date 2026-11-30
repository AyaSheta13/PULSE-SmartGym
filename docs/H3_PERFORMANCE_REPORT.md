# H3 Performance Report

## Benchmark Configuration

- **Test:** `H3MotionEngineParityAndRobustnessTest.performanceBenchmark_10000SamplesAt100Hz_withinLatencyBudget`
- **Workload:** 10,000 sequential IMU samples at simulated 100 Hz (`10,000 us` step) after JVM warmup
- **Per-Sample Budget at 100 Hz:** `10,000 us` (`10.0 ms`)

## Observed Results

| Metric | Observed Value |
| --- | --- |
| Samples Processed | `10,000` |
| Mean Per-Sample Latency | `1.442 us` |
| P99 Per-Sample Latency | `4.000 us` |
| Max Per-Sample Latency | `1816.700 us` |
| Reps Detected | `24` |
| Main-Thread Blocking | `0` (runs via `PulseMotionPipelineAdapter` on `Dispatchers.Default`) |

## Conclusion

Mean processing latency (`1.442 us`) uses ~`0.014%` of the `10,000 us` 100 Hz sample budget, leaving ample headroom for BLE packet decoding and Compose UI rendering.
