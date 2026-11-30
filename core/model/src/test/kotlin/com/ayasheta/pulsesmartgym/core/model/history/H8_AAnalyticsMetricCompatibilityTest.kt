package com.ayasheta.pulsesmartgym.core.model.history

import com.ayasheta.pulsesmartgym.core.model.exercise.EquipmentCategory
import com.ayasheta.pulsesmartgym.core.model.exercise.MuscleGroup
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.device.RepMeasurement
import com.ayasheta.pulsesmartgym.core.model.device.TrackingMode
import com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory
import com.ayasheta.pulsesmartgym.core.model.session.PerformedSet
import com.ayasheta.pulsesmartgym.core.model.session.SessionExercise
import com.ayasheta.pulsesmartgym.core.model.session.SessionStatus
import com.ayasheta.pulsesmartgym.core.model.session.WorkoutSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * H8-A Final Closure Analytics Integrity Test (§12):
 * Ensures incompatible acceleration metric definitions (simulated vs residual) are never combined.
 */
class H8_AAnalyticsMetricCompatibilityTest {

    @Test
    fun summarizeSession_doesNotCombineIncompatibleAccelerationDefinitions() {
        val curlSet = PerformedSet(
            id = "ps1",
            sessionId = "s1",
            sessionExerciseId = "se1",
            setIndex = 1,
            fullReps = 1,
            partialReps = 0,
            completedAtEpochMs = 1000L,
            trackingMode = TrackingMode.DEVICE_ASSISTED,
            origin = MeasurementOrigin.SENSOR_TELEMETRY,
            repRecords = listOf(
                RepMeasurement(
                    repIndex = 1,
                    classification = RepClassification.FULL,
                    origin = MeasurementOrigin.SENSOR_TELEMETRY,
                    angularRomDegrees = 110.0,
                    peakAccelerationMetersPerSecondSquared = 2.4,
                    metricDefinition = "PITCH_DEG_DYNAMIC_ACCEL_RESIDUAL",
                ),
            ),
        )
        val simSet = PerformedSet(
            id = "ps2",
            sessionId = "s1",
            sessionExerciseId = "se2",
            setIndex = 1,
            fullReps = 1,
            partialReps = 0,
            completedAtEpochMs = 2000L,
            trackingMode = TrackingMode.DEVICE_ASSISTED,
            origin = MeasurementOrigin.SIMULATED_TELEMETRY,
            repRecords = listOf(
                RepMeasurement(
                    repIndex = 1,
                    classification = RepClassification.FULL,
                    origin = MeasurementOrigin.SIMULATED_TELEMETRY,
                    angularRomDegrees = 90.0,
                    peakAccelerationMetersPerSecondSquared = 9.9,
                    metricDefinition = "SIMULATED_PEAK_ACCEL",
                ),
            ),
        )
        val session = WorkoutSession(
            id = "s1",
            ownerProfileId = "u1",
            sourcePlanId = "p1",
            planNameSnapshot = "Mixed",
            startedAtEpochMs = 500L,
            endedAtEpochMs = 3000L,
            status = SessionStatus.COMPLETED,
            exercises = listOf(
                SessionExercise("se1", "s1", "ex_bicep_curl", "Bicep Curl", MuscleGroup.BICEPS, EquipmentCategory.DUMBBELL, TrackingCategory.ANGULAR, 0, emptyList(), listOf(curlSet)),
                SessionExercise("se2", "s1", "ex_back_squat", "Back Squat", MuscleGroup.LEGS, EquipmentCategory.BARBELL, TrackingCategory.ANGULAR, 1, emptyList(), listOf(simSet)),
            ),
        )

        val summary = WorkoutPerformanceAnalytics.summarizeSession(session, includeSimulated = true)
        assertEquals(2.4, summary.exerciseSummaries[0].maxPeakAccelerationMps2!!, 0.001)
        assertNull(summary.maxPeakAccelerationMps2)
    }
}
