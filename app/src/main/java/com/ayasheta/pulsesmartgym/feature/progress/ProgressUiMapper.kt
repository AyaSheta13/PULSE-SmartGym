package com.ayasheta.pulsesmartgym.feature.progress

import com.ayasheta.pulsesmartgym.core.model.common.WeightLoad
import com.ayasheta.pulsesmartgym.core.model.common.WeightUnit
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseDashboardCardSummary
import com.ayasheta.pulsesmartgym.core.model.history.ProgressAnalytics
import com.ayasheta.pulsesmartgym.core.model.history.ProgressPeriod
import com.ayasheta.pulsesmartgym.core.model.history.VolumeCoverage
import com.ayasheta.pulsesmartgym.core.model.session.SessionStatus
import com.ayasheta.pulsesmartgym.core.model.session.WorkoutSession
import com.ayasheta.pulsesmartgym.feature.session.dashboard.SessionUiMapper
import com.ayasheta.pulsesmartgym.feature.workout.components.resolveExerciseThumbnailRes
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

object ProgressUiMapper {

    fun mapToUiState(
        sessions: List<WorkoutSession>,
        unit: WeightUnit,
        selectedPeriod: ProgressPeriod,
        includeSimulated: Boolean,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): TrainingProgressUiState {
        val allFinished = sessions.filter {
            it.status == SessionStatus.COMPLETED || it.status == SessionStatus.PARTIALLY_COMPLETED
        }
        val allTimeAnalytics = ProgressAnalytics.calculateDashboard(
            sessions = allFinished,
            period = ProgressPeriod.ALL_TIME,
            includeSimulated = includeSimulated,
            today = today,
            zoneId = zoneId,
        )
        if (allTimeAnalytics.completedWorkoutsCount == 0) {
            return TrainingProgressUiState.Empty
        }

        val analytics = if (selectedPeriod == ProgressPeriod.ALL_TIME) {
            allTimeAnalytics
        } else {
            ProgressAnalytics.calculateDashboard(
                sessions = allFinished,
                period = selectedPeriod,
                includeSimulated = includeSimulated,
                today = today,
                zoneId = zoneId,
            )
        }

        val workoutsCard = ProgressMetricCardUiModel(
            title = "WORKOUTS",
            primaryValue = analytics.completedWorkoutsCount.toString(),
            primaryUnit = if (analytics.completedWorkoutsCount == 1) "session" else "sessions",
            subtitleText = selectedPeriod.label,
        )

        val volumeCard = buildVolumeCard(
            totalVolumeKg = analytics.totalVolumeKg,
            coverage = analytics.volumeCoverage,
            hasReps = analytics.totalLoggedReps > 0,
            unit = unit,
        )

        val totalRepsCard = ProgressMetricCardUiModel(
            title = "LOGGED REPS",
            primaryValue = analytics.totalLoggedReps.toString(),
            primaryUnit = "reps",
            subtitleText = "Manual + sensor",
        )

        val sensorRepsCard = ProgressMetricCardUiModel(
            title = "SENSOR REPS",
            primaryValue = analytics.sensorTrackedReps.toString(),
            primaryUnit = "reps",
            subtitleText = if (analytics.totalLoggedReps > 0) {
                val pct = (analytics.sensorTrackedReps * 100) / analytics.totalLoggedReps
                "$pct% sensor-tracked"
            } else {
                "No reps logged"
            },
        )

        val maxVol = analytics.volumeBuckets.maxOfOrNull { it.volumeKg }?.coerceAtLeast(1.0) ?: 1.0
        val volumeBars = analytics.volumeBuckets.map { b ->
            VolumeChartBarUiModel(
                label = b.label,
                volumeKg = b.volumeKg,
                heightFraction = if (b.volumeKg <= 0.0) 0.04f else (b.volumeKg / maxVol).toFloat().coerceIn(0.08f, 1f),
                isMeasured = b.isMeasured,
            )
        }

        val maxWorkouts = analytics.consistencyBuckets.maxOfOrNull { it.workoutCount }?.coerceAtLeast(1) ?: 1
        val consistencyBars = analytics.consistencyBuckets.map { b ->
            ConsistencyBarUiModel(
                label = b.label,
                workoutCount = b.workoutCount,
                heightFraction = if (b.workoutCount <= 0) 0.04f else (b.workoutCount.toFloat() / maxWorkouts).coerceIn(0.12f, 1f),
            )
        }

        val totalWorkoutsInCons = analytics.consistencyBuckets.sumOf { it.workoutCount }
        val consistencyHeader = "$totalWorkoutsInCons workout${if (totalWorkoutsInCons == 1) "" else "s"} in ${selectedPeriod.label.lowercase()}"

        return TrainingProgressUiState.Populated(
            selectedPeriod = selectedPeriod,
            periodBadgeLabel = selectedPeriod.label,
            workoutsCard = workoutsCard,
            volumeCard = volumeCard,
            totalRepsCard = totalRepsCard,
            sensorRepsCard = sensorRepsCard,
            volumeChartHeader = formatVolumeHeader(analytics.totalVolumeKg, analytics.volumeCoverage, unit),
            volumeBars = volumeBars,
            consistencyChartHeader = consistencyHeader,
            consistencyBars = consistencyBars,
            exerciseProgressCards = analytics.exerciseCards.map { mapExerciseCard(it, unit) },
            isDemoEnvironment = includeSimulated,
        )
    }

