package com.ayasheta.pulsesmartgym.core.model.motion

import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.ImuDiscontinuityEvent
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import kotlinx.coroutines.flow.StateFlow

enum class MotionAxisSignal {
    PITCH_DEG,
    ROLL_DEG,
}

enum class RepFsmPhase {
    START,
    PHASE_1,
    APEX,
    PHASE_2,
    REP_COMPLETED,
}

enum class MeasurementQuality {
    VALID,
    WARMUP,
    UNCALIBRATED,
    SATURATED,
    IMU_ERROR,
    INVALID_TIMESTAMP,
    DISCONTINUITY_RESET,
}

data class ExerciseMotionProfile(
    val profileId: String,
    val displayName: String,
    val candidatePlacement: String,
    val isPhysicallyValidated: Boolean = false,
    val signalType: MotionAxisSignal = MotionAxisSignal.PITCH_DEG,
    val directionUp: Boolean = true,
    val enterExcursionDeg: Float = 14.0f,
    val minValidRomDeg: Float = 65.0f,
    val targetRomMinDeg: Float = 90.0f,
    val returnExcursionDeg: Float = 14.0f,
    val reversalHysteresisDeg: Float = 10.0f,
    val exitApexMarginDeg: Float = 8.0f,
    val minStartRateDps: Float = 10.0f,
    val minRepDurationSec: Float = 0.70f,
    val maxRepDurationSec: Float = 9.0f,
    val maxHealthyGyroDps: Float = 260.0f,
    val classifyBelowTargetAsPartial: Boolean = false,
) {
    companion object {
        /**
         * Exact defaults from `firmware/esp32_gym_imu/include/imu_core.hpp` (`ExerciseThresholdConfig`).
         * Provisional until physical human movement trials in H6.
         */
        val REFERENCE_DEFAULT = ExerciseMotionProfile(
            profileId = "reference_default",
            displayName = "Reference Angular Profile",
            candidatePlacement = "forearm",
            isPhysicallyValidated = false,
        )

        val BICEP_CURL_FOREARM_CANDIDATE = ExerciseMotionProfile(
            profileId = "bicep_curl_forearm",
            displayName = "Bicep Curl (Forearm Candidate)",
            candidatePlacement = "forearm",
            isPhysicallyValidated = false,
            signalType = MotionAxisSignal.PITCH_DEG,
            directionUp = true,
            enterExcursionDeg = 14.0f,
            minValidRomDeg = 65.0f,
            targetRomMinDeg = 90.0f,
            classifyBelowTargetAsPartial = true,
        )

        val SQUAT_THIGH_CANDIDATE = ExerciseMotionProfile(
            profileId = "squat_thigh",
            displayName = "Squat (Thigh Candidate)",
            candidatePlacement = "thigh",
            isPhysicallyValidated = false,
            signalType = MotionAxisSignal.PITCH_DEG,
            directionUp = true,
            enterExcursionDeg = 14.0f,
            minValidRomDeg = 55.0f,
            targetRomMinDeg = 80.0f,
            classifyBelowTargetAsPartial = true,
        )
    }
}

data class MotionProcessingConfig(
    val nominalSamplingHz: Float = 100.0f,
    val butterworthCutoffHz: Float = 5.0f,
    val alphaBase: Float = 0.96f,
    val alphaMax: Float = 0.996f,
    val dynScaleMps2: Float = 0.65f,
    val maxSampleGapUs: Long = 100_000L,
    val warmupSamples: Int = 0,
    val peakProminenceDeg: Float = 45.0f,
    val peakMinDistanceSec: Float = 0.80f,
    val peakMinHeightDeg: Float = -1e9f,
    val accelSaturationMps2: Float = 38.5f,
    val gyroSaturationDps: Float = 495.0f,
    val requireGyroCalibratedForCounting: Boolean = false,
    val exerciseProfile: ExerciseMotionProfile = ExerciseMotionProfile.REFERENCE_DEFAULT,
)

data class MotionCalibrationState(
    val gyroBiasXDps: Float = 0.0f,
    val gyroBiasYDps: Float = 0.0f,
    val gyroBiasZDps: Float = 0.0f,
    val accelOffsetXMps2: Float = 0.0f,
    val accelOffsetYMps2: Float = 0.0f,
    val accelOffsetZMps2: Float = 0.0f,
    val accelScaleX: Float = 1.0f,
    val accelScaleY: Float = 1.0f,
    val accelScaleZ: Float = 1.0f,
    val isGyroCalibrated: Boolean = false,
)

data class MotionSample(
    val timestampUs: Long,
    val axFilt: Float,
    val ayFilt: Float,
    val azFilt: Float,
    val gxFilt: Float,
    val gyFilt: Float,
    val gzFilt: Float,
    val rollDeg: Float,
    val pitchDeg: Float,
    val adaptiveAlpha: Float,
    val accelConfidence: Float,
    val isActive: Boolean,
    val selectedSignal: Float,
    val quality: MeasurementQuality,
)

data class RepetitionMeasurement(
    val repNumber: Int,
    val classification: RepClassification,
    val romDeg: Double,
    val totalDurationMs: Long,
    val concentricDurationMs: Long,
    val eccentricDurationMs: Long,
    val peakGyroDps: Double,
    val peakDynamicAccelMps2: Double?,
    val formScore: Int,
    val origin: HardwareDataOrigin,
)

sealed interface MeasurementEngineEvent {
    data class RepCompleted(val measurement: RepetitionMeasurement) : MeasurementEngineEvent
    data class AttemptRejected(val reason: String, val romDeg: Double?) : MeasurementEngineEvent
    data class PeakDetected(val peakIndex: Int, val peakTimeSec: Double, val peakValue: Float) : MeasurementEngineEvent
    data class EngineReset(val reason: String) : MeasurementEngineEvent
}

data class MotionEngineSnapshot(
    val isWindowActive: Boolean = false,
    val connectionGeneration: Long = 0L,
    val streamEpoch: Long = 0L,
    val fsmPhase: RepFsmPhase = RepFsmPhase.START,
    val completedReps: Int = 0,
    val fullReps: Int = 0,
    val partialReps: Int = 0,
    val incompleteAttempts: Int = 0,
    val onlinePeaks: Int = 0,
    val processedSamples: Long = 0L,
    val rejectedSamples: Long = 0L,
    val discontinuityResets: Long = 0L,
    val latestSample: MotionSample? = null,
    val latestRep: RepetitionMeasurement? = null,
    val lastResetReason: String? = null,
)

interface MotionProcessingEngine {
    val snapshot: StateFlow<MotionEngineSnapshot>

    fun configure(config: MotionProcessingConfig, calibration: MotionCalibrationState = MotionCalibrationState())
    fun startWindow(connectionGeneration: Long = 0L, streamEpoch: Long = 0L)
    fun processSample(sample: ImuSample): List<MeasurementEngineEvent>
    fun processBatch(samples: List<ImuSample>): List<MeasurementEngineEvent>
    fun handleDiscontinuity(event: ImuDiscontinuityEvent): List<MeasurementEngineEvent>
    fun stopWindow()
    fun reset(reason: String = "Manual reset")
}
