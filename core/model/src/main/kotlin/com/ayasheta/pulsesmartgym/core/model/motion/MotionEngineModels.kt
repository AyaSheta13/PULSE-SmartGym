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

enum class MeasurementEligibility {
    ELIGIBLE,
    WINDOW_INACTIVE,
    UNSUPPORTED_EXERCISE,
    CALIBRATION_REQUIRED,
    SENSOR_FAULT,
    SATURATED,
    INVALID_TIMESTAMP,
    RAW_UNCOMPENSATED,
}

enum class SensorPlacement(val wireKey: String, val displayName: String) {
    FOREARM("forearm", "Forearm"),
    THIGH("thigh", "Thigh"),
    UPPER_BACK("upper_back", "Upper Back"),
}

enum class MountingOrientation(
    val displayName: String,
    val axisMapX: Int,
    val axisMapY: Int,
    val axisMapZ: Int,
    val signX: Float,
    val signY: Float,
    val signZ: Float,
    val description: String,
) {
    IDENTITY(
        displayName = "Standard (+X Limb, +Z Out)",
        axisMapX = 0,
        axisMapY = 1,
        axisMapZ = 2,
        signX = 1f,
        signY = 1f,
        signZ = 1f,
        description = "+X along limb toward distal joint, +Y lateral, +Z outward from skin.",
    ),
    FLIPPED_180_Z(
        displayName = "Inverted 180° around Z (-X Limb, +Z Out)",
        axisMapX = 0,
        axisMapY = 1,
        axisMapZ = 2,
        signX = -1f,
        signY = -1f,
        signZ = 1f,
        description = "Pod mounted upside-down on limb (+Z still outward, X/Y reversed).",
    ),
    FLIPPED_180_X(
        displayName = "Flipped 180° around X (+X Limb, -Z Out)",
        axisMapX = 0,
        axisMapY = 1,
        axisMapZ = 2,
        signX = 1f,
        signY = -1f,
        signZ = -1f,
        description = "Pod flipped face-down against strap (+X along limb, -Z outward).",
    ),
    ROTATED_90_Z_CW(
        displayName = "Rotated 90° CW around Z",
        axisMapX = 1,
        axisMapY = 0,
        axisMapZ = 2,
        signX = 1f,
        signY = -1f,
        signZ = 1f,
        description = "Pod rotated 90 degrees clockwise on limb surface.",
    ),
    ROTATED_90_Z_CCW(
        displayName = "Rotated 90° CCW around Z",
        axisMapX = 1,
        axisMapY = 0,
        axisMapZ = 2,
        signX = -1f,
        signY = 1f,
        signZ = 1f,
        description = "Pod rotated 90 degrees counter-clockwise on limb surface.",
    ),
}

data class SensorCoordinateTransform(
    val placement: SensorPlacement = SensorPlacement.FOREARM,
    val mountingOrientation: MountingOrientation = MountingOrientation.IDENTITY,
    val referenceRollDeg: Float = 0.0f,
    val referencePitchDeg: Float = 0.0f,
    val applyReferenceZeroing: Boolean = false,
) {
    fun transformAccel(ax: Float, ay: Float, az: Float): Triple<Float, Float, Float> {
        val v = floatArrayOf(ax, ay, az)
        val m = mountingOrientation
        return Triple(
            v[m.axisMapX] * m.signX,
            v[m.axisMapY] * m.signY,
            v[m.axisMapZ] * m.signZ,
        )
    }

    fun transformGyro(gx: Float, gy: Float, gz: Float): Triple<Float, Float, Float> {
        val v = floatArrayOf(gx, gy, gz)
        val m = mountingOrientation
        return Triple(
            v[m.axisMapX] * m.signX,
            v[m.axisMapY] * m.signY,
            v[m.axisMapZ] * m.signZ,
        )
    }
}

