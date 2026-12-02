package com.ayasheta.pulsesmartgym.feature.progress

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayasheta.pulsesmartgym.core.model.history.ProgressPeriod
import com.ayasheta.pulsesmartgym.core.model.profile.AuthState
import com.ayasheta.pulsesmartgym.core.model.repository.AuthRepository
import com.ayasheta.pulsesmartgym.core.model.repository.UserPreferencesRepository
import com.ayasheta.pulsesmartgym.core.model.repository.UserProfileRepository
import com.ayasheta.pulsesmartgym.core.model.repository.WorkoutHistoryRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class TrainingProgressViewModel(
    private val authRepository: AuthRepository,
    private val workoutHistoryRepository: WorkoutHistoryRepository,
    private val userProfileRepository: UserProfileRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val isDemoEnvironment: Boolean = false,
) : ViewModel() {

    private val periodKey = "progress_selected_period"

    private val _uiState = MutableStateFlow<TrainingProgressUiState>(TrainingProgressUiState.Loading)
    val uiState: StateFlow<TrainingProgressUiState> = _uiState.asStateFlow()

    private val selectedPeriodFlow = MutableStateFlow(
        savedStateHandle.get<String>(periodKey)?.let { raw ->
            ProgressPeriod.entries.firstOrNull { it.name == raw }
        } ?: ProgressPeriod.WEEK,
    )
    private val refreshTrigger = MutableStateFlow(0)
    private var activeOwnerId: String? = null

    init {
        observeProgress()
    }

    fun selectPeriod(period: ProgressPeriod) {
        savedStateHandle[periodKey] = period.name
        selectedPeriodFlow.value = period
    }

    fun selectWeekOffset(@Suppress("UNUSED_PARAMETER") offset: Int) {
        selectPeriod(ProgressPeriod.WEEK)
    }

    fun refresh() {
        refreshTrigger.value += 1
    }

    fun retry() {
        _uiState.value = TrainingProgressUiState.Loading
        refreshTrigger.value += 1
    }

    private fun observeProgress() {
        viewModelScope.launch {
            combine(
                authRepository.observeAuthState(),
                refreshTrigger,
            ) { auth, _ -> auth }
                .flatMapLatest { authState ->
                    when (authState) {
                        AuthState.Initializing -> {
                            activeOwnerId = null
                            flowOf(TrainingProgressUiState.Loading)
                        }
                        AuthState.Unauthenticated -> {
                            activeOwnerId = null
                            flowOf(TrainingProgressUiState.SignedOut)
                        }
                        is AuthState.Authenticated -> {
                            val ownerId = authState.user.id
                            val ownerChanged = activeOwnerId != ownerId
                            activeOwnerId = ownerId
                            combine(
                                workoutHistoryRepository.observeFinishedSessions(ownerId),
                                userPreferencesRepository.observePreferences(),
                                selectedPeriodFlow,
                            ) { sessions, prefs, period ->
                                ProgressUiMapper.mapToUiState(
                                    sessions = sessions,
                                    unit = prefs.preferredWeightUnit,
                                    selectedPeriod = period,
                                    includeSimulated = isDemoEnvironment,
                                    today = todayProvider(),
                                    zoneId = zoneProvider(),
                                )
                            }.onStart {
                                if (ownerChanged || _uiState.value is TrainingProgressUiState.Loading) {
                                    emit(TrainingProgressUiState.Loading)
                                }
                            }.catch { throwable ->
                                emit(TrainingProgressUiState.Error(throwable.message ?: "Unable to load progress."))
                            }
                        }
                    }
                }
                .collectLatest { state ->
                    _uiState.value = state
                }
        }
    }
}
