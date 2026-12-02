package com.ayasheta.pulsesmartgym.feature.progress

import com.ayasheta.pulsesmartgym.core.model.common.WeightLoad
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.device.RepMeasurement
import com.ayasheta.pulsesmartgym.core.model.device.TrackingMode
import com.ayasheta.pulsesmartgym.core.model.exercise.EquipmentCategory
import com.ayasheta.pulsesmartgym.core.model.exercise.MuscleGroup
import com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory
import com.ayasheta.pulsesmartgym.core.model.history.ProgressAnalytics
import com.ayasheta.pulsesmartgym.core.model.history.ProgressPeriod
import com.ayasheta.pulsesmartgym.core.model.session.PerformedSet
import com.ayasheta.pulsesmartgym.core.model.session.SessionExercise
import com.ayasheta.pulsesmartgym.core.model.session.SessionStatus
import com.ayasheta.pulsesmartgym.core.model.session.WorkoutSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ProgressAnalyticsAndNotesTest {

    private val today = LocalDate.of(2026, 12, 2)
    private val todayMs = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + 3_600_000L

    @Test
    fun dashboard_isolatesSimulatedData_andSeparatesManualVsSensorReps() {
        val realSession = WorkoutSession(
            id = "sess_real",
            ownerProfileId = "u1",
            sourcePlanId = "p1",
            planNameSnapshot = "Upper",
            startedAtEpochMs = todayMs,
            endedAtEpochMs = todayMs + 1_000L,
            status = SessionStatus.COMPLETED,
            exercises = listOf(
                SessionExercise(
                    id = "se_curl",
                    sessionId = "sess_real",
                    sourceExerciseId = "ex_bicep_curl",
                    exerciseNameSnapshot = "Dumbbell Bicep Curl",
                    muscleGroupSnapshot = MuscleGroup.BICEPS,
                    equipmentSnapshot = EquipmentCategory.DUMBBELL,
                    trackingCategorySnapshot = TrackingCategory.ANGULAR,
                    orderIndex = 0,
                    plannedSets = emptyList(),
                    performedSets = listOf(
                        PerformedSet(
                            id = "ps_sensor",
                            sessionId = "sess_real",
                            sessionExerciseId = "se_curl",
                            setIndex = 1,
                            fullReps = 2,
                            partialReps = 1,
                            actualLoad = WeightLoad.fromKilograms(15.0),
                            completedAtEpochMs = todayMs + 500L,
                            trackingMode = TrackingMode.DEVICE_ASSISTED,
                            origin = MeasurementOrigin.SENSOR_TELEMETRY,
                            repRecords = listOf(
                                RepMeasurement(1, RepClassification.FULL, 1800L, 800L, 1000L, 95.0, null, null, MeasurementOrigin.SENSOR_TELEMETRY, metricDefinition = "QUATERNION_EXCURSION_DEG"),
                                RepMeasurement(2, RepClassification.PARTIAL, 1400L, 600L, 800L, 62.0, null, null, MeasurementOrigin.SENSOR_TELEMETRY, metricDefinition = "QUATERNION_EXCURSION_DEG"),
                                RepMeasurement(3, RepClassification.COMPLETED_UNCLASSIFIED, 1600L, 700L, 900L, 88.0, null, null, MeasurementOrigin.INCOMPLETE_SENSOR_TELEMETRY, metricDefinition = "QUATERNION_EXCURSION_DEG"),
                            ),
                        ),
                        PerformedSet(
                            id = "ps_manual",
                            sessionId = "sess_real",
                            sessionExerciseId = "se_curl",
                            setIndex = 2,
                            fullReps = 5,
                            partialReps = 0,
                            actualLoad = WeightLoad.fromKilograms(15.0),
                            completedAtEpochMs = todayMs + 900L,
                            trackingMode = TrackingMode.MANUAL,
                            origin = MeasurementOrigin.MANUAL_INPUT,
                        ),
                    ),
                ),
            ),
        )

        val simSession = WorkoutSession(
            id = "sess_sim",
            ownerProfileId = "u1",
            sourcePlanId = "p1",
            planNameSnapshot = "Sim Upper",
            startedAtEpochMs = todayMs,
            endedAtEpochMs = todayMs + 2_000L,
            status = SessionStatus.COMPLETED,
            exercises = listOf(
                SessionExercise(
                    id = "se_sim",
                    sessionId = "sess_sim",
                    sourceExerciseId = "ex_bicep_curl",
                    exerciseNameSnapshot = "Dumbbell Bicep Curl",
                    muscleGroupSnapshot = MuscleGroup.BICEPS,
                    equipmentSnapshot = EquipmentCategory.DUMBBELL,
                    trackingCategorySnapshot = TrackingCategory.ANGULAR,
                    orderIndex = 0,
                    plannedSets = emptyList(),
                    performedSets = listOf(
                        PerformedSet(
                            id = "ps_sim",
                            sessionId = "sess_sim",
                            sessionExerciseId = "se_sim",
                            setIndex = 1,
                            fullReps = 10,
                            partialReps = 0,
                            actualLoad = WeightLoad.fromKilograms(50.0),
                            completedAtEpochMs = todayMs + 2_000L,
                            trackingMode = TrackingMode.DEVICE_ASSISTED,
                            origin = MeasurementOrigin.SIMULATED_TELEMETRY,
                        ),
                    ),
                ),
            ),
        )

        val realDash = ProgressAnalytics.calculateDashboard(
            sessions = listOf(realSession, simSession),
            period = ProgressPeriod.WEEK,
            includeSimulated = false,
            today = today,
            zoneId = ZoneOffset.UTC,
        )
        assertEquals(1, realDash.completedWorkoutsCount)
        assertEquals(8, realDash.totalLoggedReps) // 3 sensor + 5 manual
        assertEquals(3, realDash.sensorTrackedReps) // manual excluded!
        assertEquals(120.0, realDash.totalVolumeKg, 0.01) // (2+1unclass + 5 manual) * 15kg

        val detail = ProgressAnalytics.calculateExerciseDetail(
            sessions = listOf(realSession, simSession),
            exerciseKey = "ex_bicep_curl",
            includeSimulated = false,
        )!!
        assertEquals(1, detail.sensorFullReps)
        assertEquals(1, detail.sensorPartialReps)
        assertEquals(1, detail.unclassifiedReps)
        assertEquals(5, detail.manualReps)
        assertTrue(detail.romSupported)
        assertEquals((95.0 + 62.0 + 88.0) / 3.0, detail.averageRomDeg!!, 0.01)
    }

    @Test
    fun linearExercise_neverFabricatesAngularRom() {
        val rowSession = WorkoutSession(
            id = "sess_row",
            ownerProfileId = "u1",
            sourcePlanId = "p2",
            planNameSnapshot = "Pull",
            startedAtEpochMs = todayMs,
            endedAtEpochMs = todayMs + 1_000L,
            status = SessionStatus.COMPLETED,
            exercises = listOf(
                SessionExercise(
                    id = "se_row",
                    sessionId = "sess_row",
                    sourceExerciseId = "ex_cable_row",
                    exerciseNameSnapshot = "Cable Row",
                    muscleGroupSnapshot = MuscleGroup.BACK,
                    equipmentSnapshot = EquipmentCategory.CABLE,
                    trackingCategorySnapshot = TrackingCategory.LINEAR,
                    orderIndex = 0,
                    plannedSets = emptyList(),
                    performedSets = listOf(
                        PerformedSet(
                            id = "ps_row",
                            sessionId = "sess_row",
                            sessionExerciseId = "se_row",
                            setIndex = 1,
                            fullReps = 2,
                            partialReps = 0,
                            actualLoad = WeightLoad.fromKilograms(40.0),
                            completedAtEpochMs = todayMs + 800L,
                            trackingMode = TrackingMode.DEVICE_ASSISTED,
                            origin = MeasurementOrigin.SENSOR_TELEMETRY,
                            repRecords = listOf(
                                RepMeasurement(1, RepClassification.FULL, 1900L, 800L, 1100L, null, null, 2.4, MeasurementOrigin.SENSOR_TELEMETRY),
                                RepMeasurement(2, RepClassification.FULL, 2100L, 900L, 1200L, null, null, 2.5, MeasurementOrigin.SENSOR_TELEMETRY),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val detail = ProgressAnalytics.calculateExerciseDetail(
            sessions = listOf(rowSession),
            exerciseKey = "ex_cable_row",
            includeSimulated = false,
        )!!
        assertFalse(detail.romSupported)
        assertNull(detail.averageRomDeg)
        assertEquals(2000L, detail.averageRepDurationMs)
        assertEquals(850L, detail.averageConcentricMs)
        assertEquals(1150L, detail.averageEccentricMs)
    }
}
