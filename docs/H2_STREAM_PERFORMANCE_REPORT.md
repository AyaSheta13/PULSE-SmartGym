# H2 Stream Performance Report

**Evidence Classification:** Automated Transport Benchmark + Fixture Analyzer Verification *(Physical BLE hardware soak deferred to hardware team)*

## 1. Automated Sustained 100 Hz Transport Benchmark
Executed in `H2CorrectiveHardeningTest.dataSource_sustained100HzBatchedStreaming_processes1000SamplesWithExactCounts`:
- **Input:** 200 batched notifications × 5 samples/packet = **1,000 samples** at 100 Hz (`10,000 us` sample period, `50 ms` batch interval).
- **Results:**
  - `incomingPacketCount`: `200`
  - `acceptedSampleCount`: `1,000`
  - `collected` (`imuSamples` Flow): `1,000`
  - `androidQueueOverflowCount`: `0`
  - `meanSampleIntervalMs`: `10.00 ms`
  - `p99SampleIntervalMs`: `10.00 ms`

## 2. Capture Analyzer Fixture Verification
Executed in `tools/test_analyze_h2_capture.py`:
- Verified `analyze_capture(..., source_label="fixture_test")` computes exact `accepted_samples`, `duplicate_packets`, `packet_gaps`, `mean = 10.0 ms`, and `p99 = 10.0 ms` from `samples.csv` + `events.jsonl` without interpolating across gaps.
