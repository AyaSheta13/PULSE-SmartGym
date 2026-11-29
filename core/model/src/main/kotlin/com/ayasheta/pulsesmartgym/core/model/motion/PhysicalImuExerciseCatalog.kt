package com.ayasheta.pulsesmartgym.core.model.motion

enum class PhysicalCapabilityState(val label: String) {
    MANUAL_ONLY("Manual Only"),
    REFERENCE_PROFILE_AVAILABLE("Reference Profile Available"),
    SOFTWARE_FIXTURE_VERIFIED("Software Fixture Verified"),
    CALIBRATION_REQUIRED("Calibration Required"),
    MEASUREMENT_READY_CANDIDATE("Measurement-Ready Candidate"),
    PHYSICALLY_VALIDATED("Physically Validated"),
    UNSUPPORTED("Unsupported"),
}

data class PlacementInstruction(
    val placement: SensorPlacement,
    val bodySegment: String,
    val mountingOrientationDesc: String,
    val startingPosture: String,
    val sideRequirement: String,
)

data class PhysicalImuExerciseEntry(
    val exerciseId: String,
    val exerciseName: String,
    val profile: ExerciseMotionProfile?,
    val capabilityState: PhysicalCapabilityState,
    val placementInstruction: PlacementInstruction?,
    val supportsRepCounting: Boolean,
    val supportsFullPartial: Boolean,
    val supportsAngularRom: Boolean,
    val supportsLinearRom: Boolean,
    val supportsTempo: Boolean,
    val supportsPeakAcceleration: Boolean,
    val calibrationRequired: Boolean,
    val referenceEvidence: String,
    val softwareVerification: String,
    val physicalValidationStatus: String,
    val limitationNotes: String,
)

/**
 * Authoritative physical single-IMU exercise profile catalog.
 *
 * Maps ONLY explicitly audited and compatible Android exercise IDs to versioned [ExerciseMotionProfile]
 * definitions. Unsupported or linear-displacement exercises remain manual-only for physical hardware.
 */
object PhysicalImuExerciseCatalog {

    private val bicepCurlPlacement = PlacementInstruction(
        placement = SensorPlacement.FOREARM,
        bodySegment = "Distal dorsal forearm (just proximal to the wrist)",
        mountingOrientationDesc = "Align +X along forearm toward wrist, +Y lateral, +Z outward from skin.",
        startingPosture = "Stand upright with arm relaxed vertically at your side, palm neutral/supinated.",
        sideRequirement = "Mount on the primary working arm; switch placement calibration if switching arms.",
    )

    private val squatPlacement = PlacementInstruction(
        placement = SensorPlacement.THIGH,
        bodySegment = "Anterior/lateral mid-thigh",
        mountingOrientationDesc = "Align +X along thigh toward knee, +Y lateral, +Z outward from skin.",
        startingPosture = "Stand upright with feet shoulder-width apart in your natural squat stance.",
        sideRequirement = "Mount on either dominant thigh; keep strap tight to prevent soft-tissue slip.",
    )

