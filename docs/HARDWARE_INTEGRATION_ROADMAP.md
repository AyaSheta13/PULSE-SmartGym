# PULSE — Hardware-to-Mobile Integration Roadmap (H0–H8)

**Baseline:** P0–P12 Android implementation on `main` (`a4c631fae1eb0c0c6635589e3bd7dd240b73445a`)  
**Integration Branch:** `feat/hardware-integration`  
**Hardware Source:** `Pulse Algo.rar` (`firmware/pulse_esp32_ble/pulse_esp32_ble.ino`)  

## Gate Status Overview

| Gate | Scope | Status | Evidence / Blocker |
| --- | --- | --- | --- |
| **H0** | Baseline, Firmware Audit & Physical BLE Verification | **Software Audit Complete — Physical Verification Pending** | Firmware source audited, compatibility matrix & fixtures created; physical `PULSE-IMU-01` nRF Connect capture pending hardware team execution (`docs/H0_PHYSICAL_VERIFICATION_GUIDE.md`) |
| **H1** | Implement `PULSE-IMU-01` v1 BLE Decoder & Transport | Pending | Requires H0 physical verification / H0 contract sign-off |
| **H2** | Physical Android Raw-Data Acceptance | Pending | Requires H1 Debug APK + physical device |
| **H3** | Integrate Motion-Processing Algorithms (DSP + Streaming FSM) | Pending | Requires H1 pipeline + H2 captures |
| **H4** | Exercise Profiles, Placement & Calibration Workflow | Pending | Requires H3 |
| **H5** | Connect Algorithms to Workout UI, Room & Analytics | Pending | Requires H3–H4 |
| **H6** | Physical Movement Accuracy & Robustness Validation | Pending | Requires H5 test build |
| **H7** | Final Application Regression & Release Candidate | Pending | Requires H6 |
| **H8** | Merge, Handoff & Demonstration | Pending | Requires H7 & approval |

For full stage-by-stage tasks, see [PULSE_Hardware_Integration_Roadmap.md](file:///e:/Android/AndroidStudioProjects/PULSE/PULSE_Hardware_Integration_Roadmap.md).
