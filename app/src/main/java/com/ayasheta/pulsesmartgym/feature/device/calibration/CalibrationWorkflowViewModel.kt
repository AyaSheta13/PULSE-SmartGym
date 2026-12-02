package com.ayasheta.pulsesmartgym.feature.device.calibration

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayasheta.pulsesmartgym.core.data.motion.CalibrationQualityValidator
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionProcessingEngine
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.CommandStatusSnapshot
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepository
import com.ayasheta.pulsesmartgym.core.model.device.ImuMeasurementInput
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuStreamState
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationQualityConfig
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationQualityReport
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationWorkflowStage
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.data.device.ble.SimulatedBleTransport
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseEntry
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorCoordinateTransform
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.motion.StationaryBaselineResult
import com.ayasheta.pulsesmartgym.core.model.profile.AuthState
import com.ayasheta.pulsesmartgym.core.model.repository.AuthRepository
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class CalibrationWorkflowUiState(
    val stage: CalibrationWorkflowStage = CalibrationWorkflowStage.ATTACH_SENSOR,
    val supportedExercises: List<PhysicalImuExerciseEntry> = PhysicalImuExerciseCatalog.supportedEntries(),
    val readyExercises: List<PhysicalImuExerciseEntry> = PhysicalImuExerciseCatalog.readyEntries(),
    val candidateExercises: List<PhysicalImuExerciseEntry> = PhysicalImuExerciseCatalog.candidateEntries(),
    val manualExercises: List<PhysicalImuExerciseEntry> = PhysicalImuExerciseCatalog.manualOnlyEntries(),
    val selectedExerciseId: String = "ex_bicep_curl",
    val selectedMountingOrientation: MountingOrientation = MountingOrientation.IDENTITY,
    val isPhysicalBleConnected: Boolean = false,
    val isStatusValidated: Boolean = false,
    val isImuHealthy: Boolean = false,
    val isStreamFresh: Boolean = false,
    val readinessError: String? = null,
    val commandStatus: CommandStatusSnapshot = CommandStatusSnapshot(),
    val firmwareCalibrationPhase: CalibrationPhase = CalibrationPhase.UNKNOWN,
    val firmwareCalError: String? = null,
    val isCalibratingHoldStill: Boolean = false,
    val holdStillStatusText: String = "Keep the sensor still to zero and capture your starting posture.",
    val holdStillError: String? = null,
    val isCapturingBaseline: Boolean = false,
    val capturedSamples: Int = 0,
    val targetSamples: Int = 100,
    val qualityReport: CalibrationQualityReport? = null,
    val baselineResult: StationaryBaselineResult? = null,
    val savedRecord: ScopedCalibrationRecord? = null,
    val isCheckingMotion: Boolean = false,
    val motionCheckPassed: Boolean = false,
    val motionCheckProgressText: String = "Perform 1 controlled practice repetition to verify tracking.",
    val motionCheckPeakExcursion: Float = 0f,
    val motionCheckUnit: String = "deg",
    val motionCheckInvertedDetected: Boolean = false,
    val motionCheckFailureReason: String? = null,
    val isReadyForMeasurement: Boolean = false,
    val isLockedToWorkoutExercise: Boolean = false,
    val isSimulatedMode: Boolean = false,
) {
    val selectedEntry: PhysicalImuExerciseEntry?
        get() = PhysicalImuExerciseCatalog.findEntry(selectedExerciseId)
}

