# Physical Exercise Capability Matrix (H4 / H5)

| Android Exercise ID | Display Name | Physical Profile ID (Rev) | Placement | Signal & Unit | Reps | Full/Partial | Angular ROM | Linear ROM | Tempo | Peak Accel | Calibration Required | Software Status | Physical Validation |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `ex_bicep_curl` | Dumbbell Bicep Curl | `bicep_curl_forearm` (v2) | Forearm | `fused_pitch_deg` (deg) | Yes | Yes | Yes | No | Yes | Yes | Yes | H7 E2E Workout + Room v7 Verified | Pending H6 trials |
| `ex_back_squat` | Barbell Back Squat | `squat_thigh` (v2) | Thigh | `fused_pitch_deg` (deg) | Yes | Yes | Yes (thigh pitch) | No | Yes | Yes | Yes | H7 E2E Workout + Room v7 Verified | Pending H6 trials |
| `ex_db_shoulder_press` | DB Shoulder Press | None (`vertical_disp_cm` unimplemented) | — | — | No | No | No | No | No | No | No | Manual Only | Unsupported in angular-only H4 |
| `ex_tricep_pushdown` | Cable Tricep Pushdown | None (kinematics differ from overhead ext.) | — | — | No | No | No | No | No | No | No | Manual Only | Unmapped pending H6 |
| `ex_leg_extension` | Leg Extension | None (thigh-only pad limitation) | — | — | No | No | No | No | No | No | No | Manual Only | Unsupported without shank IMU |
| `ex_smith_squat` | Smith Squat | None (guided bar path) | — | — | No | No | No | No | No | No | No | Manual Only | Unmapped pending H6 |
| All other library exercises & unknown IDs | — | None | — | — | No | No | No | No | No | No | No | Manual Only | Unsupported |

- **Simulator (`ExecutionEnvironmentKind.DEMO`)**: Preserves existing simulator capability behavior independently of physical single-IMU restrictions.
- **Reference Isometric / Non-Repetitive Exercises (`Plank`, `Rest`, `Unknown Movement`)**: `isRepetitivelyTrackable = false` / `isIsometric = true` — blocked from entering repetition counting in `StreamingRepetitionFsm`.
