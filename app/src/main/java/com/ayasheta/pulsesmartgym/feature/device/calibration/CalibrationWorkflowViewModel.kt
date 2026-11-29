package com.ayasheta.pulsesmartgym.feature.device.calibration

import com.ayasheta.pulsesmartgym.core.data.motion.CalibrationQualityValidator
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.CommandExecutionState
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
import com.ayasheta.pulsesmartgym.core.model.motion.StationaryBaselineResult
import com.ayasheta.pulsesmartgym.core.model.profile.AuthState
import com.ayasheta.pulsesmartgym.core.model.repository.AuthRepository
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CalibrationWorkflowUiState(
    val stage: CalibrationWorkflowStage = CalibrationWorkflowStage.DEVICE_READINESS,
    val supportedExercises: List<PhysicalImuExerciseEntry> = PhysicalImuExerciseCatalog.supportedEntries(),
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
    private val qualityConfig: CalibrationQualityConfig = CalibrationQualityConfig(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val _uiState = MutableStateFlow(
        CalibrationWorkflowUiState(targetSamples = qualityConfig.productionCaptureSamples),
    )
    val uiState: StateFlow<CalibrationWorkflowUiState> = _uiState.asStateFlow()

    private var captureJob: Job? = null
    private var revisionCounter = 1L

    init {
        scope.launch {
            deviceRepository.linkState.collect { link ->
                val status = deviceRepository.deviceStatus.value
                val diag = deviceRepository.diagnostics.value
                val physicalConnected = link.providerType == DeviceProviderType.REAL_BLE &&
                    link.phase == DeviceConnectionState.CONNECTED
                val statusOk = status != null
                val imuOk = status?.imuOk == true
                val streamFresh = diag.streamState == ImuStreamState.STREAMING

                _uiState.update { cur ->
                    val disconnectError = if (!physicalConnected && cur.stage != CalibrationWorkflowStage.DEVICE_READINESS) {
                        "BLE connection lost during ${cur.stage.label}. Reconnect to continue."
                    } else {
                        cur.readinessError
                    }
                    if (!physicalConnected && cur.isCapturingBaseline) {
                        captureJob?.cancel()
                    }
                    cur.copy(
                        isPhysicalBleConnected = physicalConnected,
                        isStatusValidated = statusOk,
                        isImuHealthy = imuOk,
                        isStreamFresh = streamFresh,
                        readinessError = if (physicalConnected && statusOk && imuOk) null else disconnectError,
                        isCapturingBaseline = if (!physicalConnected) false else cur.isCapturingBaseline,
                    )
                }
            }
        }
        scope.launch {
            deviceRepository.deviceStatus.collect { status ->
                val diag = deviceRepository.diagnostics.value
                _uiState.update { cur ->
                    cur.copy(
                        isStatusValidated = status != null,
                        isImuHealthy = status?.imuOk == true,
                        isStreamFresh = diag.streamState == ImuStreamState.STREAMING,
                    )
                }
            }
        }
        scope.launch {
            deviceRepository.diagnostics.collect { diag ->
                val err = when (diag.calibrationPhase) {
                    CalibrationPhase.MOTION_REJECTED -> "Firmware rejected gyro calibration due to sensor motion. Keep the pod still and retry."
                    CalibrationPhase.TIMED_OUT -> "Firmware gyro calibration timed out. Retry while stationary."
                    CalibrationPhase.FAILED -> "Firmware gyro calibration failed. Check pod connection and retry."
                    else -> null
                }
                _uiState.update {
                    it.copy(
                        isStreamFresh = diag.streamState == ImuStreamState.STREAMING,
                        commandStatus = diag.lastCommandStatus,
                        firmwareCalibrationPhase = diag.calibrationPhase,
                        firmwareCalError = err,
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
            !state.isPhysicalBleConnected -> "Connect a physical PULSE-IMU-01 pod first (Demo simulator is excluded from physical calibration)."
            !state.isStatusValidated -> "Waiting for initial device status packet from PULSE-IMU-01."
            !state.isImuHealthy -> "IMU hardware fault reported. Check pod before calibrating."
            entry?.profile == null -> "Selected exercise uses Manual mode and does not support automatic IMU tracking."
            else -> null
        }
        if (error != null) {
            _uiState.update { it.copy(readinessError = error) }
            return
        }
        _uiState.update {
            it.copy(
                readinessError = null,
                stage = CalibrationWorkflowStage.SENSOR_PLACEMENT,
            )
        }
    }

    fun proceedToFirmwareCalibration() {
        _uiState.update {
            it.copy(
                stage = CalibrationWorkflowStage.FIRMWARE_GYRO_CAL,
                firmwareCalError = null,
            )
        }
    }

    fun triggerFirmwareGyroCal() {
        _uiState.update { it.copy(firmwareCalError = null) }
        scope.launch {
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
                it.copy(firmwareCalError = "Complete firmware gyro calibration (CALIBRATED) before capturing placement baseline.")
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

        captureJob = scope.launch {
            val buffer = ArrayList<ImuSample>(target)
            deviceRepository.measurementInputs.collect { input ->
                when (input) {
                    is ImuMeasurementInput.Discontinuity -> {
                        if (buffer.isNotEmpty()) {
                            val failReport = CalibrationQualityValidator.assessStationaryQuality(buffer, qualityConfig)
                            _uiState.update {
                                it.copy(
                                    isCapturingBaseline = false,
                                    qualityReport = failReport.copy(
                                        isValid = false,
                                        issues = failReport.issues + "Stream discontinuity during capture: ${input.event.reason}",
                                    ),
                                    stage = CalibrationWorkflowStage.CALIBRATION_RESULT,
                                    isReadyForMeasurement = false,
                                )
                            }
                            captureJob?.cancel()
                        }
                    }
                    is ImuMeasurementInput.Sample -> {
                        buffer.add(input.sample)
                        _uiState.update { it.copy(capturedSamples = buffer.size) }
                        if (buffer.size >= target) {
                            val rev = revisionCounter++
                            val result = CalibrationQualityValidator.computeStationaryBaseline(
                                samples = buffer,
                                placement = profile.placement,
                                mountingOrientation = orientation,
                                calibrationRevision = rev,
                                config = qualityConfig,
                            )
                            var persisted: ScopedCalibrationRecord? = null
                            if (result.isValid) {
                                val authState = authRepository.observeAuthState().first()
                                val ownerId = (authState as? AuthState.Authenticated)?.user?.id ?: "local_owner"
                                val deviceId = deviceRepository.linkState.value.selectedDevice?.id ?: "unknown_device"
                                val fwSig = "whoAmI=${deviceRepository.deviceStatus.value?.whoAmI ?: 0}"
                                val record = ScopedCalibrationRecord(
                                    ownerId = ownerId,
                                    deviceId = deviceId,
                                    firmwareSignature = fwSig,
                                    exerciseId = entry.exerciseId,
                                    profileId = profile.profileId,
                                    profileVersion = profile.profileVersion,
                                    placement = profile.placement,
                                    mountingOrientation = orientation,
                                    gyroBiasXDps = result.calibrationState.gyroBiasXDps,
                                    gyroBiasYDps = result.calibrationState.gyroBiasYDps,
                                    gyroBiasZDps = result.calibrationState.gyroBiasZDps,
                                    referenceRollDeg = result.coordinateTransform.referenceRollDeg,
                                    referencePitchDeg = result.coordinateTransform.referencePitchDeg,
                                    confidence = result.report.confidence,
                                    calibrationRevision = rev,
                                    calibratedAtEpochMs = System.currentTimeMillis(),
                                )
                                calibrationRepository.saveValidCalibration(record)
                                persisted = record
                            }
                            _uiState.update {
                                it.copy(
                                    isCapturingBaseline = false,
                                    qualityReport = result.report,
                                    baselineResult = result,
                                    savedRecord = persisted,
                                    isReadyForMeasurement = result.isValid,
                                    stage = CalibrationWorkflowStage.CALIBRATION_RESULT,
                                )
                            }
                            captureJob?.cancel()
                        }
                    }
                }
            }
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
                stage = CalibrationWorkflowStage.SENSOR_PLACEMENT,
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
                CalibrationWorkflowStage.DEVICE_READINESS -> CalibrationWorkflowStage.DEVICE_READINESS
                CalibrationWorkflowStage.SENSOR_PLACEMENT -> CalibrationWorkflowStage.DEVICE_READINESS
                CalibrationWorkflowStage.FIRMWARE_GYRO_CAL -> CalibrationWorkflowStage.SENSOR_PLACEMENT
                CalibrationWorkflowStage.BASELINE_CAPTURE -> CalibrationWorkflowStage.FIRMWARE_GYRO_CAL
                CalibrationWorkflowStage.CALIBRATION_RESULT -> CalibrationWorkflowStage.BASELINE_CAPTURE
            }
            cur.copy(stage = prev)
        }
    }
}
