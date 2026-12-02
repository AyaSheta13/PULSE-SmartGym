package com.ayasheta.pulsesmartgym.feature.progress

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseNoteRepository
import com.ayasheta.pulsesmartgym.core.model.history.ProgressAnalytics
import com.ayasheta.pulsesmartgym.core.model.profile.AuthState
import com.ayasheta.pulsesmartgym.core.model.repository.AuthRepository
import com.ayasheta.pulsesmartgym.core.model.repository.UserPreferencesRepository
import com.ayasheta.pulsesmartgym.core.model.repository.WorkoutHistoryRepository
import com.ayasheta.pulsesmartgym.feature.workout.components.displayLabel
import com.ayasheta.pulsesmartgym.feature.workout.components.resolveExerciseThumbnailRes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class ExerciseProgressViewModel(
    private val exerciseKey: String,
    private val authRepository: AuthRepository,
    private val workoutHistoryRepository: WorkoutHistoryRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val exerciseNoteRepository: ExerciseNoteRepository,
    private val isDemoEnvironment: Boolean = false,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ExerciseProgressUiState>(ExerciseProgressUiState.Loading)
    val uiState: StateFlow<ExerciseProgressUiState> = _uiState.asStateFlow()

    private var activeOwnerId: String? = null
    private val dateFmt = DateTimeFormatter.ofPattern("MMM d", Locale.US)

    init {
        viewModelScope.launch {
            authRepository.observeAuthState()
                .flatMapLatest { auth ->
                    val ownerId = (auth as? AuthState.Authenticated)?.user?.id
                    activeOwnerId = ownerId
                    if (ownerId == null) {
                        flowOf(ExerciseProgressUiState.NotFound)
                    } else {
                        combine(
                            workoutHistoryRepository.observeFinishedSessions(ownerId),
                            userPreferencesRepository.observePreferences(),
                            exerciseNoteRepository.observeNotes(ownerId, exerciseKey),
                        ) { sessions, prefs, notes ->
                            val analytics = ProgressAnalytics.calculateExerciseDetail(
                                sessions = sessions,
                                exerciseKey = exerciseKey,
                                includeSimulated = isDemoEnvironment,
                            ) ?: return@combine ExerciseProgressUiState.NotFound

                            val sessionOptions = analytics.historyEntries.map { entry ->
                                val dateStr = Instant.ofEpochMilli(entry.timestampEpochMs)
                                    .atZone(ZoneId.systemDefault())
                                    .toLocalDate()
                                    .format(dateFmt)
                                ExerciseNoteSessionOption(
                                    sessionId = entry.sessionId,
                                    label = "$dateStr • ${entry.workoutName}",
                                )
                            }

                            ExerciseProgressUiState.Loaded(
                                exerciseKey = exerciseKey,
                                exerciseName = analytics.exerciseName,
                                muscleLabel = analytics.muscleGroup.displayLabel(),
                                trackingLabel = analytics.trackingCategory.displayLabel(),
                                thumbnailRes = resolveExerciseThumbnailRes(
                                    analytics.sourceExerciseId?.removePrefix("ex_"),
                                    analytics.muscleGroup,
                                ),
                                unit = prefs.preferredWeightUnit,
                                analytics = analytics,
                                notes = notes,
                                sessionOptions = sessionOptions,
                            )
                        }
                    }
                }
                .collectLatest { _uiState.value = it }
        }
    }

    fun addNote(content: String, sessionOption: ExerciseNoteSessionOption?) {
        val ownerId = activeOwnerId ?: return
        viewModelScope.launch {
            exerciseNoteRepository.addNote(
                ownerId = ownerId,
                exerciseKey = exerciseKey,
                content = content,
                sessionId = sessionOption?.sessionId,
                sessionTitleSnapshot = sessionOption?.label,
            )
        }
    }

    fun updateNote(noteId: String, content: String) {
        val ownerId = activeOwnerId ?: return
        viewModelScope.launch {
            exerciseNoteRepository.updateNote(
                ownerId = ownerId,
                noteId = noteId,
                content = content,
            )
        }
    }

    fun deleteNote(noteId: String) {
        val ownerId = activeOwnerId ?: return
        viewModelScope.launch {
            exerciseNoteRepository.deleteNote(
                ownerId = ownerId,
                noteId = noteId,
            )
        }
    }
}
