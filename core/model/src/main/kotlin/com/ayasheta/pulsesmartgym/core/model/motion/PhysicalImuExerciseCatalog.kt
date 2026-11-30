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
    val motionFamily: ExerciseMotionFamily,
    val supportLevel: ExerciseSupportLevel,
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
 * Authoritative profile-driven exercise catalog for single-IMU tracking.
 *
 * Groups all 18 catalog exercises by [ExerciseMotionFamily] and [ExerciseSupportLevel]
 * (`AUTO_TRACKING_READY`, `AUTO_TRACKING_CANDIDATE`, `MANUAL_ONLY`).
 */
object PhysicalImuExerciseCatalog {

    private val forearmCurlPlacement = PlacementInstruction(
        placement = SensorPlacement.FOREARM,
        bodySegment = "Lower forearm, just above the wrist",
        mountingOrientationDesc = "Strap snugly on the outer forearm with the sensor facing outward.",
        startingPosture = "Stand or sit in your starting curl position with your arm relaxed.",
        sideRequirement = "Wear on your primary working arm. Recalibrate if you switch arms.",
    )

    private val thighSquatPlacement = PlacementInstruction(
        placement = SensorPlacement.THIGH,
        bodySegment = "Front or outer mid-thigh",
        mountingOrientationDesc = "Strap snugly mid-thigh with the sensor facing forward or outward.",
        startingPosture = "Stand upright in your natural stance before starting the set.",
        sideRequirement = "Wear on either leg and keep the strap snug so it does not slide.",
    )

    private val upperArmRaisePlacement = PlacementInstruction(
        placement = SensorPlacement.UPPER_ARM,
        bodySegment = "Outer upper arm, mid-bicep level",
        mountingOrientationDesc = "Strap snugly on the outer upper arm facing outward.",
        startingPosture = "Hold the starting position with your arms resting at your sides.",
        sideRequirement = "Wear on your primary working arm.",
    )

    private val upperArmPressPlacement = PlacementInstruction(
        placement = SensorPlacement.UPPER_ARM,
        bodySegment = "Outer upper arm, mid-bicep level",
        mountingOrientationDesc = "Strap snugly on the outer upper arm facing outward.",
        startingPosture = "Hold the weights in your starting press position before pushing.",
        sideRequirement = "Wear on your primary working arm.",
    )

    private val upperBackHingePlacement = PlacementInstruction(
        placement = SensorPlacement.UPPER_BACK,
        bodySegment = "Upper back, between the shoulder blades",
        mountingOrientationDesc = "Secure with a chest/upper-back strap facing outward.",
        startingPosture = "Stand tall with the bar at hip level before hinging.",
        sideRequirement = "Keep the strap centered and snug across your upper torso.",
    )

    private val upperArmRowPlacement = PlacementInstruction(
        placement = SensorPlacement.UPPER_ARM,
        bodySegment = "Outer upper arm, mid-bicep level",
        mountingOrientationDesc = "Strap snugly on the outer upper arm facing outward.",
        startingPosture = "Set your bent-over row posture with arms extended before pulling.",
        sideRequirement = "Wear on your primary working arm.",
    )

    private fun autoEntry(
        exerciseId: String,
        exerciseName: String,
        profile: ExerciseMotionProfile,
        placementInstruction: PlacementInstruction,
        capabilityState: PhysicalCapabilityState = PhysicalCapabilityState.SOFTWARE_FIXTURE_VERIFIED,
        referenceEvidence: String,
        softwareVerification: String,
        physicalValidationStatus: String,
        limitationNotes: String,
    ) = PhysicalImuExerciseEntry(
        exerciseId = exerciseId,
        exerciseName = exerciseName,
        profile = profile,
        motionFamily = profile.motionFamily,
        supportLevel = profile.supportLevel,
        capabilityState = capabilityState,
        placementInstruction = placementInstruction,
        supportsRepCounting = true,
        supportsFullPartial = true,
        supportsAngularRom = true,
        supportsLinearRom = false,
        supportsTempo = true,
        supportsPeakAcceleration = true,
        calibrationRequired = true,
        referenceEvidence = referenceEvidence,
        softwareVerification = softwareVerification,
        physicalValidationStatus = physicalValidationStatus,
        limitationNotes = limitationNotes,
    )

