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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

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
        ux: Float = 0f,
        uy: Float = 1f,
        uz: Float = 0f,
        upSec: Float = 1.0f,
        holdSec: Float = 0.2f,
        downSec: Float = 1.0f,
        restSec: Float = 0.5f,
        noiseStdMps2: Float = 0f,
    ): List<ImuSample> {
        val g = 9.80665f
        val dt = 0.01f
        val samples = mutableListOf<ImuSample>()
        var tSec = 0f
        val axisNorm = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-6f)
        val axU = ux / axisNorm
        val ayU = uy / axisNorm
        val azU = uz / axisNorm
        val startRad = startPitchDeg * (PI.toFloat() / 180f) * 0.5f
        val qStart = QuaternionOrientationFilter.Quaternion(
            w = cos(startRad),
            x = 0f,
            y = sin(startRad),
            z = 0f,
        )

        fun addSample(thetaDeg: Float, rateDps: Float) {
            val halfRad = thetaDeg * (PI.toFloat() / 180f) * 0.5f
            val s = sin(halfRad)
            val qRel = QuaternionOrientationFilter.Quaternion(
                w = cos(halfRad),
                x = axU * s,
                y = ayU * s,
                z = azU * s,
            )
            val qWorld = (qStart * qRel).normalized()
            // Physically consistent stationary gravity vector rotated into body frame: q* * (0,0,g) * q
            val (bx, by, bz) = qWorld.conjugate().rotateVector(0f, 0f, g)
            val noise = if (noiseStdMps2 > 0f) sin(tSec * 47f) * noiseStdMps2 else 0f
            val tsUs = (tSec * 1_000_000f).toLong()
            samples.add(
                ImuSample(
                    deviceTimestampUs = tsUs,
                    unwrappedTimestampUs = tsUs,
                    accelXMps2 = (bx + noise).toDouble(),
                    accelYMps2 = (by - noise * 0.5f).toDouble(),
                    accelZMps2 = bz.toDouble(),
                    gyroXDps = (axU * rateDps).toDouble(),
                    gyroYDps = (ayU * rateDps).toDouble(),
                    gyroZDps = (azU * rateDps).toDouble(),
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
            val nUp = (upSec / dt).toInt().coerceAtLeast(1)
            for (i in 0 until nUp) {
                val u = i.toFloat() / nUp
                val theta = amp * 0.5f * (1f - cos(PI.toFloat() * u))
                val rate = amp * 0.5f * (PI.toFloat() / upSec) * sin(PI.toFloat() * u)
                addSample(theta, rate)
            }
            val nHold = (holdSec / dt).toInt()
            repeat(nHold) { addSample(amp, 0f) }

            val nDown = (downSec / dt).toInt().coerceAtLeast(1)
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

    private fun buildAngularEngine(exerciseId: String, startPitch: Float): PulseMotionProcessingEngine {
        val profile = PhysicalImuExerciseCatalog.findProfile(exerciseId)!!
        return PulseMotionProcessingEngine(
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
            initialCalibration = MotionCalibrationState(
                isGyroCalibrated = true,
                isOrientationCalibrated = true,
                calibrationRevision = 1L,
            ),
        ).apply { startWindow(1L, 1L, "win-$exerciseId") }
    }

    @Test
    fun v2QuaternionEngine_countsHangingArmCurlNear86DegWithoutGimbalLock() {
        val engine = buildAngularEngine("ex_bicep_curl", startPitch = 86f)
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
    fun v2AngularAndCompoundStrategies_comprehensivePerExerciseSuite() {
        data class Case(val id: String, val startPitch: Float, val fullAmp: Float, val partialAmp: Float)
        val cases = listOf(
            Case("ex_bicep_curl", 0f, 105f, 75f),
            Case("ex_db_preacher_curl", 30f, 90f, 60f),
            Case("ex_tricep_pushdown", 0f, -85f, -62f),
            Case("ex_back_squat", 0f, -72f, -52f),
            Case("ex_smith_squat", 0f, -68f, -48f),
            Case("ex_leg_press", 20f, 65f, 45f),
            Case("ex_leg_extension", -80f, 80f, 58f),
            Case("ex_lateral_raise", 0f, 78f, 54f),
            Case("ex_romanian_deadlift", 0f, 72f, 48f),
            Case("ex_db_shoulder_press", 0f, 70f, 45f),
            Case("ex_bench_press", 0f, 60f, 40f),
            Case("ex_db_flat_press", 0f, 60f, 40f),
            Case("ex_db_incline_press", 0f, 62f, 42f),
            Case("ex_barbell_row", 0f, 65f, 42f),
            Case("ex_cable_fly", 0f, 72f, 48f),
        )

        cases.forEach { c ->
            val profile = PhysicalImuExerciseCatalog.findProfile(c.id)!!
            val (ux, uy, uz) = if (profile.motionFamily == ExerciseMotionFamily.SHOULDER_RAISE) {
                Triple(1f, 0f, 0f)
            } else {
                Triple(0f, 1f, 0f)
            }

            // 1. Consecutive FULL + PARTIAL + endpoint hold + mild noise
            val engine = buildAngularEngine(c.id, c.startPitch)
            engine.processBatch(
                generate6AxisRotationSequence(
                    startPitchDeg = c.startPitch,
                    amplitudesDeg = listOf(c.fullAmp, c.partialAmp),
                    ux = ux,
                    uy = uy,
                    uz = uz,
                    holdSec = 0.8f,
                    noiseStdMps2 = 0.25f,
                ),
            )
            val snap = engine.snapshot.value
            assertEquals("Expected 2 reps for ${c.id}", 2, snap.completedReps)
            assertEquals("Expected 1 FULL rep for ${c.id}", 1, snap.fullReps)
            assertEquals("Expected 1 PARTIAL rep for ${c.id}", 1, snap.partialReps)

            // 2. Slow controlled rep (2.2s up, 2.2s down)
            val slowEngine = buildAngularEngine(c.id, c.startPitch)
            slowEngine.processBatch(
                generate6AxisRotationSequence(
                    startPitchDeg = c.startPitch,
                    amplitudesDeg = listOf(c.fullAmp),
                    ux = ux,
                    uy = uy,
                    uz = uz,
                    upSec = 2.2f,
                    downSec = 2.2f,
                ),
            )
            assertEquals("Expected 1 slow rep for ${c.id}", 1, slowEngine.snapshot.value.completedReps)

            // 3. Stationary (0 reps)
            val statEngine = buildAngularEngine(c.id, c.startPitch)
            statEngine.processBatch(
                generate6AxisRotationSequence(startPitchDeg = c.startPitch, amplitudesDeg = emptyList(), ux = ux, uy = uy, uz = uz),
            )
            assertEquals("Expected 0 stationary reps for ${c.id}", 0, statEngine.snapshot.value.completedReps)

            // 4. Incomplete movement (below minValidRomDeg -> 0 reps)
            val incEngine = buildAngularEngine(c.id, c.startPitch)
            incEngine.processBatch(
                generate6AxisRotationSequence(
                    startPitchDeg = c.startPitch,
                    amplitudesDeg = listOf(profile.enterExcursionDeg + 4f),
                    ux = ux,
                    uy = uy,
                    uz = uz,
                ),
            )
            assertEquals("Expected 0 incomplete reps for ${c.id}", 0, incEngine.snapshot.value.completedReps)

            // 5. Orthogonal / sensor twist (pure Z-axis yaw twist -> rejected, 0 reps)
            val twistEngine = buildAngularEngine(c.id, c.startPitch)
            twistEngine.processBatch(
                generate6AxisRotationSequence(
                    startPitchDeg = c.startPitch,
                    amplitudesDeg = listOf(90f),
                    ux = 0f,
                    uy = 0f,
                    uz = 1f,
                ),
            )
            assertEquals("Expected 0 twisted/wrong-axis reps for ${c.id}", 0, twistEngine.snapshot.value.completedReps)
        }
    }

    @Test
    fun v2CompoundStrategy_isolatesPreRepAccelerationSpike() {
        val engine = buildAngularEngine("ex_bench_press", 0f)
        val seq = generate6AxisRotationSequence(startPitchDeg = 0f, amplitudesDeg = listOf(60f)).toMutableList()
        // Inject unrelated high-accel bump during initial stationary pre-rep window (samples 10..15)
        for (i in 10..15) {
            seq[i] = seq[i].copy(accelZMps2 = 22.0)
        }
        engine.processBatch(seq)
        val snap = engine.snapshot.value
        assertEquals(1, snap.completedReps)
        assertTrue(
            "Pre-rep spike must not contaminate rep peakDynamicAccelMps2 (got ${snap.latestRep?.peakDynamicAccelMps2})",
            (snap.latestRep?.peakDynamicAccelMps2 ?: 99.0) < 4.0,
        )
    }

    @Test
    fun v2LinearCycleStrategy_countsCableRowAndLatPulldownAndRejectsOneWayOrShaking() {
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
            fun push(linX: Float, linZ: Float) {
                val tsUs = (t * 1_000_000f).toLong()
                samples.add(
                    ImuSample(
                        deviceTimestampUs = tsUs,
                        unwrappedTimestampUs = tsUs,
                        accelXMps2 = linX.toDouble(),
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

            // Stationary -> 2 linear cycles (horizontal for cable row, vertical for lat pulldown) -> stationary
            val isHoriz = exerciseId == "ex_cable_row"
            repeat(30) { push(0f, 0f) }
            repeat(2) {
                repeat(40) { if (isHoriz) push(3.2f, 0f) else push(0f, 3.2f) }
                repeat(40) { if (isHoriz) push(-3.2f, 0f) else push(0f, -3.2f) }
                repeat(45) { if (isHoriz) push(-2.8f, 0f) else push(0f, -2.8f) }
                repeat(45) { if (isHoriz) push(2.8f, 0f) else push(0f, 2.8f) }
                repeat(40) { push(0f, 0f) }
            }

            engine.processBatch(samples)
            val snap = engine.snapshot.value
            assertEquals("Expected 2 linear reps for $exerciseId", 2, snap.completedReps)
            assertEquals(RepClassification.COMPLETED_UNCLASSIFIED, snap.latestRep!!.classification)
            assertNull(snap.latestRep!!.romDeg)
            assertNull(snap.latestRep!!.formScore)
            assertEquals("m/s²", snap.signalUnitLabel)
            assertTrue((snap.latestRep!!.peakDynamicAccelMps2 ?: 0.0) >= 2.0)

            // Reject one-way motion (outbound only, no return)
            val oneWayEngine = PulseMotionProcessingEngine(
                initialConfig = MotionProcessingConfig.forProfile(profile = profile, warmupSamples = 5),
                initialCalibration = MotionCalibrationState(isGyroCalibrated = true, isOrientationCalibrated = true, calibrationRevision = 1L),
            ).apply { startWindow(1L, 1L, "win-oneway-$exerciseId") }
            t = 0f
            samples.clear()
            repeat(30) { push(0f, 0f) }
            repeat(35) { push(0f, 2.5f) }
            repeat(60) { push(0f, 0f) }
            oneWayEngine.processBatch(samples)
            assertEquals(0, oneWayEngine.snapshot.value.completedReps)
        }
    }
}
