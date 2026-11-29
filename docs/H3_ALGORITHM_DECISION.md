# H3 Architecture Decision Record

## Decision: Pure-Kotlin Streaming Port (Option A)

- **Status:** Accepted and Implemented
- **Context:** The audited `Pulse Algo` motion-processing pipeline (`imu_core.cpp`, `imu_config.hpp`, `imu_core.hpp`) consists of causal 2nd-order Butterworth filtering, adaptive complementary orientation fusion, activity detection, online peak detection, and a 5-state streaming repetition FSM.
- **Options Considered:**
  1. **Option A — Pure-Kotlin Streaming Port** in `:core:model` + `:core:data`
  2. **Option B — C++/JNI Wrapper** around `imu_core.cpp`
- **Decision Rationale:**
  - Pure Kotlin executes in `1.442 us` mean (`4.000 us` P99) per sample on JVM — over **6,900x faster** than the `10,000 us` (10 ms) 100 Hz sample budget, eliminating any performance need for JNI.
  - Avoids NDK/CMake build complexity, ABI packaging overhead, and JNI boundary marshaling.
  - Achieves exact mathematical parity with `imu_core.cpp` (`maxFilterErr = 0.000001`, `maxAngleErr = 0.000031`, `0` active mismatches, `0` FSM phase mismatches across 1,200 reference samples).
  - Keeps `:core:model` pure Kotlin and `:core:data` cleanly testable in fast JVM unit tests.
- **Consequences:**
  - Any future firmware algorithm changes in `imu_core.cpp` must be mirrored in `core/data/.../motion/` and re-verified against updated parity traces.
