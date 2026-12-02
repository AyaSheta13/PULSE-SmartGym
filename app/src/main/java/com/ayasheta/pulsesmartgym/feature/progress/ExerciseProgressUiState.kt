package com.ayasheta.pulsesmartgym.feature.progress

import androidx.annotation.DrawableRes
import com.ayasheta.pulsesmartgym.core.model.common.WeightUnit
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseNote
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseProgressDetailAnalytics

enum class ExerciseProgressTab(val label: String, val tag: String) {
    PERFORMANCE("Performance", "tab_ex_progress_performance"),
    HISTORY("History", "tab_ex_progress_history"),
    NOTES("Notes", "tab_ex_progress_notes"),
}

data class ExerciseNoteSessionOption(
    val sessionId: String,
    val label: String,
)

sealed interface ExerciseProgressUiState {
    data object Loading : ExerciseProgressUiState
    data object NotFound : ExerciseProgressUiState

    data class Loaded(
        val exerciseKey: String,
        val exerciseName: String,
        val muscleLabel: String,
        val trackingLabel: String,
        @param:DrawableRes val thumbnailRes: Int,
        val unit: WeightUnit,
        val analytics: ExerciseProgressDetailAnalytics,
        val notes: List<ExerciseNote>,
        val sessionOptions: List<ExerciseNoteSessionOption>,
    ) : ExerciseProgressUiState
}