data class ExerciseMotionProfile(
    val profileId: String,
    val profileVersion: Int = 1,
    val displayName: String,
    val candidatePlacement: String,
    val placement: SensorPlacement = SensorPlacement.FOREARM,
    val isPhysicallyValidated: Boolean = false,
    val isRepetitivelyTrackable: Boolean = true,
    val isIsometric: Boolean = false,
    val signalType: MotionAxisSignal = MotionAxisSignal.PITCH_DEG,
    val directionUp: Boolean = true,
    val outboundIsConcentric: Boolean = true,
    val enterExcursionDeg: Float = 14.0f,
    val minValidRomDeg: Float = 65.0f,
    val targetRomMinDeg: Float = 90.0f,
    val targetRomIdealDeg: Float = 115.0f,
    val returnExcursionDeg: Float = 14.0f,
    val reversalHysteresisDeg: Float = 10.0f,
    val exitApexMarginDeg: Float = 8.0f,
    val minStartRateDps: Float = 10.0f,
    val topRateThreshDps: Float = 18.0f,
    val minRepDurationSec: Float = 0.70f,
    val maxRepDurationSec: Float = 9.0f,
    val maxHealthyGyroDps: Float = 260.0f,
    val peakProminenceDeg: Float = 45.0f,
    val peakMinDistanceSec: Float = 0.80f,
    val peakHeightThresholdDeg: Float = -1e9f,
    val classifyBelowTargetAsPartial: Boolean = false,
    val observableScope: String = "",
    val singleImuLimitations: String = "",
) {
    companion object {
        /**
         * Exact defaults from `firmware/esp32_gym_imu/include/imu_core.hpp` (`ExerciseThresholdConfig`)
         * preserved for H3 C++ parity verification.
         */
        val REFERENCE_DEFAULT = ExerciseMotionProfile(
            profileId = "reference_default",
            profileVersion = 1,
            displayName = "Reference Angular Profile",
            candidatePlacement = "forearm",
            placement = SensorPlacement.FOREARM,
            isPhysicallyValidated = false,
            outboundIsConcentric = true,
            classifyBelowTargetAsPartial = false,
        )

        /**
         * Audited from `repetition/exercise_profiles.py` -> "Bicep Curl".
         */
        val BICEP_CURL_FOREARM_CANDIDATE = ExerciseMotionProfile(
            profileId = "bicep_curl_forearm",
            profileVersion = 2,
            displayName = "Bicep Curl (Forearm Candidate)",
            candidatePlacement = "forearm",
            placement = SensorPlacement.FOREARM,
            isPhysicallyValidated = false,
            isRepetitivelyTrackable = true,
            isIsometric = false,
            signalType = MotionAxisSignal.PITCH_DEG,
            directionUp = true,
            outboundIsConcentric = true,
            enterExcursionDeg = 14.0f,
            minValidRomDeg = 65.0f,
            targetRomMinDeg = 90.0f,
            targetRomIdealDeg = 115.0f,
            returnExcursionDeg = 14.0f,
            reversalHysteresisDeg = 10.0f,
            exitApexMarginDeg = 8.0f,
            minStartRateDps = 10.0f,
            topRateThreshDps = 18.0f,
            minRepDurationSec = 0.70f,
            maxRepDurationSec = 9.0f,
            maxHealthyGyroDps = 260.0f,
            peakProminenceDeg = 45.0f,
            peakMinDistanceSec = 0.80f,
            peakHeightThresholdDeg = 60.0f,
            classifyBelowTargetAsPartial = true,
            observableScope = "Distal forearm pitch ROM, elbow flexion angular velocity, cadence, and wrist roll stability.",
            singleImuLimitations = "A single forearm IMU cannot detect shoulder swinging, torso lean, or elbow flare.",
        )

        /**
         * Audited from `repetition/exercise_profiles.py` -> "Squat".
         * Measures thigh sagittal pitch excursion (not knee joint angle or barbell travel).
         */
        val SQUAT_THIGH_CANDIDATE = ExerciseMotionProfile(
            profileId = "squat_thigh",
            profileVersion = 2,
            displayName = "Squat (Thigh Candidate)",
            candidatePlacement = "thigh",
            placement = SensorPlacement.THIGH,
            isPhysicallyValidated = false,
            isRepetitivelyTrackable = true,
            isIsometric = false,
            signalType = MotionAxisSignal.PITCH_DEG,
            directionUp = false,
            outboundIsConcentric = false, // descending = eccentric, ascending = concentric
            enterExcursionDeg = 10.0f,
            minValidRomDeg = 45.0f,
            targetRomMinDeg = 62.0f,
            targetRomIdealDeg = 75.0f,
            returnExcursionDeg = 10.0f,
            reversalHysteresisDeg = 7.0f,
            exitApexMarginDeg = 6.0f,
            minStartRateDps = 8.0f,
            topRateThreshDps = 15.0f,
            minRepDurationSec = 0.80f,
            maxRepDurationSec = 12.0f,
            maxHealthyGyroDps = 180.0f,
            peakProminenceDeg = 32.0f,
            peakMinDistanceSec = 0.90f,
            peakHeightThresholdDeg = 42.0f,
            classifyBelowTargetAsPartial = true,
            observableScope = "Thigh sagittal pitch excursion (depth proxy), descent/ascent tempo, and lateral thigh roll stability.",
            singleImuLimitations = "A single thigh IMU cannot measure knee joint angle, barbell displacement, lumbar rounding, or heel lift.",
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
    val allowRawModeSamples: Boolean = true,
    val exerciseProfile: ExerciseMotionProfile = ExerciseMotionProfile.REFERENCE_DEFAULT,
    val coordinateTransform: SensorCoordinateTransform = SensorCoordinateTransform(),
    val configRevision: Long = 1L,
    val isExperimentalOverride: Boolean = false,
) {
    companion object {
        fun forProfile(
            profile: ExerciseMotionProfile,
            requireGyroCalibratedForCounting: Boolean = true,
            allowRawModeSamples: Boolean = false,
            coordinateTransform: SensorCoordinateTransform = SensorCoordinateTransform(placement = profile.placement),
            warmupSamples: Int = 10,
            configRevision: Long = 1L,
        ): MotionProcessingConfig = MotionProcessingConfig(
            peakProminenceDeg = profile.peakProminenceDeg,
            peakMinDistanceSec = profile.peakMinDistanceSec,
            peakMinHeightDeg = -1e9f, // baseline-relative peak height unless calibrated
            requireGyroCalibratedForCounting = requireGyroCalibratedForCounting,
            allowRawModeSamples = allowRawModeSamples,
            warmupSamples = warmupSamples,
            exerciseProfile = profile,
            coordinateTransform = coordinateTransform,
            configRevision = configRevision,
        )
    }
}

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
    val isOrientationCalibrated: Boolean = false,
    val calibrationRevision: Long = 0L,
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
    val windowId: String = "",
    val profileId: String = "",
    val profileVersion: Int = 1,
    val calibrationRevision: Long = 0L,
    val timestampUs: Long = 0L,
    val connectionGeneration: Long = 0L,
    val streamEpoch: Long = 0L,
)

sealed interface MeasurementEngineEvent {
    data class RepCompleted(val measurement: RepetitionMeasurement) : MeasurementEngineEvent
    data class AttemptRejected(val reason: String, val romDeg: Double?) : MeasurementEngineEvent
    data class PeakDetected(val peakIndex: Int, val peakTimeSec: Double, val peakValue: Float) : MeasurementEngineEvent
    data class EngineReset(val reason: String) : MeasurementEngineEvent
}

data class MotionEngineSnapshot(
    val isWindowActive: Boolean = false,
    val windowId: String = "",
    val connectionGeneration: Long = 0L,
    val streamEpoch: Long = 0L,
    val profileId: String = ExerciseMotionProfile.REFERENCE_DEFAULT.profileId,
    val profileVersion: Int = ExerciseMotionProfile.REFERENCE_DEFAULT.profileVersion,
    val configRevision: Long = 1L,
    val calibrationRevision: Long = 0L,
    val fsmPhase: RepFsmPhase = RepFsmPhase.START,
    val measurementEligibility: MeasurementEligibility = MeasurementEligibility.WINDOW_INACTIVE,
    val lastRejectionReason: String? = null,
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
    fun startWindow(connectionGeneration: Long = 0L, streamEpoch: Long = 0L, windowId: String = "")
    fun processSample(sample: ImuSample): List<MeasurementEngineEvent>
    fun processBatch(samples: List<ImuSample>): List<MeasurementEngineEvent>
    fun handleDiscontinuity(event: ImuDiscontinuityEvent): List<MeasurementEngineEvent>
    fun stopWindow()
    fun reset(reason: String = "Manual reset")
}
