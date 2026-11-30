package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.data.local.database.ExerciseCatalogSeed
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionFamily
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseSupportLevel
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import org.junit.Assert.assertEquals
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
        assertEquals(10, PhysicalImuExerciseCatalog.candidateEntries().size)
        assertEquals(6, PhysicalImuExerciseCatalog.manualOnlyEntries().size)
        assertEquals(12, PhysicalImuExerciseCatalog.supportedEntries().size)

        // Spot-check family assignments
        assertEquals(ExerciseMotionFamily.ELBOW_FLEXION, PhysicalImuExerciseCatalog.findEntry("ex_bicep_curl")?.motionFamily)
        assertEquals(ExerciseMotionFamily.SHOULDER_RAISE, PhysicalImuExerciseCatalog.findEntry("ex_lateral_raise")?.motionFamily)
        assertEquals(ExerciseMotionFamily.PRESS, PhysicalImuExerciseCatalog.findEntry("ex_db_shoulder_press")?.motionFamily)
        assertEquals(ExerciseMotionFamily.HIP_HINGE, PhysicalImuExerciseCatalog.findEntry("ex_romanian_deadlift")?.motionFamily)
        assertEquals(ExerciseMotionFamily.ROW_PULL, PhysicalImuExerciseCatalog.findEntry("ex_barbell_row")?.motionFamily)
        assertEquals(ExerciseSupportLevel.MANUAL_ONLY, PhysicalImuExerciseCatalog.findEntry("ex_leg_extension")?.supportLevel)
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
}
