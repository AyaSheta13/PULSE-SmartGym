package com.ayasheta.pulsesmartgym.core.model.motion

data class CalibrationQualityConfig(
    val minAssessmentSamples: Int = 30,
    val productionCaptureSamples: Int = 100,
    val minCaptureDurationUs: Long = 250_000L,
    val maxGyroNoiseDps: Float = 3.5f,
    val maxMeanGyroMagDps: Float = 8.0f,
    val maxAccelMotionStdMps2: Float = 0.85f,
    val maxGravityErrorMps2: Float = 1.6f,
    val maxSampleGapUs: Long = 100_000L,
    val gravityMps2: Float = 9.80665f,
)

data class CalibrationQualityReport(
    val isValid: Boolean,
    val confidence: Float,
    val issues: List<String>,
    val recommendedAction: String,
    val samplesUsed: Int,
    val gyroNoiseStdDps: Triple<Float, Float, Float>,
    val accelNoiseStdMps2: Triple<Float, Float, Float>,
    val accelNormMps2: Float,
    val gravityErrorMps2: Float,
)

data class StationaryBaselineResult(
    val isValid: Boolean,
    val report: CalibrationQualityReport,
    val calibrationState: MotionCalibrationState,
    val coordinateTransform: SensorCoordinateTransform,
)

enum class CalibrationWorkflowStage(val label: String) {
    CHOOSE_EXERCISE("Choose Exercise"),
    MOUNT_SENSOR("Mount Sensor"),
    CHOOSE_ORIENTATION("Choose Orientation"),
    FIRMWARE_CALIBRATION("Calibrate Sensor"),
    BASELINE_CAPTURE("Baseline Capture"),
    CALIBRATION_SUMMARY("Summary"),
}

data class ScopedCalibrationRecord(
    val ownerId: String,
    val deviceId: String,
    val firmwareSignature: String,
    val exerciseId: String,
    val profileId: String,
    val profileVersion: Int,
    val placement: SensorPlacement,
    val mountingOrientation: MountingOrientation,
    val gyroBiasXDps: Float,
    val gyroBiasYDps: Float,
    val gyroBiasZDps: Float,
    val referenceRollDeg: Float,
    val referencePitchDeg: Float,
    val confidence: Float,
    val calibrationRevision: Long,
    val calibratedAtEpochMs: Long,
)
