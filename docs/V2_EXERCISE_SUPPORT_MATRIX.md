# PULSE V2 — Exercise Support Matrix

All 18 seeded exercises in `PhysicalImuExerciseCatalog` are mapped to explicit placements, strategies, and honest metric capabilities:

| Exercise ID | Exercise Name | Placement | Strategy | Support Level | Angular ROM | Full/Partial |
|---|---|---|---|---|---|---|
| `ex_bicep_curl` | Dumbbell Bicep Curl | Forearm | `ANGULAR_QUATERNION` | Ready | Yes (`deg`) | Yes |
| `ex_back_squat` | Barbell Back Squat | Thigh | `ANGULAR_QUATERNION` | Ready | Yes (`deg`) | Yes |
| `ex_db_preacher_curl` | DB Preacher Curl | Forearm | `ANGULAR_QUATERNION` | Candidate | Yes (`deg`) | Yes |
| `ex_tricep_pushdown` | Cable Tricep Pushdown | Forearm | `ANGULAR_QUATERNION` | Candidate | Yes (`deg`) | Yes |
| `ex_smith_squat` | Smith Squat | Thigh | `ANGULAR_QUATERNION` | Candidate | Yes (`deg`) | Yes |
| `ex_leg_press` | Leg Press | Thigh | `ANGULAR_QUATERNION` | Candidate | Yes (`deg`) | Yes |
| `ex_leg_extension` | Leg Extension | Shin (`SHANK`) | `ANGULAR_QUATERNION` | Candidate | Yes (`deg`) | Yes |
| `ex_lateral_raise` | Dumbbell Lateral Raise | Upper Arm | `ANGULAR_QUATERNION` | Candidate | Yes (`deg`) | Yes |
| `ex_romanian_deadlift` | Romanian Deadlift | Upper Back | `ANGULAR_QUATERNION` | Candidate | Yes (`deg`) | Yes |
| `ex_db_shoulder_press` | DB Shoulder Press | Upper Arm | `COMPOUND_PRESS_PULL` | Candidate | Yes (`deg`) | Yes |
| `ex_bench_press` | Barbell Bench Press | Upper Arm | `COMPOUND_PRESS_PULL` | Candidate | Yes (`deg`) | Yes |
| `ex_db_flat_press` | DB Flat Press | Upper Arm | `COMPOUND_PRESS_PULL` | Candidate | Yes (`deg`) | Yes |
| `ex_db_incline_press` | DB Incline Press | Upper Arm | `COMPOUND_PRESS_PULL` | Candidate | Yes (`deg`) | Yes |
| `ex_barbell_row` | Bent-Over Barbell Row | Upper Arm | `COMPOUND_PRESS_PULL` | Candidate | Yes (`deg`) | Yes |
| `ex_cable_fly` | Cable Fly | Upper Arm | `COMPOUND_PRESS_PULL` | Candidate | Yes (`deg`) | Yes |
| `ex_cable_row` | Cable Row | Forearm | `LINEAR_CYCLE` | Candidate | No (`m/s²`) | No |
| `ex_lat_pulldown` | Lat Pulldown | Forearm | `LINEAR_CYCLE` | Candidate | No (`m/s²`) | No |
| `ex_calf_raise` | Standing Calf Raises | — | Manual Only | Manual Only | No | No |

**Totals:** 17 Auto-Tracked (2 Ready + 15 Candidate), 1 Manual Only. Neither `LINEAR_CYCLE` nor any single-IMU profile fabricates bar displacement (`cm`) or joint angles.
