# H7 Visual QA Report

**Project:** PULSE Smart Gym  
**Approved Figma Baseline:** https://www.figma.com/design/UvskyKTyxlIOd68wQkp5cQ/PULSE---Smart-Gym  
**Scope:** UI changes introduced in H5/H7 (`SetExecutionScreen`, `SetExecutionComponents`, live motion chart).

---

## 1. Visual & Interaction Checks
- **Primary Action Button (`SetExecutionScreen.kt`)**:
  - Displays `"Starting Sensor..."` and disables interaction while `isStartingPhysical == true`, preventing duplicate physical window starts.
- **Live Performance Chart (`SetExecutionComponents.kt`)**:
  - Displays `"Forearm Pitch (°)"` for `ex_bicep_curl` and `"Thigh Pitch (°)"` for `ex_back_squat`.
  - Status chip displays `"Live IMU (Forearm)"` / `"Live IMU (Thigh)"`.
  - Y-axis unit displays `"°"` in live time-series mode; zero-line is rendered when the pitch signal crosses `0°`.
  - X-axis uses time-proportional `elapsedSec` coordinates with `"0.0s"`, midpoint, and `"maxSec"` tick labels, and preserves `null` gap breaks across discontinuities or connection loss.
- **Regression Coverage**:
  - Existing P11/P12 visual, accessibility (`1.3x` font scale), and screenshot/layout UI tests included in `:app:connectedDebugAndroidTest`.
