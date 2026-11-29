# H4 Calibration Architecture

## 1. Calibration Types Separated
1. **Firmware Gyroscope Calibration (`PulseImuCommand.CAL`):** Executed on ESP32; Android observes `commandStatus`, `calibrationPhase`, and `imuStatus.gyroCal`. When `gyroCalApplied == true`, Android does not double-subtract gyro bias.
2. **Android Stationary Baseline & Quality Validation (`CalibrationQualityValidator`):** Evaluates `minAssessmentSamples = 30` (production capture `100` samples @ 100 Hz), `maxGyroNoiseDps = 3.5`, `maxAccelMotionStdMps2 = 0.85`, `maxGravityErrorMps2 = 1.6`, non-finite, saturation, IMU faults, and stream continuity. Computes `referenceRollDeg` and `referencePitchDeg` from the transformed stationary gravity vector; never estimates 3-axis accel offsets/scales from one pose.
3. **Scoped Persistence & Invalidation (`RoomCalibrationRepository`, `PulseDatabase` v6):** `ScopedCalibrationRecord` is keyed by `(ownerId, deviceId, exerciseId)` and stores `firmwareSignature`, `profileId`, `profileVersion`, `placement`, `mountingOrientation`, `gyroBias`, `referenceRoll/Pitch`, `confidence`, and `calibrationRevision`. Failed/transient captures are never saved. Switching device, placement, orientation, firmware signature, or profile version invalidates stored calibration.

## 2. 5-Step Guided Workflow (`CalibrationWorkflowScreen`)
1. `DEVICE_READINESS` -> 2. `SENSOR_PLACEMENT` -> 3. `FIRMWARE_GYRO_CAL` -> 4. `BASELINE_CAPTURE` -> 5. `CALIBRATION_RESULT` (with persistent manual workout fallback).
