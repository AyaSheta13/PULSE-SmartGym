package com.ayasheta.pulsesmartgym.feature.progress

import androidx.annotation.DrawableRes
import com.ayasheta.pulsesmartgym.core.model.history.ProgressPeriod

data class ProgressMetricCardUiModel(
    val title: String,
    val primaryValue: String,
    val primaryUnit: String,
    val subtitleText: String,
)

data class VolumeChartBarUiModel(
    val label: String,
    val volumeKg: Double,
    val heightFraction: Float,
    val isMeasured: Boolean,
)

data class ConsistencyBarUiModel(
    val label: String,
    val workoutCount: Int,
    val heightFraction: Float,
)

data class ExerciseProgressRowUiModel(
    val exerciseKey: String,
    val exerciseName: String,
    @param:DrawableRes val thumbnailRes: Int,
    val weightSummaryLabel: String,
    val sensorMetricLabel: String?,
    val progressionLabel: String?,
    val sessionsCountLabel: String,
)

sealed interface TrainingProgressUiState {
    data object Loading : TrainingProgressUiState
    data object SignedOut : TrainingProgressUiState
    data class Error(val message: String) : TrainingProgressUiState
    data object Empty : TrainingProgressUiState

    data class Populated(
        val selectedPeriod: ProgressPeriod,
        val periodBadgeLabel: String,
        val workoutsCard: ProgressMetricCardUiModel,
        val volumeCard: ProgressMetricCardUiModel,
        val totalRepsCard: ProgressMetricCardUiModel,
        val sensorRepsCard: ProgressMetricCardUiModel,
        val volumeChartHeader: String,
        val volumeBars: List<VolumeChartBarUiModel>,
        val consistencyChartHeader: String,
        val consistencyBars: List<ConsistencyBarUiModel>,
        val exerciseProgressCards: List<ExerciseProgressRowUiModel>,
        val isDemoEnvironment: Boolean = false,
    ) : TrainingProgressUiState
}
