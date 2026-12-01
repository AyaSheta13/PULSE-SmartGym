package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.data.local.database.ExerciseCatalogSeed
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuSampleQuality
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionFamily
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseSupportLevel
import com.ayasheta.pulsesmartgym.core.model.motion.MotionAlgorithmVersion
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.MotionTrackingStrategyType
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.SensorCoordinateTransform
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class MotionFamilyAndEngineExpansionTest {

    @Test
    fun catalog_mapsAll18SeededExercisesToFamiliesAndSupportLevels() {
        val seededIds = ExerciseCatalogSeed.defaultExercises.map { it.id }
        assertEquals(18, seededIds.size)

        seededIds.forEach { id ->
            val entry = PhysicalImuExerciseCatalog.findEntry(id)
            assertNotNull("Missing PhysicalImuExerciseCatalog entry for $id", entry)
        }

        assertEquals(2, PhysicalImuExerciseCatalog.readyEntries().size)
        assertEquals(15, PhysicalImuExerciseCatalog.candidateEntries().size)
        assertEquals(1, PhysicalImuExerciseCatalog.manualOnlyEntries().size)
        assertEquals(17, PhysicalImuExerciseCatalog.supportedEntries().size)

        // Spot-check family & placement assignments
        assertEquals(ExerciseMotionFamily.ELBOW_FLEXION, PhysicalImuExerciseCatalog.findEntry("ex_bicep_curl")?.motionFamily)
        assertEquals(ExerciseMotionFamily.SHOULDER_RAISE, PhysicalImuExerciseCatalog.findEntry("ex_lateral_raise")?.motionFamily)
        assertEquals(ExerciseMotionFamily.PRESS, PhysicalImuExerciseCatalog.findEntry("ex_db_shoulder_press")?.motionFamily)
        assertEquals(ExerciseMotionFamily.HIP_HINGE, PhysicalImuExerciseCatalog.findEntry("ex_romanian_deadlift")?.motionFamily)
        assertEquals(ExerciseMotionFamily.ROW_PULL, PhysicalImuExerciseCatalog.findEntry("ex_barbell_row")?.motionFamily)
        assertEquals(ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE, PhysicalImuExerciseCatalog.findEntry("ex_leg_extension")?.supportLevel)
        assertEquals(SensorPlacement.SHANK, PhysicalImuExerciseCatalog.findEntry("ex_leg_extension")?.profile?.placement)
        assertEquals(MotionTrackingStrategyType.LINEAR_CYCLE, PhysicalImuExerciseCatalog.findEntry("ex_cable_row")?.profile?.strategyType)
        assertEquals(MotionTrackingStrategyType.LINEAR_CYCLE, PhysicalImuExerciseCatalog.findEntry("ex_lat_pulldown")?.profile?.strategyType)
        assertEquals(ExerciseSupportLevel.MANUAL_ONLY, PhysicalImuExerciseCatalog.findEntry("ex_calf_raise")?.supportLevel)
    }

    @Test
    fun mountingOrientations_haveFriendlyUserFacingLabels() {
        assertEquals("Default", MountingOrientation.IDENTITY.shortLabel)
        assertEquals("Upside Down", MountingOrientation.FLIPPED_180_Z.shortLabel)
        assertEquals("Face Down", MountingOrientation.FLIPPED_180_X.shortLabel)
        assertEquals("Rotate Right", MountingOrientation.ROTATED_90_Z_CW.shortLabel)
        assertEquals("Rotate Left", MountingOrientation.ROTATED_90_Z_CCW.shortLabel)
    }

    @Test
    fun streamingFsm_tracksLateralRaiseAndRdlFamiliesWithConfidence() {
        val raiseFsm = StreamingRepetitionFsm(ExerciseMotionProfile.LATERAL_RAISE_ARM_CANDIDATE)
        var t = 0.0
        var completedRaise = 0
        var lastConfidence = 0f
        // 1 full lateral raise (0 -> 78 deg -> 0)
        for (i in 0 until 20) {
            raiseFsm.step(t, 0f, 0f, 0f, isActive = false)
            t += 0.01
        }
        for (i in 0 until 100) {
            val deg = 78f * (1f - cos(PI.toFloat() * i / 100f)) / 2f
            val rate = 78f * (PI.toFloat() / 2f) * sin(PI.toFloat() * i / 100f)
            raiseFsm.step(t, deg, rate, 1.2f, isActive = true)
            t += 0.01
        }
        for (i in 0 until 120) {
            val deg = 78f * (1f + cos(PI.toFloat() * i / 120f)) / 2f
            val rate = 78f * (PI.toFloat() / 2.4f) * sin(PI.toFloat() * i / 120f)
            val out = raiseFsm.step(t, deg, rate, 1.0f, isActive = true)
            if (out.completed) {
                completedRaise++
                lastConfidence = out.confidence
                assertEquals(RepClassification.FULL, out.classification)
            }
            t += 0.01
        }
        assertEquals(1, completedRaise)
        assertTrue("Expected confidence > 0.6, got $lastConfidence", lastConfidence > 0.6f)

        // Inverted motion detection when moving strongly opposite to expected direction
        val curlFsm = StreamingRepetitionFsm(ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE)
        var invertedSeen = false
        t = 0.0
        for (i in 0 until 80) {
            val deg = -75f * sin(PI.toFloat() * i / 80f)
            val out = curlFsm.step(t, deg, 60f, 0.5f, isActive = true)
            if (out.invertedMotionDetected) invertedSeen = true
            t += 0.01
        }
        assertTrue("Expected inverted motion hint when moving opposite to profile direction", invertedSeen)
    }

    private fun generate6AxisRotationSequence(
        startPitchDeg: Float,
        amplitudesDeg: List<Float>,
        axis: String = "Y",
        upSec: Float = 1.0f,
        holdSec: Float = 0.2f,
        downSec: Float = 1.0f,
        restSec: Float = 0.5f,
    ): List<ImuSample> {
        val g = 9.80665f
        val dt = 0.01f
        val samples = mutableListOf<ImuSample>()
        var tSec = 0f

        fun addSample(thetaDeg: Float, rateDps: Float) {
            val thetaRad = (startPitchDeg + thetaDeg) * (PI.toFloat() / 180f)
            val ax = -g * sin(thetaRad)
            val ay = if (axis == "X") g * sin(thetaRad) else 0f
            val az = g * cos(thetaRad)
            val gx = if (axis == "X") rateDps else 0f
            val gy = if (axis == "Y") rateDps else 0f
            val tsUs = (tSec * 1_000_000f).toLong()
            samples.add(
                ImuSample(
                    deviceTimestampUs = tsUs,
                    unwrappedTimestampUs = tsUs,
                    accelXMps2 = ax.toDouble(),
                    accelYMps2 = ay.toDouble(),
                    accelZMps2 = az.toDouble(),
                    gyroXDps = gx.toDouble(),
                    gyroYDps = gy.toDouble(),
                    gyroZDps = 0.0,
                    quality = ImuSampleQuality(
                        imuError = false,
                        saturated = false,
                        calibrating = false,
                        gyroCalApplied = true,
                        rawMode = false,
                    ),
                    origin = HardwareDataOrigin.REAL_BLE,
                    connectionGeneration = 1L,
                    streamEpoch = 1L,
                    sequenceNumber = samples.size,
                    batchSampleIndex = 0,
                    rawAx = 0,
                    rawAy = 0,
                    rawAz = 0,
                    rawGx = 0,
                    rawGy = 0,
                    rawGz = 0,
                ),
            )
            tSec += dt
        }

        // Initial stationary baseline
        repeat(30) { addSample(0f, 0f) }

        for (amp in amplitudesDeg) {
            val nUp = (upSec / dt).toInt()
            for (i in 0 until nUp) {
                val u = i.toFloat() / nUp
                val theta = amp * 0.5f * (1f - cos(PI.toFloat() * u))
                val rate = amp * 0.5f * (PI.toFloat() / upSec) * sin(PI.toFloat() * u)
                addSample(theta, rate)
            }
            val nHold = (holdSec / dt).toInt()
            repeat(nHold) { addSample(amp, 0f) }

            val nDown = (downSec / dt).toInt()
            for (i in 0 until nDown) {
                val u = i.toFloat() / nDown
                val theta = amp * 0.5f * (1f + cos(PI.toFloat() * u))
                val rate = -amp * 0.5f * (PI.toFloat() / downSec) * sin(PI.toFloat() * u)
                addSample(theta, rate)
            }
            val nRest = (restSec / dt).toInt()
            repeat(nRest) { addSample(0f, 0f) }
        }
        return samples
    }

    @Test
    fun v2QuaternionEngine_countsHangingArmCurlNear86DegWithoutGimbalLock() {
        val profile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE
        val engine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig.forProfile(
                profile = profile,
                coordinateTransform = SensorCoordinateTransform(
                    placement = SensorPlacement.FOREARM,
                    referenceRollDeg = 0f,
                    referencePitchDeg = 86f,
                    applyReferenceZeroing = true,
                ),
                warmupSamples = 5,
            ),
            initialCalibration = MotionCalibrationState(isGyroCalibrated = true, isOrientationCalibrated = true, calibrationRevision = 1L),
        )
        engine.startWindow(1L, 1L, "win-hanging-curl")

        // Hanging arm starts at +86° (near Euler ±90° gimbal clamp!) and curls +105° through vertical
        val samples = generate6AxisRotationSequence(
            startPitchDeg = 86f,
            amplitudesDeg = listOf(105f, 105f),
        )
        engine.processBatch(samples)

        val snap = engine.snapshot.value
        assertEquals(2, snap.completedReps)
        assertEquals(2, snap.fullReps)
        assertEquals(MotionTrackingStrategyType.ANGULAR_QUATERNION, snap.strategyType)
    }

    @Test
    fun v2AngularAndCompoundStrategies_trackExpandedExercisesAcrossFamilies() {
        val cases = listOf(
            Triple("ex_bicep_curl", 0f, 105f),
            Triple("ex_db_preacher_curl", 30f, 90f),
            Triple("ex_tricep_pushdown", 0f, -85f),
            Triple("ex_back_squat", 0f, -72f),
            Triple("ex_smith_squat", 0f, -68f),
            Triple("ex_leg_press", 20f, 65f),
            Triple("ex_leg_extension", -80f, 80f),
            Triple("ex_lateral_raise", 0f, 78f),
            Triple("ex_romanian_deadlift", 0f, 72f),
            Triple("ex_db_shoulder_press", 0f, 70f),
            Triple("ex_bench_press", 0f, 60f),
            Triple("ex_db_flat_press", 0f, 60f),
            Triple("ex_db_incline_press", 0f, 62f),
            Triple("ex_barbell_row", 0f, 65f),
            Triple("ex_cable_fly", 0f, 72f),
        )

        cases.forEach { (exerciseId, startPitch, amp) ->
            val profile = PhysicalImuExerciseCatalog.findProfile(exerciseId)!!
            val engine = PulseMotionProcessingEngine(
                initialConfig = MotionProcessingConfig.forProfile(
                    profile = profile,
                    coordinateTransform = SensorCoordinateTransform(
                        placement = profile.placement,
                        referenceRollDeg = 0f,
                        referencePitchDeg = startPitch,
                        applyReferenceZeroing = true,
                    ),
                    warmupSamples = 5,
                ),
                initialCalibration = MotionCalibrationState(isGyroCalibrated = true, isOrientationCalibrated = true, calibrationRevision = 1L),
            )
            engine.startWindow(1L, 1L, "win-$exerciseId")
            val axis = if (profile.motionFamily == ExerciseMotionFamily.SHOULDER_RAISE) "X" else "Y"
            val samples = generate6AxisRotationSequence(startPitchDeg = startPitch, amplitudesDeg = listOf(amp), axis = axis)
            engine.processBatch(samples)
            assertEquals("Expected 1 rep for $exerciseId", 1, engine.snapshot.value.completedReps)
        }
    }

    @Test
    fun v2LinearCycleStrategy_countsCableRowAndLatPulldownWithoutFakeDegrees() {
        for (exerciseId in listOf("ex_cable_row", "ex_lat_pulldown")) {
            val profile = PhysicalImuExerciseCatalog.findProfile(exerciseId)!!
            assertEquals(MotionTrackingStrategyType.LINEAR_CYCLE, profile.strategyType)
            assertEquals(MotionAlgorithmVersion.V2_LINEAR_CYCLE, profile.algorithmVersion)
            assertFalse(profile.supportsAngularRom)
            assertFalse(profile.supportsFullPartial)

            val engine = PulseMotionProcessingEngine(
                initialConfig = MotionProcessingConfig.forProfile(profile = profile, warmupSamples = 5),
                initialCalibration = MotionCalibrationState(isGyroCalibrated = true, isOrientationCalibrated = true, calibrationRevision = 1L),
            )
            engine.startWindow(1L, 1L, "win-$exerciseId")

            val dt = 0.01f
            var t = 0f
            val samples = mutableListOf<ImuSample>()
            fun push(linZ: Float) {
                val tsUs = (t * 1_000_000f).toLong()
                samples.add(
                    ImuSample(
                        deviceTimestampUs = tsUs,
                        unwrappedTimestampUs = tsUs,
                        accelXMps2 = 0.0,
                        accelYMps2 = 0.0,
                        accelZMps2 = (9.80665f + linZ).toDouble(),
                        gyroXDps = 0.0,
                        gyroYDps = 0.0,
                        gyroZDps = 0.0,
                        quality = ImuSampleQuality(
                            imuError = false,
                            saturated = false,
                            calibrating = false,
                            gyroCalApplied = true,
                            rawMode = false,
                        ),
                        origin = HardwareDataOrigin.REAL_BLE,
                        connectionGeneration = 1L,
                        streamEpoch = 1L,
                        sequenceNumber = samples.size,
                        batchSampleIndex = 0,
                        rawAx = 0,
                        rawAy = 0,
                        rawAz = 0,
                        rawGx = 0,
                        rawGy = 0,
                        rawGz = 0,
                    ),
                )
                t += dt
            }

            // Stationary -> 2 linear push/pull-return cycles -> stationary
            repeat(30) { push(0f) }
            repeat(2) {
                // Outbound acceleration (+3.2 m/s^2 for 0.4s) then deceleration (-3.2 m/s^2 for 0.4s)
                repeat(40) { push(3.2f) }
                repeat(40) { push(-3.2f) }
                // Return acceleration (-2.8 m/s^2 for 0.45s) then deceleration (+2.8 m/s^2 for 0.45s)
                repeat(45) { push(-2.8f) }
                repeat(45) { push(2.8f) }
                repeat(40) { push(0f) }
            }

            engine.processBatch(samples)
            val snap = engine.snapshot.value
            assertEquals("Expected 2 linear reps for $exerciseId", 2, snap.completedReps)
            assertEquals(0.0, snap.latestRep!!.romDeg, 0.001)
            assertEquals("m/s²", snap.signalUnitLabel)
            assertTrue((snap.latestRep!!.peakDynamicAccelMps2 ?: 0.0) >= 2.0)
        }
    }
}
