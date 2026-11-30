# H4 Developer Tuning Guide

- **Location:** `HardwareDiagnosticsScreen` -> `H4 Developer Tuning (Isolated Overrides)` card (debuggable builds only).
- **Controls:** Switch between candidate profiles (`bicep_curl_forearm`, `squat_thigh`), inspect `profileId` / `configRevision`, view `minValidRomDeg` and `maxRepDurationSec`, and reset to `REFERENCE DEFAULTS` (`Reset Reference`).
- **Safety:** Tuning controls are disabled while a measurement window is active (`!motionSnapshot.isWindowActive`) and remain isolated from genuine workout persistence.
