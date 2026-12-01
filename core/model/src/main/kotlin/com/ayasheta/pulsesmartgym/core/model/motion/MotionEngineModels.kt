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

enum class MotionAlgorithmVersion {
    V1_H3_REFERENCE,
    V2_QUATERNION_ANGULAR,
    V2_LINEAR_CYCLE,
    V2_COMPOUND_MULTI_SIGNAL,
}

enum class MotionTrackingStrategyType {
    V1_H3_REFERENCE,
    ANGULAR_QUATERNION,
    LINEAR_CYCLE,
    COMPOUND_PRESS_PULL,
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

enum class ExerciseSupportLevel(val label: String) {
    AUTO_TRACKING_READY("Auto-Tracking"),
    AUTO_TRACKING_CANDIDATE("Beta Auto-Tracking"),
    MANUAL_ONLY("Manual Only"),
}

enum class ExerciseMotionFamily(
    val displayName: String,
    val description: String,
) {
    ELBOW_FLEXION("Elbow Flexion", "Forearm pitch curl motion"),
    SQUAT_KNEE_HIP_FLEXION("Squat Pattern", "Thigh sagittal pitch depth motion"),
    SHOULDER_RAISE("Shoulder Raise", "Arm elevation / abduction motion"),
    PRESS("Press Pattern", "Arm pressing drive motion"),
    HIP_HINGE("Hip Hinge", "Torso sagittal hinge motion"),
    ROW_PULL("Row / Pull", "Upper-arm / torso pulling motion"),
    ISOLATION_AND_CALF("Manual / Specialized", "Requires multi-sensor or specialized placement"),
}

enum class SensorPlacement(val wireKey: String, val displayName: String) {
    FOREARM("forearm", "Forearm"),
    UPPER_ARM("upper_arm", "Upper Arm"),
    THIGH("thigh", "Thigh"),
    UPPER_BACK("upper_back", "Upper Back"),
    SHANK("shank", "Shin"),
}

enum class MountingOrientation(
    val shortLabel: String,
    val displayName: String,
    val axisMapX: Int,
    val axisMapY: Int,
    val axisMapZ: Int,
    val signX: Float,
    val signY: Float,
    val signZ: Float,
    val description: String,
    val plainDescription: String,
) {
    IDENTITY(
        shortLabel = "Default",
        displayName = "Default",
        axisMapX = 0,
        axisMapY = 1,
        axisMapZ = 2,
        signX = 1f,
        signY = 1f,
        signZ = 1f,
        description = "+X along limb toward distal joint, +Y lateral, +Z outward from skin.",
        plainDescription = "Standard upright mounting with the logo facing outward.",
    ),
    FLIPPED_180_Z(
        shortLabel = "Upside Down",
        displayName = "Upside Down",
        axisMapX = 0,
        axisMapY = 1,
        axisMapZ = 2,
        signX = -1f,
        signY = -1f,
        signZ = 1f,
        description = "Pod mounted upside-down on limb (+Z still outward, X/Y reversed).",
        plainDescription = "Sensor rotated 180° upside down, still facing outward.",
    ),
    FLIPPED_180_X(
        shortLabel = "Face Down",
        displayName = "Face Down",
        axisMapX = 0,
        axisMapY = 1,
        axisMapZ = 2,
        signX = 1f,
        signY = -1f,
        signZ = -1f,
        description = "Pod flipped face-down against strap (+X along limb, -Z outward).",
        plainDescription = "Sensor flipped face-down against the strap.",
    ),
    ROTATED_90_Z_CW(
        shortLabel = "Rotate Right",
        displayName = "Rotate Right",
        axisMapX = 1,
        axisMapY = 0,
        axisMapZ = 2,
        signX = 1f,
        signY = -1f,
        signZ = 1f,
        description = "Pod rotated 90 degrees clockwise on limb surface.",
        plainDescription = "Sensor turned 90° clockwise on the strap.",
    ),
    ROTATED_90_Z_CCW(
        shortLabel = "Rotate Left",
        displayName = "Rotate Left",
        axisMapX = 1,
        axisMapY = 0,
        axisMapZ = 2,
        signX = -1f,
        signY = 1f,
        signZ = 1f,
        description = "Pod rotated 90 degrees counter-clockwise on limb surface.",
        plainDescription = "Sensor turned 90° counter-clockwise on the strap.",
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
    val motionFamily: ExerciseMotionFamily = ExerciseMotionFamily.ELBOW_FLEXION,
    val supportLevel: ExerciseSupportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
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
    val maxPauseToleranceSec: Float = 6.0f,
    val maxHealthyGyroDps: Float = 260.0f,
    val peakProminenceDeg: Float = 45.0f,
    val peakMinDistanceSec: Float = 0.80f,
    val peakHeightThresholdDeg: Float = -1e9f,
    val classifyBelowTargetAsPartial: Boolean = false,
    val observableScope: String = "",
    val singleImuLimitations: String = "",
    val strategyType: MotionTrackingStrategyType = MotionTrackingStrategyType.ANGULAR_QUATERNION,
    val algorithmVersion: MotionAlgorithmVersion = MotionAlgorithmVersion.V2_QUATERNION_ANGULAR,
    val signalLabel: String = "Segment Excursion (°)",
    val signalUnitLabel: String = "deg",
    val metricDefinition: String = "QUATERNION_EXCURSION_DEG",
    val supportsAngularRom: Boolean = true,
    val supportsLinearRom: Boolean = false,
    val supportsFullPartial: Boolean = true,
    val linearEnterAccelMps2: Float = 1.35f,
    val linearPeakAccelMps2: Float = 2.4f,
    val linearMinVelocityMps: Float = 0.14f,
    val allowAutoPolarity: Boolean = true,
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
            strategyType = MotionTrackingStrategyType.V1_H3_REFERENCE,
            algorithmVersion = MotionAlgorithmVersion.V1_H3_REFERENCE,
            signalLabel = "Pitch (°)",
            signalUnitLabel = "deg",
            metricDefinition = "H3_EULER_PITCH_DEG",
            allowAutoPolarity = false,
        )

        /**
         * Audited from `repetition/exercise_profiles.py` -> "Bicep Curl".
         */
        val BICEP_CURL_FOREARM_CANDIDATE = ExerciseMotionProfile(
            profileId = "bicep_curl_forearm",
            profileVersion = 2,
            displayName = "Bicep Curl (Forearm)",
            candidatePlacement = "forearm",
            placement = SensorPlacement.FOREARM,
            motionFamily = ExerciseMotionFamily.ELBOW_FLEXION,
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_READY,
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
            signalLabel = "Forearm Excursion (°)",
        )

        /**
         * Audited from `repetition/exercise_profiles.py` -> "Squat".
         * Measures thigh sagittal pitch excursion (not knee joint angle or barbell travel).
         */
        val SQUAT_THIGH_CANDIDATE = ExerciseMotionProfile(
            profileId = "squat_thigh",
            profileVersion = 2,
            displayName = "Squat (Thigh)",
            candidatePlacement = "thigh",
            placement = SensorPlacement.THIGH,
            motionFamily = ExerciseMotionFamily.SQUAT_KNEE_HIP_FLEXION,
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_READY,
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
            signalLabel = "Thigh Depth (°)",
        )

        val PREACHER_CURL_FOREARM_CANDIDATE = BICEP_CURL_FOREARM_CANDIDATE.copy(
            profileId = "preacher_curl_forearm",
            profileVersion = 1,
            displayName = "Preacher Curl (Forearm)",
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            enterExcursionDeg = 12.0f,
            minValidRomDeg = 50.0f,
            targetRomMinDeg = 75.0f,
            targetRomIdealDeg = 100.0f,
            returnExcursionDeg = 12.0f,
            peakProminenceDeg = 35.0f,
            peakHeightThresholdDeg = 48.0f,
        )

        val SMITH_SQUAT_THIGH_CANDIDATE = SQUAT_THIGH_CANDIDATE.copy(
            profileId = "smith_squat_thigh",
            profileVersion = 1,
            displayName = "Smith Squat (Thigh)",
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            minValidRomDeg = 40.0f,
            targetRomMinDeg = 58.0f,
            targetRomIdealDeg = 72.0f,
        )

        val LEG_PRESS_THIGH_CANDIDATE = SQUAT_THIGH_CANDIDATE.copy(
            profileId = "leg_press_thigh",
            profileVersion = 1,
            displayName = "Leg Press (Thigh)",
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            directionUp = true,
            outboundIsConcentric = false,
            enterExcursionDeg = 10.0f,
            minValidRomDeg = 38.0f,
            targetRomMinDeg = 55.0f,
            targetRomIdealDeg = 70.0f,
            returnExcursionDeg = 10.0f,
        )

        val LATERAL_RAISE_ARM_CANDIDATE = ExerciseMotionProfile(
            profileId = "lateral_raise_arm",
            profileVersion = 1,
            displayName = "Lateral Raise (Upper Arm)",
            candidatePlacement = "upper_arm",
            placement = SensorPlacement.UPPER_ARM,
            motionFamily = ExerciseMotionFamily.SHOULDER_RAISE,
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            directionUp = true,
            outboundIsConcentric = true,
            enterExcursionDeg = 12.0f,
            minValidRomDeg = 45.0f,
            targetRomMinDeg = 68.0f,
            targetRomIdealDeg = 85.0f,
            returnExcursionDeg = 12.0f,
            reversalHysteresisDeg = 8.0f,
            exitApexMarginDeg = 6.0f,
            minStartRateDps = 10.0f,
            topRateThreshDps = 16.0f,
            minRepDurationSec = 0.70f,
            maxRepDurationSec = 8.0f,
            maxHealthyGyroDps = 220.0f,
            peakProminenceDeg = 35.0f,
            peakMinDistanceSec = 0.80f,
            peakHeightThresholdDeg = 45.0f,
            classifyBelowTargetAsPartial = true,
            observableScope = "Upper-arm abduction pitch excursion and raise/lower tempo.",
            singleImuLimitations = "Cannot observe torso swing or scapular elevation.",
        )

        fun pressProfile(
            profileId: String,
            displayName: String,
            minValidRomDeg: Float = 38.0f,
            targetRomMinDeg: Float = 55.0f,
            targetRomIdealDeg: Float = 75.0f,
        ) = ExerciseMotionProfile(
            profileId = profileId,
            profileVersion = 1,
            displayName = displayName,
            candidatePlacement = "upper_arm",
            placement = SensorPlacement.UPPER_ARM,
            motionFamily = ExerciseMotionFamily.PRESS,
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            directionUp = true,
            outboundIsConcentric = true,
            enterExcursionDeg = 10.0f,
            minValidRomDeg = minValidRomDeg,
            targetRomMinDeg = targetRomMinDeg,
            targetRomIdealDeg = targetRomIdealDeg,
            returnExcursionDeg = 10.0f,
            reversalHysteresisDeg = 7.0f,
            exitApexMarginDeg = 6.0f,
            minStartRateDps = 8.0f,
            topRateThreshDps = 14.0f,
            minRepDurationSec = 0.70f,
            maxRepDurationSec = 10.0f,
            maxHealthyGyroDps = 220.0f,
            peakProminenceDeg = 30.0f,
            peakMinDistanceSec = 0.80f,
            peakHeightThresholdDeg = 38.0f,
            classifyBelowTargetAsPartial = true,
            observableScope = "Upper-arm elevation pitch excursion and pressing tempo.",
            singleImuLimitations = "Measures upper-arm angular drive rather than linear bar travel.",
            strategyType = MotionTrackingStrategyType.COMPOUND_PRESS_PULL,
            algorithmVersion = MotionAlgorithmVersion.V2_COMPOUND_MULTI_SIGNAL,
            signalLabel = "Arm Drive (°)",
        )

        val SHOULDER_PRESS_ARM_CANDIDATE = pressProfile("shoulder_press_arm", "Shoulder Press (Upper Arm)")
        val BENCH_PRESS_ARM_CANDIDATE = pressProfile("bench_press_arm", "Bench Press (Upper Arm)", 32.0f, 48.0f, 65.0f)
        val INCLINE_PRESS_ARM_CANDIDATE = pressProfile("incline_press_arm", "Incline Press (Upper Arm)", 34.0f, 50.0f, 68.0f)

        val ROMANIAN_DEADLIFT_BACK_CANDIDATE = ExerciseMotionProfile(
            profileId = "rdl_upper_back",
            profileVersion = 1,
            displayName = "Romanian Deadlift (Upper Back)",
            candidatePlacement = "upper_back",
            placement = SensorPlacement.UPPER_BACK,
            motionFamily = ExerciseMotionFamily.HIP_HINGE,
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            directionUp = false,
            outboundIsConcentric = false,
            enterExcursionDeg = 12.0f,
            minValidRomDeg = 40.0f,
            targetRomMinDeg = 60.0f,
            targetRomIdealDeg = 80.0f,
            returnExcursionDeg = 12.0f,
            reversalHysteresisDeg = 7.0f,
            exitApexMarginDeg = 6.0f,
            minStartRateDps = 8.0f,
            topRateThreshDps = 14.0f,
            minRepDurationSec = 0.90f,
            maxRepDurationSec = 12.0f,
            maxHealthyGyroDps = 160.0f,
            peakProminenceDeg = 30.0f,
            peakMinDistanceSec = 0.90f,
            peakHeightThresholdDeg = 40.0f,
            classifyBelowTargetAsPartial = true,
            observableScope = "Torso sagittal hinge excursion and eccentric/concentric tempo.",
            singleImuLimitations = "Cannot distinguish lumbar flexion from pure hip hinge.",
        )

        val BARBELL_ROW_ARM_CANDIDATE = ExerciseMotionProfile(
            profileId = "barbell_row_arm",
            profileVersion = 1,
            displayName = "Barbell Row (Upper Arm)",
            candidatePlacement = "upper_arm",
            placement = SensorPlacement.UPPER_ARM,
            motionFamily = ExerciseMotionFamily.ROW_PULL,
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            directionUp = true,
            outboundIsConcentric = true,
            enterExcursionDeg = 10.0f,
            minValidRomDeg = 35.0f,
            targetRomMinDeg = 52.0f,
            targetRomIdealDeg = 70.0f,
            returnExcursionDeg = 10.0f,
            reversalHysteresisDeg = 7.0f,
            exitApexMarginDeg = 5.0f,
            minStartRateDps = 8.0f,
            topRateThreshDps = 14.0f,
            minRepDurationSec = 0.65f,
            maxRepDurationSec = 9.0f,
            maxHealthyGyroDps = 220.0f,
            peakProminenceDeg = 28.0f,
            peakMinDistanceSec = 0.75f,
            peakHeightThresholdDeg = 35.0f,
            classifyBelowTargetAsPartial = true,
            observableScope = "Upper-arm pull excursion and row cadence.",
            singleImuLimitations = "Does not measure torso angle stability.",
            strategyType = MotionTrackingStrategyType.COMPOUND_PRESS_PULL,
            algorithmVersion = MotionAlgorithmVersion.V2_COMPOUND_MULTI_SIGNAL,
            signalLabel = "Arm Pull Excursion (°)",
        )

        val TRICEP_PUSHDOWN_FOREARM_CANDIDATE = BICEP_CURL_FOREARM_CANDIDATE.copy(
            profileId = "tricep_pushdown_forearm",
            profileVersion = 1,
            displayName = "Tricep Pushdown (Forearm)",
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            directionUp = false,
            outboundIsConcentric = true,
            enterExcursionDeg = 12.0f,
            minValidRomDeg = 55.0f,
            targetRomMinDeg = 75.0f,
            targetRomIdealDeg = 95.0f,
            returnExcursionDeg = 12.0f,
            signalLabel = "Forearm Extension (°)",
            observableScope = "Forearm downward extension excursion and lock-out tempo.",
            singleImuLimitations = "Cannot detect shoulder forward lean or elbow drift.",
        )

        val LEG_EXTENSION_SHANK_CANDIDATE = ExerciseMotionProfile(
            profileId = "leg_extension_shank",
            profileVersion = 1,
            displayName = "Leg Extension (Shin)",
            candidatePlacement = "shank",
            placement = SensorPlacement.SHANK,
            motionFamily = ExerciseMotionFamily.SQUAT_KNEE_HIP_FLEXION,
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            directionUp = true,
            outboundIsConcentric = true,
            enterExcursionDeg = 12.0f,
            minValidRomDeg = 50.0f,
            targetRomMinDeg = 70.0f,
            targetRomIdealDeg = 85.0f,
            returnExcursionDeg = 12.0f,
            reversalHysteresisDeg = 8.0f,
            exitApexMarginDeg = 6.0f,
            minStartRateDps = 10.0f,
            topRateThreshDps = 16.0f,
            minRepDurationSec = 0.70f,
            maxRepDurationSec = 9.0f,
            maxHealthyGyroDps = 220.0f,
            peakProminenceDeg = 35.0f,
            peakMinDistanceSec = 0.80f,
            peakHeightThresholdDeg = 45.0f,
            classifyBelowTargetAsPartial = true,
            signalLabel = "Shin Extension (°)",
            observableScope = "Lower-leg (shin) extension angular excursion and tempo.",
            singleImuLimitations = "Seated hip angle and pad position are not directly measured.",
        )

        val CABLE_FLY_ARM_CANDIDATE = pressProfile(
            profileId = "cable_fly_arm",
            displayName = "Cable Fly (Upper Arm)",
            minValidRomDeg = 40.0f,
            targetRomMinDeg = 60.0f,
            targetRomIdealDeg = 80.0f,
        ).copy(
            signalLabel = "Arm Fly Excursion (°)",
            observableScope = "Upper-arm horizontal adduction excursion and tempo.",
            singleImuLimitations = "Single upper-arm pod does not measure torso lean or bilateral symmetry.",
        )

        val CABLE_ROW_LINEAR_CANDIDATE = ExerciseMotionProfile(
            profileId = "cable_row_linear",
            profileVersion = 1,
            displayName = "Cable Row (Linear Drive)",
            candidatePlacement = "forearm",
            placement = SensorPlacement.FOREARM,
            motionFamily = ExerciseMotionFamily.ROW_PULL,
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            outboundIsConcentric = true,
            minRepDurationSec = 0.70f,
            maxRepDurationSec = 9.0f,
            classifyBelowTargetAsPartial = false,
            strategyType = MotionTrackingStrategyType.LINEAR_CYCLE,
            algorithmVersion = MotionAlgorithmVersion.V2_LINEAR_CYCLE,
            signalLabel = "Linear Drive (m/s²)",
            signalUnitLabel = "m/s²",
            metricDefinition = "LINEAR_CYCLE_ACCEL_MPS2",
            supportsAngularRom = false,
            supportsLinearRom = false,
            supportsFullPartial = false,
            linearEnterAccelMps2 = 1.25f,
            linearPeakAccelMps2 = 2.1f,
            linearMinVelocityMps = 0.12f,
            observableScope = "Repetition count, pull/return tempo, and peak linear drive acceleration.",
            singleImuLimitations = "Does not report cable travel distance (cm) or angular ROM.",
        )

        val LAT_PULLDOWN_LINEAR_CANDIDATE = ExerciseMotionProfile(
            profileId = "lat_pulldown_linear",
            profileVersion = 1,
            displayName = "Lat Pulldown (Linear Drive)",
            candidatePlacement = "forearm",
            placement = SensorPlacement.FOREARM,
            motionFamily = ExerciseMotionFamily.ROW_PULL,
            supportLevel = ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE,
            outboundIsConcentric = true,
            minRepDurationSec = 0.70f,
            maxRepDurationSec = 9.0f,
            classifyBelowTargetAsPartial = false,
            strategyType = MotionTrackingStrategyType.LINEAR_CYCLE,
            algorithmVersion = MotionAlgorithmVersion.V2_LINEAR_CYCLE,
            signalLabel = "Linear Drive (m/s²)",
            signalUnitLabel = "m/s²",
            metricDefinition = "LINEAR_CYCLE_ACCEL_MPS2",
            supportsAngularRom = false,
            supportsLinearRom = false,
            supportsFullPartial = false,
            linearEnterAccelMps2 = 1.25f,
            linearPeakAccelMps2 = 2.1f,
            linearMinVelocityMps = 0.12f,
            observableScope = "Repetition count, pulldown/return tempo, and peak linear drive acceleration.",
            singleImuLimitations = "Does not report bar travel distance (cm) or angular ROM.",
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
    val romDeg: Double?,
    val totalDurationMs: Long,
    val concentricDurationMs: Long,
    val eccentricDurationMs: Long,
    val peakGyroDps: Double,
    val peakDynamicAccelMps2: Double?,
    val formScore: Int?,
    val origin: HardwareDataOrigin,
    val windowId: String = "",
    val profileId: String = "",
    val profileVersion: Int = 1,
    val calibrationRevision: Long = 0L,
    val timestampUs: Long = 0L,
    val connectionGeneration: Long = 0L,
    val streamEpoch: Long = 0L,
    val confidence: Float = 1.0f,
    val rejectionReason: String? = null,
    val strategyType: MotionTrackingStrategyType = MotionTrackingStrategyType.ANGULAR_QUATERNION,
    val algorithmVersion: MotionAlgorithmVersion = MotionAlgorithmVersion.V2_QUATERNION_ANGULAR,
    val metricDefinition: String = "QUATERNION_EXCURSION_DEG",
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
    val invertedMotionDetected: Boolean = false,
    val currentCycleMaxDeg: Float = 0f,
    val strategyType: MotionTrackingStrategyType = MotionTrackingStrategyType.ANGULAR_QUATERNION,
    val signalLabel: String = "Segment Excursion (°)",
    val signalUnitLabel: String = "deg",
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