class CalibrationWorkflowViewModel(
    private val deviceRepository: DeviceRepository,
    private val calibrationRepository: CalibrationRepository,
    private val authRepository: AuthRepository,
    initialExerciseId: String? = null,
    private val qualityConfig: CalibrationQualityConfig = CalibrationQualityConfig(),
    private val noDataTimeoutMs: Long = 3_000L,
    private val maxCaptureTimeoutMs: Long = 15_000L,
    private val physicalMeasurementCoordinator: PhysicalMeasurementCoordinator? = null,
    private val lockExerciseSelection: Boolean = false,
    private val simulatedBleTransport: SimulatedBleTransport? = null,
) : ViewModel() {

    private data class FrozenCaptureContext(
        val ownerId: String,
        val deviceId: String,
        val firmwareSignature: String,
        val connectionGeneration: Long,
        val exerciseId: String,
        val profileId: String,
        val profileVersion: Int,
        val placement: SensorPlacement,
        val mountingOrientation: MountingOrientation,
    )

    private val resolvedInitialExercise = initialExerciseId
        ?.takeIf { PhysicalImuExerciseCatalog.findProfile(it) != null }
        ?: "ex_bicep_curl"

    private val _uiState = MutableStateFlow(
        CalibrationWorkflowUiState(
            selectedExerciseId = resolvedInitialExercise,
            targetSamples = qualityConfig.productionCaptureSamples,
            isLockedToWorkoutExercise = lockExerciseSelection,
        ),
    )
    val uiState: StateFlow<CalibrationWorkflowUiState> = _uiState.asStateFlow()

    private var captureJob: Job? = null
    private var motionCheckJob: Job? = null

    init {
        viewModelScope.launch {
            deviceRepository.linkState.collect { link ->
                val status = deviceRepository.deviceStatus.value
                val diag = deviceRepository.diagnostics.value
                val physicalConnected = (link.providerType == DeviceProviderType.REAL_BLE ||
                    link.providerType == DeviceProviderType.SIMULATED) &&
                    link.phase == DeviceConnectionState.CONNECTED
                val statusOk = status != null
                val imuOk = status?.imuOk == true
                val streamFresh = diag.streamState == ImuStreamState.STREAMING

                if (!physicalConnected || !imuOk) {
                    captureJob?.cancel()
                    motionCheckJob?.cancel()
        physicalMeasurementCoordinator?.invalidateRuntimePlacementConfirmation()
                }

                _uiState.update { cur ->
                    val disconnectError = if (!physicalConnected && cur.stage != CalibrationWorkflowStage.ATTACH_SENSOR) {
                        "Sensor connection lost during ${cur.stage.label}. Reconnect to continue."
                    } else {
                        cur.readinessError
                    }
                    val stillReady = cur.isReadyForMeasurement &&
                        physicalConnected &&
                        statusOk &&
                        imuOk &&
                        diag.calibrationPhase == CalibrationPhase.CALIBRATED
                    cur.copy(
                        isPhysicalBleConnected = physicalConnected,
                        isStatusValidated = statusOk,
                        isImuHealthy = imuOk,
                        isStreamFresh = streamFresh,
                        readinessError = if (physicalConnected && statusOk && imuOk) null else disconnectError,
                        isCapturingBaseline = if (!physicalConnected || !imuOk) false else cur.isCapturingBaseline,
                        isReadyForMeasurement = stillReady,
                        isSimulatedMode = link.providerType == DeviceProviderType.SIMULATED,
                    )
                }
            }
        }
        viewModelScope.launch {
            deviceRepository.deviceStatus.collect { status ->
                val diag = deviceRepository.diagnostics.value
                val imuOk = status?.imuOk == true
                _uiState.update { cur ->
                    val stillReady = cur.isReadyForMeasurement &&
                        cur.isPhysicalBleConnected &&
                        status != null &&
                        imuOk &&
                        diag.calibrationPhase == CalibrationPhase.CALIBRATED
                    cur.copy(
                        isStatusValidated = status != null,
                        isImuHealthy = imuOk,
                        isStreamFresh = diag.streamState == ImuStreamState.STREAMING,
                        isReadyForMeasurement = stillReady,
                    )
                }
            }
        }
        viewModelScope.launch {
            deviceRepository.diagnostics.collect { diag ->
                val err = when (diag.calibrationPhase) {
                    CalibrationPhase.MOTION_REJECTED -> "Firmware rejected gyro calibration due to sensor motion. Keep the pod still and retry."
                    CalibrationPhase.TIMED_OUT -> "Firmware gyro calibration timed out. Retry while stationary."
                    CalibrationPhase.FAILED -> "Firmware gyro calibration failed. Check pod connection and retry."
                    else -> null
                }
                val streamFresh = diag.streamState == ImuStreamState.STREAMING
                _uiState.update { cur ->
                    val stillReady = cur.isReadyForMeasurement &&
                        cur.isPhysicalBleConnected &&
                        cur.isImuHealthy &&
                        diag.calibrationPhase == CalibrationPhase.CALIBRATED
                    cur.copy(
                        isStreamFresh = streamFresh,
                        commandStatus = diag.lastCommandStatus,
                        firmwareCalibrationPhase = diag.calibrationPhase,
                        firmwareCalError = err,
                        isReadyForMeasurement = stillReady,
                    )
                }
            }
        }
    }

    fun simulateMotionCheckRep() {
        val state = _uiState.value
        if (!state.isSimulatedMode || state.stage != CalibrationWorkflowStage.MOTION_CHECK) return
        simulatedBleTransport?.enqueueExerciseRep(state.selectedExerciseId, fullRep = true)
    }

    fun selectExercise(exerciseId: String) {
        cancelAllCalibrationJobs()
        _uiState.update {
            it.copy(
                selectedExerciseId = exerciseId,
                qualityReport = null,
                baselineResult = null,
                savedRecord = null,
                holdStillError = null,
                motionCheckPassed = false,
                motionCheckFailureReason = null,
                motionCheckPeakExcursion = 0f,
                motionCheckInvertedDetected = false,
                isReadyForMeasurement = false,
            )
        }
    }

    fun selectMountingOrientation(orientation: MountingOrientation) {
        cancelAllCalibrationJobs()
        _uiState.update {
            it.copy(
                selectedMountingOrientation = orientation,
                qualityReport = null,
                baselineResult = null,
                savedRecord = null,
                holdStillError = null,
                motionCheckPassed = false,
                motionCheckFailureReason = null,
                motionCheckPeakExcursion = 0f,
                motionCheckInvertedDetected = false,
                isReadyForMeasurement = false,
            )
        }
    }

    fun proceedToHoldStill() {
        val state = _uiState.value
        val entry = state.selectedEntry
        val error = when {
            !state.isPhysicalBleConnected -> "Connect your PULSE sensor first to calibrate auto-tracking."
            !state.isStatusValidated -> "Waiting for your sensor to finish connecting..."
            !state.isImuHealthy -> "Sensor health check failed. Restart your sensor and try again."
            !state.isStreamFresh -> "Waiting for live sensor data before starting calibration..."
            entry?.profile == null -> "This exercise uses Manual Mode and does not need sensor calibration."
            else -> null
        }
        if (error != null) {
            _uiState.update { it.copy(readinessError = error) }
            return
        }
        _uiState.update {
            it.copy(
                readinessError = null,
                holdStillError = null,
                stage = CalibrationWorkflowStage.HOLD_STILL,
            )
        }
        startHoldStillCalibration()
    }

    fun startHoldStillCalibration() {
        if (captureJob?.isActive == true || _uiState.value.isCalibratingHoldStill) return
        val entry = _uiState.value.selectedEntry
        val profile = entry?.profile ?: return
        val orientation = _uiState.value.selectedMountingOrientation
        val target = qualityConfig.productionCaptureSamples

        motionCheckJob?.cancel()
        physicalMeasurementCoordinator?.invalidateRuntimePlacementConfirmation()
        _uiState.update {
            it.copy(
                isCalibratingHoldStill = true,
                isCapturingBaseline = true,
                holdStillError = null,
                firmwareCalError = null,
                holdStillStatusText = "Zeroing sensor — keep the pod completely still...",
                capturedSamples = 0,
                qualityReport = null,
                baselineResult = null,
                savedRecord = null,
                motionCheckPassed = false,
                motionCheckFailureReason = null,
                isReadyForMeasurement = false,
            )
        }

        captureJob = viewModelScope.launch {
            val authState = authRepository.observeAuthState().first()
            val ownerId = (authState as? AuthState.Authenticated)?.user?.id?.takeIf { it.isNotBlank() }
            val linkSnapshot = deviceRepository.linkState.value
            val deviceId = linkSnapshot.selectedDevice?.id?.takeIf { it.isNotBlank() }
            val statusSnapshot = deviceRepository.deviceStatus.value

            if (ownerId == null || deviceId == null || statusSnapshot == null || !statusSnapshot.imuOk) {
                failHoldStill("Missing authenticated owner, connected device, or healthy sensor status.")
                return@launch
            }

            // Step 2a: Coordinate firmware gyro zeroing if not already calibrated
            if (deviceRepository.diagnostics.value.calibrationPhase != CalibrationPhase.CALIBRATED) {
                val prevPhase = deviceRepository.diagnostics.value.calibrationPhase
                var calSendError: String? = null
                val sendJob = launch {
                    when (val res = deviceRepository.sendCommand(PulseImuCommand.CAL)) {
                        is DeviceOperationResult.Failure -> {
                            calSendError = res.message ?: "Failed to send sensor zeroing command."
                        }
                        DeviceOperationResult.Success -> Unit
                    }
                }
                var sawFreshCycle = prevPhase != CalibrationPhase.MOTION_REJECTED &&
                    prevPhase != CalibrationPhase.FAILED &&
                    prevPhase != CalibrationPhase.TIMED_OUT
                val diagDone = withTimeoutOrNull(6_500L) {
                    deviceRepository.diagnostics.first {
                        if (calSendError != null) return@first true
                        if (it.calibrationPhase == CalibrationPhase.CALIBRATING ||
                            it.calibrationPhase == CalibrationPhase.UNKNOWN
                        ) {
                            sawFreshCycle = true
                        }
                        it.calibrationPhase == CalibrationPhase.CALIBRATED ||
                            (sawFreshCycle && (
                                it.calibrationPhase == CalibrationPhase.MOTION_REJECTED ||
                                    it.calibrationPhase == CalibrationPhase.FAILED ||
                                    it.calibrationPhase == CalibrationPhase.TIMED_OUT
                                ))
                    }
                }
                if (calSendError != null) {
                    sendJob.cancel()
                    failHoldStill(calSendError!!)
                    return@launch
                }
                if (diagDone == null || diagDone.calibrationPhase != CalibrationPhase.CALIBRATED) {
                    sendJob.cancel()
                    val reason = when (diagDone?.calibrationPhase) {
                        CalibrationPhase.MOTION_REJECTED -> "Sensor moved during zeroing. Keep it completely still and try again."
                        CalibrationPhase.TIMED_OUT -> "Sensor zeroing timed out. Keep still and try again."
                        CalibrationPhase.FAILED -> "Sensor zeroing failed. Check sensor connection and try again."
                        else -> "Timed out waiting for sensor zeroing."
                    }
                    failHoldStill(reason)
                    return@launch
                }
            }

            _uiState.update {
                it.copy(holdStillStatusText = "Hold still — capturing starting posture...")
            }

            val frozen = FrozenCaptureContext(
                ownerId = ownerId,
                deviceId = deviceId,
                firmwareSignature = "PULSE_IMU_V1|whoAmI=${statusSnapshot.whoAmI}",
                connectionGeneration = linkSnapshot.connectionGeneration,
                exerciseId = entry.exerciseId,
                profileId = profile.profileId,
                profileVersion = profile.profileVersion,
                placement = profile.placement,
                mountingOrientation = orientation,
            )

            val buffer = ArrayList<ImuSample>(target)
            var failureReason: String? = null
            val completed = withTimeoutOrNull(maxCaptureTimeoutMs) {
                coroutineScope {
                    var lastSampleAtMs = System.currentTimeMillis()
                    val collectJob = launch {
                        deviceRepository.measurementInputs
                            .takeWhile { nextInput ->
                                if (nextInput.connectionGeneration != frozen.connectionGeneration) {
                                    failureReason = "Connection changed during baseline capture."
                                    false
                                } else {
                                    when (nextInput) {
                                        is ImuMeasurementInput.Discontinuity -> {
                                            if (buffer.isNotEmpty()) {
                                                failureReason = "Stream interrupted during baseline: ${nextInput.event.reason}"
                                                false
                                            } else {
                                                true
                                            }
                                        }
                                        is ImuMeasurementInput.Sample -> {
                                            lastSampleAtMs = System.currentTimeMillis()
                                            val q = nextInput.sample.quality
                                            if (!q.conservativeTransition && !q.calibrating && !q.rawMode) {
                                                buffer.add(nextInput.sample)
                                                _uiState.update { cur -> cur.copy(capturedSamples = buffer.size) }
                                            }
                                            buffer.size < target
                                        }
                                    }
                                }
                            }
                            .collect { }
                    }
                    val watchdogJob = launch {
                        while (isActive && collectJob.isActive) {
                            delay(200L)
                            if (System.currentTimeMillis() - lastSampleAtMs >= noDataTimeoutMs && collectJob.isActive) {
                                failureReason = "No sensor data received within ${noDataTimeoutMs / 1000}s."
                                collectJob.cancel()
                                return@launch
                            }
                        }
                    }
                    collectJob.join()
                    watchdogJob.cancel()
                }
                failureReason == null && buffer.size >= target
            }

            if (failureReason != null) {
                failHoldStill(failureReason!!, buffer)
                return@launch
            }
            if (completed == null) {
                failHoldStill("Baseline capture timed out after ${maxCaptureTimeoutMs / 1000}s.", buffer)
                return@launch
            }
            if (!completed) return@launch

            val liveAuth = (authRepository.observeAuthState().first() as? AuthState.Authenticated)?.user?.id
            val liveLink = deviceRepository.linkState.value
            val liveStatus = deviceRepository.deviceStatus.value
            val liveDiag = deviceRepository.diagnostics.value
            if (liveAuth != frozen.ownerId ||
                liveLink.selectedDevice?.id != frozen.deviceId ||
                liveLink.connectionGeneration != frozen.connectionGeneration ||
                liveLink.phase != DeviceConnectionState.CONNECTED ||
                liveStatus?.imuOk != true ||
                liveDiag.calibrationPhase != CalibrationPhase.CALIBRATED
            ) {
                failHoldStill("Device, owner, or sensor state changed before saving.", buffer)
                return@launch
            }

            val rev = System.currentTimeMillis()
            val result = CalibrationQualityValidator.computeStationaryBaseline(
                samples = buffer,
                placement = frozen.placement,
                mountingOrientation = frozen.mountingOrientation,
                calibrationRevision = rev,
                config = qualityConfig,
            )

            if (!result.isValid) {
                val issueMsg = result.report.issues.firstOrNull()
                    ?: "Baseline quality check failed. Hold completely still and try again."
                _uiState.update {
                    it.copy(
                        isCalibratingHoldStill = false,
                        isCapturingBaseline = false,
                        qualityReport = result.report,
                        baselineResult = result,
                        holdStillError = issueMsg,
                    )
                }
                return@launch
            }

            val record = ScopedCalibrationRecord(
                ownerId = frozen.ownerId,
                deviceId = frozen.deviceId,
                firmwareSignature = frozen.firmwareSignature,
                exerciseId = frozen.exerciseId,
                profileId = frozen.profileId,
                profileVersion = frozen.profileVersion,
                placement = frozen.placement,
                mountingOrientation = frozen.mountingOrientation,
                gyroBiasXDps = result.calibrationState.gyroBiasXDps,
                gyroBiasYDps = result.calibrationState.gyroBiasYDps,
                gyroBiasZDps = result.calibrationState.gyroBiasZDps,
                referenceRollDeg = result.coordinateTransform.referenceRollDeg,
                referencePitchDeg = result.coordinateTransform.referencePitchDeg,
                confidence = result.report.confidence,
                calibrationRevision = rev,
                calibratedAtEpochMs = rev,
            )

            try {
                calibrationRepository.saveValidCalibration(record)
            } catch (t: Throwable) {
                failHoldStill("Failed to save calibration: ${t.message}", buffer)
                return@launch
            }

            _uiState.update {
                it.copy(
                    isCalibratingHoldStill = false,
                    isCapturingBaseline = false,
                    qualityReport = result.report,
                    baselineResult = result,
                    savedRecord = record,
                    holdStillError = null,
                    stage = CalibrationWorkflowStage.MOTION_CHECK,
                )
            }
            startMotionCheck()
        }
    }

    fun startMotionCheck() {
        val state = _uiState.value
        val entry = state.selectedEntry ?: return
        val profile = entry.profile ?: return
        val record = state.savedRecord ?: return
        val link = deviceRepository.linkState.value

        motionCheckJob?.cancel()
        physicalMeasurementCoordinator?.invalidateRuntimePlacementConfirmation()
        _uiState.update {
            it.copy(
                isCheckingMotion = true,
                motionCheckPassed = false,
                motionCheckFailureReason = null,
                motionCheckPeakExcursion = 0f,
                motionCheckInvertedDetected = false,
                motionCheckProgressText = "Perform 1 controlled practice rep of ${entry.exerciseName}...",
                isReadyForMeasurement = false,
            )
        }

        motionCheckJob = viewModelScope.launch {
            val engine = PulseMotionProcessingEngine()
            val config = MotionProcessingConfig.forProfile(
                profile = profile,
                coordinateTransform = SensorCoordinateTransform(
                    placement = record.placement,
                    mountingOrientation = record.mountingOrientation,
                    referenceRollDeg = record.referenceRollDeg,
                    referencePitchDeg = record.referencePitchDeg,
                    applyReferenceZeroing = true,
                ),
                configRevision = record.calibrationRevision,
            )
            val calState = MotionCalibrationState(
                gyroBiasXDps = record.gyroBiasXDps,
                gyroBiasYDps = record.gyroBiasYDps,
                gyroBiasZDps = record.gyroBiasZDps,
                isGyroCalibrated = true,
                isOrientationCalibrated = true,
                calibrationRevision = record.calibrationRevision,
            )
            engine.configure(config, calState)
            val streamEpoch = deviceRepository.diagnostics.value.latestImuSample?.streamEpoch ?: 0L
            engine.startWindow(
                connectionGeneration = link.connectionGeneration,
                streamEpoch = streamEpoch,
                windowId = "cal_motion_check_${record.calibrationRevision}",
            )

            var passed = false
            var failReason: String? = null
            var invertedSamples = 0
            val checkTimeoutMs = 20_000L

            withTimeoutOrNull(checkTimeoutMs) {
                deviceRepository.measurementInputs
                    .takeWhile { input ->
                        if (input.connectionGeneration != link.connectionGeneration) {
                            failReason = "Sensor connection changed during motion check."
                            false
                        } else {
                            when (input) {
                                is ImuMeasurementInput.Discontinuity -> {
                                    failReason = "Sensor stream interrupted during motion check."
                                    false
                                }
                                is ImuMeasurementInput.Sample -> {
                                    engine.processSample(input.sample)
                                    val snap = engine.snapshot.value
                                    val excursion = kotlin.math.max(
                                        kotlin.math.abs(snap.latestSample?.selectedSignal ?: 0f),
                                        snap.currentCycleMaxDeg,
                                    )
                                    if (snap.invertedMotionDetected) invertedSamples++
                                    _uiState.update { cur ->
                                        cur.copy(
                                            motionCheckPeakExcursion = kotlin.math.max(cur.motionCheckPeakExcursion, excursion),
                                            motionCheckUnit = snap.signalUnitLabel,
                                            motionCheckInvertedDetected = cur.motionCheckInvertedDetected || snap.invertedMotionDetected,
                                        )
                                    }
                                    val rep = snap.latestRep
                                    if (snap.completedReps >= 1 && rep != null) {
                                        val strategyOk = when (profile.strategyType) {
                                            com.ayasheta.pulsesmartgym.core.model.motion.MotionTrackingStrategyType.LINEAR_CYCLE ->
                                                rep.classification == com.ayasheta.pulsesmartgym.core.model.device.RepClassification.COMPLETED_UNCLASSIFIED &&
                                                    (rep.peakDynamicAccelMps2 ?: 0.0) >= profile.linearPeakAccelMps2 &&
                                                    rep.confidence >= 0.45f
                                            else ->
                                                (rep.romDeg ?: 0.0) >= profile.minValidRomDeg &&
                                                    rep.confidence >= 0.45f
                                        }
                                        if (snap.invertedMotionDetected || invertedSamples > 5) {
                                            failReason = "Movement looked reversed for this orientation. Adjust sensor orientation or try again."
                                            false
                                        } else if (!strategyOk) {
                                            failReason = "Practice rep did not meet quality or range threshold. Perform 1 controlled full rep."
                                            false
                                        } else {
                                            passed = true
                                            false
                                        }
                                    } else {
                                        true
                                    }
                                }
                            }
                        }
                    }
                    .collect { }
            }

            engine.stopWindow()

            if (passed) {
                val liveAuth = (authRepository.observeAuthState().first() as? AuthState.Authenticated)?.user?.id
                val liveLink = deviceRepository.linkState.value
                val liveStatus = deviceRepository.deviceStatus.value
                val liveDiag = deviceRepository.diagnostics.value
                val contextValid = liveAuth == record.ownerId &&
                    liveLink.selectedDevice?.id == record.deviceId &&
                    liveLink.connectionGeneration == link.connectionGeneration &&
                    liveLink.phase == DeviceConnectionState.CONNECTED &&
                    liveStatus?.imuOk == true &&
                    liveDiag.calibrationPhase == CalibrationPhase.CALIBRATED
                if (contextValid) {
                    physicalMeasurementCoordinator?.confirmPlacementForCurrentSession(
                        ownerId = record.ownerId,
                        deviceId = record.deviceId,
                        profileId = record.profileId,
                        profileVersion = record.profileVersion,
                        placement = record.placement,
                        calibrationRevision = record.calibrationRevision,
                        motionFamily = profile.motionFamily,
                        record = record,
                    )
                    _uiState.update {
                        it.copy(
                            isCheckingMotion = false,
                            motionCheckPassed = true,
                            motionCheckFailureReason = null,
                            motionCheckProgressText = "Tracking verified! Ready for your workout.",
                            isReadyForMeasurement = true,
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isCheckingMotion = false,
                            motionCheckPassed = false,
                            motionCheckFailureReason = "Sensor connection or calibration state changed before verification completed.",
                            isReadyForMeasurement = false,
                        )
                    }
                }
            } else {
                val reason = failReason
                    ?: if (invertedSamples > 10 || _uiState.value.motionCheckInvertedDetected) {
                        "Movement looked reversed for this orientation. Adjust sensor orientation or try again."
                    } else {
                        "No full repetition detected yet. Perform 1 controlled rep or adjust sensor orientation."
                    }
                _uiState.update {
                    it.copy(
                        isCheckingMotion = false,
                        motionCheckPassed = false,
                        motionCheckFailureReason = reason,
                        isReadyForMeasurement = false,
                    )
                }
            }
        }
    }

    private fun failHoldStill(reason: String, buffer: List<ImuSample> = emptyList()) {
        val report = CalibrationQualityValidator.assessStationaryQuality(buffer, qualityConfig)
        _uiState.update {
            it.copy(
                isCalibratingHoldStill = false,
                isCapturingBaseline = false,
                holdStillError = reason,
                qualityReport = report.copy(
                    isValid = false,
                    issues = (report.issues + reason).distinct(),
                ),
                baselineResult = null,
                savedRecord = null,
                isReadyForMeasurement = false,
            )
        }
    }

    fun cancelBaselineCapture() {
        cancelAllCalibrationJobs()
        _uiState.update {
            it.copy(
                isCalibratingHoldStill = false,
                isCapturingBaseline = false,
                isCheckingMotion = false,
            )
        }
    }

    private fun cancelAllCalibrationJobs() {
        captureJob?.cancel()
        captureJob = null
        motionCheckJob?.cancel()
        motionCheckJob = null
    }

    fun retryFromPlacement() {
        cancelAllCalibrationJobs()
        _uiState.update {
            it.copy(
                stage = CalibrationWorkflowStage.ATTACH_SENSOR,
                capturedSamples = 0,
                holdStillError = null,
                qualityReport = null,
                baselineResult = null,
                motionCheckPassed = false,
                motionCheckFailureReason = null,
                isReadyForMeasurement = false,
            )
        }
    }

    fun goBackStage() {
        cancelAllCalibrationJobs()
        _uiState.update { cur ->
            val prev = when (cur.stage) {
                CalibrationWorkflowStage.ATTACH_SENSOR -> CalibrationWorkflowStage.ATTACH_SENSOR
                CalibrationWorkflowStage.HOLD_STILL -> CalibrationWorkflowStage.ATTACH_SENSOR
                CalibrationWorkflowStage.MOTION_CHECK -> CalibrationWorkflowStage.HOLD_STILL
            }
            cur.copy(
                stage = prev,
                isCalibratingHoldStill = false,
                isCapturingBaseline = false,
                isCheckingMotion = false,
            )
        }
    }

    override fun onCleared() {
        cancelAllCalibrationJobs()
        super.onCleared()
    }
}
