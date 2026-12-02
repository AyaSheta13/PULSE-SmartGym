package com.ayasheta.pulsesmartgym.core.data.device

import com.ayasheta.pulsesmartgym.core.data.device.ble.BlePacketDecoder
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolFamily
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.data.device.ble.DecodedBlePacket
import com.ayasheta.pulsesmartgym.core.data.device.ble.DecodedPulseImuPacket
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseCaptureWriter
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuStreamTracker
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.CommandExecutionState
import com.ayasheta.pulsesmartgym.core.model.device.CommandStatusSnapshot
import com.ayasheta.pulsesmartgym.core.model.device.DeviceCapabilities
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDataSource
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceEvent
import com.ayasheta.pulsesmartgym.core.model.device.DeviceLinkState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationError
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDiagnosticsSnapshot
import com.ayasheta.pulsesmartgym.core.model.device.ImuDeviceStatus
import com.ayasheta.pulsesmartgym.core.model.device.ImuDiscontinuityEvent
import com.ayasheta.pulsesmartgym.core.model.device.ImuMeasurementInput
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuStreamState
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Physical BLE [DeviceDataSource] backed by [BleTransport].
 *
 * Enforces connection-generation isolation at ingress, rejects duplicate/out-of-order/invalid-timestamp
 * packets before emitting to [imuSamples], isolates diagnostic replay from physical state, throttles
 * UI diagnostics snapshots to <= 10 Hz, and supports bounded streaming H2 capture.
 */