    private val entriesById: Map<String, PhysicalImuExerciseEntry> = listOf(
        PhysicalImuExerciseEntry(
            exerciseId = "ex_bicep_curl",
            exerciseName = "Dumbbell Bicep Curl",
            profile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE,
            capabilityState = PhysicalCapabilityState.SOFTWARE_FIXTURE_VERIFIED,
            placementInstruction = bicepCurlPlacement,
            supportsRepCounting = true,
            supportsFullPartial = true,
            supportsAngularRom = true,
            supportsLinearRom = false,
            supportsTempo = true,
            supportsPeakAcceleration = true,
            calibrationRequired = true,
            referenceEvidence = "Pulse Algo repetition/exercise_profiles.py -> Bicep Curl",
            softwareVerification = "Verified against reference fixture & quantized BLE stream in H4",
            physicalValidationStatus = "Pending H6 physical human trials",
            limitationNotes = "Measures distal forearm pitch excursion; cannot observe shoulder swing or elbow flare.",
        ),
        PhysicalImuExerciseEntry(
            exerciseId = "ex_back_squat",
            exerciseName = "Barbell Back Squat",
            profile = ExerciseMotionProfile.SQUAT_THIGH_CANDIDATE,
            capabilityState = PhysicalCapabilityState.SOFTWARE_FIXTURE_VERIFIED,
            placementInstruction = squatPlacement,
            supportsRepCounting = true,
            supportsFullPartial = true,
            supportsAngularRom = true,
            supportsLinearRom = false,
            supportsTempo = true,
            supportsPeakAcceleration = true,
            calibrationRequired = true,
            referenceEvidence = "Pulse Algo repetition/exercise_profiles.py -> Squat",
            softwareVerification = "Verified against reference fixture & quantized BLE stream in H4",
            physicalValidationStatus = "Pending H6 physical human trials",
            limitationNotes = "Measures thigh sagittal pitch excursion (depth proxy), NOT knee joint angle or barbell travel.",
        ),
        PhysicalImuExerciseEntry(
            exerciseId = "ex_db_shoulder_press",
            exerciseName = "DB Shoulder Press",
            profile = null,
            capabilityState = PhysicalCapabilityState.MANUAL_ONLY,
            placementInstruction = null,
            supportsRepCounting = false,
            supportsFullPartial = false,
            supportsAngularRom = false,
            supportsLinearRom = false,
            supportsTempo = false,
            supportsPeakAcceleration = false,
            calibrationRequired = false,
            referenceEvidence = "Pulse Algo uses vertical_disp_cm (not implemented in angular-only Android engine)",
            softwareVerification = "Manual-only fallback verified",
            physicalValidationStatus = "Unsupported in angular-only H4 engine",
            limitationNotes = "Requires verified vertical displacement estimator before enabling physical auto-tracking.",
        ),
        PhysicalImuExerciseEntry(
            exerciseId = "ex_tricep_pushdown",
            exerciseName = "Cable Tricep Pushdown",
            profile = null,
            capabilityState = PhysicalCapabilityState.MANUAL_ONLY,
            placementInstruction = null,
            supportsRepCounting = false,
            supportsFullPartial = false,
            supportsAngularRom = false,
            supportsLinearRom = false,
            supportsTempo = false,
            supportsPeakAcceleration = false,
            calibrationRequired = false,
            referenceEvidence = "Reference has overhead Triceps Extension; cable pushdown kinematics differ",
            softwareVerification = "Manual-only fallback verified",
            physicalValidationStatus = "Unmapped pending H6 physical validation",
            limitationNotes = "Do not assume Cable Tricep Pushdown matches overhead Triceps Extension without trials.",
        ),
        PhysicalImuExerciseEntry(
            exerciseId = "ex_leg_extension",
            exerciseName = "Leg Extension",
            profile = null,
            capabilityState = PhysicalCapabilityState.MANUAL_ONLY,
            placementInstruction = null,
            supportsRepCounting = false,
            supportsFullPartial = false,
            supportsAngularRom = false,
            supportsLinearRom = false,
            supportsTempo = false,
            supportsPeakAcceleration = false,
            calibrationRequired = false,
            referenceEvidence = "Thigh-only IMU on seat pad has small (~8.5-16 deg) excursion; cannot measure knee angle",
            softwareVerification = "Manual-only fallback verified",
            physicalValidationStatus = "Unsupported without shank IMU or physical pad trials",
            limitationNotes = "Thigh remains largely on seat pad; full knee angle requires a shank IMU.",
        ),
        PhysicalImuExerciseEntry(
            exerciseId = "ex_smith_squat",
            exerciseName = "Smith Squat",
            profile = null,
            capabilityState = PhysicalCapabilityState.MANUAL_ONLY,
            placementInstruction = null,
            supportsRepCounting = false,
            supportsFullPartial = false,
            supportsAngularRom = false,
            supportsLinearRom = false,
            supportsTempo = false,
            supportsPeakAcceleration = false,
            calibrationRequired = false,
            referenceEvidence = "Guided Smith bar alters torso/thigh kinematics vs free-weight Back Squat",
            softwareVerification = "Manual-only fallback verified",
            physicalValidationStatus = "Unmapped pending H6 physical validation",
            limitationNotes = "Not auto-mapped to free-weight Squat profile without physical validation.",
        ),
    ).associateBy { it.exerciseId }

    fun findEntry(exerciseId: String?): PhysicalImuExerciseEntry? =
        exerciseId?.let { entriesById[it] }

    fun findProfile(exerciseId: String?): ExerciseMotionProfile? =
        findEntry(exerciseId)?.profile

    fun supportedEntries(): List<PhysicalImuExerciseEntry> =
        entriesById.values.filter { it.profile != null }

    fun allEntries(): List<PhysicalImuExerciseEntry> =
        entriesById.values.toList()
}
