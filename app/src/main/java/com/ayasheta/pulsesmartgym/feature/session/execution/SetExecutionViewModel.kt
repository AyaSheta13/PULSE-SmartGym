package com.ayasheta.pulsesmartgym.feature.session.execution

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayasheta.pulsesmartgym.core.data.device.DeviceEventNormalizer
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.SimulatedBleTransport
import com.ayasheta.pulsesmartgym.core.data.device.NormalizedRepResult
import com.ayasheta.pulsesmartgym.core.data.motion.CalibrationQualityValidator
import com.ayasheta.pulsesmartgym.core.data.motion.DeliveryTerminalOutcome
import com.ayasheta.pulsesmartgym.core.data.motion.LiveMotionChartState
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalReadinessResult
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionProcessingEngine
import com.ayasheta.pulsesmartgym.core.data.motion.ReconnectWindowResult
import com.ayasheta.pulsesmartgym.core.data.motion.StartWindowResult
import com.ayasheta.pulsesmartgym.core.data.motion.TrackingWindowContext
import com.ayasheta.pulsesmartgym.core.data.motion.WindowHealthEvent
import com.ayasheta.pulsesmartgym.core.data.motion.WindowLifecycleStatus
import com.ayasheta.pulsesmartgym.core.data.motion.WorkoutConsumerBinding
import com.ayasheta.pulsesmartgym.core.designsystem.component.chips.PulseBluetoothChipStatus
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import com.ayasheta.pulsesmartgym.core.model.common.WeightLoad
import com.ayasheta.pulsesmartgym.core.model.common.WeightUnit
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceEvent
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepository
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuStreamState
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.device.RepMeasurement
import com.ayasheta.pulsesmartgym.core.model.device.TrackingMode
import com.ayasheta.pulsesmartgym.core.model.exercise.ExerciseTrackingCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEngineEvent
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorCoordinateTransform
import com.ayasheta.pulsesmartgym.core.model.profile.AuthState
import com.ayasheta.pulsesmartgym.core.model.repository.AuthRepository
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import com.ayasheta.pulsesmartgym.core.model.repository.UserPreferencesRepository
import com.ayasheta.pulsesmartgym.core.model.repository.WorkoutSessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import com.ayasheta.pulsesmartgym.core.data.audio.RepSoundPlayer
import com.ayasheta.pulsesmartgym.core.model.session.RecordSetRequest
import com.ayasheta.pulsesmartgym.core.model.session.SessionStatus
import com.ayasheta.pulsesmartgym.core.model.session.WorkoutSession
import com.ayasheta.pulsesmartgym.feature.session.counter.SetDraftSavedStateCodec
import com.ayasheta.pulsesmartgym.feature.session.counter.SetDraftStore
import com.ayasheta.pulsesmartgym.feature.session.counter.SetExecutionDraft
import com.ayasheta.pulsesmartgym.feature.session.counter.SetFinishHelper
import com.ayasheta.pulsesmartgym.feature.session.counter.SetSubmissionOutcome
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class SetExecutionViewModel(
    private val sessionId: String,
    private val exerciseId: String,
    private val setIndex: Int,
    private val authRepository: AuthRepository,
    private val workoutSessionRepository: WorkoutSessionRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val deviceRepository: DeviceRepository,
    private val fakeDeviceDataSource: FakeDeviceDataSource? = null,
    private val setDraftStore: SetDraftStore? = null,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val elapsedRealtimeMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val executionEnvironment: ExecutionEnvironmentKind = ExecutionEnvironmentKind.GENUINE,
    private val initialPhase: SetExecutionPhase = SetExecutionPhase.Ready,
    private val forceManualMode: Boolean = false,
    private val physicalMeasurementCoordinator: PhysicalMeasurementCoordinator? = null,
    private val calibrationRepository: CalibrationRepository? = null,
    private val simulatedBleTransport: SimulatedBleTransport? = null,
    private val repSoundPlayer: RepSoundPlayer = RepSoundPlayer.NoOp,
) : ViewModel() {

    private val stateKeyPrefix = "set_exec_${executionEnvironment.name}_${sessionId}_${exerciseId}_${setIndex}"
    private val phaseKey = "${stateKeyPrefix}_phase"
    private val loadGramsKey = "${stateKeyPrefix}_load_grams"
    private val loadInitKey = "${stateKeyPrefix}_load_init"
    private val startElapsedKey = "${stateKeyPrefix}_start_elapsed"
    private val frozenDurationKey = "${stateKeyPrefix}_frozen_duration"
    private val fallbackKey = "${stateKeyPrefix}_fallback"
    private val deviceAssistedKey = "${stateKeyPrefix}_device_assisted"
    private val draftJsonKey = "${stateKeyPrefix}_draft_json"
    private val completedKey = "${stateKeyPrefix}_completed"
    private val completedRestStartedKey = "${stateKeyPrefix}_completed_rest"
    private val completedRestErrorKey = "${stateKeyPrefix}_completed_rest_err"

    private val trackingWindowId = "${sessionId}_${exerciseId}_${setIndex}"

    private val _uiState = MutableStateFlow<SetExecutionUiState>(SetExecutionUiState.Loading)
    val uiState: StateFlow<SetExecutionUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<SetExecutionEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SetExecutionEvent> = _events.asSharedFlow()

    private val restoredPhase = savedStateHandle.get<String>(phaseKey)
        ?.let { runCatching { SetExecutionPhase.valueOf(it) }.getOrNull() }
        ?: initialPhase

    private val phaseFlow = MutableStateFlow(
        if (restoredPhase == SetExecutionPhase.Saving) SetExecutionPhase.InProgress else restoredPhase,
    )
    private val fullRepsFlow = MutableStateFlow(0)
    private val partialRepsFlow = MutableStateFlow(0)
    private val ledgerFlow = MutableStateFlow<List<RepMeasurement>>(emptyList())
    private val seenEventIds = LinkedHashSet<String>()
    private val actualLoadFlow = MutableStateFlow<WeightLoad?>(
        savedStateHandle.get<Long>(loadGramsKey)?.let { WeightLoad(it) },
    )
    private var hasInitializedLoad = savedStateHandle.get<Boolean>(loadInitKey) == true
    private val isFallbackManualFlow = MutableStateFlow(
        forceManualMode || (savedStateHandle.get<Boolean>(fallbackKey) == true),
    )
    private val isDeviceAssistedFlow = MutableStateFlow(
        savedStateHandle.get<Boolean>(deviceAssistedKey) ?: false,
    )
    private val isReconnectingFlow = MutableStateFlow(false)
    private val reconnectErrorFlow = MutableStateFlow<String?>(null)
    private val errorMessageFlow = MutableStateFlow<String?>(null)
    private val showEndEarlyFlow = MutableStateFlow(false)
    private val isEndingEarlyFlow = MutableStateFlow(false)
    private val frozenDurationMsFlow = MutableStateFlow<Long?>(
        savedStateHandle.get<Long>(frozenDurationKey),
    )

    private val completionStateFlow = MutableStateFlow<SetExecutionUiState.Completed?>(
        if (savedStateHandle.get<Boolean>(completedKey) == true) {
            SetExecutionUiState.Completed(
                sessionId = sessionId,
                hasRestStarted = savedStateHandle.get<Boolean>(completedRestStartedKey) ?: false,
                nextTarget = null,
                restErrorMessage = savedStateHandle.get<String>(completedRestErrorKey),
            )
        } else {
            null
        },
    )

    @Volatile
    private var activeOwnerId: String? = null

    @Volatile
    private var restoredForOwnerId: String? = null

    @Volatile
    private var latestSession: WorkoutSession? = null

    @Volatile
    private var isDisposed = false

    @Volatile
    private var activeCoordinatorWindowId: String? = null

    @Volatile
    private var activeWindowContext: TrackingWindowContext? = null

    @Volatile
    private var finalizedWindowContext: TrackingWindowContext? = null

    @Volatile
    private var lastReadinessQueryKey: String? = null

    private var startJob: kotlinx.coroutines.Job? = null
    private var readinessJob: kotlinx.coroutines.Job? = null
    private var setupJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var setupAutoTriggered = false
    private val consumerId = java.util.UUID.randomUUID().toString()
    @Volatile
    private var finalizingWindowId: String? = null
    @Volatile
    private var draftRevision: Long = 0L
    private val startupRevision = AtomicLong(0L)
    private val activeCoordinatorWindowIdFlow = MutableStateFlow<String?>(null)
    private val isStartingPhysicalFlow = MutableStateFlow(false)
    private val isFinalizingFlow = MutableStateFlow(false)
    private val ledgerRevisionFlow = MutableStateFlow(0L)
    private val trackingPausedReasonFlow = MutableStateFlow<String?>(null)
    private val unresolvedFinalizationLossFlow = MutableStateFlow(false)
    private val unresolvedLossReasonFlow = MutableStateFlow<String?>(null)
    private val confirmedSaveIncompleteFlow = MutableStateFlow(false)
    private val ledgerLock = Any()
    private val physicalReadinessFlow = MutableStateFlow<PhysicalReadinessResult?>(null)
    private val exerciseSetupSheetFlow = MutableStateFlow(ExerciseSetupSheetState())

    init {
        if ((phaseFlow.value == SetExecutionPhase.InProgress || phaseFlow.value == SetExecutionPhase.TrackingPaused) &&
            savedStateHandle.get<Long>(startElapsedKey) == null
        ) {
            savedStateHandle[startElapsedKey] = elapsedRealtimeMs()
        }
        observeState()
        observeDeviceEvents()
        observePhysicalCoordinatorEvents()
        observeCalibrationChanges()
    }

    private fun observeState() {
        viewModelScope.launch {
            authRepository.observeAuthState()
                .flatMapLatest { auth ->
                    when (auth) {
                        AuthState.Initializing -> flowOf(SetExecutionUiState.Loading)
                        AuthState.Unauthenticated -> {
                            activeOwnerId = null
                            cancelOwnedCoordinatorWindow()
                            flowOf(SetExecutionUiState.SignedOut)
                        }
                        is AuthState.Authenticated -> {
                            val ownerId = auth.user.id
                            activeOwnerId = ownerId
                            restoreDraftIfNeeded(ownerId)

                            val sessionFlow = workoutSessionRepository.observeSession(ownerId, sessionId)
                            val prefsFlow = userPreferencesRepository.observePreferences()
                            val linkFlow = deviceRepository.linkState
                            val controlsCombine = combine(
                                phaseFlow,
                                fullRepsFlow,
                                partialRepsFlow,
                                actualLoadFlow,
                                isFallbackManualFlow,
                            ) { phase, full, partial, load, fallback ->
                                ControlSnapshot(phase, full, partial, load, fallback)
                            }
                            val statusCombine = combine(
                                combine(
                                    isReconnectingFlow,
                                    reconnectErrorFlow,
                                    errorMessageFlow,
                                    showEndEarlyFlow,
                                    isEndingEarlyFlow,
                                ) { reconnecting, reconnectErr, errMsg, showEndEarly, endingEarly ->
                                    StatusBase(reconnecting, reconnectErr, errMsg, showEndEarly, endingEarly)
                                },
                                isFinalizingFlow,
                                trackingPausedReasonFlow,
                                unresolvedFinalizationLossFlow,
                                activeCoordinatorWindowIdFlow,
                            ) { base, finalizing, pausedReason, unresolvedLoss, activeWindowId ->
                                StatusSnapshot(
                                    isReconnecting = base.isReconnecting,
                                    reconnectError = base.reconnectError,
                                    errorMessage = base.errorMessage,
                                    showEndEarly = base.showEndEarly,
                                    endingEarly = base.endingEarly,
                                    isFinalizing = finalizing,
                                    trackingPausedReason = pausedReason,
                                    unresolvedFinalizationLoss = unresolvedLoss,
                                    activeWindowId = activeWindowId,
                                )
                            }
                            val ledgerCombine = combine(
                                ledgerFlow,
                                ledgerRevisionFlow,
                                statusCombine,
                                isStartingPhysicalFlow,
                            ) { ledger, _, statuses, startingPhysical ->
                                Triple(ledger, statuses, startingPhysical)
                            }

                            val chartFlow = physicalMeasurementCoordinator?.liveChartState
                                ?: flowOf(LiveMotionChartState())
                            val diagKeyFlow = deviceRepository.diagnostics
                                .map { d ->
                                    "${d.calibrationPhase}|${d.streamState}|${d.latestDeviceStatus?.rawMode}|" +
                                        "${d.latestDeviceStatus?.imuOk}|${d.latestDeviceStatus?.calMotionErr}|" +
                                        "${d.latestDeviceStatus?.whoAmI}|${d.latestImuSample != null}|" +
                                        "${d.latestImuSample?.streamEpoch}|${d.latestImuSample?.quality}|" +
                                        "${d.latestImuSample?.connectionGeneration}"
                                }
                                .distinctUntilChanged()

                            combine(
                                sessionFlow,
                                prefsFlow,
                                linkFlow,
                                controlsCombine,
                                ledgerCombine,
                                chartFlow,
                                physicalReadinessFlow,
                                diagKeyFlow,
                                exerciseSetupSheetFlow,
                            ) { args ->
                                @Suppress("UNCHECKED_CAST")
                                val session = args[0] as WorkoutSession?
                                val prefs = args[1] as com.ayasheta.pulsesmartgym.core.model.profile.UserPreferences
                                val link = args[2] as com.ayasheta.pulsesmartgym.core.model.device.DeviceLinkState
                                val controls = args[3] as ControlSnapshot
                                @Suppress("UNCHECKED_CAST")
                                val ledgerTuple = args[4] as Triple<List<RepMeasurement>, StatusSnapshot, Boolean>
                                val ledger = ledgerTuple.first
                                val statuses = ledgerTuple.second
                                val startingPhysical = ledgerTuple.third
                                val liveChart = args[5] as LiveMotionChartState
                                val physicalReadiness = args[6] as PhysicalReadinessResult?
                                val diagKey = args[7] as String
                                val setupSheet = args[8] as ExerciseSetupSheetState
                                latestSession = session

                                val completed = completionStateFlow.value
                                if (completed != null) return@combine completed

                                if (session == null) {
                                    return@combine SetExecutionUiState.Missing("Workout session not found.")
                                }
                                if (session.status != SessionStatus.ACTIVE) {
                                    return@combine SetExecutionUiState.Terminal(session.id, session.status)
                                }

                                val exercise = session.exercises.firstOrNull { it.id == exerciseId }
                                    ?: return@combine SetExecutionUiState.Missing("Exercise not found in this workout session.")
                                val planned = exercise.plannedSets.firstOrNull { it.setIndex == setIndex }
                                    ?: return@combine SetExecutionUiState.Missing("Set $setIndex not found for ${exercise.exerciseNameSnapshot}.")

                                val alreadyDone = exercise.performedSets.any { it.setIndex == setIndex }
                                if (alreadyDone) {
                                    return@combine SetExecutionUiState.AlreadyCompleted(
                                        exerciseName = exercise.exerciseNameSnapshot,
                                        setIndex = setIndex,
                                    )
                                }

                                val resolvedLoad = if (!hasInitializedLoad) {
                                    hasInitializedLoad = true
                                    savedStateHandle[loadInitKey] = true
                                    actualLoadFlow.value = planned.targetLoad
                                    savedStateHandle[loadGramsKey] = planned.targetLoad?.grams
                                    planned.targetLoad
                                } else {
                                    controls.load
                                }

                                val exerciseConfig = ExerciseTrackingCatalog.forExercise(
                                    exerciseId = exercise.sourceExerciseId,
                                    trackingCategory = exercise.trackingCategorySnapshot,
                                )
                                val isPhysicalPipeline = physicalMeasurementCoordinator != null &&
                                    (link.providerType == DeviceProviderType.REAL_BLE ||
                                        (executionEnvironment == ExecutionEnvironmentKind.DEMO &&
                                            link.providerType == DeviceProviderType.SIMULATED))
                                val isGenuinePhysical = executionEnvironment == ExecutionEnvironmentKind.GENUINE &&
                                    link.providerType == DeviceProviderType.REAL_BLE
                                if (isPhysicalPipeline) {
                                    exercise.sourceExerciseId?.let { srcId ->
                                        val qKey = "$ownerId|$srcId|${link.selectedDevice?.id}|${link.connectionGeneration}|${link.phase}|$diagKey"
                                        if (lastReadinessQueryKey != qKey) {
                                            lastReadinessQueryKey = qKey
                                            refreshPhysicalReadiness(ownerId, srcId)
                                        }
                                    }
                                } else {
                                    lastReadinessQueryKey = null
                                }

                                val hasValidCalibration = if (isPhysicalPipeline) {
                                    physicalReadiness is PhysicalReadinessResult.Ready
                                } else {
                                    link.isCalibrated
                                }

                                val effectiveCaps = ExerciseTrackingCatalog.resolveEffectiveCapabilities(
                                    deviceCapabilities = resolveActiveDeviceCapabilities(
                                        base = link.capabilities,
                                        isGenuinePhysical = isGenuinePhysical || (isPhysicalPipeline && hasValidCalibration),
                                        hasPhysicalWindowOrReadiness = hasValidCalibration,
                                    ),
                                    exerciseConfig = exerciseConfig,
                                    environment = executionEnvironment,
                                    hasCalibration = hasValidCalibration,
                                )
                                val isDeviceConnected = link.phase == DeviceConnectionState.CONNECTED
                                val canStartDevice = !forceManualMode &&
                                    isDeviceConnected &&
                                    when {
                                        executionEnvironment == ExecutionEnvironmentKind.DEMO ->
                                            effectiveCaps.automaticRepEvents
                                        isGenuinePhysical && physicalMeasurementCoordinator != null ->
                                            physicalReadiness is PhysicalReadinessResult.Ready
                                        else -> link.isCalibrated && effectiveCaps.automaticRepEvents
                                    }

                                if (controls.phase == SetExecutionPhase.Ready) {
                                    isDeviceAssistedFlow.value = canStartDevice
                                    savedStateHandle[deviceAssistedKey] = canStartDevice
                                }

                                val effectiveDeviceAssisted = isDeviceAssistedFlow.value && !controls.isFallbackManual

                                var effectivePhase = controls.phase
                                if (effectivePhase == SetExecutionPhase.InProgress &&
                                    effectiveDeviceAssisted &&
                                    !isDeviceConnected
                                ) {
                                    effectivePhase = SetExecutionPhase.ConnectionLost
                                    phaseFlow.value = SetExecutionPhase.ConnectionLost
                                    savedStateHandle[phaseKey] = SetExecutionPhase.ConnectionLost.name
                                    cancelOwnedCoordinatorWindow()
                                } else if (effectivePhase == SetExecutionPhase.InProgress &&
                                    phaseFlow.value == SetExecutionPhase.InProgress &&
                                    !unresolvedFinalizationLossFlow.value &&
                                    effectiveDeviceAssisted &&
                                    isGenuinePhysical &&
                                    physicalMeasurementCoordinator != null &&
                                    activeCoordinatorWindowId == null &&
                                    finalizingWindowId == null &&
                                    !isFinalizingFlow.value &&
                                    !startingPhysical
                                ) {
                                    // Process restoration or interrupted tracking window: never show active
                                    // genuine device-assisted UI without an active measurement window.
                                    effectivePhase = SetExecutionPhase.TrackingPaused
                                    phaseFlow.value = SetExecutionPhase.TrackingPaused
                                    savedStateHandle[phaseKey] = SetExecutionPhase.TrackingPaused.name
                                    if (trackingPausedReasonFlow.value == null) {
                                        trackingPausedReasonFlow.value =
                                            "Tracking window interrupted. Retry sensor tracking or continue manually."
                                    }
                                }

                                if (effectivePhase == SetExecutionPhase.ConnectionLost &&
                                    isDeviceConnected &&
                                    (!isGenuinePhysical || physicalMeasurementCoordinator == null || activeCoordinatorWindowId != null)
                                ) {
                                    effectivePhase = SetExecutionPhase.InProgress
                                    phaseFlow.value = SetExecutionPhase.InProgress
                                    savedStateHandle[phaseKey] = SetExecutionPhase.InProgress.name
                                    isReconnectingFlow.value = false
                                    reconnectErrorFlow.value = null
                                }

                                val chipStatus = when (link.phase) {
                                    DeviceConnectionState.CONNECTED -> PulseBluetoothChipStatus.CONNECTED
                                    DeviceConnectionState.SCANNING,
                                    DeviceConnectionState.CONNECTING -> PulseBluetoothChipStatus.CONNECTING
                                    DeviceConnectionState.CONNECTION_LOST -> PulseBluetoothChipStatus.CONNECTION_LOST
                                    DeviceConnectionState.FAILED -> PulseBluetoothChipStatus.FAILED
                                    DeviceConnectionState.DISCONNECTED -> PulseBluetoothChipStatus.DISCONNECTED
                                }

                                val needsCalExerciseId = if (isPhysicalPipeline) {
                                    (physicalReadiness as? PhysicalReadinessResult.CalibrationRequired)?.entry?.exerciseId
                                } else {
                                    null
                                }

                                val modeLabel = when {
                                    controls.isFallbackManual -> "Manual"
                                    effectiveDeviceAssisted && executionEnvironment == ExecutionEnvironmentKind.DEMO ->
                                        "Auto-Tracking (Demo)"
                                    effectiveDeviceAssisted -> "Auto-Tracking"
                                    isDeviceConnected && needsCalExerciseId != null -> "Manual · Calibration Needed"
                                    else -> "Manual"
                                }

                                val compatibilityNotice = when {
                                    !isDeviceConnected && executionEnvironment == ExecutionEnvironmentKind.DEMO ->
                                        "Sensor is not connected. Manual counter mode will be used."
                                    isPhysicalPipeline && physicalReadiness is PhysicalReadinessResult.CalibrationRequired ->
                                        physicalReadiness.reason
                                    isPhysicalPipeline && physicalReadiness is PhysicalReadinessResult.UnsupportedExercise ->
                                        physicalReadiness.reason
                                    isPhysicalPipeline && physicalReadiness is PhysicalReadinessResult.DeviceNotReady ->
                                        physicalReadiness.reason
                                    effectiveDeviceAssisted &&
                                        effectivePhase == SetExecutionPhase.InProgress &&
                                        liveChart.statusLabel.contains("reversed", ignoreCase = true) &&
                                        (controls.full + controls.partial) == 0 ->
                                        "Movement direction looks reversed for this setup. Check sensor orientation or recalibrate."
                                    else -> null
                                }

                                SetExecutionUiState.Active(
                                    phase = effectivePhase,
                                    sessionId = session.id,
                                    ownerId = ownerId,
                                    planName = session.planNameSnapshot,
                                    exerciseId = exercise.id,
                                    exerciseName = exercise.exerciseNameSnapshot,
                                    setIndex = setIndex,
                                    totalSetsForExercise = exercise.plannedSets.size,
                                    targetReps = planned.targetReps,
                                    targetLoad = planned.targetLoad,
                                    targetRestSeconds = planned.targetRestSeconds,
                                    preferredWeightUnit = prefs.preferredWeightUnit,
                                    recordedSetsCount = session.exercises.sumOf { it.performedSets.size },
                                    actualLoad = resolvedLoad,
                                    fullReps = controls.full,
                                    partialReps = controls.partial,
                                    unclassifiedReps = ledger.count {
                                        it.classification == RepClassification.COMPLETED_UNCLASSIFIED
                                    },
                                    isDeviceAssisted = effectiveDeviceAssisted,
                                    canStartDeviceAssisted = canStartDevice,
                                    isFallbackManual = controls.isFallbackManual,
                                    modeLabel = modeLabel,
                                    bluetoothChipStatus = chipStatus,
                                    isTelemetrySimulated = link.isTelemetrySimulated,
                                    trackingCompatibilityNotice = compatibilityNotice,
                                    startedElapsedRealtimeMs = savedStateHandle.get<Long>(startElapsedKey),
                                    currentElapsedRealtimeMs = elapsedRealtimeMs(),
                                    frozenElapsedDurationMs = frozenDurationMsFlow.value,
                                    sessionStartedAtEpochMs = session.startedAtEpochMs,
                                    repRecords = ledger,
                                    trackingConfig = exerciseConfig,
                                    errorMessage = statuses.errorMessage,
                                    isReconnecting = statuses.isReconnecting,
                                    reconnectError = statuses.reconnectError,
                                    showEndEarlyConfirmation = statuses.showEndEarly,
                                    isEndingEarly = statuses.endingEarly,
                                    showSimulateButtons = executionEnvironment == ExecutionEnvironmentKind.DEMO &&
                                        effectivePhase == SetExecutionPhase.InProgress &&
                                        effectiveDeviceAssisted,
                                    needsCalibrationForExerciseId = needsCalExerciseId,
                                    liveMotionChartState = liveChart.takeIf {
                                        statuses.activeWindowId != null && it.windowId == statuses.activeWindowId
                                    } ?: LiveMotionChartState(),
                                    isStartingPhysical = startingPhysical,
                                    isFinalizing = statuses.isFinalizing && effectivePhase != SetExecutionPhase.RecoverableError,
                                    trackingPausedReason = statuses.trackingPausedReason,
                                    unresolvedFinalizationLoss = statuses.unresolvedFinalizationLoss,
                                    exerciseSetupSheet = setupSheet,
                                )
                            }
                        }
                    }
                }
                .collectLatest { state ->
                    _uiState.value = state
                    if (state is SetExecutionUiState.Active &&
                        state.setIndex == 1 &&
                        state.phase == SetExecutionPhase.Ready &&
                        deviceRepository.linkState.value.phase == DeviceConnectionState.CONNECTED &&
                        !setupAutoTriggered &&
                        !state.exerciseSetupSheet.visible
                    ) {
                        val ownerId = activeOwnerId
                        val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId
                        if (ownerId != null &&
                            setDraftStore?.isExerciseSetupHandled(ownerId, executionEnvironment, sessionId, exerciseId) != true
                        ) {
                            setupAutoTriggered = true
                            exerciseSetupSheetFlow.value = ExerciseSetupSheetState(
                                visible = true,
                                exerciseName = state.exerciseName,
                                sourceExerciseId = sourceExId,
                                isSimulated = deviceRepository.linkState.value.providerType == DeviceProviderType.SIMULATED,
                                stage = ExerciseSetupStage.INSTRUCTIONS,
                            )
                        }
                    }
                }
        }
    }

    private fun refreshPhysicalReadiness(ownerId: String, sourceExerciseId: String) {
        val coordinator = physicalMeasurementCoordinator ?: return
        readinessJob?.cancel()
        readinessJob = viewModelScope.launch {
            physicalReadinessFlow.value = coordinator.resolveReadiness(ownerId, sourceExerciseId)
        }
    }

    private fun observeCalibrationChanges() {
        val calRepo = calibrationRepository ?: return
        viewModelScope.launch {
            combine(
                authRepository.observeAuthState(),
                deviceRepository.linkState,
                authRepository.observeAuthState().flatMapLatest { auth ->
                    val uid = (auth as? AuthState.Authenticated)?.user?.id
                    if (uid.isNullOrBlank()) flowOf(null)
                    else workoutSessionRepository.observeSession(uid, sessionId)
                },
            ) { auth, link, session ->
                val uid = (auth as? AuthState.Authenticated)?.user?.id
                val deviceId = link.selectedDevice?.id
                val srcExId = session?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId
                Triple(uid, deviceId, srcExId)
            }
                .distinctUntilChanged()
                .flatMapLatest { (uid, deviceId, srcExId) ->
                    if (uid.isNullOrBlank() || deviceId.isNullOrBlank() || srcExId.isNullOrBlank()) {
                        flowOf(null)
                    } else {
                        calRepo.observeCalibration(uid, deviceId, srcExId)
                            .map { rec -> Triple(uid, srcExId, rec?.calibrationRevision ?: -1L) }
                    }
                }
                .collect { tuple ->
                    if (tuple != null) {
                        refreshPhysicalReadiness(tuple.first, tuple.second)
                    }
                }
        }
    }

    private fun observePhysicalCoordinatorEvents() {
        val coordinator = physicalMeasurementCoordinator ?: return
        viewModelScope.launch {
            coordinator.windowHealthEvents.collect { event ->
                when (event) {
                    is WindowHealthEvent.Suspended -> handleWindowSuspended(event.windowId, event.reason)
                }
            }
        }
        viewModelScope.launch {
            coordinator.windowLifecycleState.collect { lifecycle ->
                val ownedWindow = activeCoordinatorWindowId ?: return@collect
                if (finalizingWindowId != null || isFinalizingFlow.value) return@collect
                if (lifecycle.windowId == ownedWindow &&
                    (lifecycle.status == WindowLifecycleStatus.SUSPENDED || lifecycle.status == WindowLifecycleStatus.CANCELED)
                ) {
                    handleWindowSuspended(
                        windowId = ownedWindow,
                        reason = lifecycle.reason ?: "Sensor stream interrupted",
                    )
                }
            }
        }
    }

    private fun handleWindowSuspended(windowId: String, reason: String) {
        val coordinator = physicalMeasurementCoordinator ?: return
        if (activeCoordinatorWindowId == windowId && finalizingWindowId == null && !isFinalizingFlow.value) {
            coordinator.unregisterWorkoutConsumer(consumerId, windowId)
            activeCoordinatorWindowId = null
            activeCoordinatorWindowIdFlow.value = null
            activeWindowContext = null
            if (phaseFlow.value == SetExecutionPhase.InProgress) {
                phaseFlow.value = SetExecutionPhase.TrackingPaused
                savedStateHandle[phaseKey] = SetExecutionPhase.TrackingPaused.name
                trackingPausedReasonFlow.value = reason
                errorMessageFlow.value = "Sensor tracking paused: $reason"
                persistDraft()
            }
        }
    }

    private suspend fun deliverRepEvent(
        rep: com.ayasheta.pulsesmartgym.core.model.device.DeviceRepEvent,
    ): DeliveryTerminalOutcome {
        if (executionEnvironment != ExecutionEnvironmentKind.GENUINE &&
            executionEnvironment != ExecutionEnvironmentKind.DEMO
        ) {
            return DeliveryTerminalOutcome.INTENTIONALLY_REJECTED
        }
        return withContext(Dispatchers.Main.immediate) {
            if (isDisposed || isFallbackManualFlow.value || isEndingEarlyFlow.value) {
                return@withContext DeliveryTerminalOutcome.INTENTIONALLY_REJECTED
            }
            val expectedWindow = finalizingWindowId ?: activeCoordinatorWindowId
                ?: return@withContext DeliveryTerminalOutcome.REJECTED
            applyIncomingRepEvent(rep, expectedWindow)
        }
    }

    private fun observeDeviceEvents() {
        viewModelScope.launch {
            deviceRepository.events.collect { event ->
                if (event !is DeviceEvent.RepRecorded) return@collect
                if (physicalMeasurementCoordinator != null &&
                    (activeCoordinatorWindowId != null || finalizingWindowId != null)
                ) {
                    return@collect
                }
                applyIncomingRepEvent(event.rep, trackingWindowId)
            }
        }
    }

    private fun applyIncomingRepEvent(
        rep: com.ayasheta.pulsesmartgym.core.model.device.DeviceRepEvent,
        expectedWindowId: String,
    ): DeliveryTerminalOutcome {
        // F01: Reject once persistence (Saving) has started; allow already-completed reps during Finalizing cutoff
        if (phaseFlow.value == SetExecutionPhase.Saving || completionStateFlow.value != null) {
            return DeliveryTerminalOutcome.REJECTED
        }
        val finWin = finalizingWindowId
        if (finWin != null && rep.trackingWindowId != finWin) {
            return DeliveryTerminalOutcome.REJECTED
        }
        if (finWin == null && phaseFlow.value != SetExecutionPhase.InProgress) {
            return DeliveryTerminalOutcome.REJECTED
        }
        if (!isDeviceAssistedFlow.value || isFallbackManualFlow.value) {
            return DeliveryTerminalOutcome.REJECTED
        }

        val ownerId = activeOwnerId
        val session = latestSession
        val exercise = session?.exercises?.firstOrNull { it.id == exerciseId }
        val hasPlannedSet = exercise?.plannedSets?.any { it.setIndex == setIndex } == true
        val isAlreadyRecorded = exercise?.performedSets?.any { it.setIndex == setIndex } == true
        val link = deviceRepository.linkState.value

        val exerciseConfig = ExerciseTrackingCatalog.forExercise(
            exerciseId = exercise?.sourceExerciseId,
            trackingCategory = exercise?.trackingCategorySnapshot
                ?: com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory.COMPOUND,
        )
        val isPhysicalPipeline = physicalMeasurementCoordinator != null &&
            (link.providerType == DeviceProviderType.REAL_BLE ||
                (executionEnvironment == ExecutionEnvironmentKind.DEMO &&
                    link.providerType == DeviceProviderType.SIMULATED))
        val isGenuinePhysical = executionEnvironment == ExecutionEnvironmentKind.GENUINE &&
            link.providerType == DeviceProviderType.REAL_BLE
        val hasCal = if (isPhysicalPipeline) {
            physicalReadinessFlow.value is PhysicalReadinessResult.Ready ||
                activeCoordinatorWindowId != null ||
                finalizingWindowId != null
        } else {
            link.isCalibrated
        }
        val effectiveCaps = ExerciseTrackingCatalog.resolveEffectiveCapabilities(
            deviceCapabilities = resolveActiveDeviceCapabilities(
                base = link.capabilities,
                isGenuinePhysical = isGenuinePhysical || (isPhysicalPipeline && hasCal),
                hasPhysicalWindowOrReadiness = hasCal,
            ),
            exerciseConfig = exerciseConfig,
            environment = executionEnvironment,
            hasCalibration = hasCal,
        )

        synchronized(ledgerLock) {
            if (ledgerFlow.value.size >= SetDraftSavedStateCodec.MAX_SAVED_LEDGER_RECORDS) {
                errorMessageFlow.value =
                    "Maximum supported set size (${SetDraftSavedStateCodec.MAX_SAVED_LEDGER_RECORDS} reps) reached."
                return DeliveryTerminalOutcome.REJECTED
            }

            val normalized = DeviceEventNormalizer.normalizeAndValidate(
                event = rep,
                expectedProviderType = link.providerType,
                expectedConnectionGeneration = link.connectionGeneration,
                expectedTrackingWindowId = expectedWindowId,
                isConnected = link.phase == DeviceConnectionState.CONNECTED,
                isSubmitting = phaseFlow.value == SetExecutionPhase.Saving || completionStateFlow.value != null,
                capabilities = effectiveCaps,
                seenEventIds = seenEventIds,
                nextRepIndex = ledgerFlow.value.size + 1,
                isOwnerAuthenticated = ownerId != null,
                isSessionActive = session?.status == SessionStatus.ACTIVE,
                isSetValidAndUnrecorded = hasPlannedSet && !isAlreadyRecorded,
                isAcceptingEvents = !isDisposed && !isEndingEarlyFlow.value && !isFallbackManualFlow.value,
                expectedEnvironment = executionEnvironment,
            )

            return when (normalized) {
                is NormalizedRepResult.Accepted -> {
                    seenEventIds.add(rep.eventId)
                    val updatedLedger = ledgerFlow.value + normalized.measurement
                    ledgerFlow.value = updatedLedger
                    fullRepsFlow.value = updatedLedger.count { it.classification == RepClassification.FULL }
                    partialRepsFlow.value = updatedLedger.count { it.classification == RepClassification.PARTIAL }
                    ledgerRevisionFlow.value += 1L
                    persistDraft()
                    repSoundPlayer.playRepTick()
                    DeliveryTerminalOutcome.ACCEPTED
                }
                is NormalizedRepResult.Rejected -> {
                    if (isDisposed ||
                        isEndingEarlyFlow.value ||
                        isFallbackManualFlow.value ||
                        seenEventIds.contains(rep.eventId) ||
                        phaseFlow.value == SetExecutionPhase.Saving ||
                        completionStateFlow.value != null
                    ) {
                        DeliveryTerminalOutcome.INTENTIONALLY_REJECTED
                    } else {
                        DeliveryTerminalOutcome.REJECTED
                    }
                }
            }
        }
    }

    private fun resolveActiveDeviceCapabilities(
        base: com.ayasheta.pulsesmartgym.core.model.device.DeviceCapabilities,
        isGenuinePhysical: Boolean,
        hasPhysicalWindowOrReadiness: Boolean,
    ): com.ayasheta.pulsesmartgym.core.model.device.DeviceCapabilities {
        if (!isGenuinePhysical || physicalMeasurementCoordinator == null || !hasPhysicalWindowOrReadiness) {
            return base
        }
        return base.copy(
            automaticRepEvents = true,
            fullPartialClassification = true,
            angularRom = true,
            repDuration = true,
            concentricDuration = true,
            eccentricDuration = true,
            peakAcceleration = true,
            supportedTrackingCategories = setOf(
                com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory.ANGULAR,
                com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory.COMPOUND,
            ),
        )
    }

    private fun restoreDraftIfNeeded(ownerId: String) {
        if (restoredForOwnerId == ownerId) return
        restoredForOwnerId = ownerId

        val fromSaved = SetDraftSavedStateCodec.decodeAndValidate(
            raw = savedStateHandle.get<String>(draftJsonKey),
            expectedOwnerId = ownerId,
            expectedEnvironment = executionEnvironment,
            expectedSessionId = sessionId,
            expectedExerciseId = exerciseId,
            expectedSetIndex = setIndex,
            currentElapsedMs = elapsedRealtimeMs(),
        )
        val fromStore = setDraftStore?.peek(ownerId, executionEnvironment, sessionId, exerciseId, setIndex)
        val restored = when {
            fromSaved != null && fromStore != null ->
                if (fromStore.revision >= fromSaved.revision) fromStore else fromSaved
            fromSaved != null -> fromSaved
            else -> fromStore
        }

        if (restored != null) {
            draftRevision = maxOf(draftRevision, restored.revision)
            ledgerFlow.value = restored.repRecords
            if (restored.repRecords.isNotEmpty()) {
                fullRepsFlow.value = restored.repRecords.count { it.classification == RepClassification.FULL }
                partialRepsFlow.value = restored.repRecords.count { it.classification == RepClassification.PARTIAL }
            } else {
                fullRepsFlow.value = restored.fullReps
                partialRepsFlow.value = restored.partialReps
            }
            seenEventIds.clear()
            seenEventIds.addAll(restored.acceptedEventIds)
            if (restored.hasInitializedLoad) {
                actualLoadFlow.value = restored.actualLoad
                savedStateHandle[loadGramsKey] = restored.actualLoad?.grams
                hasInitializedLoad = true
                savedStateHandle[loadInitKey] = true
            }
            if (restored.hadDeviceTracking) {
                isDeviceAssistedFlow.value = true
                savedStateHandle[deviceAssistedKey] = true
            }
            if (restored.isManualFallback) {
                isFallbackManualFlow.value = true
                savedStateHandle[fallbackKey] = true
            }
            val nowElapsed = elapsedRealtimeMs()
            if (restored.setStartedAtElapsedMs != null && savedStateHandle.get<Long>(startElapsedKey) == null) {
                val safeStart = restored.setStartedAtElapsedMs.coerceAtMost(nowElapsed)
                savedStateHandle[startElapsedKey] = safeStart
            }
            unresolvedFinalizationLossFlow.value = restored.unresolvedFinalizationLoss
            unresolvedLossReasonFlow.value = restored.unresolvedLossReason
            confirmedSaveIncompleteFlow.value = restored.confirmedIncompleteSave
            if (restored.unresolvedFinalizationLoss || restored.confirmedIncompleteSave) {
                finalizedWindowContext = TrackingWindowContext(
                    ownerId = ownerId,
                    sessionId = sessionId,
                    exerciseId = exerciseId,
                    sourceExerciseId = "",
                    setIndex = setIndex,
                    windowId = restored.trackingWindowId,
                    connectionGeneration = restored.repRecords.firstOrNull()?.connectionGeneration ?: 0L,
                    streamEpoch = restored.repRecords.firstOrNull()?.streamEpoch ?: 0L,
                    profileId = restored.finalizedProfileId
                        ?: restored.repRecords.firstOrNull()?.profileId
                        ?: "",
                    profileVersion = restored.finalizedProfileVersion
                        ?: restored.repRecords.firstOrNull()?.profileVersion
                        ?: 1,
                    calibrationRevision = restored.finalizedCalibrationRevision
                        ?: restored.repRecords.firstOrNull()?.calibrationRevision
                        ?: 0L,
                    origin = MeasurementOrigin.INCOMPLETE_SENSOR_TELEMETRY,
                    startedAtMs = restored.setStartedAtElapsedMs,
                )
                if (phaseFlow.value == SetExecutionPhase.InProgress ||
                    phaseFlow.value == SetExecutionPhase.TrackingPaused
                ) {
                    phaseFlow.value = SetExecutionPhase.RecoverableError
                    savedStateHandle[phaseKey] = SetExecutionPhase.RecoverableError.name
                }
                if (errorMessageFlow.value == null) {
                    errorMessageFlow.value = if (restored.confirmedIncompleteSave) {
                        "Saving retained incomplete telemetry did not finish. Tap 'Retry Finish Set' or 'Save Retained Reps' to retry."
                    } else {
                        (restored.unresolvedLossReason
                            ?: "A completed repetition did not finish acknowledging.") +
                            " Some measurements may be missing. Tap 'Save Retained Reps' to save retained repetitions."
                    }
                }
            }
        }
    }

    private fun persistDraft() {
        val ownerId = activeOwnerId ?: return
        val ledger = ledgerFlow.value
        val nextRev = ++draftRevision
        val finalizedCtx = finalizedWindowContext
        val draft = SetExecutionDraft(
            ownerId = ownerId,
            environment = executionEnvironment,
            sessionId = sessionId,
            exerciseId = exerciseId,
            setIndex = setIndex,
            trackingWindowId = activeCoordinatorWindowId ?: finalizedCtx?.windowId ?: trackingWindowId,
            fullReps = fullRepsFlow.value,
            partialReps = partialRepsFlow.value,
            repRecords = ledger,
            acceptedEventIds = seenEventIds.toSet(),
            origin = when {
                unresolvedFinalizationLossFlow.value || confirmedSaveIncompleteFlow.value ->
                    MeasurementOrigin.INCOMPLETE_SENSOR_TELEMETRY
                isFallbackManualFlow.value -> MeasurementOrigin.MANUAL_CORRECTION
                isDeviceAssistedFlow.value && executionEnvironment == ExecutionEnvironmentKind.DEMO ->
                    MeasurementOrigin.SIMULATED_TELEMETRY
                isDeviceAssistedFlow.value -> MeasurementOrigin.SENSOR_TELEMETRY
                else -> MeasurementOrigin.MANUAL_INPUT
            },
            actualLoad = actualLoadFlow.value,
            hasInitializedLoad = hasInitializedLoad,
            setStartedAtElapsedMs = savedStateHandle.get<Long>(startElapsedKey) ?: 0L,
            trackingMode = if (isDeviceAssistedFlow.value && !isFallbackManualFlow.value) {
                TrackingMode.DEVICE_ASSISTED
            } else {
                TrackingMode.MANUAL
            },
            hadDeviceTracking = isDeviceAssistedFlow.value,
            isManualFallback = isFallbackManualFlow.value,
            revision = nextRev,
            unresolvedFinalizationLoss = unresolvedFinalizationLossFlow.value,
            unresolvedLossReason = unresolvedLossReasonFlow.value,
            confirmedIncompleteSave = confirmedSaveIncompleteFlow.value,
            finalizedProfileId = finalizedCtx?.profileId?.takeIf { it.isNotBlank() },
            finalizedProfileVersion = finalizedCtx?.profileVersion?.takeIf { it > 0 },
            finalizedCalibrationRevision = finalizedCtx?.calibrationRevision?.takeIf { it >= 0L },
        )
        savedStateHandle[draftJsonKey] = SetDraftSavedStateCodec.encode(draft)
        setDraftStore?.put(draft)
    }

    private fun tryClaimAllocatedWindow(
        ctx: TrackingWindowContext,
        opRevision: Long,
        expectedOwnerId: String,
    ): Boolean {
        if (opRevision != startupRevision.get() ||
            isDisposed ||
            activeOwnerId != expectedOwnerId ||
            isFallbackManualFlow.value ||
            isFinalizingFlow.value ||
            isEndingEarlyFlow.value ||
            phaseFlow.value == SetExecutionPhase.Saving ||
            (deviceRepository.linkState.value.providerType != DeviceProviderType.REAL_BLE &&
                !(executionEnvironment == ExecutionEnvironmentKind.DEMO &&
                    deviceRepository.linkState.value.providerType == DeviceProviderType.SIMULATED))
        ) {
            return false
        }
        activeWindowContext = ctx
        activeCoordinatorWindowId = ctx.windowId
        activeCoordinatorWindowIdFlow.value = ctx.windowId
        finalizedWindowContext = null
        trackingPausedReasonFlow.value = null
        unresolvedFinalizationLossFlow.value = false
        unresolvedLossReasonFlow.value = null
        confirmedSaveIncompleteFlow.value = false
        isDeviceAssistedFlow.value = true
        savedStateHandle[deviceAssistedKey] = true
        val startTime = savedStateHandle.get<Long>(startElapsedKey) ?: elapsedRealtimeMs()
        savedStateHandle[startElapsedKey] = startTime
        phaseFlow.value = SetExecutionPhase.InProgress
        savedStateHandle[phaseKey] = SetExecutionPhase.InProgress.name
        return true
    }

    /**
     * Transitions Ready -> InProgress in-place on the same screen.
     * Starts the monotonic set timer once and enables tracking/controls.
     */
    fun startSet() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (current.phase != SetExecutionPhase.Ready ||
            isStartingPhysicalFlow.value ||
            isFinalizingFlow.value
        ) return

        val deviceAssisted = current.canStartDeviceAssisted && !forceManualMode
        val coordinator = physicalMeasurementCoordinator
        val useCoordinator = deviceAssisted &&
            coordinator != null &&
            (executionEnvironment == ExecutionEnvironmentKind.GENUINE ||
                (executionEnvironment == ExecutionEnvironmentKind.DEMO &&
                    deviceRepository.linkState.value.providerType == DeviceProviderType.SIMULATED &&
                    physicalReadinessFlow.value is PhysicalReadinessResult.Ready))
        if (useCoordinator) {
            val ownerId = activeOwnerId ?: return
            val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId ?: return
            startJob?.cancel()
            val opRevision = startupRevision.incrementAndGet()
            isStartingPhysicalFlow.value = true
            errorMessageFlow.value = null
            startJob = viewModelScope.launch {
                val result = coordinator.startSetWindow(
                    ownerId = ownerId,
                    sessionId = sessionId,
                    exerciseId = exerciseId,
                    sourceExerciseId = sourceExId,
                    setIndex = setIndex,
                    consumerId = consumerId,
                    onDelivery = ::deliverRepEvent,
                    onWindowAllocated = { ctx -> tryClaimAllocatedWindow(ctx, opRevision, ownerId) },
                )
                isStartingPhysicalFlow.value = false
                if (opRevision != startupRevision.get() || isDisposed || activeOwnerId != ownerId) {
                    if (result is StartWindowResult.Started) {
                        coordinator.unregisterWorkoutConsumer(consumerId, result.context.windowId)
                        coordinator.cancelSetWindow(result.context.windowId)
                    }
                    return@launch
                }
                when (result) {
                    is StartWindowResult.Started -> {
                        if (activeCoordinatorWindowId != result.context.windowId) {
                            tryClaimAllocatedWindow(result.context, opRevision, ownerId)
                        }
                        persistDraft()
                    }
                    is StartWindowResult.Failed -> {
                        activeWindowContext = null
                        activeCoordinatorWindowId = null
                        activeCoordinatorWindowIdFlow.value = null
                        errorMessageFlow.value = result.reason
                    }
                }
            }
            return
        }

        val startTime = savedStateHandle.get<Long>(startElapsedKey) ?: elapsedRealtimeMs()
        savedStateHandle[startElapsedKey] = startTime
        isDeviceAssistedFlow.value = deviceAssisted
        savedStateHandle[deviceAssistedKey] = deviceAssisted
        if (deviceAssisted) {
            deviceRepository.setActiveTrackingWindow(trackingWindowId)
        }

        phaseFlow.value = SetExecutionPhase.InProgress
        savedStateHandle[phaseKey] = SetExecutionPhase.InProgress.name
        errorMessageFlow.value = null
        persistDraft()
    }

    fun incrementRep() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (!current.canAdjustRepsManually) return
        val isFallbackWithLedger = isDeviceAssistedFlow.value
        if (!isFallbackWithLedger) {
            if (fullRepsFlow.value + partialRepsFlow.value >= 999) {
                errorMessageFlow.value = "Maximum supported manual set size (999 reps) reached."
                return
            }
            fullRepsFlow.value += 1
            errorMessageFlow.value = null
            persistDraft()
            repSoundPlayer.playRepTick()
            return
        }
        synchronized(ledgerLock) {
            if (ledgerFlow.value.size >= SetDraftSavedStateCodec.MAX_SAVED_LEDGER_RECORDS) {
                errorMessageFlow.value =
                    "Maximum supported set size (${SetDraftSavedStateCodec.MAX_SAVED_LEDGER_RECORDS} reps) reached."
                return
            }
            val nextIndex = ledgerFlow.value.size + 1
            seenEventIds.add("manual_${trackingWindowId}_$nextIndex")
            val rep = RepMeasurement(
                repIndex = nextIndex,
                classification = RepClassification.FULL,
                origin = MeasurementOrigin.MANUAL_CORRECTION,
            )
            val updated = ledgerFlow.value + rep
            ledgerFlow.value = updated
            fullRepsFlow.value = updated.count { it.classification == RepClassification.FULL }
            partialRepsFlow.value = updated.count { it.classification == RepClassification.PARTIAL }
            ledgerRevisionFlow.value += 1L
            errorMessageFlow.value = null
            persistDraft()
            repSoundPlayer.playRepTick()
        }
    }

    fun decrementRep() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (!current.canAdjustRepsManually) return
        val isFallbackWithLedger = isDeviceAssistedFlow.value
        if (!isFallbackWithLedger) {
            if (fullRepsFlow.value > 0) {
                fullRepsFlow.value -= 1
                ledgerRevisionFlow.value += 1L
                errorMessageFlow.value = null
                persistDraft()
            }
            return
        }
        synchronized(ledgerLock) {
            if (ledgerFlow.value.isNotEmpty()) {
                val updated = ledgerFlow.value.dropLast(1)
                ledgerFlow.value = updated
                fullRepsFlow.value = updated.count { it.classification == RepClassification.FULL }
                partialRepsFlow.value = updated.count { it.classification == RepClassification.PARTIAL }
                ledgerRevisionFlow.value += 1L
                errorMessageFlow.value = null
                persistDraft()
            }
        }
    }

    fun incrementWeight() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (!current.canAdjustWeight) return
        val stepGrams = if (current.preferredWeightUnit == WeightUnit.KG) 2_500L else 2_268L
        val currentGrams = actualLoadFlow.value?.grams ?: 0L
        val updated = WeightLoad(grams = currentGrams + stepGrams)
        actualLoadFlow.value = updated
        savedStateHandle[loadGramsKey] = updated.grams
        hasInitializedLoad = true
        savedStateHandle[loadInitKey] = true
        persistDraft()
    }

    fun decrementWeight() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (!current.canAdjustWeight) return
        val stepGrams = if (current.preferredWeightUnit == WeightUnit.KG) 2_500L else 2_268L
        val currentGrams = actualLoadFlow.value?.grams ?: 0L
        val updatedGrams = (currentGrams - stepGrams).coerceAtLeast(0L)
        val updated = WeightLoad(grams = updatedGrams)
        actualLoadFlow.value = updated
        savedStateHandle[loadGramsKey] = updated.grams
        hasInitializedLoad = true
        savedStateHandle[loadInitKey] = true
        persistDraft()
    }

    /**
     * Validates and applies a directly entered weight string in the user's current [WeightUnit].
     * Returns `null` on success, or a user-facing validation error message on invalid input.
     */
    fun setDirectWeight(rawInput: String): String? {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return "Set is not active."
        if (!current.canAdjustWeight) return "Weight cannot be edited right now."

        val trimmed = rawInput.trim().replace(',', '.')
        if (trimmed.isEmpty()) {
            return "Enter a weight value."
        }
        val parsed = trimmed.toDoubleOrNull()
        if (parsed == null || parsed.isNaN() || parsed.isInfinite()) {
            return "Enter a valid numeric weight."
        }
        if (parsed < 0.0) {
            return "Weight cannot be negative."
        }
        val maxSupported = if (current.preferredWeightUnit == WeightUnit.KG) 500.0 else 1100.0
        val unitLabel = if (current.preferredWeightUnit == WeightUnit.KG) "kg" else "lbs"
        if (parsed > maxSupported) {
            return "Enter a weight up to ${maxSupported.toInt()} $unitLabel."
        }

        val updated = when (current.preferredWeightUnit) {
            WeightUnit.KG -> WeightLoad.fromKilograms(parsed)
            WeightUnit.LBS -> WeightLoad.fromPounds(parsed)
        }
        actualLoadFlow.value = updated
        savedStateHandle[loadGramsKey] = updated.grams
        hasInitializedLoad = true
        savedStateHandle[loadInitKey] = true
        persistDraft()
        return null
    }

    fun simulateFullRep() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (!current.showSimulateButtons) return
        val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId
        if (simulatedBleTransport != null && activeCoordinatorWindowId != null && sourceExId != null) {
            simulatedBleTransport.enqueueExerciseRep(sourceExId, fullRep = true)
            return
        }
        viewModelScope.launch {
            fakeDeviceDataSource?.emitSimulatedRep(
                trackingWindowId = trackingWindowId,
                classification = RepClassification.FULL,
            )
        }
    }

    fun simulatePartialRep() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (!current.showSimulateButtons) return
        val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId
        if (simulatedBleTransport != null && activeCoordinatorWindowId != null && sourceExId != null) {
            simulatedBleTransport.enqueueExerciseRep(sourceExId, fullRep = false)
            return
        }
        viewModelScope.launch {
            fakeDeviceDataSource?.emitSimulatedRep(
                trackingWindowId = trackingWindowId,
                classification = RepClassification.PARTIAL,
            )
        }
    }

    fun simulateConnectionDrop() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (!current.showSimulateButtons) return
        if (simulatedBleTransport != null &&
            deviceRepository.linkState.value.providerType == DeviceProviderType.SIMULATED
        ) {
            simulatedBleTransport.simulateConnectionLoss()
            return
        }
        viewModelScope.launch {
            fakeDeviceDataSource?.simulateConnectionLoss()
        }
    }

    fun reconnectDevice() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (current.phase != SetExecutionPhase.ConnectionLost ||
            isReconnectingFlow.value ||
            isFinalizingFlow.value
        ) return
        startJob?.cancel()
        val opRevision = startupRevision.incrementAndGet()
        viewModelScope.launch {
            isReconnectingFlow.value = true
            reconnectErrorFlow.value = null
            when (val res = deviceRepository.reconnect()) {
                is DeviceOperationResult.Success -> {
                    if (opRevision != startupRevision.get() || isDisposed || isFallbackManualFlow.value) {
                        isReconnectingFlow.value = false
                        return@launch
                    }
                    val coordinator = physicalMeasurementCoordinator
                    val shouldUseCoordinatorReconnect = coordinator != null &&
                        (executionEnvironment == ExecutionEnvironmentKind.GENUINE ||
                            (executionEnvironment == ExecutionEnvironmentKind.DEMO &&
                                physicalReadinessFlow.value is PhysicalReadinessResult.Ready))
                    if (shouldUseCoordinatorReconnect) {
                        val ownerId = activeOwnerId
                        val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId
                        if (ownerId == null || sourceExId == null) {
                            isReconnectingFlow.value = false
                            reconnectErrorFlow.value = "Workout session unavailable after reconnect. Continue manually."
                            return@launch
                        }
                        when (
                            val reconRes = coordinator.awaitReconnectAndStartWindow(
                                ownerId = ownerId,
                                sessionId = sessionId,
                                exerciseId = exerciseId,
                                sourceExerciseId = sourceExId,
                                setIndex = setIndex,
                                consumerId = consumerId,
                                onDelivery = ::deliverRepEvent,
                                onWindowAllocated = { ctx -> tryClaimAllocatedWindow(ctx, opRevision, ownerId) },
                            )
                        ) {
                            is ReconnectWindowResult.Started -> {
                                if (opRevision != startupRevision.get() || isDisposed || isFallbackManualFlow.value) {
                                    coordinator.unregisterWorkoutConsumer(consumerId, reconRes.context.windowId)
                                    coordinator.cancelSetWindow(reconRes.context.windowId)
                                    isReconnectingFlow.value = false
                                    return@launch
                                }
                                if (activeCoordinatorWindowId != reconRes.context.windowId) {
                                    tryClaimAllocatedWindow(reconRes.context, opRevision, ownerId)
                                }
                                isReconnectingFlow.value = false
                                persistDraft()
                            }
                            is ReconnectWindowResult.CalibrationRequired -> {
                                activeWindowContext = null
                                activeCoordinatorWindowId = null
                                activeCoordinatorWindowIdFlow.value = null
                                isReconnectingFlow.value = false
                                reconnectErrorFlow.value = reconRes.reason
                                refreshPhysicalReadiness(ownerId, sourceExId)
                            }
                            is ReconnectWindowResult.Failed -> {
                                activeWindowContext = null
                                activeCoordinatorWindowId = null
                                activeCoordinatorWindowIdFlow.value = null
                                isReconnectingFlow.value = false
                                reconnectErrorFlow.value = reconRes.reason
                            }
                        }
                    } else {
                        isReconnectingFlow.value = false
                        phaseFlow.value = SetExecutionPhase.InProgress
                        savedStateHandle[phaseKey] = SetExecutionPhase.InProgress.name
                    }
                }
                is DeviceOperationResult.Failure -> {
                    isReconnectingFlow.value = false
                    reconnectErrorFlow.value = res.message
                }
            }
        }
    }

    fun retryTrackingAfterPause() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (current.phase != SetExecutionPhase.TrackingPaused ||
            isStartingPhysicalFlow.value ||
            isFinalizingFlow.value
        ) return
        val coordinator = physicalMeasurementCoordinator ?: return
        val ownerId = activeOwnerId ?: return
        val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId ?: return
        startJob?.cancel()
        val opRevision = startupRevision.incrementAndGet()
        isStartingPhysicalFlow.value = true
        errorMessageFlow.value = null
        startJob = viewModelScope.launch {
            val result = coordinator.startSetWindow(
                ownerId = ownerId,
                sessionId = sessionId,
                exerciseId = exerciseId,
                sourceExerciseId = sourceExId,
                setIndex = setIndex,
                consumerId = consumerId,
                onDelivery = ::deliverRepEvent,
                onWindowAllocated = { ctx -> tryClaimAllocatedWindow(ctx, opRevision, ownerId) },
            )
            isStartingPhysicalFlow.value = false
            if (opRevision != startupRevision.get() ||
                isDisposed ||
                activeOwnerId != ownerId ||
                isFallbackManualFlow.value
            ) {
                if (result is StartWindowResult.Started) {
                    coordinator.unregisterWorkoutConsumer(consumerId, result.context.windowId)
                    coordinator.cancelSetWindow(result.context.windowId)
                }
                return@launch
            }
            when (result) {
                is StartWindowResult.Started -> {
                    if (activeCoordinatorWindowId != result.context.windowId) {
                        tryClaimAllocatedWindow(result.context, opRevision, ownerId)
                    }
                    errorMessageFlow.value = null
                    persistDraft()
                }
                is StartWindowResult.Failed -> {
                    activeWindowContext = null
                    activeCoordinatorWindowId = null
                    activeCoordinatorWindowIdFlow.value = null
                    errorMessageFlow.value = result.reason
                    refreshPhysicalReadiness(ownerId, sourceExId)
                }
            }
        }
    }

    /**
     * Explicit result handler when returning to an active set from the guided calibration workflow.
     */
    fun onReturnedFromCalibration() {
        val ownerId = activeOwnerId ?: return
        val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId ?: return
        refreshPhysicalReadiness(ownerId, sourceExId)
    }

    private sealed interface SensorPrepResult {
        data object Ready : SensorPrepResult
        data class Unavailable(val reason: String) : SensorPrepResult
    }

    fun startExerciseSetupTestRep() {
        runExerciseSetupTestRep()
    }

    fun retryExerciseSetupTestRep() {
        runExerciseSetupTestRep()
    }

    fun simulateExerciseSetupTestRep() {
        val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId ?: return
        simulatedBleTransport?.enqueueExerciseRep(sourceExId, fullRep = true)
    }

    fun skipExerciseSetupAndStartSet() {
        val ownerId = activeOwnerId ?: return
        val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId
        setupJob?.cancel()
        setupJob = viewModelScope.launch {
            exerciseSetupSheetFlow.value = exerciseSetupSheetFlow.value.copy(
                stage = ExerciseSetupStage.PREPARING_SENSOR,
                statusMessage = "Preparing sensor...",
            )
            when (val prep = ensureSensorPreparedForExercise(ownerId, sourceExId)) {
                SensorPrepResult.Ready -> {
                    setDraftStore?.markExerciseSetupHandled(ownerId, executionEnvironment, sessionId, exerciseId)
                    exerciseSetupSheetFlow.value = ExerciseSetupSheetState(visible = false)
                    startSet()
                }
                is SensorPrepResult.Unavailable -> {
                    exerciseSetupSheetFlow.value = exerciseSetupSheetFlow.value.copy(
                        stage = ExerciseSetupStage.AUTO_TRACKING_UNAVAILABLE,
                        statusMessage = prep.reason,
                    )
                }
            }
        }
    }

    fun startSetAfterExerciseSetupTest() {
        val ownerId = activeOwnerId
        if (ownerId != null) {
            setDraftStore?.markExerciseSetupHandled(ownerId, executionEnvironment, sessionId, exerciseId)
        }
        setupJob?.cancel()
        exerciseSetupSheetFlow.value = ExerciseSetupSheetState(visible = false)
        startSet()
    }

    fun continueManuallyFromExerciseSetup() {
        val ownerId = activeOwnerId
        if (ownerId != null) {
            setDraftStore?.markExerciseSetupHandled(ownerId, executionEnvironment, sessionId, exerciseId)
        }
        setupJob?.cancel()
        exerciseSetupSheetFlow.value = ExerciseSetupSheetState(visible = false)
        isFallbackManualFlow.value = true
        savedStateHandle[fallbackKey] = true
        startSet()
    }

    fun dismissExerciseSetupSheet() {
        val ownerId = activeOwnerId
        if (ownerId != null) {
            setDraftStore?.markExerciseSetupHandled(ownerId, executionEnvironment, sessionId, exerciseId)
        }
        setupJob?.cancel()
        exerciseSetupSheetFlow.value = ExerciseSetupSheetState(visible = false)
    }

    private fun runExerciseSetupTestRep() {
        val ownerId = activeOwnerId ?: return
        val sourceExId = latestSession?.exercises?.firstOrNull { it.id == exerciseId }?.sourceExerciseId
        setupJob?.cancel()
        setupJob = viewModelScope.launch {
            exerciseSetupSheetFlow.value = exerciseSetupSheetFlow.value.copy(
                stage = ExerciseSetupStage.PREPARING_SENSOR,
                statusMessage = "Preparing sensor...",
            )
            when (val prep = ensureSensorPreparedForExercise(ownerId, sourceExId)) {
                is SensorPrepResult.Unavailable -> {
                    exerciseSetupSheetFlow.value = exerciseSetupSheetFlow.value.copy(
                        stage = ExerciseSetupStage.AUTO_TRACKING_UNAVAILABLE,
                        statusMessage = prep.reason,
                    )
                    return@launch
                }
                SensorPrepResult.Ready -> Unit
            }

            val entry = PhysicalImuExerciseCatalog.findEntry(sourceExId)
            val profile = entry?.profile
            if (entry == null || profile == null) {
                exerciseSetupSheetFlow.value = exerciseSetupSheetFlow.value.copy(
                    stage = ExerciseSetupStage.AUTO_TRACKING_UNAVAILABLE,
                    statusMessage = "Auto-tracking is not available for this exercise.",
                )
                return@launch
            }

            exerciseSetupSheetFlow.value = exerciseSetupSheetFlow.value.copy(
                stage = ExerciseSetupStage.TEST_REP_WAITING,
                statusMessage = "Perform 1 repetition now",
            )

            val calRecord = calibrationRepository?.getCalibration(
                ownerId = ownerId,
                deviceId = deviceRepository.linkState.value.selectedDevice?.id ?: "",
                exerciseId = entry.exerciseId,
            )
            val engine = PulseMotionProcessingEngine()
            engine.configure(
                config = MotionProcessingConfig.forProfile(
                    profile = profile,
                    requireGyroCalibratedForCounting = true,
                    allowRawModeSamples = false,
                    coordinateTransform = SensorCoordinateTransform(
                        placement = profile.placement,
                        mountingOrientation = calRecord?.mountingOrientation ?: MountingOrientation.IDENTITY,
                        referenceRollDeg = calRecord?.referenceRollDeg ?: 0f,
                        referencePitchDeg = calRecord?.referencePitchDeg ?: 0f,
                        applyReferenceZeroing = true,
                    ),
                ),
                calibration = MotionCalibrationState(
                    gyroBiasXDps = calRecord?.gyroBiasXDps ?: 0f,
                    gyroBiasYDps = calRecord?.gyroBiasYDps ?: 0f,
                    gyroBiasZDps = calRecord?.gyroBiasZDps ?: 0f,
                    isGyroCalibrated = true,
                    isOrientationCalibrated = true,
                    calibrationRevision = calRecord?.calibrationRevision ?: 1L,
                ),
            )
            val link = deviceRepository.linkState.value
            val epoch = deviceRepository.diagnostics.value.latestImuSample?.streamEpoch ?: 1L
            engine.startWindow(
                connectionGeneration = link.connectionGeneration,
                streamEpoch = epoch,
                windowId = "test_rep_${sessionId}_${exerciseId}",
            )

            var detected = false
            kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                deviceRepository.imuSamples
                    .filter { it.connectionGeneration == link.connectionGeneration }
                    .firstOrNull { sample ->
                        val events = engine.processSample(sample)
                        if (events.any { it is MeasurementEngineEvent.RepCompleted }) {
                            detected = true
                            true
                        } else {
                            false
                        }
                    }
            }
            engine.stopWindow()

            exerciseSetupSheetFlow.value = if (detected) {
                exerciseSetupSheetFlow.value.copy(
                    stage = ExerciseSetupStage.TEST_REP_DETECTED,
                    statusMessage = "Repetition detected! Ready to start Set 1.",
                )
            } else {
                exerciseSetupSheetFlow.value.copy(
                    stage = ExerciseSetupStage.TEST_REP_FAILED,
                    statusMessage = "No repetition detected. Try again or continue manually.",
                )
            }
        }
    }

    private suspend fun ensureSensorPreparedForExercise(
        ownerId: String,
        sourceExerciseId: String?,
    ): SensorPrepResult {
        val coordinator = physicalMeasurementCoordinator
            ?: return if (executionEnvironment == ExecutionEnvironmentKind.DEMO) {
                SensorPrepResult.Ready
            } else {
                SensorPrepResult.Unavailable("Automatic tracking is unavailable. You can continue manually.")
            }

        val entry = PhysicalImuExerciseCatalog.findEntry(sourceExerciseId)
        val profile = entry?.profile
        if (entry == null || profile == null || !profile.isRepetitivelyTrackable) {
            return SensorPrepResult.Unavailable(
                "Auto-tracking is not available for this exercise. You can continue manually.",
            )
        }

        val link = deviceRepository.linkState.value
        val deviceId = link.selectedDevice?.id
        if (link.phase != DeviceConnectionState.CONNECTED || deviceId.isNullOrBlank()) {
            return SensorPrepResult.Unavailable("Sensor is not connected. You can continue manually.")
        }

        // Already ready for this exercise and connection
        if (coordinator.resolveReadiness(ownerId, entry.exerciseId) is PhysicalReadinessResult.Ready) {
            val existing = calibrationRepository?.getCalibration(ownerId, deviceId, entry.exerciseId)
            if (existing != null) {
                physicalReadinessFlow.value = PhysicalReadinessResult.Ready(
                    entry = entry,
                    profile = profile,
                    calibration = existing,
                )
            }
            return SensorPrepResult.Ready
        }

        val diag = deviceRepository.diagnostics.value
        var status = deviceRepository.deviceStatus.value
        if (status?.rawMode == true) {
            val rawRes = deviceRepository.sendCommand(PulseImuCommand.RAW0)
            if (rawRes is DeviceOperationResult.Failure) {
                return SensorPrepResult.Unavailable(rawRes.message ?: "Sensor preparation failed. Continue manually.")
            }
        }

        if (diag.calibrationPhase != CalibrationPhase.CALIBRATED || status?.gyroCal != true) {
            val calCmd = deviceRepository.sendCommand(PulseImuCommand.CAL)
            if (calCmd is DeviceOperationResult.Failure) {
                return SensorPrepResult.Unavailable(calCmd.message ?: "Sensor preparation failed. Continue manually.")
            }
            val calOk = kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                deviceRepository.diagnostics.first {
                    it.calibrationPhase == CalibrationPhase.CALIBRATED &&
                        it.streamState == ImuStreamState.STREAMING
                }
                true
            } ?: false
            if (!calOk) {
                return SensorPrepResult.Unavailable("Sensor preparation timed out. You can continue manually.")
            }
        }

        val streamReady = kotlinx.coroutines.withTimeoutOrNull(3_000L) {
            deviceRepository.diagnostics.first {
                it.streamState == ImuStreamState.STREAMING &&
                    it.latestImuSample != null &&
                    it.latestImuSample?.connectionGeneration == link.connectionGeneration &&
                    it.latestImuSample?.quality?.gyroCalApplied == true
            }
            true
        } ?: false
        if (!streamReady) {
            return SensorPrepResult.Unavailable("Waiting for live sensor stream failed. Continue manually.")
        }

        // Collect a brief stationary baseline using existing CalibrationQualityValidator
        val baselineSamples = ArrayList<ImuSample>(25)
        kotlinx.coroutines.withTimeoutOrNull(1_200L) {
            deviceRepository.imuSamples
                .filter { sample ->
                    sample.connectionGeneration == link.connectionGeneration &&
                        !sample.quality.imuError &&
                        !sample.quality.saturated
                }
                .take(25)
                .collect { sample ->
                    baselineSamples.add(sample)
                }
        }

        status = deviceRepository.deviceStatus.value
            ?: return SensorPrepResult.Unavailable("Sensor status unavailable. Continue manually.")
        if (!status.imuOk || status.calMotionErr) {
            return SensorPrepResult.Unavailable("Sensor health check failed. Continue manually.")
        }

        val baseline = if (baselineSamples.isNotEmpty()) {
            CalibrationQualityValidator.computeStationaryBaseline(
                samples = baselineSamples,
                placement = profile.placement,
            )
        } else {
            null
        }
        val fwSig = "PULSE_IMU_V1|whoAmI=${status.whoAmI}"
        val record = ScopedCalibrationRecord(
            ownerId = ownerId,
            deviceId = deviceId,
            firmwareSignature = fwSig,
            exerciseId = entry.exerciseId,
            profileId = profile.profileId,
            profileVersion = profile.profileVersion,
            placement = profile.placement,
            mountingOrientation = MountingOrientation.IDENTITY,
            gyroBiasXDps = baseline?.calibrationState?.gyroBiasXDps ?: 0f,
            gyroBiasYDps = baseline?.calibrationState?.gyroBiasYDps ?: 0f,
            gyroBiasZDps = baseline?.calibrationState?.gyroBiasZDps ?: 0f,
            referenceRollDeg = baseline?.coordinateTransform?.referenceRollDeg ?: 0f,
            referencePitchDeg = baseline?.coordinateTransform?.referencePitchDeg ?: 0f,
            confidence = baseline?.report?.confidence ?: 0.90f,
            calibrationRevision = System.currentTimeMillis(),
            calibratedAtEpochMs = System.currentTimeMillis(),
        )
        calibrationRepository?.saveValidCalibration(record)
        coordinator.confirmPlacementForCurrentSession(
            ownerId = ownerId,
            deviceId = deviceId,
            profileId = record.profileId,
            profileVersion = record.profileVersion,
            placement = record.placement,
            calibrationRevision = record.calibrationRevision,
            motionFamily = profile.motionFamily,
            record = record,
        )
        val readiness = coordinator.resolveReadiness(ownerId, entry.exerciseId)
        physicalReadinessFlow.value = readiness
        return if (readiness is PhysicalReadinessResult.Ready) {
            SensorPrepResult.Ready
        } else {
            SensorPrepResult.Unavailable("Sensor is not ready for auto-tracking. You can continue manually.")
        }
    }

    /**
     * Explicit manual fallback when the user chooses Manual Mode from guided calibration
     * while originating from an active set.
     */
    fun switchToManualFromSetup() {
        startupRevision.incrementAndGet()
        startJob?.cancel()
        isStartingPhysicalFlow.value = false
        cancelOwnedCoordinatorWindow()
        isFallbackManualFlow.value = true
        savedStateHandle[fallbackKey] = true
        trackingPausedReasonFlow.value = null
        errorMessageFlow.value = null
        if (phaseFlow.value == SetExecutionPhase.TrackingPaused || phaseFlow.value == SetExecutionPhase.ConnectionLost) {
            phaseFlow.value = SetExecutionPhase.InProgress
            savedStateHandle[phaseKey] = SetExecutionPhase.InProgress.name
        }
        persistDraft()
    }

    /**
     * In-place manual fallback preserving all reps, ledger, timing, and selected load.
     */
    fun continueManually() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (isFinalizingFlow.value || phaseFlow.value == SetExecutionPhase.Saving) return
        if (current.phase != SetExecutionPhase.ConnectionLost &&
            current.phase != SetExecutionPhase.TrackingPaused
        ) return
        startupRevision.incrementAndGet()
        startJob?.cancel()
        isStartingPhysicalFlow.value = false
        cancelOwnedCoordinatorWindow()
        isFallbackManualFlow.value = true
        savedStateHandle[fallbackKey] = true
        isReconnectingFlow.value = false
        reconnectErrorFlow.value = null
        trackingPausedReasonFlow.value = null
        errorMessageFlow.value = null
        phaseFlow.value = SetExecutionPhase.InProgress
        savedStateHandle[phaseKey] = SetExecutionPhase.InProgress.name
        persistDraft()
    }

    fun finishSet() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if (current.phase != SetExecutionPhase.InProgress &&
            current.phase != SetExecutionPhase.TrackingPaused &&
            current.phase != SetExecutionPhase.RecoverableError
        ) return
        if (finalizingWindowId != null || isFinalizingFlow.value || phaseFlow.value == SetExecutionPhase.Saving) return

        val ownerId = activeOwnerId ?: return
        startupRevision.incrementAndGet()
        startJob?.cancel()
        isStartingPhysicalFlow.value = false

        // R01: If the measurement window already closed with unresolved delivery loss,
        // Retry Finish Set must NEVER silently drop the loss or bypass explicit confirmation.
        if (unresolvedFinalizationLossFlow.value && activeCoordinatorWindowId == null) {
            if (confirmedSaveIncompleteFlow.value) {
                errorMessageFlow.value = null
                isFinalizingFlow.value = true
                viewModelScope.launch {
                    saveCompletedSet(
                        current = current,
                        ownerId = ownerId,
                        ownedCtx = finalizedWindowContext ?: activeWindowContext,
                        incompleteMeasurements = true,
                    )
                }
                return
            }
            phaseFlow.value = SetExecutionPhase.RecoverableError
            savedStateHandle[phaseKey] = SetExecutionPhase.RecoverableError.name
            errorMessageFlow.value =
                "Measurement recovery is impossible for the closed window (${unresolvedLossReasonFlow.value ?: "delivery loss"}). " +
                    "Some measurements may be missing. Tap 'Save Retained Reps' to confirm saving retained repetitions."
            return
        }

        errorMessageFlow.value = null
        isFinalizingFlow.value = true

        viewModelScope.launch {
            val ownedWindowId = activeCoordinatorWindowId
            val ownedCtx = activeWindowContext ?: finalizedWindowContext
            if (ownedWindowId != null) {
                // F01/R03: Freeze measurement cutoff immediately while keeping isFinalizingFlow = true
                // so controls are disabled and only eligible pending deliveries can reconcile.
                finalizingWindowId = ownedWindowId
                finalizedWindowContext = ownedCtx
                val finishRes = physicalMeasurementCoordinator?.finishSetWindow(expectedWindowId = ownedWindowId)
                physicalMeasurementCoordinator?.unregisterWorkoutConsumer(consumerId, ownedWindowId)

                if (finishRes != null && !finishRes.allAcknowledged) {
                    unresolvedFinalizationLossFlow.value = true
                    unresolvedLossReasonFlow.value = finishRes.failureReason
                    confirmedSaveIncompleteFlow.value = false
                    phaseFlow.value = SetExecutionPhase.RecoverableError
                    savedStateHandle[phaseKey] = SetExecutionPhase.RecoverableError.name
                    errorMessageFlow.value = (finishRes.failureReason
                        ?: "A completed repetition did not finish acknowledging.") +
                        " Some measurements may be missing. Tap 'Save Retained Reps' to save retained repetitions."
                    finalizingWindowId = null
                    activeCoordinatorWindowId = null
                    activeCoordinatorWindowIdFlow.value = null
                    activeWindowContext = null
                    isFinalizingFlow.value = false
                    persistDraft()
                    return@launch
                }

                finalizingWindowId = null
                activeCoordinatorWindowId = null
                activeCoordinatorWindowIdFlow.value = null
                activeWindowContext = null
            }

            saveCompletedSet(
                current = current,
                ownerId = ownerId,
                ownedCtx = ownedCtx,
                incompleteMeasurements = confirmedSaveIncompleteFlow.value || unresolvedFinalizationLossFlow.value,
            )
        }
    }

    fun confirmSaveRetainedReps() {
        val current = _uiState.value as? SetExecutionUiState.Active ?: return
        if ((!current.unresolvedFinalizationLoss && !confirmedSaveIncompleteFlow.value) ||
            isFinalizingFlow.value ||
            phaseFlow.value == SetExecutionPhase.Saving
        ) return
        val ownerId = activeOwnerId ?: return
        confirmedSaveIncompleteFlow.value = true
        persistDraft()
        errorMessageFlow.value = null
        isFinalizingFlow.value = true
        viewModelScope.launch {
            saveCompletedSet(
                current = current,
                ownerId = ownerId,
                ownedCtx = finalizedWindowContext ?: activeWindowContext,
                incompleteMeasurements = true,
            )
        }
    }

    private suspend fun saveCompletedSet(
        current: SetExecutionUiState.Active,
        ownerId: String,
        ownedCtx: TrackingWindowContext?,
        incompleteMeasurements: Boolean = false,
    ) {

            phaseFlow.value = SetExecutionPhase.Saving
            savedStateHandle[phaseKey] = SetExecutionPhase.Saving.name

            val authoritativeLedger: List<RepMeasurement>
            val authoritativeFull: Int
            val authoritativePartial: Int
            synchronized(ledgerLock) {
                authoritativeLedger = ledgerFlow.value
                if (authoritativeLedger.isNotEmpty()) {
                    authoritativeFull = authoritativeLedger.count { it.classification == RepClassification.FULL }
                    authoritativePartial = authoritativeLedger.count { it.classification == RepClassification.PARTIAL }
                    fullRepsFlow.value = authoritativeFull
                    partialRepsFlow.value = authoritativePartial
                } else {
                    authoritativeFull = fullRepsFlow.value
                    authoritativePartial = partialRepsFlow.value
                }
            }

            val startedMs = savedStateHandle.get<Long>(startElapsedKey)
            val frozenMs = frozenDurationMsFlow.value
                ?: startedMs?.let { (elapsedRealtimeMs() - it).coerceAtLeast(0L) }
            if (frozenMs != null && frozenDurationMsFlow.value == null) {
                frozenDurationMsFlow.value = frozenMs
                savedStateHandle[frozenDurationKey] = frozenMs
            }
            val durationMs = frozenMs
            val trackingMode = if (current.isDeviceAssisted && !current.isFallbackManual) {
                TrackingMode.DEVICE_ASSISTED
            } else {
                TrackingMode.MANUAL
            }
            val origin = when {
                incompleteMeasurements -> MeasurementOrigin.INCOMPLETE_SENSOR_TELEMETRY
                current.isFallbackManual -> MeasurementOrigin.MANUAL_CORRECTION
                current.isDeviceAssisted && executionEnvironment == ExecutionEnvironmentKind.DEMO ->
                    MeasurementOrigin.SIMULATED_TELEMETRY
                current.isDeviceAssisted -> MeasurementOrigin.SENSOR_TELEMETRY
                else -> MeasurementOrigin.MANUAL_INPUT
            }

            val request = RecordSetRequest(
                sessionId = sessionId,
                sessionExerciseId = exerciseId,
                setIndex = setIndex,
                fullReps = authoritativeFull,
                partialReps = authoritativePartial,
                actualLoad = current.actualLoad,
                trackingMode = trackingMode,
                origin = origin,
                durationMs = durationMs,
                repRecords = authoritativeLedger,
                trackingWindowId = ownedCtx?.windowId ?: authoritativeLedger.firstOrNull()?.trackingWindowId,
                profileId = ownedCtx?.profileId ?: authoritativeLedger.firstOrNull()?.profileId,
                profileVersion = ownedCtx?.profileVersion ?: authoritativeLedger.firstOrNull()?.profileVersion,
                calibrationRevision = ownedCtx?.calibrationRevision ?: authoritativeLedger.firstOrNull()?.calibrationRevision,
            )

            val outcome = SetFinishHelper.submitSetAndStartRest(
                ownerId = ownerId,
                request = request,
                exerciseName = current.exerciseName,
                targetRestSeconds = current.targetRestSeconds,
                fallbackSession = latestSession,
                workoutSessionRepository = workoutSessionRepository,
                currentOwnerProvider = { activeOwnerId },
            )

            isFinalizingFlow.value = false
            when (outcome) {
                is SetSubmissionOutcome.Success -> {
                    unresolvedFinalizationLossFlow.value = false
                    unresolvedLossReasonFlow.value = null
                    confirmedSaveIncompleteFlow.value = false
                    finalizedWindowContext = null
                    setDraftStore?.consume(ownerId, executionEnvironment, sessionId, exerciseId, setIndex)
                    savedStateHandle.remove<String>(draftJsonKey)
                    savedStateHandle[completedKey] = true
                    savedStateHandle[completedRestStartedKey] = outcome.hasRestStarted
                    savedStateHandle[completedRestErrorKey] = outcome.restErrorMessage
                    phaseFlow.value = SetExecutionPhase.Completed
                    savedStateHandle[phaseKey] = SetExecutionPhase.Completed.name
                    val completedState = SetExecutionUiState.Completed(
                        sessionId = outcome.sessionId,
                        hasRestStarted = outcome.hasRestStarted,
                        nextTarget = outcome.nextTarget,
                        restErrorMessage = outcome.restErrorMessage,
                    )
                    completionStateFlow.value = completedState
                    _events.emit(
                        SetExecutionEvent.SetFinished(
                            sessionId = outcome.sessionId,
                            hasRestStarted = outcome.hasRestStarted,
                            nextTarget = outcome.nextTarget,
                            restErrorMessage = outcome.restErrorMessage,
                        ),
                    )
                }
                is SetSubmissionOutcome.AlreadyCompleted -> {
                    unresolvedFinalizationLossFlow.value = false
                    unresolvedLossReasonFlow.value = null
                    confirmedSaveIncompleteFlow.value = false
                    finalizedWindowContext = null
                    phaseFlow.value = SetExecutionPhase.InProgress
                    savedStateHandle[phaseKey] = SetExecutionPhase.InProgress.name
                    errorMessageFlow.value = "Set ${outcome.setIndex} was already recorded."
                }
                is SetSubmissionOutcome.Failure -> {
                    phaseFlow.value = SetExecutionPhase.RecoverableError
                    savedStateHandle[phaseKey] = SetExecutionPhase.RecoverableError.name
                    errorMessageFlow.value = outcome.message
                    persistDraft()
                }
                SetSubmissionOutcome.OwnerChanged -> Unit
            }
    }

    fun requestEndEarly() {
        if (isFinalizingFlow.value || phaseFlow.value == SetExecutionPhase.Saving) return
        showEndEarlyFlow.value = true
    }

    fun dismissEndEarly() {
        showEndEarlyFlow.value = false
    }

    fun confirmEndEarly() {
        val ownerId = activeOwnerId ?: return
        if (isEndingEarlyFlow.value || isFinalizingFlow.value || phaseFlow.value == SetExecutionPhase.Saving) return
        startupRevision.incrementAndGet()
        startJob?.cancel()
        isStartingPhysicalFlow.value = false
        viewModelScope.launch {
            isEndingEarlyFlow.value = true
            cancelOwnedCoordinatorWindow()
            when (val res = workoutSessionRepository.endSessionEarly(ownerId, sessionId)) {
                is DomainResult.Success -> {
                    unresolvedFinalizationLossFlow.value = false
                    unresolvedLossReasonFlow.value = null
                    confirmedSaveIncompleteFlow.value = false
                    finalizedWindowContext = null
                    setDraftStore?.consume(ownerId, executionEnvironment, sessionId, exerciseId, setIndex)
                    savedStateHandle.remove<String>(draftJsonKey)
                    isEndingEarlyFlow.value = false
                    showEndEarlyFlow.value = false
                }
                is DomainResult.Failure -> {
                    isEndingEarlyFlow.value = false
                    showEndEarlyFlow.value = false
                    errorMessageFlow.value = res.error.userMessage()
                }
            }
        }
    }

    override fun onCleared() {
        isDisposed = true
        startupRevision.incrementAndGet()
        startJob?.cancel()
        readinessJob?.cancel()
        val ownedWindow = activeCoordinatorWindowId ?: finalizingWindowId
        activeCoordinatorWindowId = null
        activeCoordinatorWindowIdFlow.value = null
        activeWindowContext = null
        finalizingWindowId = null
        if (ownedWindow != null) {
            physicalMeasurementCoordinator?.let { coord ->
                coord.unregisterWorkoutConsumer(consumerId, ownedWindow)
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.Default).launch {
                    coord.cancelSetWindow(expectedWindowId = ownedWindow)
                }
            }
        } else if (executionEnvironment == ExecutionEnvironmentKind.DEMO) {
            deviceRepository.setActiveTrackingWindow("")
        }
        super.onCleared()
    }

    private fun cancelOwnedCoordinatorWindow() {
        val ownedWindow = activeCoordinatorWindowId ?: finalizingWindowId ?: return
        activeCoordinatorWindowId = null
        activeCoordinatorWindowIdFlow.value = null
        activeWindowContext = null
        finalizingWindowId = null
        physicalMeasurementCoordinator?.let { coord ->
            coord.unregisterWorkoutConsumer(consumerId, ownedWindow)
            viewModelScope.launch {
                coord.cancelSetWindow(expectedWindowId = ownedWindow)
            }
        }
    }

    private data class ControlSnapshot(
        val phase: SetExecutionPhase,
        val full: Int,
        val partial: Int,
        val load: WeightLoad?,
        val isFallbackManual: Boolean,
    )

    private data class StatusBase(
        val isReconnecting: Boolean,
        val reconnectError: String?,
        val errorMessage: String?,
        val showEndEarly: Boolean,
        val endingEarly: Boolean,
    )

    private data class StatusSnapshot(
        val isReconnecting: Boolean,
        val reconnectError: String?,
        val errorMessage: String?,
        val showEndEarly: Boolean,
        val endingEarly: Boolean,
        val isFinalizing: Boolean,
        val trackingPausedReason: String?,
        val unresolvedFinalizationLoss: Boolean,
        val activeWindowId: String?,
    )
}