class RealBleDeviceDataSource(
    private val transport: BleTransport? = null,
    initialConfig: BleProtocolConfig = BleProtocolConfig.pulseImuV1Config(),
    private val packetDecoder: BlePacketDecoder = BlePacketDecoder(initialConfig.protocolVersion),
    private val pulseImuDecoder: PulseImuPacketDecoder = PulseImuPacketDecoder(
        expectedProtocolVersion = initialConfig.protocolVersion,
        imuDataCharacteristicUuid = initialConfig.telemetryCharacteristicUuid
            ?: BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
        controlStatusCharacteristicUuid = initialConfig.commandCharacteristicUuid
            ?: BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
    ),
    private val captureWriter: PulseCaptureWriter? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val timeProviderMs: () -> Long = { System.currentTimeMillis() },
    private val monotonicTimeNs: () -> Long = { System.nanoTime() },
    private val allowZeroTokenCompatibility: Boolean = true,
    override val providerType: DeviceProviderType = DeviceProviderType.REAL_BLE,
) : DeviceDataSource {

    private data class QueuedNotification(
        val connectionGeneration: Long,
        val characteristicUuid: String,
        val payload: ByteArray,
        val receivedAtMs: Long,
        val receivedMonotonicNs: Long,
    )

    private data class PendingCommandExpectation(
        val command: PulseImuCommand,
        val connectionGeneration: Long,
        val statusSeqAtIssue: Long,
        val sawCalibratingInProgress: Boolean = false,
        val sawPostWriteStatus: Boolean = false,
        val deferred: CompletableDeferred<Boolean> = CompletableDeferred(),
    )

    private val isSimulatedProvider: Boolean
        get() = providerType == DeviceProviderType.SIMULATED

    private val liveDataOrigin: HardwareDataOrigin
        get() = if (isSimulatedProvider) HardwareDataOrigin.SIMULATED else HardwareDataOrigin.REAL_BLE

    @Volatile
    private var protocolConfig: BleProtocolConfig = initialConfig

    @Volatile
    private var activeTrackingWindowId: String = ""

    private val generationCounter = AtomicLong(0L)
    @Volatile
    private var activeTransportToken: Long? = null
    private val queueOverflowCounter = AtomicLong(0L)
    private val consumerOverflowCounter = AtomicLong(0L)
    private val statusObservationSeq = AtomicLong(0L)

    // Physical stream tracker (never touched by diagnostic replay)
    private val streamTracker = PulseImuStreamTracker()

    // Isolated diagnostic replay tracker (never touches physical state or _imuSamples)
    private val replayTracker = PulseImuStreamTracker()

    // Legacy sequence tracking (isolated for LEGACY_REP_SUMMARY regression tests)
    private var lastLegacySequenceNumber: Long? = null
    private val seenLegacySequenceNumbers = LinkedHashSet<Long>()

    private var lastConnectedDeviceId: String? = null
    private var scanTimeoutJob: Job? = null
    private var connectTimeoutJob: Job? = null
    private var freshnessWatchdogJob: Job? = null
    private var diagnosticsFlushJob: Job? = null

    private var controlStatusSubscribed: Boolean = false
    private var imuDataSubscribed: Boolean = false
    private var initialStatusValidated: Boolean = false
    private var imuHealthy: Boolean = false

    // High-rate internal metrics separated from UI snapshot
    private var firstPacketMonotonicNs: Long? = null
    private var firstAcceptedSampleMonotonicNs: Long? = null
    private var lastAcceptedSampleMonotonicNs: Long = 0L
    private var lastAcceptedDeviceTimestampUs: Long? = null
    private var lastDiagnosticsPublishNs: Long = 0L

    private val intervalWindowUs = ArrayDeque<Long>(INTERVAL_WINDOW_SIZE)
    private val recentSamplesBuffer = ArrayDeque<ImuSample>(RECENT_SAMPLES_PREVIEW_LIMIT)

    private val commandMutex = Mutex()
    @Volatile
    private var pendingCommand: PendingCommandExpectation? = null

    private val notificationQueue = Channel<QueuedNotification>(
        capacity = NOTIFICATION_QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
        onUndeliveredElement = {
            queueOverflowCounter.incrementAndGet()
            streamTracker.markExternalDiscontinuity()
        },
    )

    private val _connectionState = MutableStateFlow(
        DeviceLinkState(
            phase = DeviceConnectionState.DISCONNECTED,
            providerType = providerType,
            isTelemetrySimulated = isSimulatedProvider,
        ),
    )
    override val connectionState: StateFlow<DeviceLinkState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DeviceDescriptor>>(emptyList())
    override val discoveredDevices: StateFlow<List<DeviceDescriptor>> = _discoveredDevices.asStateFlow()

    private val _events = MutableSharedFlow<DeviceEvent>(extraBufferCapacity = 128)
    override val events: Flow<DeviceEvent> = _events.asSharedFlow()

    // SUSPEND overflow policy with tryEmit() returns false ONLY when an active subscriber is too slow,
    // distinguishing 0 subscribers from active consumer overflow without blocking.
    private val _imuSamples = MutableSharedFlow<ImuSample>(
        replay = 0,
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    val imuSamples: Flow<ImuSample> = _imuSamples.asSharedFlow()

    private val _discontinuities = MutableSharedFlow<ImuDiscontinuityEvent>(extraBufferCapacity = 64)
    val discontinuities: Flow<ImuDiscontinuityEvent> = _discontinuities.asSharedFlow()

    private val _measurementInputs = MutableSharedFlow<ImuMeasurementInput>(
        replay = 0,
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    val measurementInputs: Flow<ImuMeasurementInput> = _measurementInputs.asSharedFlow()

    private val _deviceStatus = MutableStateFlow<ImuDeviceStatus?>(null)
    val deviceStatus: StateFlow<ImuDeviceStatus?> = _deviceStatus.asStateFlow()

    private var internalDiag = HardwareDiagnosticsSnapshot(
        dataOrigin = liveDataOrigin,
        providerType = providerType,
        protocolConfirmed = initialConfig.isProtocolConfirmed,
        requestedMtu = initialConfig.requestedMtu,
        measurementUnits = if (initialConfig.protocolFamily == BleProtocolFamily.PULSE_IMU_V1) {
            "m/s^2, deg/s, raw ADC, us"
        } else {
            "deg, cm, m/s^2, ms"
        },
    )
    private var replayDiag = internalDiag
    private val _diagnostics = MutableStateFlow(internalDiag)
    val diagnostics: StateFlow<HardwareDiagnosticsSnapshot> = _diagnostics.asStateFlow()

    init {
        replayTracker.onNewConnectionGeneration(0L)
        scope.launch {
            for (item in notificationQueue) {
                processQueuedNotification(item)
            }
        }
        transport?.let { t ->
            scope.launch {
                t.events.collect { event -> handleTransportEvent(event) }
            }
        }
    }

    fun configureProtocol(config: BleProtocolConfig) {
        protocolConfig = config
        updateDiagnostics(force = true) {
            it.copy(
                protocolConfirmed = config.isProtocolConfirmed,
                requestedMtu = config.requestedMtu,
            )
        }
    }

    fun setActiveTrackingWindow(trackingWindowId: String) {
        activeTrackingWindowId = trackingWindowId.trim()
    }

    /**
     * Clears local UI/diagnostic counters only. Never resets protocol sequence tracking or
     * stream epoch for an active physical connection.
     */
    fun resetDiagnosticsCounters() {
        firstPacketMonotonicNs = null
        firstAcceptedSampleMonotonicNs = null
        intervalWindowUs.clear()
        recentSamplesBuffer.clear()
        queueOverflowCounter.set(0L)
        consumerOverflowCounter.set(0L)
        updateDiagnostics(force = true) {
            it.copy(
                incomingPacketCount = 0L,
                invalidPacketCount = 0L,
                droppedPacketCount = 0L,
                duplicatePacketCount = 0L,
                outOfOrderPacketCount = 0L,
                decodedSampleCount = 0L,
                acceptedSampleCount = 0L,
                rejectedPacketCount = 0L,
                invalidTimestampPacketCount = 0L,
                androidQueueOverflowCount = 0L,
                imuSampleConsumerDroppedCount = 0L,
                packetsPerSecond = 0.0,
                androidObservedSampleRateHz = 0.0,
                meanSampleIntervalMs = null,
                p99SampleIntervalMs = null,
                lastPacketHex = null,
                lastRawSensorSummary = null,
                lastDecodedValuesSummary = null,
                lastReceivedTimestampMs = null,
                lastSampleReceivedTimestampMs = null,
                latestSequenceNumber = null,
                latestSensorTimestampUs = null,
                latestPacketSizeBytes = null,
                latestSamplesPerPacket = null,
                latestImuSample = null,
                recentImuSamples = emptyList(),
                detectedRepCount = 0,
                lastError = null,
            )
        }
    }

    fun startCapture(sessionLabel: String = "pulse_h2"): Result<File> {
        val writer = captureWriter ?: return Result.failure(IllegalStateException("Capture writer is not configured"))
        val res = writer.startCapture(sessionLabel)
        if (res.isSuccess) {
            val stats = writer.currentStats()
            captureWriter.recordLifecycleEvent(
                eventType = "capture_started",
                detail = "Capture started",
                localMonotonicNs = monotonicTimeNs(),
                connectionGeneration = generationCounter.get(),
                streamEpoch = streamTracker.streamEpoch,
            )
            updateDiagnostics(force = true) {
                it.copy(
                    isCapturing = stats.isCapturing,
                    captureElapsedMs = stats.elapsedMs,
                    capturedPacketCount = stats.capturedPacketCount,
                    capturedSampleCount = stats.capturedSampleCount,
                    captureErrorCount = stats.writeErrorCount,
                    captureOverflowCount = stats.overflowCount,
                    lastCaptureDirPath = stats.captureDirPath,
                    lastCaptureError = stats.lastError,
                )
            }
        }
        return res
    }

    suspend fun stopCapture(): PulseCaptureWriter.CaptureStats {
        val writer = captureWriter ?: return PulseCaptureWriter.CaptureStats()
        writer.recordLifecycleEvent(
            eventType = "capture_stopped",
            detail = "Capture stopped",
            localMonotonicNs = monotonicTimeNs(),
            connectionGeneration = generationCounter.get(),
            streamEpoch = streamTracker.streamEpoch,
        )
        val stats = writer.stopCapture()
        updateDiagnostics(force = true) {
            it.copy(
                isCapturing = stats.isCapturing,
                captureElapsedMs = stats.elapsedMs,
                capturedPacketCount = stats.capturedPacketCount,
                capturedSampleCount = stats.capturedSampleCount,
                captureErrorCount = stats.writeErrorCount,
                captureOverflowCount = stats.overflowCount,
                lastCaptureDirPath = stats.captureDirPath,
                lastCaptureError = stats.lastError,
            )
        }
        return stats
    }

    /**
     * Developer-only replay helper that feeds raw BLE bytes through an isolated replay path
     * for [HardwareDiagnosticsSnapshot] inspection ONLY.
     *
     * Never modifies physical [streamTracker], [_connectionState], [_deviceStatus],
     * [pendingCommand], [captureWriter], or [_imuSamples].
     */
    fun replayRawPayloadForDiagnostics(
        payload: ByteArray,
        characteristicUuid: String = protocolConfig.telemetryCharacteristicUuid
            ?: BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
    ) {
        if (_connectionState.value.phase == DeviceConnectionState.CONNECTED ||
            captureWriter?.currentStats()?.isCapturing == true
        ) {
            return
        }
        val nowMs = timeProviderMs()
        if (protocolConfig.protocolFamily == BleProtocolFamily.LEGACY_REP_SUMMARY) {
            processLegacyPayload(payload, HardwareDataOrigin.RAW_REPLAY, emitEvents = false, nowMs = nowMs)
            return
        }
        when (val decoded = pulseImuDecoder.decode(characteristicUuid, payload)) {
            is DecodedPulseImuPacket.ImuData -> {
                val track = replayTracker.trackPacket(decoded)
                val samples = if (track.accepted) {
                    decoded.toDomainSamples(
                        connectionGeneration = 0L,
                        streamEpoch = track.streamEpoch,
                        unwrappedTimestampsUs = track.unwrappedTimestampsUs,
                        rawMode = !decoded.gyroCalApplied,
                        conservativeTransition = track.conservativeTransition,
                        origin = HardwareDataOrigin.RAW_REPLAY,
                        discontinuityBefore = track.discontinuityBefore,
                    )
                } else {
                    emptyList()
                }
                val last = samples.lastOrNull()
                replayDiag = replayDiag.copy(
                    dataOrigin = HardwareDataOrigin.RAW_REPLAY,
                    incomingPacketCount = replayDiag.incomingPacketCount + 1L,
                    decodedSampleCount = replayDiag.decodedSampleCount + decoded.sampleCount,
                    acceptedSampleCount = replayDiag.acceptedSampleCount + samples.size,
                    rejectedPacketCount = replayDiag.rejectedPacketCount + if (!track.accepted) 1L else 0L,
                    duplicatePacketCount = replayDiag.duplicatePacketCount + if (track.isDuplicate) 1L else 0L,
                    outOfOrderPacketCount = replayDiag.outOfOrderPacketCount + if (track.isOutOfOrder) 1L else 0L,
                    invalidTimestampPacketCount = replayDiag.invalidTimestampPacketCount + if (track.isInvalidTimestamp) 1L else 0L,
                    latestSequenceNumber = if (track.accepted) decoded.sequenceNumber else replayDiag.latestSequenceNumber,
                    latestSensorTimestampUs = last?.deviceTimestampUs ?: replayDiag.latestSensorTimestampUs,
                    latestPacketSizeBytes = decoded.payloadBytes,
                    latestSamplesPerPacket = decoded.sampleCount,
                    latestImuSample = last ?: replayDiag.latestImuSample,
                    lastPacketHex = decoded.rawHex,
                    lastRawSensorSummary = last?.let { "ax=${it.rawAx}, ay=${it.rawAy}, az=${it.rawAz} | gx=${it.rawGx}, gy=${it.rawGy}, gz=${it.rawGz}" } ?: replayDiag.lastRawSensorSummary,
                    lastDecodedValuesSummary = last?.let { "Replay IMU sample seq=${decoded.sequenceNumber}" } ?: track.rejectionReason,
                    lastReceivedTimestampMs = nowMs,
                )
                _diagnostics.value = replayDiag
            }
            is DecodedPulseImuPacket.ControlStatus -> {
                replayDiag = replayDiag.copy(
                    dataOrigin = HardwareDataOrigin.RAW_REPLAY,
                    incomingPacketCount = replayDiag.incomingPacketCount + 1L,
                    lastPacketHex = decoded.rawHex,
                    lastDecodedValuesSummary = "Replay Status WHO_AM_I=0x%02X".format(decoded.status.whoAmI),
                    lastReceivedTimestampMs = nowMs,
                )
                _diagnostics.value = replayDiag
            }
            is DecodedPulseImuPacket.Malformed -> {
                replayDiag = replayDiag.copy(
                    dataOrigin = HardwareDataOrigin.RAW_REPLAY,
                    incomingPacketCount = replayDiag.incomingPacketCount + 1L,
                    invalidPacketCount = replayDiag.invalidPacketCount + 1L,
                    rejectedPacketCount = replayDiag.rejectedPacketCount + 1L,
                    lastPacketHex = decoded.rawHex,
                    lastReceivedTimestampMs = nowMs,
                    lastError = "Malformed packet (${decoded.characteristicUuid}): ${decoded.reason}",
                )
                _diagnostics.value = replayDiag
            }
            is DecodedPulseImuPacket.UnsupportedCharacteristic -> {
                replayDiag = replayDiag.copy(
                    dataOrigin = HardwareDataOrigin.RAW_REPLAY,
                    incomingPacketCount = replayDiag.incomingPacketCount + 1L,
                    invalidPacketCount = replayDiag.invalidPacketCount + 1L,
                    rejectedPacketCount = replayDiag.rejectedPacketCount + 1L,
                    lastPacketHex = decoded.rawHex,
                    lastReceivedTimestampMs = nowMs,
                    lastError = "Unsupported characteristic ${decoded.characteristicUuid}",
                )
                _diagnostics.value = replayDiag
            }
        }
    }

    suspend fun sendCommand(command: PulseImuCommand): DeviceOperationResult {
        val t = transport ?: return notConfiguredFailure()
        val currentGen = generationCounter.get()
        if (_connectionState.value.phase != DeviceConnectionState.CONNECTED) {
            return DeviceOperationResult.Failure(
                error = DeviceOperationError.INVALID_STATE,
                message = "Cannot send ${command.label}: device is not connected.",
            )
        }
        val controlUuid = protocolConfig.commandCharacteristicUuid
            ?: return notConfiguredFailure()

        return commandMutex.withLock {
            if (_connectionState.value.phase != DeviceConnectionState.CONNECTED ||
                generationCounter.get() != currentGen
            ) {
                return@withLock DeviceOperationResult.Failure(
                    error = DeviceOperationError.CANCELED,
                    message = "Command ${command.label} canceled due to connection change.",
                )
            }

            val now = timeProviderMs()
            val statusSeqAtIssue = statusObservationSeq.get()
            updateDiagnostics(force = true) {
                it.copy(
                    lastCommandStatus = CommandStatusSnapshot(
                        command = command,
                        state = CommandExecutionState.QUEUED,
                        detail = "Queued ${command.label} (0x%02X)".format(command.opcode),
                        timestampMs = now,
                    ),
                    calibrationPhase = if (command == PulseImuCommand.CAL) CalibrationPhase.CALIBRATING else it.calibrationPhase,
                    streamState = if (command == PulseImuCommand.CAL) ImuStreamState.CALIBRATING else it.streamState,
                    calibrationStatus = if (command == PulseImuCommand.CAL) {
                        "Calibrating gyro (keep device stationary ~1.5s)..."
                    } else {
                        it.calibrationStatus
                    },
                    isCalibrated = if (command == PulseImuCommand.CAL) false else it.isCalibrated,
                )
            }

            if (command == PulseImuCommand.RAW1 || command == PulseImuCommand.RAW0 || command == PulseImuCommand.CAL) {
                streamTracker.markModeTransition()
            }

            val expectation = PendingCommandExpectation(
                command = command,
                connectionGeneration = currentGen,
                statusSeqAtIssue = statusSeqAtIssue,
            )
            pendingCommand = expectation

            val writeAccepted = t.writeCommand(controlUuid, byteArrayOf(command.opcode))
            if (!writeAccepted) {
                if (pendingCommand === expectation) pendingCommand = null
                val failMsg = "GATT write failed for ${command.label}"
                updateDiagnostics(force = true) {
                    it.copy(
                        lastCommandStatus = CommandStatusSnapshot(
                            command = command,
                            state = CommandExecutionState.FAILED,
                            detail = failMsg,
                            timestampMs = timeProviderMs(),
                        ),
                        calibrationPhase = if (command == PulseImuCommand.CAL) CalibrationPhase.FAILED else it.calibrationPhase,
                        lastError = failMsg,
                    )
                }
                return@withLock DeviceOperationResult.Failure(
                    error = DeviceOperationError.UNKNOWN,
                    message = failMsg,
                )
            }

            updateDiagnostics(force = true) {
                it.copy(
                    lastCommandStatus = CommandStatusSnapshot(
                        command = command,
                        state = CommandExecutionState.GATT_WRITE_COMPLETED,
                        detail = "GATT write completed; awaiting status confirmation",
                        timestampMs = timeProviderMs(),
                    ),
                )
            }

            // If status arrived while write callback was in flight, re-evaluate it now
            _deviceStatus.value?.let { latest ->
                if (statusObservationSeq.get() > statusSeqAtIssue) {
                    evaluatePendingCommand(latest, isPostIssueStatus = true)
                }
            }

            val timeoutMs = if (command == PulseImuCommand.CAL) {
                CAL_CONFIRMATION_TIMEOUT_MS
            } else {
                COMMAND_CONFIRMATION_TIMEOUT_MS
            }
            val confirmed = withTimeoutOrNull(timeoutMs) {
                if (command != PulseImuCommand.CAL && !expectation.deferred.isCompleted) {
                    delay(150L)
                    if (!expectation.deferred.isCompleted &&
                        _connectionState.value.phase == DeviceConnectionState.CONNECTED &&
                        generationCounter.get() == currentGen
                    ) {
                        t.readCharacteristic(controlUuid)
                    }
                }
                expectation.deferred.await()
            }

            if (pendingCommand === expectation) {
                pendingCommand = null
            }

            if (generationCounter.get() != currentGen || _connectionState.value.phase != DeviceConnectionState.CONNECTED) {
                updateDiagnostics(force = true) {
                    it.copy(
                        lastCommandStatus = CommandStatusSnapshot(
                            command = command,
                            state = CommandExecutionState.FAILED,
                            detail = "${command.label} canceled on disconnect",
                            timestampMs = timeProviderMs(),
                        ),
                    )
                }
                return@withLock DeviceOperationResult.Failure(
                    error = DeviceOperationError.CANCELED,
                    message = "${command.label} canceled due to disconnection.",
                )
            }

            when (confirmed) {
                true -> {
                    if (command == PulseImuCommand.RST) {
                        streamTracker.confirmSequenceReset(currentGen)
                    }
                    captureWriter?.recordLifecycleEvent(
                        eventType = "command_confirmed",
                        detail = "${command.label} confirmed",
                        localMonotonicNs = monotonicTimeNs(),
                        connectionGeneration = currentGen,
                        streamEpoch = streamTracker.streamEpoch,
                    )
                    updateDiagnostics(force = true) {
                        it.copy(
                            lastCommandStatus = CommandStatusSnapshot(
                                command = command,
                                state = CommandExecutionState.CONFIRMED,
                                detail = "${command.label} confirmed by device status",
                                timestampMs = timeProviderMs(),
                            ),
                        )
                    }
                    DeviceOperationResult.Success
                }
                false -> {
                    val reason = if (command == PulseImuCommand.CAL) {
                        "Calibration rejected: motion detected during stationary window"
                    } else {
                        "Device status rejected ${command.label}"
                    }
                    updateDiagnostics(force = true) {
                        it.copy(
                            lastCommandStatus = CommandStatusSnapshot(
                                command = command,
                                state = CommandExecutionState.FAILED,
                                detail = reason,
                                timestampMs = timeProviderMs(),
                            ),
                            calibrationPhase = if (command == PulseImuCommand.CAL) CalibrationPhase.MOTION_REJECTED else it.calibrationPhase,
                            lastError = reason,
                        )
                    }
                    DeviceOperationResult.Failure(
                        error = DeviceOperationError.UNKNOWN,
                        message = reason,
                    )
                }
                null -> {
                    val timeoutMsg = "${command.label} status confirmation timed out after ${timeoutMs}ms"
                    updateDiagnostics(force = true) {
                        it.copy(
                            lastCommandStatus = CommandStatusSnapshot(
                                command = command,
                                state = CommandExecutionState.TIMED_OUT,
                                detail = timeoutMsg,
                                timestampMs = timeProviderMs(),
                            ),
                            calibrationPhase = if (command == PulseImuCommand.CAL) CalibrationPhase.TIMED_OUT else it.calibrationPhase,
                            lastError = timeoutMsg,
                        )
                    }
                    DeviceOperationResult.Failure(
                        error = DeviceOperationError.CONNECTION_TIMEOUT,
                        message = timeoutMsg,
                    )
                }
            }
        }
    }

    private fun notConfiguredFailure(): DeviceOperationResult.Failure {
        val msg = "Physical BLE hardware protocol is not configured yet. Use Device Simulation or continue manually."
        _connectionState.value = _connectionState.value.copy(
            phase = DeviceConnectionState.FAILED,
            failureReason = msg,
            lastError = DeviceOperationError.PROTOCOL_NOT_CONFIGURED,
            selectedDevice = null,
            batteryPercent = null,
        )
        updateDiagnostics(force = true) {
            it.copy(
                connectionState = DeviceConnectionState.FAILED,
                streamState = ImuStreamState.FAULT,
                protocolConfirmed = false,
                lastError = msg,
            )
        }
        return DeviceOperationResult.Failure(
            error = DeviceOperationError.PROTOCOL_NOT_CONFIGURED,
            message = msg,
        )
    }

    override suspend fun startScan(): DeviceOperationResult {
        val t = transport ?: return notConfiguredFailure()
        val readiness = t.checkAvailabilityAndPermissions()
        if (readiness is DeviceOperationResult.Failure) {
            _connectionState.value = _connectionState.value.copy(
                phase = DeviceConnectionState.FAILED,
                failureReason = readiness.message,
                lastError = readiness.error,
            )
            updateDiagnostics(force = true) {
                it.copy(
                    connectionState = DeviceConnectionState.FAILED,
                    streamState = ImuStreamState.FAULT,
                    lastError = readiness.message,
                )
            }
            return readiness
        }
        if (!protocolConfig.isProtocolConfirmed || !protocolConfig.hasValidUuids()) {
            return notConfiguredFailure()
        }
        _discoveredDevices.value = emptyList()
        _connectionState.value = _connectionState.value.copy(
            phase = DeviceConnectionState.SCANNING,
            hasSearched = true,
            failureReason = null,
            lastError = null,
        )
        updateDiagnostics(force = true) {
            it.copy(
                dataOrigin = liveDataOrigin,
                connectionState = DeviceConnectionState.SCANNING,
                streamState = ImuStreamState.SCANNING,
                protocolConfirmed = true,
                lastError = null,
            )
        }
        val result = t.startScan(protocolConfig)
        if (result is DeviceOperationResult.Failure) {
            _connectionState.value = _connectionState.value.copy(
                phase = DeviceConnectionState.FAILED,
                failureReason = result.message,
                lastError = result.error,
            )
            updateDiagnostics(force = true) {
                it.copy(
                    connectionState = DeviceConnectionState.FAILED,
                    streamState = ImuStreamState.FAULT,
                    lastError = result.message,
                )
            }
            return result
        }
        scanTimeoutJob?.cancel()
        scanTimeoutJob = scope.launch {
            delay(protocolConfig.scanTimeoutMs)
            if (_connectionState.value.phase == DeviceConnectionState.SCANNING) {
                t.stopScan()
                _connectionState.value = _connectionState.value.copy(
                    phase = DeviceConnectionState.DISCONNECTED,
                    hasSearched = true,
                )
                updateDiagnostics(force = true) {
                    it.copy(
                        connectionState = DeviceConnectionState.DISCONNECTED,
                        streamState = ImuStreamState.DISCONNECTED,
                    )
                }
            }
        }
        return DeviceOperationResult.Success
    }

    override suspend fun stopScan(): DeviceOperationResult {
        scanTimeoutJob?.cancel()
        transport?.stopScan()
        if (_connectionState.value.phase == DeviceConnectionState.SCANNING) {
            _connectionState.value = _connectionState.value.copy(phase = DeviceConnectionState.DISCONNECTED)
            updateDiagnostics(force = true) {
                it.copy(
                    connectionState = DeviceConnectionState.DISCONNECTED,
                    streamState = ImuStreamState.DISCONNECTED,
                )
            }
        }
        return DeviceOperationResult.Success
    }

    override suspend fun connect(deviceId: String): DeviceOperationResult {
        val t = transport ?: return notConfiguredFailure()
        val readiness = t.checkAvailabilityAndPermissions()
        if (readiness is DeviceOperationResult.Failure) {
            _connectionState.value = _connectionState.value.copy(
                phase = DeviceConnectionState.FAILED,
                failureReason = readiness.message,
                lastError = readiness.error,
            )
            updateDiagnostics(force = true) {
                it.copy(
                    connectionState = DeviceConnectionState.FAILED,
                    streamState = ImuStreamState.FAULT,
                    lastError = readiness.message,
                )
            }
            return readiness
        }
        if (!protocolConfig.isProtocolConfirmed || !protocolConfig.hasValidUuids()) {
            return notConfiguredFailure()
        }

        // Atomic new connection generation boundary
        scanTimeoutJob?.cancel()
        freshnessWatchdogJob?.cancel()
        cancelPendingCommand()
        drainNotificationQueue()
        activeTransportToken = null
        val newGen = generationCounter.incrementAndGet()
        streamTracker.onNewConnectionGeneration(newGen)

        lastConnectedDeviceId = deviceId
        controlStatusSubscribed = false
        imuDataSubscribed = false
        initialStatusValidated = false
        imuHealthy = false
        _deviceStatus.value = null
        recentSamplesBuffer.clear()
        intervalWindowUs.clear()
        firstPacketMonotonicNs = null
        firstAcceptedSampleMonotonicNs = null
        lastAcceptedSampleMonotonicNs = 0L
        lastAcceptedDeviceTimestampUs = null

        val selected = _discoveredDevices.value.firstOrNull { it.id == deviceId } ?: DeviceDescriptor(
            id = deviceId,
            name = if (isSimulatedProvider && deviceId == "sim_pulse_001") "PULSE-001" else BleProtocolConfig.PULSE_IMU_DEVICE_NAME,
            profileLabel = if (isSimulatedProvider) "Simulated BLE IMU" else "BLE GATT",
            signalLabel = "Connecting",
            providerType = providerType,
            isSimulated = isSimulatedProvider,
            capabilities = defaultBleCapabilities(protocolConfig.protocolFamily),
        )
        _connectionState.value = _connectionState.value.copy(
            phase = DeviceConnectionState.CONNECTING,
            selectedDevice = selected,
            connectionGeneration = newGen,
            isCalibrated = false,
            failureReason = null,
            lastError = null,
        )
        updateDiagnostics(force = true) {
            it.copy(
                dataOrigin = liveDataOrigin,
                connectionState = DeviceConnectionState.CONNECTING,
                streamState = ImuStreamState.CONNECTING,
                deviceName = selected.name,
                deviceAddress = selected.id,
                requestedMtu = protocolConfig.requestedMtu,
                negotiatedMtu = null,
                controlStatusSubscribed = false,
                imuDataSubscribed = false,
                initialStatusValidated = false,
                imuHealthy = false,
                isCalibrated = false,
                calibrationPhase = CalibrationPhase.UNKNOWN,
                calibrationStatus = "Connecting GATT...",
                discoveredServiceUuid = null,
                serviceDiscoveryStatus = "Connecting GATT...",
                notificationSubscriptionStatus = "Pending",
                latestDeviceStatus = null,
                latestImuSample = null,
                recentImuSamples = emptyList(),
                lastError = null,
            )
        }
        val result = t.connect(deviceId, protocolConfig)
        if (result is DeviceOperationResult.Failure) {
            _connectionState.value = _connectionState.value.copy(
                phase = DeviceConnectionState.FAILED,
                failureReason = result.message,
                lastError = result.error,
            )
            updateDiagnostics(force = true) {
                it.copy(
                    connectionState = DeviceConnectionState.FAILED,
                    streamState = ImuStreamState.FAULT,
                    lastError = result.message,
                )
            }
            return result
        }
        connectTimeoutJob?.cancel()
        connectTimeoutJob = scope.launch {
            delay(protocolConfig.connectTimeoutMs)
            if (_connectionState.value.phase == DeviceConnectionState.CONNECTING &&
                generationCounter.get() == newGen
            ) {
                t.disconnect()
                val msg = "BLE connection timed out after ${protocolConfig.connectTimeoutMs} ms"
                _connectionState.value = _connectionState.value.copy(
                    phase = DeviceConnectionState.FAILED,
                    failureReason = msg,
                    lastError = DeviceOperationError.CONNECTION_TIMEOUT,
                )
                updateDiagnostics(force = true) {
                    it.copy(
                        connectionState = DeviceConnectionState.FAILED,
                        streamState = ImuStreamState.FAULT,
                        lastError = msg,
                    )
                }
            }
        }
        return DeviceOperationResult.Success
    }

    override suspend fun cancelConnection(): DeviceOperationResult {
        connectTimeoutJob?.cancel()
        freshnessWatchdogJob?.cancel()
        cancelPendingCommand()
        drainNotificationQueue()
        transport?.disconnect()
        controlStatusSubscribed = false
        imuDataSubscribed = false
        initialStatusValidated = false
        imuHealthy = false
        _connectionState.value = _connectionState.value.copy(
            phase = DeviceConnectionState.DISCONNECTED,
            selectedDevice = null,
            isCalibrated = false,
        )
        updateDiagnostics(force = true) {
            it.copy(
                connectionState = DeviceConnectionState.DISCONNECTED,
                streamState = ImuStreamState.DISCONNECTED,
                serviceDiscoveryStatus = "Canceled",
                controlStatusSubscribed = false,
                imuDataSubscribed = false,
                initialStatusValidated = false,
                imuHealthy = false,
                isCalibrated = false,
            )
        }
        return DeviceOperationResult.Success
    }

    override suspend fun disconnect(): DeviceOperationResult {
        scanTimeoutJob?.cancel()
        connectTimeoutJob?.cancel()
        transport?.disconnect()
        resetToDisconnected()
        return DeviceOperationResult.Success
    }

    override suspend fun reconnect(): DeviceOperationResult {
        val targetId = lastConnectedDeviceId ?: _connectionState.value.selectedDevice?.id
        return if (targetId != null && protocolConfig.isProtocolConfirmed) {
            connect(targetId)
        } else {
            notConfiguredFailure()
        }
    }

    override fun resetToDisconnected() {
        scanTimeoutJob?.cancel()
        connectTimeoutJob?.cancel()
        freshnessWatchdogJob?.cancel()
        cancelPendingCommand()
        drainNotificationQueue()
        transport?.close()
        controlStatusSubscribed = false
        imuDataSubscribed = false
        initialStatusValidated = false
        imuHealthy = false
        lastLegacySequenceNumber = null
        seenLegacySequenceNumbers.clear()
        recentSamplesBuffer.clear()
        intervalWindowUs.clear()
        _deviceStatus.value = null
        _discoveredDevices.value = emptyList()
        _connectionState.value = DeviceLinkState(
            phase = DeviceConnectionState.DISCONNECTED,
            providerType = providerType,
            isTelemetrySimulated = isSimulatedProvider,
        )
        updateDiagnostics(force = true) {
            it.copy(
                connectionState = DeviceConnectionState.DISCONNECTED,
                streamState = ImuStreamState.DISCONNECTED,
                serviceDiscoveryStatus = "Disconnected",
                notificationSubscriptionStatus = "Not subscribed",
                controlStatusSubscribed = false,
                imuDataSubscribed = false,
                initialStatusValidated = false,
                imuHealthy = false,
                isCalibrated = false,
                calibrationPhase = CalibrationPhase.UNKNOWN,
                calibrationStatus = "Disconnected",
                discoveredServiceUuid = null,
                latestDeviceStatus = null,
                recentImuSamples = emptyList(),
            )
        }
    }

    private fun cancelPendingCommand() {
        pendingCommand?.let {
            it.deferred.complete(false)
            pendingCommand = null
        }
    }

    private fun drainNotificationQueue() {
        while (notificationQueue.tryReceive().isSuccess) {
            // Discard stale payloads from previous connection
        }
    }

    private fun startFreshnessWatchdog(connectionGen: Long) {
        freshnessWatchdogJob?.cancel()
        freshnessWatchdogJob = scope.launch {
            while (_connectionState.value.phase == DeviceConnectionState.CONNECTED &&
                generationCounter.get() == connectionGen
            ) {
                delay(FRESHNESS_CHECK_INTERVAL_MS)
                if (_connectionState.value.phase != DeviceConnectionState.CONNECTED ||
                    generationCounter.get() != connectionGen
                ) {
                    break
                }
                val currentState = internalDiag.streamState
                val lastSampleNs = lastAcceptedSampleMonotonicNs
                if (currentState == ImuStreamState.STREAMING && lastSampleNs > 0L) {
                    val elapsedNs = monotonicTimeNs() - lastSampleNs
                    if (elapsedNs > STREAM_FRESHNESS_TIMEOUT_NS) {
                        updateDiagnostics(force = true) { cur ->
                            if (cur.streamState == ImuStreamState.STREAMING) {
                                cur.copy(streamState = ImuStreamState.STALLED)
                            } else {
                                cur
                            }
                        }
                    }
                }
            }
        }
    }

    private val measurementLossGenCounter = AtomicLong(0L)
    @Volatile
    private var pendingMeasurementLoss: Boolean = false

    private fun isTokenValidForCurrentSession(eventToken: Long): Boolean {
        if (eventToken == 0L) return allowZeroTokenCompatibility
        val current = activeTransportToken
        return current != null && current == eventToken
    }

    private fun emitAuthoritativeDiscontinuity(disc: ImuDiscontinuityEvent) {
        _discontinuities.tryEmit(disc)
        if (!_measurementInputs.tryEmit(ImuMeasurementInput.Discontinuity(disc))) {
            pendingMeasurementLoss = true
            measurementLossGenCounter.incrementAndGet()
            consumerOverflowCounter.incrementAndGet()
            streamTracker.markExternalDiscontinuity()
        }
    }

    private fun handleTransportEvent(event: BleTransportEvent) {
        val currentGen = generationCounter.get()
        when (event) {
            is BleTransportEvent.DeviceDiscovered -> {
                val existing = _discoveredDevices.value
                if (existing.none { it.id == event.device.id }) {
                    _discoveredDevices.value = existing + event.device
                }
            }
            is BleTransportEvent.GattConnected -> {
                if (event.connectionToken != 0L) {
                    val isConnecting = _connectionState.value.phase == DeviceConnectionState.CONNECTING
                    if (activeTransportToken == null) {
                        if (!isConnecting) return
                        activeTransportToken = event.connectionToken
                    } else if (activeTransportToken != event.connectionToken) {
                        return
                    }
                } else if (!allowZeroTokenCompatibility) {
                    return
                }
                captureWriter?.recordLifecycleEvent(
                    eventType = "gatt_connected",
                    detail = event.deviceName ?: event.deviceId,
                    localMonotonicNs = monotonicTimeNs(),
                    connectionGeneration = currentGen,
                    streamEpoch = streamTracker.streamEpoch,
                )
                updateDiagnostics(force = true) {
                    it.copy(
                        deviceName = event.deviceName ?: it.deviceName,
                        deviceAddress = event.deviceId,
                        serviceDiscoveryStatus = "Negotiating MTU (${protocolConfig.requestedMtu})...",
                    )
                }
            }
            is BleTransportEvent.MtuNegotiated -> {
                if (!isTokenValidForCurrentSession(event.connectionToken)) return
                updateDiagnostics(force = true) {
                    it.copy(
                        negotiatedMtu = event.mtu,
                        serviceDiscoveryStatus = "MTU ${event.mtu} (${event.maxPayloadBytes}B payload) — Discovering services...",
                    )
                }
            }
            is BleTransportEvent.ServicesDiscovered -> {
                if (!isTokenValidForCurrentSession(event.connectionToken)) return
                val targetSvc = protocolConfig.serviceUuid
                val matched = event.serviceUuids.firstOrNull { it.equals(targetSvc, ignoreCase = true) }
                updateDiagnostics(force = true) {
                    it.copy(
                        discoveredServiceUuid = matched,
                        serviceDiscoveryStatus = if (matched != null) {
                            "Service $matched discovered"
                        } else {
                            "Discovered ${event.serviceUuids.size} service(s) (PULSE service missing)"
                        },
                        notificationSubscriptionStatus = "Subscribing...",
                    )
                }
            }
            is BleTransportEvent.NotificationsSubscribed -> {
                if (!isTokenValidForCurrentSession(event.connectionToken)) return
                onCharacteristicSubscribed(event.characteristicUuid)
            }
            is BleTransportEvent.CharacteristicRead -> {
                if (!isTokenValidForCurrentSession(event.connectionToken)) return
                enqueueNotification(event.characteristicUuid, event.payload)
            }
            is BleTransportEvent.CommandWriteCompleted -> {
                if (!isTokenValidForCurrentSession(event.connectionToken)) return
                if (!event.success) {
                    updateDiagnostics(force = true) {
                        it.copy(lastError = "Command write failed (GATT status=${event.status})")
                    }
                }
            }
            is BleTransportEvent.NotificationReceived -> {
                if (!isTokenValidForCurrentSession(event.connectionToken)) return
                enqueueNotification(event.characteristicUuid, event.payload)
            }
            is BleTransportEvent.TransportOverflow -> {
                if (!isTokenValidForCurrentSession(event.connectionToken)) return
                queueOverflowCounter.addAndGet(event.droppedNotifications)
                streamTracker.markExternalDiscontinuity()
                val disc = ImuDiscontinuityEvent(
                    connectionGeneration = currentGen,
                    streamEpoch = streamTracker.streamEpoch,
                    reason = "Transport notification overflow (${event.droppedNotifications})",
                )
                emitAuthoritativeDiscontinuity(disc)
                updateDiagnostics(force = true) {
                    it.copy(androidQueueOverflowCount = queueOverflowCounter.get())
                }
            }
            is BleTransportEvent.Disconnected -> {
                if (!isTokenValidForCurrentSession(event.connectionToken)) return
                activeTransportToken = null
                val disc = ImuDiscontinuityEvent(
                    connectionGeneration = currentGen,
                    streamEpoch = streamTracker.streamEpoch,
                    reason = if (event.unexpected) "Unexpected BLE disconnect (${event.status})" else "BLE disconnected",
                )
                emitAuthoritativeDiscontinuity(disc)
                connectTimeoutJob?.cancel()
                freshnessWatchdogJob?.cancel()
                cancelPendingCommand()
                drainNotificationQueue()
                controlStatusSubscribed = false
                imuDataSubscribed = false
                initialStatusValidated = false
                imuHealthy = false
                val nextPhase = if (event.unexpected) {
                    DeviceConnectionState.CONNECTION_LOST
                } else {
                    DeviceConnectionState.DISCONNECTED
                }
                captureWriter?.recordLifecycleEvent(
                    eventType = "disconnected",
                    detail = "status=${event.status}, unexpected=${event.unexpected}",
                    localMonotonicNs = monotonicTimeNs(),
                    connectionGeneration = currentGen,
                    streamEpoch = streamTracker.streamEpoch,
                )
                _connectionState.value = _connectionState.value.copy(
                    phase = nextPhase,
                    isCalibrated = false,
                    failureReason = if (event.unexpected) "BLE connection lost (status=${event.status})" else null,
                )
                updateDiagnostics(force = true) {
                    it.copy(
                        connectionState = nextPhase,
                        streamState = if (event.unexpected) ImuStreamState.FAULT else ImuStreamState.DISCONNECTED,
                        controlStatusSubscribed = false,
                        imuDataSubscribed = false,
                        initialStatusValidated = false,
                        imuHealthy = false,
                        isCalibrated = false,
                        notificationSubscriptionStatus = "Unsubscribed",
                        lastError = if (event.unexpected) "Unexpected disconnect (GATT status=${event.status})" else null,
                    )
                }
            }
            is BleTransportEvent.Error -> {
                connectTimeoutJob?.cancel()
                freshnessWatchdogJob?.cancel()
                cancelPendingCommand()
                drainNotificationQueue()
                controlStatusSubscribed = false
                imuDataSubscribed = false
                initialStatusValidated = false
                imuHealthy = false
                _connectionState.value = _connectionState.value.copy(
                    phase = DeviceConnectionState.FAILED,
                    isCalibrated = false,
                    failureReason = event.message,
                    lastError = event.error,
                )
                updateDiagnostics(force = true) {
                    it.copy(
                        connectionState = DeviceConnectionState.FAILED,
                        streamState = ImuStreamState.FAULT,
                        controlStatusSubscribed = false,
                        imuDataSubscribed = false,
                        initialStatusValidated = false,
                        imuHealthy = false,
                        isCalibrated = false,
                        lastError = event.message,
                    )
                }
            }
        }
    }

    private fun onCharacteristicSubscribed(characteristicUuid: String) {
        val isPulseImu = protocolConfig.protocolFamily == BleProtocolFamily.PULSE_IMU_V1
        if (isPulseImu) {
            if (characteristicUuid.equals(protocolConfig.commandCharacteristicUuid, ignoreCase = true)) {
                controlStatusSubscribed = true
            }
            if (characteristicUuid.equals(protocolConfig.telemetryCharacteristicUuid, ignoreCase = true)) {
                imuDataSubscribed = true
            }
            val bothReady = controlStatusSubscribed && imuDataSubscribed
            updateDiagnostics(force = true) {
                it.copy(
                    controlStatusSubscribed = controlStatusSubscribed,
                    imuDataSubscribed = imuDataSubscribed,
                    notificationSubscriptionStatus = "Ctrl=${if (controlStatusSubscribed) "OK" else "Pending"} | IMU=${if (imuDataSubscribed) "OK" else "Pending"}",
                )
            }
            if (!bothReady) return
        }

        connectTimeoutJob?.cancel()
        val gen = generationCounter.get().let { if (it == 0L) generationCounter.incrementAndGet() else it }
        streamTracker.onNewConnectionGeneration(gen)
        lastLegacySequenceNumber = null
        seenLegacySequenceNumbers.clear()
        val caps = defaultBleCapabilities(protocolConfig.protocolFamily)
        val calibrated = if (isPulseImu) {
            false
        } else {
            protocolConfig.isProtocolConfirmed && protocolConfig.isSensorCalibrated
        }
        val currentDevice = _connectionState.value.selectedDevice?.copy(capabilities = caps)
        _connectionState.value = _connectionState.value.copy(
            phase = DeviceConnectionState.CONNECTED,
            selectedDevice = currentDevice,
            connectionGeneration = gen,
            capabilities = caps,
            isCalibrated = calibrated,
            failureReason = null,
            lastError = null,
        )
        updateDiagnostics(force = true) {
            it.copy(
                dataOrigin = liveDataOrigin,
                connectionState = DeviceConnectionState.CONNECTED,
                streamState = if (isPulseImu) ImuStreamState.INITIAL_STATUS_PENDING else ImuStreamState.SUBSCRIBED,
                isCalibrated = calibrated,
                calibrationPhase = if (calibrated) CalibrationPhase.CALIBRATED else CalibrationPhase.UNCALIBRATED,
                calibrationStatus = if (isPulseImu) {
                    "Subscribed — awaiting initial device status validation"
                } else if (calibrated) {
                    "Hardware calibration confirmed"
                } else {
                    "Uncalibrated — automatic rep detection gated in GENUINE mode"
                },
                lastError = null,
            )
        }
        if (isPulseImu) {
            startFreshnessWatchdog(gen)
        }
    }

    private fun enqueueNotification(
        characteristicUuid: String,
        payload: ByteArray,
    ) {
        val gen = generationCounter.get()
        val result = notificationQueue.trySend(
            QueuedNotification(
                connectionGeneration = gen,
                characteristicUuid = characteristicUuid,
                payload = payload,
                receivedAtMs = timeProviderMs(),
                receivedMonotonicNs = monotonicTimeNs(),
            ),
        )
        if (!result.isSuccess) {
            queueOverflowCounter.incrementAndGet()
            streamTracker.markExternalDiscontinuity()
        }
    }

    private fun processQueuedNotification(item: QueuedNotification) {
        // Reject stale payloads from earlier connections or when disconnected/lost/failed
        val phase = _connectionState.value.phase
        if (item.connectionGeneration != generationCounter.get() ||
            phase == DeviceConnectionState.DISCONNECTED ||
            phase == DeviceConnectionState.CONNECTION_LOST ||
            phase == DeviceConnectionState.FAILED
        ) {
            return
        }

        if (protocolConfig.protocolFamily == BleProtocolFamily.PULSE_IMU_V1) {
            processPulseImuPayload(item)
        } else {
            processLegacyPayload(item.payload, liveDataOrigin, emitEvents = true, nowMs = item.receivedAtMs)
        }
    }

    private fun processPulseImuPayload(item: QueuedNotification) {
        val nowMs = item.receivedAtMs
        val nowNs = item.receivedMonotonicNs
        if (firstPacketMonotonicNs == null) firstPacketMonotonicNs = nowNs

        val pktElapsedSec = ((nowNs - (firstPacketMonotonicNs ?: nowNs)).coerceAtLeast(1_000_000_000L)) / 1_000_000_000.0
        val newIncoming = internalDiag.incomingPacketCount + 1L
        val pktRate = newIncoming / pktElapsedSec

        when (val decoded = pulseImuDecoder.decode(item.characteristicUuid, item.payload)) {
            is DecodedPulseImuPacket.ImuData -> {
                val track = streamTracker.trackPacket(decoded)
                captureWriter?.recordPacketEvent(
                    characteristicUuid = item.characteristicUuid,
                    rawHex = decoded.rawHex,
                    localMonotonicNs = nowNs,
                    connectionGeneration = track.connectionGeneration,
                    streamEpoch = track.streamEpoch,
                    sequenceNumber = decoded.sequenceNumber,
                    accepted = track.accepted,
                    rejectionReason = track.rejectionReason,
                    sampleCount = decoded.sampleCount,
                )

                if (!track.accepted) {
                    if (track.discontinuityBefore) {
                        val disc = ImuDiscontinuityEvent(
                            connectionGeneration = track.connectionGeneration,
                            streamEpoch = track.streamEpoch,
                            reason = track.rejectionReason ?: "Rejected packet",
                        )
                        emitAuthoritativeDiscontinuity(disc)
                    }
                    updateDiagnostics(force = false) { cur ->
                        cur.copy(
                            dataOrigin = liveDataOrigin,
                            incomingPacketCount = newIncoming,
                            decodedSampleCount = cur.decodedSampleCount + decoded.sampleCount,
                            rejectedPacketCount = cur.rejectedPacketCount + 1L,
                            duplicatePacketCount = cur.duplicatePacketCount + if (track.isDuplicate) 1L else 0L,
                            outOfOrderPacketCount = cur.outOfOrderPacketCount + if (track.isOutOfOrder) 1L else 0L,
                            invalidTimestampPacketCount = cur.invalidTimestampPacketCount + if (track.isInvalidTimestamp) 1L else 0L,
                            androidQueueOverflowCount = queueOverflowCounter.get(),
                            packetsPerSecond = pktRate,
                            lastPacketHex = decoded.rawHex,
                            lastReceivedTimestampMs = nowMs,
                        lastSampleReceivedTimestampMs = nowMs,
                            lastError = track.rejectionReason ?: cur.lastError,
                        )
                    }
                    return
                }

                // Packet accepted: emit samples, update intervals & accepted sample rate
                if (track.discontinuityBefore) {
                    val disc = ImuDiscontinuityEvent(
                        connectionGeneration = track.connectionGeneration,
                        streamEpoch = track.streamEpoch,
                        reason = if (track.missingPacketGap > 0L) "Packet gap (${track.missingPacketGap})" else "Stream epoch/continuity reset",
                        missingPackets = track.missingPacketGap,
                    )
                    emitAuthoritativeDiscontinuity(disc)
                }

                val rawMode = _deviceStatus.value?.rawMode ?: !decoded.gyroCalApplied
                val domainSamples = decoded.toDomainSamples(
                    connectionGeneration = track.connectionGeneration,
                    streamEpoch = track.streamEpoch,
                    unwrappedTimestampsUs = track.unwrappedTimestampsUs,
                    rawMode = rawMode,
                    conservativeTransition = track.conservativeTransition,
                    origin = liveDataOrigin,
                    discontinuityBefore = track.discontinuityBefore,
                )

                domainSamples.forEach { rawSample ->
                    val needsLossReset = pendingMeasurementLoss
                    val sample = if (needsLossReset && !rawSample.discontinuityBefore) {
                        rawSample.copy(discontinuityBefore = true)
                    } else {
                        rawSample
                    }
                    val prevTs = lastAcceptedDeviceTimestampUs
                    if (!sample.discontinuityBefore && prevTs != null && sample.unwrappedTimestampUs > prevTs) {
                        val deltaUs = sample.unwrappedTimestampUs - prevTs
                        if (intervalWindowUs.size >= INTERVAL_WINDOW_SIZE) intervalWindowUs.removeFirst()
                        intervalWindowUs.addLast(deltaUs)
                    }
                    lastAcceptedDeviceTimestampUs = sample.unwrappedTimestampUs

                    // Optional diagnostic sample stream overflow does NOT invalidate authoritative measurement stream
                    _imuSamples.tryEmit(sample)

                    if (needsLossReset) {
                        val lossDisc = ImuDiscontinuityEvent(
                            connectionGeneration = sample.connectionGeneration,
                            streamEpoch = sample.streamEpoch,
                            reason = "Measurement buffer overflow (lossGen=${measurementLossGenCounter.get()})",
                        )
                        if (!_measurementInputs.tryEmit(ImuMeasurementInput.Discontinuity(lossDisc))) {
                            measurementLossGenCounter.incrementAndGet()
                            consumerOverflowCounter.incrementAndGet()
                            streamTracker.markExternalDiscontinuity()
                            return@forEach
                        }
                    }

                    if (!_measurementInputs.tryEmit(ImuMeasurementInput.Sample(sample))) {
                        pendingMeasurementLoss = true
                        measurementLossGenCounter.incrementAndGet()
                        consumerOverflowCounter.incrementAndGet()
                        streamTracker.markExternalDiscontinuity()
                    } else {
                        pendingMeasurementLoss = false
                    }
                    captureWriter?.recordSample(sample, nowNs, accepted = true)
                    if (recentSamplesBuffer.size >= RECENT_SAMPLES_PREVIEW_LIMIT) {
                        recentSamplesBuffer.removeFirst()
                    }
                    recentSamplesBuffer.addLast(sample)
                }

                if (firstAcceptedSampleMonotonicNs == null) firstAcceptedSampleMonotonicNs = nowNs
                lastAcceptedSampleMonotonicNs = nowNs
                val newAcceptedSamples = internalDiag.acceptedSampleCount + domainSamples.size
                val sampleElapsedSec = ((nowNs - (firstAcceptedSampleMonotonicNs ?: nowNs)).coerceAtLeast(1_000_000_000L)) / 1_000_000_000.0
                val acceptedSampleHz = newAcceptedSamples / sampleElapsedSec
                val lastSample = domainSamples.last()
                val (meanMs, p99Ms) = computeIntervalStatsMs()
                val captureStats = captureWriter?.currentStats()

                val nextStreamState = when {
                    decoded.calibrating -> ImuStreamState.CALIBRATING
                    !imuHealthy && initialStatusValidated -> ImuStreamState.FAULT
                    else -> ImuStreamState.STREAMING
                }

                val isFirstSample = internalDiag.latestImuSample == null
                updateDiagnostics(force = isFirstSample || track.missingPacketGap > 0L) { cur ->
                    cur.copy(
                        dataOrigin = liveDataOrigin,
                        streamState = nextStreamState,
                        incomingPacketCount = newIncoming,
                        decodedSampleCount = cur.decodedSampleCount + decoded.sampleCount,
                        acceptedSampleCount = newAcceptedSamples,
                        droppedPacketCount = cur.droppedPacketCount + track.missingPacketGap,
                        androidQueueOverflowCount = queueOverflowCounter.get(),
                        imuSampleConsumerDroppedCount = consumerOverflowCounter.get(),
                        packetsPerSecond = pktRate,
                        androidObservedSampleRateHz = acceptedSampleHz,
                        meanSampleIntervalMs = meanMs,
                        p99SampleIntervalMs = p99Ms,
                        latestSequenceNumber = decoded.sequenceNumber,
                        latestSensorTimestampUs = lastSample.unwrappedTimestampUs,
                        latestPacketSizeBytes = decoded.payloadBytes,
                        latestSamplesPerPacket = decoded.sampleCount,
                        latestImuSample = lastSample,
                        recentImuSamples = recentSamplesBuffer.toList(),
                        lastPacketHex = decoded.rawHex,
                        lastRawSensorSummary = "ax=${lastSample.rawAx}, ay=${lastSample.rawAy}, az=${lastSample.rawAz} | gx=${lastSample.rawGx}, gy=${lastSample.rawGy}, gz=${lastSample.rawGz}",
                        lastDecodedValuesSummary = "a=(${"%.2f".format(lastSample.accelXMps2)}, ${"%.2f".format(lastSample.accelYMps2)}, ${"%.2f".format(lastSample.accelZMps2)}) m/s² | g=(${"%.1f".format(lastSample.gyroXDps)}, ${"%.1f".format(lastSample.gyroYDps)}, ${"%.1f".format(lastSample.gyroZDps)}) °/s",
                        lastReceivedTimestampMs = nowMs,
                        lastSampleReceivedTimestampMs = nowMs,
                        capturedPacketCount = captureStats?.capturedPacketCount ?: cur.capturedPacketCount,
                        capturedSampleCount = captureStats?.capturedSampleCount ?: cur.capturedSampleCount,
                        captureElapsedMs = captureStats?.elapsedMs ?: cur.captureElapsedMs,
                        captureErrorCount = captureStats?.writeErrorCount ?: cur.captureErrorCount,
                        captureOverflowCount = captureStats?.overflowCount ?: cur.captureOverflowCount,
                    )
                }
            }

            is DecodedPulseImuPacket.ControlStatus -> {
                val status = decoded.status
                val seqObs = statusObservationSeq.incrementAndGet()
                val rebooted = streamTracker.onStatusObserved(status.uptimeMs)
                initialStatusValidated = true
                imuHealthy = status.imuOk
                _deviceStatus.value = status

                captureWriter?.recordPacketEvent(
                    characteristicUuid = item.characteristicUuid,
                    rawHex = decoded.rawHex,
                    localMonotonicNs = nowNs,
                    connectionGeneration = item.connectionGeneration,
                    streamEpoch = streamTracker.streamEpoch,
                    sequenceNumber = null,
                    accepted = true,
                    rejectionReason = null,
                    sampleCount = 0,
                )
                captureWriter?.recordLifecycleEvent(
                    eventType = "status",
                    detail = "imuOk=${status.imuOk}, gyroCal=${status.gyroCal}, cal=${status.calibrating}, err=${status.calMotionErr}, stream=${status.streaming}, raw=${status.rawMode}, rate=${status.actualRateHz}, uptime=${status.uptimeMs}",
                    localMonotonicNs = nowNs,
                    connectionGeneration = item.connectionGeneration,
                    streamEpoch = streamTracker.streamEpoch,
                )

                val calPhase = resolveCalibrationPhase(status, internalDiag.calibrationPhase)
                val streamState = when {
                    !status.imuOk -> ImuStreamState.FAULT
                    status.calibrating -> ImuStreamState.CALIBRATING
                    status.streaming && internalDiag.streamState == ImuStreamState.STALLED -> ImuStreamState.STALLED
                    status.streaming -> ImuStreamState.STREAMING
                    else -> ImuStreamState.PAUSED
                }
                val isCalibrated = status.gyroCal && !status.rawMode && !status.calMotionErr && !status.calibrating
                if (_connectionState.value.phase == DeviceConnectionState.CONNECTED) {
                    _connectionState.value = _connectionState.value.copy(isCalibrated = isCalibrated)
                }

                updateDiagnostics(force = true) { cur ->
                    cur.copy(
                        dataOrigin = liveDataOrigin,
                        incomingPacketCount = newIncoming,
                        androidQueueOverflowCount = queueOverflowCounter.get(),
                        packetsPerSecond = pktRate,
                        negotiatedMtu = status.negotiatedMtu.takeIf { it > 0 } ?: cur.negotiatedMtu,
                        initialStatusValidated = true,
                        imuHealthy = status.imuOk,
                        latestDeviceStatus = status,
                        firmwareDroppedPackets = status.droppedPacketsFirmware,
                        streamState = streamState,
                        calibrationPhase = calPhase,
                        isCalibrated = isCalibrated,
                        calibrationStatus = when (calPhase) {
                            CalibrationPhase.CALIBRATING -> "Calibrating gyro (stationary 1.5s)..."
                            CalibrationPhase.MOTION_REJECTED -> "Calibration rejected (motion detected)"
                            CalibrationPhase.TIMED_OUT -> "Calibration timed out"
                            CalibrationPhase.FAILED -> "Calibration failed"
                            CalibrationPhase.CALIBRATED -> if (status.rawMode) "Gyro calibrated (RAW1 uncompensated mode)" else "Gyro calibrated (RAW0 compensated)"
                            CalibrationPhase.UNCALIBRATED, CalibrationPhase.UNKNOWN -> "Uncalibrated"
                        },
                        lastPacketHex = decoded.rawHex,
                        lastDecodedValuesSummary = "Status: WHO_AM_I=0x%02X | rate=%.1fHz | MTU=%d | uptime=%dms%s".format(
                            status.whoAmI,
                            status.actualRateHz,
                            status.negotiatedMtu,
                            status.uptimeMs,
                            if (rebooted) " [REBOOT]" else "",
                        ),
                        lastReceivedTimestampMs = nowMs,
                        lastError = if (!status.imuOk) "IMU fault reported in status (I2C errors=${status.i2cErrorCount})" else cur.lastError,
                    )
                }

                val pending = pendingCommand
                if (pending != null && pending.connectionGeneration == item.connectionGeneration) {
                    evaluatePendingCommand(status, isPostIssueStatus = seqObs > pending.statusSeqAtIssue)
                }
            }

            is DecodedPulseImuPacket.UnsupportedCharacteristic -> {
                updateDiagnostics(force = true) { cur ->
                    cur.copy(
                        dataOrigin = liveDataOrigin,
                        incomingPacketCount = newIncoming,
                        invalidPacketCount = cur.invalidPacketCount + 1L,
                        rejectedPacketCount = cur.rejectedPacketCount + 1L,
                        androidQueueOverflowCount = queueOverflowCounter.get(),
                        lastPacketHex = decoded.rawHex,
                        lastReceivedTimestampMs = nowMs,
                        lastError = "Unsupported characteristic ${decoded.characteristicUuid}",
                    )
                }
            }

            is DecodedPulseImuPacket.Malformed -> {
                captureWriter?.recordPacketEvent(
                    characteristicUuid = item.characteristicUuid,
                    rawHex = decoded.rawHex,
                    localMonotonicNs = nowNs,
                    connectionGeneration = item.connectionGeneration,
                    streamEpoch = streamTracker.streamEpoch,
                    sequenceNumber = null,
                    accepted = false,
                    rejectionReason = decoded.reason,
                    sampleCount = 0,
                )
                updateDiagnostics(force = true) { cur ->
                    cur.copy(
                        dataOrigin = liveDataOrigin,
                        incomingPacketCount = newIncoming,
                        invalidPacketCount = cur.invalidPacketCount + 1L,
                        rejectedPacketCount = cur.rejectedPacketCount + 1L,
                        androidQueueOverflowCount = queueOverflowCounter.get(),
                        lastPacketHex = decoded.rawHex,
                        lastReceivedTimestampMs = nowMs,
                        lastSampleReceivedTimestampMs = nowMs,
                        lastError = "Malformed packet (${decoded.characteristicUuid}): ${decoded.reason}",
                    )
                }
            }
        }
    }

    private fun evaluatePendingCommand(status: ImuDeviceStatus, isPostIssueStatus: Boolean) {
        val pending = pendingCommand ?: return
        if (!isPostIssueStatus) return
        when (pending.command) {
            PulseImuCommand.CAL -> {
                if (status.calMotionErr) {
                    pending.deferred.complete(false)
                } else if (status.calibrating) {
                    pendingCommand = pending.copy(sawCalibratingInProgress = true)
                } else if (pending.sawCalibratingInProgress && status.gyroCal && !status.calibrating) {
                    pending.deferred.complete(true)
                }
            }
            PulseImuCommand.RST -> {
                if (status.i2cErrorCount == 0 && status.droppedPacketsFirmware == 0) {
                    pending.deferred.complete(true)
                }
            }
            PulseImuCommand.RAW1 -> {
                if (status.rawMode) pending.deferred.complete(true)
            }
            PulseImuCommand.RAW0 -> {
                if (!status.rawMode) pending.deferred.complete(true)
            }
            PulseImuCommand.START -> {
                if (status.streaming) pending.deferred.complete(true)
            }
            PulseImuCommand.STOP -> {
                if (!status.streaming) pending.deferred.complete(true)
            }
        }
    }

    private fun resolveCalibrationPhase(
        status: ImuDeviceStatus,
        previous: CalibrationPhase,
    ): CalibrationPhase = when {
        status.calibrating -> CalibrationPhase.CALIBRATING
        status.calMotionErr -> CalibrationPhase.MOTION_REJECTED
        previous == CalibrationPhase.TIMED_OUT || previous == CalibrationPhase.FAILED -> previous
        status.gyroCal -> CalibrationPhase.CALIBRATED
        else -> CalibrationPhase.UNCALIBRATED
    }

    private fun computeIntervalStatsMs(): Pair<Double?, Double?> {
        if (intervalWindowUs.isEmpty()) return null to null
        val sorted = intervalWindowUs.sorted()
        val meanMs = (sorted.sum().toDouble() / sorted.size) / 1000.0
        val p99Idx = ((sorted.size - 1) * 99) / 100
        val p99Ms = sorted[p99Idx] / 1000.0
        return meanMs to p99Ms
    }

    private inline fun updateDiagnostics(
        force: Boolean,
        transform: (HardwareDiagnosticsSnapshot) -> HardwareDiagnosticsSnapshot,
    ) {
        internalDiag = transform(internalDiag)
        val nowNs = monotonicTimeNs()
        if (force || (nowNs - lastDiagnosticsPublishNs >= DIAGNOSTICS_THROTTLE_NS)) {
            diagnosticsFlushJob?.cancel()
            lastDiagnosticsPublishNs = nowNs
            _diagnostics.value = internalDiag
        } else if (diagnosticsFlushJob?.isActive != true) {
            diagnosticsFlushJob = scope.launch {
                delay(110L)
                lastDiagnosticsPublishNs = monotonicTimeNs()
                _diagnostics.value = internalDiag
            }
        }
    }

    private fun processLegacyPayload(
        payload: ByteArray,
        originKind: HardwareDataOrigin,
        emitEvents: Boolean,
        nowMs: Long,
    ) {
        val nowNs = monotonicTimeNs()
        if (firstPacketMonotonicNs == null) firstPacketMonotonicNs = nowNs
        val newIncoming = internalDiag.incomingPacketCount + 1L
        val elapsedSec = ((nowNs - (firstPacketMonotonicNs ?: nowNs)).coerceAtLeast(1_000_000_000L)) / 1_000_000_000.0
        val rate = newIncoming / elapsedSec

        when (val decoded = packetDecoder.decode(payload)) {
            is DecodedBlePacket.RepTelemetry -> {
                val (dupDelta, dropDelta) = trackLegacySequence(decoded.sequenceNumber)
                val gen = _connectionState.value.connectionGeneration
                val windowId = activeTrackingWindowId
                if (emitEvents && dupDelta == 0L && windowId.isNotBlank() && originKind == liveDataOrigin) {
                    val repEvent = decoded.toDeviceRepEvent(
                        connectionGeneration = gen,
                        trackingWindowId = windowId,
                        origin = MeasurementOrigin.SENSOR_TELEMETRY,
                    )
                    _events.tryEmit(DeviceEvent.RepRecorded(repEvent))
                }
                updateDiagnostics(force = true) { cur ->
                    cur.copy(
                        dataOrigin = originKind,
                        incomingPacketCount = newIncoming,
                        duplicatePacketCount = cur.duplicatePacketCount + dupDelta,
                        droppedPacketCount = cur.droppedPacketCount + dropDelta,
                        packetsPerSecond = rate,
                        lastPacketHex = decoded.rawHex,
                        lastRawSensorSummary = "seq=${decoded.sequenceNumber}, class=${decoded.classification}",
                        lastDecodedValuesSummary = buildString {
                            append("Rep ${decoded.classification}")
                            decoded.linearRomCm?.let { append(" | LinROM=${it}cm") }
                            decoded.angularRomDegrees?.let { append(" | AngROM=${it}deg") }
                            decoded.peakAccelerationMetersPerSecondSquared?.let { append(" | PeakA=${it}m/s^2") }
                            decoded.totalDurationMs?.let { append(" | Dur=${it}ms") }
                        },
                        lastReceivedTimestampMs = nowMs,
                        lastSampleReceivedTimestampMs = nowMs,
                        detectedRepCount = if (dupDelta == 0L) cur.detectedRepCount + 1 else cur.detectedRepCount,
                    )
                }
            }
            is DecodedBlePacket.SensorSample -> {
                val (dupDelta, dropDelta) = trackLegacySequence(decoded.sequenceNumber)
                updateDiagnostics(force = true) { cur ->
                    cur.copy(
                        dataOrigin = originKind,
                        incomingPacketCount = newIncoming,
                        duplicatePacketCount = cur.duplicatePacketCount + dupDelta,
                        droppedPacketCount = cur.droppedPacketCount + dropDelta,
                        packetsPerSecond = rate,
                        lastPacketHex = decoded.rawHex,
                        lastRawSensorSummary = "ax=${"%.2f".format(decoded.accelXMs2)}, ay=${"%.2f".format(decoded.accelYMs2)}, az=${"%.2f".format(decoded.accelZMs2)}, gz=${decoded.gyroZDps}",
                        lastDecodedValuesSummary = "dist=${decoded.distanceCm ?: "N/A"} cm @ +${decoded.timestampOffsetMs}ms",
                        lastReceivedTimestampMs = nowMs,
                        lastSampleReceivedTimestampMs = nowMs,
                    )
                }
            }
            is DecodedBlePacket.BatteryStatus -> {
                val (dupDelta, dropDelta) = trackLegacySequence(decoded.sequenceNumber)
                val gen = _connectionState.value.connectionGeneration
                _connectionState.value = _connectionState.value.copy(batteryPercent = decoded.batteryPercent)
                _events.tryEmit(DeviceEvent.BatteryUpdated(connectionGeneration = gen, percent = decoded.batteryPercent))
                updateDiagnostics(force = true) { cur ->
                    cur.copy(
                        dataOrigin = originKind,
                        incomingPacketCount = newIncoming,
                        duplicatePacketCount = cur.duplicatePacketCount + dupDelta,
                        droppedPacketCount = cur.droppedPacketCount + dropDelta,
                        packetsPerSecond = rate,
                        lastPacketHex = decoded.rawHex,
                        lastRawSensorSummary = "Battery=${decoded.batteryPercent}%",
                        lastDecodedValuesSummary = "BatteryUpdated(${decoded.batteryPercent}%)",
                        lastReceivedTimestampMs = nowMs,
                        lastSampleReceivedTimestampMs = nowMs,
                    )
                }
            }
            is DecodedBlePacket.Malformed -> {
                updateDiagnostics(force = true) { cur ->
                    cur.copy(
                        dataOrigin = originKind,
                        incomingPacketCount = newIncoming,
                        invalidPacketCount = cur.invalidPacketCount + 1L,
                        packetsPerSecond = rate,
                        lastPacketHex = decoded.rawHex,
                        lastReceivedTimestampMs = nowMs,
                        lastSampleReceivedTimestampMs = nowMs,
                        lastError = "Malformed packet: ${decoded.reason}",
                    )
                }
            }
        }
    }

    private fun trackLegacySequence(seq: Long): Pair<Long, Long> {
        val isDup = !seenLegacySequenceNumbers.add(seq)
        if (seenLegacySequenceNumbers.size > 256) {
            val first = seenLegacySequenceNumbers.firstOrNull()
            if (first != null) seenLegacySequenceNumbers.remove(first)
        }
        val prev = lastLegacySequenceNumber
        val dropped = if (!isDup && prev != null && seq > prev + 1L) {
            seq - prev - 1L
        } else {
            0L
        }
        if (!isDup && (prev == null || seq > prev)) {
            lastLegacySequenceNumber = seq
        }
        return (if (isDup) 1L else 0L) to dropped
    }

    companion object {
        private const val NOTIFICATION_QUEUE_CAPACITY = 256
        private const val RECENT_SAMPLES_PREVIEW_LIMIT = 40
        private const val INTERVAL_WINDOW_SIZE = 512
        private const val DIAGNOSTICS_THROTTLE_NS = 100_000_000L // 10 Hz UI snapshot cap
        private const val FRESHNESS_CHECK_INTERVAL_MS = 500L
        private const val STREAM_FRESHNESS_TIMEOUT_NS = 1_500_000_000L // 1.5s
        private const val COMMAND_CONFIRMATION_TIMEOUT_MS = 3_000L
        private const val CAL_CONFIRMATION_TIMEOUT_MS = 5_000L

        fun defaultBleCapabilities(
            family: BleProtocolFamily = BleProtocolFamily.PULSE_IMU_V1,
        ): DeviceCapabilities = when (family) {
            BleProtocolFamily.PULSE_IMU_V1 -> DeviceCapabilities(
                automaticRepEvents = false,
                fullPartialClassification = false,
                angularRom = false,
                linearRom = false,
                repDuration = false,
                concentricDuration = false,
                eccentricDuration = false,
                batteryTelemetry = false,
                velocity = false,
                peakAcceleration = false,
                supportedTrackingCategories = emptySet(),
            )
            BleProtocolFamily.LEGACY_REP_SUMMARY -> DeviceCapabilities(
                automaticRepEvents = true,
                fullPartialClassification = true,
                angularRom = true,
                linearRom = true,
                repDuration = true,
                concentricDuration = true,
                eccentricDuration = true,
                batteryTelemetry = true,
                velocity = false,
                peakAcceleration = true,
                supportedTrackingCategories = TrackingCategory.entries.toSet(),
            )
        }
    }
}