    private fun manualEntry(
        exerciseId: String,
        exerciseName: String,
        motionFamily: ExerciseMotionFamily,
        reason: String,
        limitationNotes: String,
    ) = PhysicalImuExerciseEntry(
        exerciseId = exerciseId,
        exerciseName = exerciseName,
        profile = null,
        motionFamily = motionFamily,
        supportLevel = ExerciseSupportLevel.MANUAL_ONLY,
        capabilityState = PhysicalCapabilityState.MANUAL_ONLY,
        placementInstruction = null,
        supportsRepCounting = false,
        supportsFullPartial = false,
        supportsAngularRom = false,
        supportsLinearRom = false,
        supportsTempo = false,
        supportsPeakAcceleration = false,
        calibrationRequired = false,
        referenceEvidence = reason,
        softwareVerification = "Manual-only fallback verified",
        physicalValidationStatus = "Manual mode",
        limitationNotes = limitationNotes,
    )

    private val entriesById: Map<String, PhysicalImuExerciseEntry> = listOf(
        // 1. Elbow Flexion Family
        autoEntry(
            exerciseId = "ex_bicep_curl",
            exerciseName = "Dumbbell Bicep Curl",
            profile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE,
            placementInstruction = forearmCurlPlacement,
            referenceEvidence = "Pulse Algo repetition/exercise_profiles.py -> Bicep Curl",
            softwareVerification = "Verified against reference fixture & quantized BLE stream",
            physicalValidationStatus = "Pending physical hardware trials",
            limitationNotes = "Measures forearm pitch range; does not detect shoulder swing.",
        ),
        autoEntry(
            exerciseId = "ex_db_preacher_curl",
            exerciseName = "DB Preacher Curl",
            profile = ExerciseMotionProfile.PREACHER_CURL_FOREARM_CANDIDATE,
            placementInstruction = forearmCurlPlacement,
            referenceEvidence = "Elbow flexion family profile (forearm pitch)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures forearm pitch excursion on preacher pad.",
        ),

        // 2. Squat / Knee-Hip Flexion Family
        autoEntry(
            exerciseId = "ex_back_squat",
            exerciseName = "Barbell Back Squat",
            profile = ExerciseMotionProfile.SQUAT_THIGH_CANDIDATE,
            placementInstruction = thighSquatPlacement,
            referenceEvidence = "Pulse Algo repetition/exercise_profiles.py -> Squat",
            softwareVerification = "Verified against reference fixture & quantized BLE stream",
            physicalValidationStatus = "Pending physical hardware trials",
            limitationNotes = "Measures thigh angle (depth proxy), not barbell travel.",
        ),
        autoEntry(
            exerciseId = "ex_smith_squat",
            exerciseName = "Smith Squat",
            profile = ExerciseMotionProfile.SMITH_SQUAT_THIGH_CANDIDATE,
            placementInstruction = thighSquatPlacement,
            referenceEvidence = "Squat family profile (thigh pitch depth proxy)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures thigh angle excursion during guided squat.",
        ),
        autoEntry(
            exerciseId = "ex_leg_press",
            exerciseName = "Leg Press",
            profile = ExerciseMotionProfile.LEG_PRESS_THIGH_CANDIDATE,
            placementInstruction = thighSquatPlacement,
            referenceEvidence = "Squat family profile (thigh pitch excursion)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures thigh pitch excursion on leg press sled.",
        ),

        // 3. Shoulder Raise Family
        autoEntry(
            exerciseId = "ex_lateral_raise",
            exerciseName = "Dumbbell Lateral Raise",
            profile = ExerciseMotionProfile.LATERAL_RAISE_ARM_CANDIDATE,
            placementInstruction = upperArmRaisePlacement,
            referenceEvidence = "Shoulder raise family profile (upper-arm elevation)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures upper-arm elevation angle.",
        ),

        // 4. Press Family
        autoEntry(
            exerciseId = "ex_db_shoulder_press",
            exerciseName = "DB Shoulder Press",
            profile = ExerciseMotionProfile.SHOULDER_PRESS_ARM_CANDIDATE,
            placementInstruction = upperArmPressPlacement,
            referenceEvidence = "Press family profile (upper-arm drive)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures upper-arm angular drive rather than linear bar travel.",
        ),
        autoEntry(
            exerciseId = "ex_bench_press",
            exerciseName = "Barbell Bench Press",
            profile = ExerciseMotionProfile.BENCH_PRESS_ARM_CANDIDATE,
            placementInstruction = upperArmPressPlacement,
            referenceEvidence = "Press family profile (upper-arm horizontal-to-vertical)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures upper-arm angular excursion during press.",
        ),
        autoEntry(
            exerciseId = "ex_db_flat_press",
            exerciseName = "DB Flat Press",
            profile = ExerciseMotionProfile.BENCH_PRESS_ARM_CANDIDATE.copy(profileId = "db_flat_press_arm", displayName = "DB Flat Press (Upper Arm)"),
            placementInstruction = upperArmPressPlacement,
            referenceEvidence = "Press family profile (upper-arm drive)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures upper-arm angular excursion during press.",
        ),
        autoEntry(
            exerciseId = "ex_db_incline_press",
            exerciseName = "DB Incline Press",
            profile = ExerciseMotionProfile.INCLINE_PRESS_ARM_CANDIDATE,
            placementInstruction = upperArmPressPlacement,
            referenceEvidence = "Press family profile (incline upper-arm drive)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures upper-arm angular excursion on incline bench.",
        ),

        // 5. Hip Hinge Family
        autoEntry(
            exerciseId = "ex_romanian_deadlift",
            exerciseName = "Romanian Deadlift",
            profile = ExerciseMotionProfile.ROMANIAN_DEADLIFT_BACK_CANDIDATE,
            placementInstruction = upperBackHingePlacement,
            referenceEvidence = "Hip hinge family profile (upper-back sagittal pitch)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures torso hinge angle; cannot detect lumbar rounding.",
        ),

        // 6. Row / Pull Family
        autoEntry(
            exerciseId = "ex_barbell_row",
            exerciseName = "Bent-Over Barbell Row",
            profile = ExerciseMotionProfile.BARBELL_ROW_ARM_CANDIDATE,
            placementInstruction = upperArmRowPlacement,
            referenceEvidence = "Row/pull family profile (upper-arm pull)",
            softwareVerification = "Family profile verified in motion engine",
            physicalValidationStatus = "Beta candidate — pending physical trials",
            limitationNotes = "Measures upper-arm pull excursion.",
        ),
        manualEntry(
            exerciseId = "ex_cable_row",
            exerciseName = "Cable Row",
            motionFamily = ExerciseMotionFamily.ROW_PULL,
            reason = "Seated cable row kinematics require multi-segment or cable-travel sensing.",
            limitationNotes = "Use Manual Mode to log sets and reps.",
        ),
        manualEntry(
            exerciseId = "ex_lat_pulldown",
            exerciseName = "Lat Pulldown",
            motionFamily = ExerciseMotionFamily.ROW_PULL,
            reason = "Overhead cable pulldown requires dual-sensor or cable-travel sensing.",
            limitationNotes = "Use Manual Mode to log sets and reps.",
        ),

        // 7. Manual / Specialized Isolation Exercises
        manualEntry(
            exerciseId = "ex_tricep_pushdown",
            exerciseName = "Cable Tricep Pushdown",
            motionFamily = ExerciseMotionFamily.ISOLATION_AND_CALF,
            reason = "Cable pushdown elbow kinematics differ from free-weight overhead extension.",
            limitationNotes = "Use Manual Mode to log sets and reps.",
        ),
        manualEntry(
            exerciseId = "ex_cable_fly",
            exerciseName = "Cable Fly",
            motionFamily = ExerciseMotionFamily.ISOLATION_AND_CALF,
            reason = "Horizontal cable fly motion spans multiple planes.",
            limitationNotes = "Use Manual Mode to log sets and reps.",
        ),
        manualEntry(
            exerciseId = "ex_leg_extension",
            exerciseName = "Leg Extension",
            motionFamily = ExerciseMotionFamily.ISOLATION_AND_CALF,
            reason = "Seated thigh pad keeps thigh stationary; requires shin sensor.",
            limitationNotes = "Use Manual Mode to log sets and reps.",
        ),
        manualEntry(
            exerciseId = "ex_calf_raise",
            exerciseName = "Standing Calf Raises",
            motionFamily = ExerciseMotionFamily.ISOLATION_AND_CALF,
            reason = "Ankle plantarflexion excursion is too small for upper-limb/thigh IMU.",
            limitationNotes = "Use Manual Mode to log sets and reps.",
        ),
    ).associateBy { it.exerciseId }

    fun findEntry(exerciseId: String?): PhysicalImuExerciseEntry? =
        exerciseId?.let { entriesById[it] }

    fun findProfile(exerciseId: String?): ExerciseMotionProfile? =
        findEntry(exerciseId)?.profile

    fun readyEntries(): List<PhysicalImuExerciseEntry> =
        entriesById.values.filter { it.supportLevel == ExerciseSupportLevel.AUTO_TRACKING_READY }

    fun candidateEntries(): List<PhysicalImuExerciseEntry> =
        entriesById.values.filter { it.supportLevel == ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE }

    fun manualOnlyEntries(): List<PhysicalImuExerciseEntry> =
        entriesById.values.filter { it.supportLevel == ExerciseSupportLevel.MANUAL_ONLY }

    fun supportedEntries(): List<PhysicalImuExerciseEntry> =
        entriesById.values.filter { it.profile != null }

    fun allEntries(): List<PhysicalImuExerciseEntry> =
        entriesById.values.toList()
}
