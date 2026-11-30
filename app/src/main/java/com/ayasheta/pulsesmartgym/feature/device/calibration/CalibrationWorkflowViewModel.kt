package com.ayasheta.pulsesmartgym.feature.device.calibration

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayasheta.pulsesmartgym.core.data.motion.CalibrationQualityValidator
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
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
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseEntry
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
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
    val stage: CalibrationWorkflowStage = CalibrationWorkflowStage.CHOOSE_EXERCISE,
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
    val isCapturingBaseline: Boolean = false,
    val capturedSamples: Int = 0,
    val targetSamples: Int = 100,
    val qualityReport: CalibrationQualityReport? = null,
    val baselineResult: StationaryBaselineResult? = null,
    val savedRecord: ScopedCalibrationRecord? = null,
    val isReadyForMeasurement: Boolean = false,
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
        ),
    )
    val uiState: StateFlow<CalibrationWorkflowUiState> = _uiState.asStateFlow()

    private var captureJob: Job? = null

    init {
        viewModelScope.launch {
            deviceRepository.linkState.collect { link ->
                val status = deviceRepository.deviceStatus.value
                val diag = deviceRepository.diagnostics.value
                val physicalConnected = link.providerType == DeviceProviderType.REAL_BLE &&
                    link.phase == DeviceConnectionState.CONNECTED
                val statusOk = status != null
                val imuOk = status?.imuOk == true
                val streamFresh = diag.streamState == ImuStreamState.STREAMING

                if (!physicalConnected || !imuOk) {
                    captureJob?.cancel()
                }

                _uiState.update { cur ->
                    val disconnectError = if (!physicalConnected && cur.stage != CalibrationWorkflowStage.CHOOSE_EXERCISE) {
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

    fun selectExercise(exerciseId: String) {
        cancelBaselineCapture()
        _uiState.update {
            it.copy(
                selectedExerciseId = exerciseId,
                qualityReport = null,
                baselineResult = null,
                savedRecord = null,
                isReadyForMeasurement = false,
            )
        }
    }

    fun selectMountingOrientation(orientation: MountingOrientation) {
        cancelBaselineCapture()
        _uiState.update {
            it.copy(
                selectedMountingOrientation = orientation,
                qualityReport = null,
                baselineResult = null,
                savedRecord = null,
                isReadyForMeasurement = false,
            )
        }
    }

    fun proceedFromReadiness() {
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
                stage = CalibrationWorkflowStage.MOUNT_SENSOR,
            )
        }
    }

    fun proceedToOrientation() {
        _uiState.update {
            it.copy(stage = CalibrationWorkflowStage.CHOOSE_ORIENTATION)
        }
    }

    fun proceedToFirmwareCalibration() {
        _uiState.update {
            it.copy(
                stage = CalibrationWorkflowStage.FIRMWARE_CALIBRATION,
                firmwareCalError = null,
            )
        }
    }

    fun triggerFirmwareGyroCal() {
        _uiState.update { it.copy(firmwareCalError = null, isReadyForMeasurement = false) }
        viewModelScope.launch {
            when (val res = deviceRepository.sendCommand(PulseImuCommand.CAL)) {
                is DeviceOperationResult.Failure -> {
                    _uiState.update {
                        it.copy(firmwareCalError = res.message ?: "Failed to send CAL command.")
                    }
                }
                DeviceOperationResult.Success -> Unit
            }
        }
    }

    fun proceedToBaselineCapture() {
        val state = _uiState.value
        if (state.firmwareCalibrationPhase != CalibrationPhase.CALIBRATED) {
            _uiState.update {
                it.copy(firmwareCalError = "Tap Calibrate Sensor and wait for it to finish before continuing.")
            }
            return
        }
        _uiState.update {
            it.copy(
                stage = CalibrationWorkflowStage.BASELINE_CAPTURE,
                capturedSamples = 0,
                qualityReport = null,
                baselineResult = null,
            )
        }
    }

    fun startBaselineCapture() {
        val entry = _uiState.value.selectedEntry
        val profile = entry?.profile ?: return
        val orientation = _uiState.value.selectedMountingOrientation
        val target = qualityConfig.productionCaptureSamples

        captureJob?.cancel()
        _uiState.update {
            it.copy(
                isCapturingBaseline = true,
                capturedSamples = 0,
                qualityReport = null,
                baselineResult = null,
                savedRecord = null,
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
                failCapture("Missing authenticated owner, connected device ID, or healthy IMU status.")
                return@launch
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
                                    failureReason = "Connection generation changed during baseline capture."
                                    false
                                } else {
                                    when (nextInput) {
                                        is ImuMeasurementInput.Discontinuity -> {
                                            if (buffer.isNotEmpty()) {
                                                failureReason = "Stream discontinuity during capture: ${nextInput.event.reason}"
                                                false
                                            } else {
                                                true
                                            }
                                        }
                                        is ImuMeasurementInput.Sample -> {
                                            lastSampleAtMs = System.currentTimeMillis()
                                            buffer.add(nextInput.sample)
                                            _uiState.update { cur -> cur.copy(capturedSamples = buffer.size) }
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
                failCapture(failureReason!!, buffer)
                return@launch
            }
            if (completed == null) {
                failCapture("Baseline capture timed out after ${maxCaptureTimeoutMs / 1000}s.", buffer)
                return@launch
            }
            if (!completed) return@launch

            // Revalidate frozen context and live readiness immediately before saving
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
                failCapture("Device, owner, or firmware calibration state changed before saving.", buffer)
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

            var persisted: ScopedCalibrationRecord? = null
            var persistenceError: String? = null
            if (result.isValid) {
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
                    physicalMeasurementCoordinator?.confirmPlacementForCurrentSession(
                        ownerId = record.ownerId,
                        deviceId = record.deviceId,
                        profileId = record.profileId,
                        profileVersion = record.profileVersion,
                        placement = record.placement,
                        calibrationRevision = record.calibrationRevision,
                    )
                    persisted = record
                } catch (t: Throwable) {
                    persistenceError = "Failed to persist calibration: ${t.message}"
                }
            }

            val finalValid = result.isValid && persisted != null && persistenceError == null
            val finalReport = if (persistenceError != null) {
                result.report.copy(isValid = false, issues = result.report.issues + persistenceError)
            } else {
                result.report
            }

            _uiState.update {
                it.copy(
                    isCapturingBaseline = false,
                    qualityReport = finalReport,
                    baselineResult = result,
                    savedRecord = persisted,
                    isReadyForMeasurement = finalValid,
                    stage = CalibrationWorkflowStage.CALIBRATION_SUMMARY,
                )
            }
        }
    }

    private fun failCapture(reason: String, buffer: List<ImuSample> = emptyList()) {
        val report = CalibrationQualityValidator.assessStationaryQuality(buffer, qualityConfig)
        _uiState.update {
            it.copy(
                isCapturingBaseline = false,
                qualityReport = report.copy(
                    isValid = false,
                    issues = (report.issues + reason).distinct(),
                ),
                baselineResult = null,
                savedRecord = null,
                isReadyForMeasurement = false,
                stage = CalibrationWorkflowStage.CALIBRATION_SUMMARY,
            )
        }
    }

    fun cancelBaselineCapture() {
        captureJob?.cancel()
        captureJob = null
        _uiState.update { it.copy(isCapturingBaseline = false) }
    }

    fun retryFromPlacement() {
        cancelBaselineCapture()
        _uiState.update {
            it.copy(
                stage = CalibrationWorkflowStage.MOUNT_SENSOR,
                capturedSamples = 0,
                qualityReport = null,
                baselineResult = null,
                isReadyForMeasurement = false,
            )
        }
    }

    fun goBackStage() {
        cancelBaselineCapture()
        _uiState.update { cur ->
            val prev = when (cur.stage) {
                CalibrationWorkflowStage.CHOOSE_EXERCISE -> CalibrationWorkflowStage.CHOOSE_EXERCISE
                CalibrationWorkflowStage.MOUNT_SENSOR -> CalibrationWorkflowStage.CHOOSE_EXERCISE
                CalibrationWorkflowStage.CHOOSE_ORIENTATION -> CalibrationWorkflowStage.MOUNT_SENSOR
                CalibrationWorkflowStage.FIRMWARE_CALIBRATION -> CalibrationWorkflowStage.CHOOSE_ORIENTATION
                CalibrationWorkflowStage.BASELINE_CAPTURE -> CalibrationWorkflowStage.FIRMWARE_CALIBRATION
                CalibrationWorkflowStage.CALIBRATION_SUMMARY -> CalibrationWorkflowStage.BASELINE_CAPTURE
            }
            cur.copy(stage = prev)
        }
    }

    override fun onCleared() {
        captureJob?.cancel()
        super.onCleared()
    }
}