    private fun buildVolumeCard(
        totalVolumeKg: Double,
        coverage: VolumeCoverage,
        hasReps: Boolean,
        unit: WeightUnit,
    ): ProgressMetricCardUiModel {
        if (coverage == VolumeCoverage.NO_MEASURED_VOLUME && hasReps) {
            return ProgressMetricCardUiModel(
                title = "VOLUME",
                primaryValue = "—",
                primaryUnit = "unmeasured",
                subtitleText = "Load not recorded",
            )
        }
        val (value, unitLabel) = formatVolumePair(totalVolumeKg, unit)
        val sub = when (coverage) {
            VolumeCoverage.PARTIALLY_MEASURED -> "Partial load coverage"
            VolumeCoverage.NO_MEASURED_VOLUME -> "No volume in period"
            else -> "Completed volume"
        }
        return ProgressMetricCardUiModel(
            title = "VOLUME",
            primaryValue = value,
            primaryUnit = unitLabel,
            subtitleText = sub,
        )
    }

    private fun formatVolumePair(volumeKg: Double, unit: WeightUnit): Pair<String, String> =
        when (unit) {
            WeightUnit.KG -> {
                if (volumeKg >= 1000.0) {
                    val tonnes = ((volumeKg / 1000.0) * 10.0).roundToLong() / 10.0
                    "$tonnes" to "t (${SessionUiMapper.formatVolumeNumber(volumeKg, WeightUnit.KG)} kg)"
                } else {
                    SessionUiMapper.formatVolumeNumber(volumeKg, WeightUnit.KG) to "kg"
                }
            }
            WeightUnit.LBS -> SessionUiMapper.formatVolumeNumber(volumeKg, WeightUnit.LBS) to "lbs"
        }

    private fun formatVolumeHeader(
        volumeKg: Double,
        coverage: VolumeCoverage,
        unit: WeightUnit,
    ): String {
        if (coverage == VolumeCoverage.NO_MEASURED_VOLUME) return "No measured load"
        val (v, u) = formatVolumePair(volumeKg, unit)
        val suffix = if (coverage == VolumeCoverage.PARTIALLY_MEASURED) " (partial)" else ""
        return "$v $u$suffix"
    }

    private fun mapExerciseCard(
        card: ExerciseDashboardCardSummary,
        unit: WeightUnit,
    ): ExerciseProgressRowUiModel {
        val latest = card.latestWeightKg?.let { SessionUiMapper.formatWeightLoad(WeightLoad.fromKilograms(it), unit) }
        val best = card.bestWeightKg?.let { SessionUiMapper.formatWeightLoad(WeightLoad.fromKilograms(it), unit) }
        val weightLabel = when {
            latest != null && best != null && latest != best -> "Latest $latest • Best $best"
            best != null -> "Best $best"
            else -> "Load not recorded"
        }
        val imageKey = card.sourceExerciseId?.removePrefix("ex_")
        return ExerciseProgressRowUiModel(
            exerciseKey = card.exerciseKey,
            exerciseName = card.exerciseName,
            thumbnailRes = resolveExerciseThumbnailRes(imageKey, card.muscleGroup),
            weightSummaryLabel = weightLabel,
            sensorMetricLabel = card.sensorMetricText,
            progressionLabel = card.progressionText,
            sessionsCountLabel = "${card.sessionCount} ${if (card.sessionCount == 1) "session" else "sessions"}",
        )
    }
}
