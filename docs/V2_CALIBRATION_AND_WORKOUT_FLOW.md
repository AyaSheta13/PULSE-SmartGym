# PULSE V2 — Guided Calibration & Workout-First Flow

## 1. Workout-First Navigation Wiring
- `CalibrationWorkflow` in `DeviceRoutes.kt` accepts `returnToActiveSet: Boolean = false`.
- Launching setup from an active set (`ReadyStartSet`) passes `returnToActiveSet = true`.
- `PulseNavigationEntryProvider.kt` shares `activeCalibrationOutcome` between `CalibrationWorkflow` and `ReadyStartSet`:
  - `"Start Workout"` (`"success"`) returns directly to the active set and invokes `SetExecutionViewModel.onReturnedFromCalibration()`.
  - `"Use Manual Mode Instead"` (`"manual"`) returns directly to the active set and invokes `SetExecutionViewModel.switchToManualFromSetup()`.

## 2. 3-Step Guided Setup (`CalibrationWorkflowStage`)
Replaced the 6-stage developer workflow with 3 user-facing stages:
1. **Step 1 of 3 · Attach Sensor (`ATTACH_SENSOR`)**:
   - Displays target exercise, body placement (`SensorPlacement.displayName`), mounting guidance, starting posture, and plain-language orientation selector (`Default`, `Upside Down`, `Face Down`, `Rotate Right`, `Rotate Left`).
2. **Step 2 of 3 · Hold Still (`HOLD_STILL`)**:
   - Single automated step (`CalibrationWorkflowViewModel.startHoldStillCalibration()`) with duplicate-request guard (`captureJob?.isActive || isCalibratingHoldStill`).
   - Sends `PulseImuCommand.CAL` if `calibrationPhase != CalibrationPhase.CALIBRATED`, waits for fresh `CALIBRATED` phase (ignoring stale `MOTION_REJECTED`/`FAILED`/`TIMED_OUT` from prior attempts), drains `conservativeTransition`/`calibrating`/`rawMode` grace-window packets, captures stationary baseline samples, validates quality, persists `ScopedCalibrationRecord` to Room, and registers placement confirmation with `PhysicalMeasurementCoordinator`.
3. **Step 3 of 3 · Motion Check (`MOTION_CHECK`)**:
   - Runs a local `PulseMotionProcessingEngine` on live `deviceRepository.measurementInputs` for 1 controlled practice repetition without incrementing workout set rep counts.
   - Displays live peak excursion and reversed-direction warnings (`invertedMotionDetected`).
   - On 1 valid rep, enables **Start Workout**; on failure, offers **Retry Check**, **Adjust Orientation**, or **Use Manual Mode Instead**.

## 3. Calibration Reuse Policy (`PhysicalMeasurementCoordinator`)
- Same-placement calibrations (`ConfirmedMountingContext`) are reused across compatible exercises within the same active connection (`connectionGeneration`, `streamEpoch`, `status.uptimeMs >= confirmed.firmwareUptimeMs`, compatible `SensorPlacement` and `ExerciseMotionFamily`).
- Calibration is invalidated and fresh setup is required on disconnect/reconnect, firmware reboot, sensor fault, or incompatible `SensorPlacement`.
