# PULSE V2 — Visual QA Report

## 1. Emulator & Capture Setup
- Device: `Medium_Phone_API_36.0` (`emulator-5554`)
- Captured via `H4CalibrationWorkflowUiTest` (`adb pull` from `/sdcard/Android/data/com.ayasheta.pulsesmartgym/files/h8a_screenshots/`).

## 2. Inspected Screens & Findings Fixed
1. **Step 1 of 3 · Attach Sensor (`v2_cal_step1_attach.png`)**:
   - Displays clear step indicator (`Step 1 of 3 · Attach Sensor`), exercise summary, placement (`Forearm`), how-to-strap guidance, starting posture, switchable 17-exercise chip grid, and sensor orientation selector.
   - **Visual Fix Applied**: Replaced raw `+X/+Y/+Z` developer coordinate descriptions in `CalibrationWorkflowScreen.kt` with `MountingOrientation.plainDescription`.
2. **Step 2 of 3 · Hold Still (`v2_cal_step2_hold_still.png`)**:
   - Displays automated zeroing + baseline capture progress (`15 / 15`) and `Cancel` / `Use Manual Mode Instead` actions.
   - **Visual Fix Applied**: Styled `OutlinedButton` actions (`Use Manual Mode Instead`) with `CalTextPrimary` and `CalBorder` to match the PULSE palette.
3. **Step 3 of 3 · Motion Check (`v2_cal_step3_motion_check.png`)**:
   - Displays 1-rep practice check status, peak excursion readout, reversed-direction warning when triggered, and recovery actions (`Adjust Orientation`, `Retry Check`, `Start Workout`, `Use Manual Mode Instead`).
