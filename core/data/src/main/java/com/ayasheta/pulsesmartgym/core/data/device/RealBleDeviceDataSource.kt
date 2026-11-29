package com.ayasheta.pulsesmartgym.core.data.device

import com.ayasheta.pulsesmartgym.core.data.device.ble.BlePacketDecoder
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolFamily
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.data.device.ble.DecodedBlePacket
import com.ayasheta.pulsesmartgym.core.data.device.ble.DecodedPulseImuPacket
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
import java.util.concurrent.atomic.AtomicLong

/**
 * Physical BLE [DeviceDataSource] backed by [BleTransport].
 *
 * Supports the authoritative `PULSE-IMU-01` v1 raw IMU protocol ([BleProtocolFamily.PULSE_IMU_V1])
 * via [PulseImuPacketDecoder] and [PulseImuStreamTracker], while keeping
 * [BleProtocolFamily.LEGACY_REP_SUMMARY] isolated for pre-H1 regression tests.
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
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val timeProviderMs: () -> Long = { System.currentTimeMillis() },
) : DeviceDataSource {

    private data class QueuedNotification(
        val characteristicUuid: String,
        val payload: ByteArray,
        val originKind: HardwareDataOrigin,
        val emitEvents: Boolean,
        val receivedAtMs: Long,
    )

    private data class PendingCommandExpectation(
        val command: PulseImuCommand,
        val sawCalibratingInProgress: Boolean = false,
        val deferred: CompletableDeferred<Boolean> = CompletableDeferred(),
    )

    override val providerType: DeviceProviderType = DeviceProviderType.REAL_BLE

    @Volatile
    private var protocolConfig: BleProtocolConfig = initialConfig

    @Volatile
    private var activeTrackingWindowId: String = ""

    private val generationCounter = AtomicLong(0L)
    private val queueOverflowCounter = AtomicLong(0L)
    private val streamTracker = PulseImuStreamTracker()

    // Legacy sequence tracking (isolated for LEGACY_REP_SUMMARY regression tests)
    private var lastLegacySequenceNumber: Long? = null
    private val seenLegacySequenceNumbers = LinkedHashSet<Long>()

    private var firstPacketTimestampMs: Long? = null
    private var lastConnectedDeviceId: String? = null
    private var scanTimeoutJob: Job? = null
    private var connectTimeoutJob: Job? = null

    private var controlStatusSubscribed: Boolean = false
    private var imuDataSubscribed: Boolean = false
    private var latestSampleRateStartMs: Long? = null
    private var totalDecodedSamplesForRate: Long = 0L
    private var lastDiagnosticsEmitMs: Long = 0L

    private val commandMutex = Mutex()
    @Volatile
    private var pendingCommand: PendingCommandExpectation? = null

    private val notificationQueue = Channel<QueuedNotification>(
        capacity = NOTIFICATION_QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
        onUndeliveredElement = { queueOverflowCounter.incrementAndGet() },
    )

    private val recentSamplesBuffer = ArrayDeque<ImuSample>(RECENT_SAMPLES_PREVIEW_LIMIT)

    private val _connectionState = MutableStateFlow(
        DeviceLinkState(
            phase = DeviceConnectionState.DISCONNECTED,
            providerType = DeviceProviderType.REAL_BLE,
            isTelemetrySimulated = false,
        ),
    )
    override val connectionState: StateFlow<DeviceLinkState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DeviceDescriptor>>(emptyList())
    override val discoveredDevices: StateFlow<List<DeviceDescriptor>> = _discoveredDevices.asStateFlow()

    private val _events = MutableSharedFlow<DeviceEvent>(extraBufferCapacity = 128)
    override val events: Flow<DeviceEvent> = _events.asSharedFlow()

    private val _imuSamples = MutableSharedFlow<ImuSample>(extraBufferCapacity = 512)
    val imuSamples: Flow<ImuSample> = _imuSamples.asSharedFlow()

    private val _deviceStatus = MutableStateFlow<ImuDeviceStatus?>(null)
    val deviceStatus: StateFlow<ImuDeviceStatus?> = _deviceStatus.asStateFlow()

    private val _diagnostics = MutableStateFlow(
        HardwareDiagnosticsSnapshot(
            providerType = DeviceProviderType.REAL_BLE,
            protocolConfirmed = initialConfig.isProtocolConfirmed,
            requestedMtu = initialConfig.requestedMtu,
            measurementUnits = if (initialConfig.protocolFamily == BleProtocolFamily.PULSE_IMU_V1) {
                "m/s^2, deg/s, raw ADC, us"
            } else {
                "deg, cm, m/s^2, ms"
            },
        ),
    )
    val diagnostics: StateFlow<HardwareDiagnosticsSnapshot> = _diagnostics.asStateFlow()

    init {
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
        _diagnostics.value = _diagnostics.value.copy(
            protocolConfirmed = config.isProtocolConfirmed,
            requestedMtu = config.requestedMtu,
        )
    }

    fun setActiveTrackingWindow(trackingWindowId: String) {
        activeTrackingWindowId = trackingWindowId.trim()
    }

    fun resetDiagnosticsCounters() {
        lastLegacySequenceNumber = null
        seenLegacySequenceNumbers.clear()
        firstPacketTimestampMs = null
        latestSampleRateStartMs = null
        totalDecodedSamplesForRate = 0L
        queueOverflowCounter.set(0L)
        recentSamplesBuffer.clear()
        streamTracker.expectSequenceReset()
        _diagnostics.value = _diagnostics.value.copy(
            incomingPacketCount = 0L,
            invalidPacketCount = 0L,
            droppedPacketCount = 0L,
            duplicatePacketCount = 0L,
            outOfOrderPacketCount = 0L,
            decodedSampleCount = 0L,
            androidQueueOverflowCount = 0L,
            packetsPerSecond = 0.0,
            androidObservedSampleRateHz = 0.0,
            lastPacketHex = null,
            lastRawSensorSummary = null,
            lastDecodedValuesSummary = null,
            lastReceivedTimestampMs = null,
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

    /**
     * Developer-only replay helper that feeds raw BLE bytes through the active decoder
     * for [HardwareDiagnosticsSnapshot] inspection ONLY.
     *
     * Never emits [MeasurementOrigin.SENSOR_TELEMETRY] onto [_events] and never sets
     * [_connectionState] to [DeviceConnectionState.CONNECTED].
     */
    fun replayRawPayloadForDiagnostics(
        payload: ByteArray,
        characteristicUuid: String = protocolConfig.telemetryCharacteristicUuid
            ?: BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
    ) {
        enqueueNotification(
            characteristicUuid = characteristicUuid,
            payload = payload,
            originKind = HardwareDataOrigin.RAW_REPLAY,
            emitEvents = false,
        )
    }

    suspend fun sendCommand(command: PulseImuCommand): DeviceOperationResult {
        val t = transport ?: return notConfiguredFailure()
        if (_connectionState.value.phase != DeviceConnectionState.CONNECTED) {
            return DeviceOperationResult.Failure(
                error = DeviceOperationError.UNKNOWN,
                message = "Cannot send ${command.label}: device is not connected.",
            )
        }
        val controlUuid = protocolConfig.commandCharacteristicUuid
            ?: return notConfiguredFailure()

        return commandMutex.withLock {
            val now = timeProviderMs()
            _diagnostics.value = _diagnostics.value.copy(
                lastCommandStatus = CommandStatusSnapshot(
                    command = command,
                    state = CommandExecutionState.QUEUED,
                    detail = "Queued ${command.label} (0x%02X)".format(command.opcode),
                    timestampMs = now,
                ),
            )

            if (command == PulseImuCommand.RST) {
                streamTracker.expectSequenceReset()
            } else if (command == PulseImuCommand.RAW1 || command == PulseImuCommand.RAW0 || command == PulseImuCommand.CAL) {
                streamTracker.markModeTransition()
            }

            if (command == PulseImuCommand.CAL) {
                _diagnostics.value = _diagnostics.value.copy(
                    calibrationPhase = CalibrationPhase.CALIBRATING,
                    streamState = ImuStreamState.CALIBRATING,
                    calibrationStatus = "Calibrating gyro (keep device stationary ~1.5s)...",
                    isCalibrated = false,
                )
            }

            val expectation = PendingCommandExpectation(command = command)
            pendingCommand = expectation

            val writeAccepted = t.writeCommand(controlUuid, byteArrayOf(command.opcode))
            if (!writeAccepted) {
                pendingCommand = null
                val failMsg = "GATT write failed for ${command.label}"
                _diagnostics.value = _diagnostics.value.copy(
                    lastCommandStatus = CommandStatusSnapshot(
                        command = command,
                        state = CommandExecutionState.FAILED,
                        detail = failMsg,
                        timestampMs = timeProviderMs(),
                    ),
                    calibrationPhase = if (command == PulseImuCommand.CAL) {
                        CalibrationPhase.FAILED
                    } else {
                        _diagnostics.value.calibrationPhase
                    },
                    lastError = failMsg,
                )
                return@withLock DeviceOperationResult.Failure(
                    error = DeviceOperationError.UNKNOWN,
                    message = failMsg,
                )
            }

            _diagnostics.value = _diagnostics.value.copy(
                lastCommandStatus = CommandStatusSnapshot(
                    command = command,
                    state = CommandExecutionState.GATT_WRITE_COMPLETED,
                    detail = "GATT write completed; awaiting status confirmation",
                    timestampMs = timeProviderMs(),
                ),
            )

            // Trigger a status read if notification doesn't arrive quickly
            val timeoutMs = if (command == PulseImuCommand.CAL) {
                CAL_CONFIRMATION_TIMEOUT_MS
            } else {
                COMMAND_CONFIRMATION_TIMEOUT_MS
            }
            val confirmed = withTimeoutOrNull(timeoutMs) {
                if (command != PulseImuCommand.CAL) {
                    delay(150L)
                    if (!expectation.deferred.isCompleted) {
                        t.readCharacteristic(controlUuid)
                    }
                }
                expectation.deferred.await()
            }

            if (pendingCommand === expectation) {
                pendingCommand = null
            }

            when (confirmed) {
                true -> {
                    _diagnostics.value = _diagnostics.value.copy(
                        lastCommandStatus = CommandStatusSnapshot(
                            command = command,
                            state = CommandExecutionState.CONFIRMED,
                            detail = "${command.label} confirmed by device status",
                            timestampMs = timeProviderMs(),
                        ),
                    )
                    DeviceOperationResult.Success
                }
                false -> {
                    val reason = if (command == PulseImuCommand.CAL) {
                        "Calibration rejected: motion detected during stationary window"
                    } else {
                        "Device status rejected ${command.label}"
                    }
                    _diagnostics.value = _diagnostics.value.copy(
                        lastCommandStatus = CommandStatusSnapshot(
                            command = command,
                            state = CommandExecutionState.FAILED,
                            detail = reason,
                            timestampMs = timeProviderMs(),
                        ),
                        lastError = reason,
                    )
                    DeviceOperationResult.Failure(
                        error = DeviceOperationError.UNKNOWN,
                        message = reason,
                    )
                }
                null -> {
                    val timeoutMsg = "${command.label} status confirmation timed out after ${timeoutMs}ms"
                    _diagnostics.value = _diagnostics.value.copy(
                        lastCommandStatus = CommandStatusSnapshot(
                            command = command,
                            state = CommandExecutionState.TIMED_OUT,
                            detail = timeoutMsg,
                            timestampMs = timeProviderMs(),
                        ),
                        calibrationPhase = if (command == PulseImuCommand.CAL) {
                            CalibrationPhase.TIMED_OUT
                        } else {
                            _diagnostics.value.calibrationPhase
                        },
                        lastError = timeoutMsg,
                    )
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
        _diagnostics.value = _diagnostics.value.copy(
            connectionState = DeviceConnectionState.FAILED,
            streamState = ImuStreamState.FAULT,
            protocolConfirmed = false,
            lastError = msg,
        )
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
            _diagnostics.value = _diagnostics.value.copy(
                connectionState = DeviceConnectionState.FAILED,
                streamState = ImuStreamState.FAULT,
                lastError = readiness.message,
            )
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
        _diagnostics.value = _diagnostics.value.copy(
            dataOrigin = HardwareDataOrigin.REAL_BLE,
            connectionState = DeviceConnectionState.SCANNING,
            streamState = ImuStreamState.SCANNING,
            protocolConfirmed = true,
            lastError = null,
        )
        val result = t.startScan(protocolConfig)
        if (result is DeviceOperationResult.Failure) {
            _connectionState.value = _connectionState.value.copy(
                phase = DeviceConnectionState.FAILED,
                failureReason = result.message,
                lastError = result.error,
            )
            _diagnostics.value = _diagnostics.value.copy(
                connectionState = DeviceConnectionState.FAILED,
                streamState = ImuStreamState.FAULT,
                lastError = result.message,
            )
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
                _diagnostics.value = _diagnostics.value.copy(
                    connectionState = DeviceConnectionState.DISCONNECTED,
                    streamState = ImuStreamState.DISCONNECTED,
                )
            }
        }
        return DeviceOperationResult.Success
    }

    override suspend fun stopScan(): DeviceOperationResult {
        scanTimeoutJob?.cancel()
        transport?.stopScan()
        if (_connectionState.value.phase == DeviceConnectionState.SCANNING) {
            _connectionState.value = _connectionState.value.copy(phase = DeviceConnectionState.DISCONNECTED)
            _diagnostics.value = _diagnostics.value.copy(
                connectionState = DeviceConnectionState.DISCONNECTED,
                streamState = ImuStreamState.DISCONNECTED,
            )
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
            _diagnostics.value = _diagnostics.value.copy(
                connectionState = DeviceConnectionState.FAILED,
                streamState = ImuStreamState.FAULT,
                lastError = readiness.message,
            )
            return readiness
        }
        if (!protocolConfig.isProtocolConfirmed || !protocolConfig.hasValidUuids()) {
            return notConfiguredFailure()
        }
        scanTimeoutJob?.cancel()
        lastConnectedDeviceId = deviceId
        controlStatusSubscribed = false
        imuDataSubscribed = false
        val selected = _discoveredDevices.value.firstOrNull { it.id == deviceId } ?: DeviceDescriptor(
            id = deviceId,
            name = BleProtocolConfig.PULSE_IMU_DEVICE_NAME,
            profileLabel = "BLE GATT",
            signalLabel = "Connecting",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
            capabilities = defaultBleCapabilities(protocolConfig.protocolFamily),
        )
        _connectionState.value = _connectionState.value.copy(
            phase = DeviceConnectionState.CONNECTING,
            selectedDevice = selected,
            failureReason = null,
            lastError = null,
        )
        _diagnostics.value = _diagnostics.value.copy(
            dataOrigin = HardwareDataOrigin.REAL_BLE,
            connectionState = DeviceConnectionState.CONNECTING,
            streamState = ImuStreamState.CONNECTING,
            deviceName = selected.name,
            deviceAddress = selected.id,
            requestedMtu = protocolConfig.requestedMtu,
            controlStatusSubscribed = false,
            imuDataSubscribed = false,
            discoveredServiceUuid = null,
            serviceDiscoveryStatus = "Connecting GATT...",
            notificationSubscriptionStatus = "Pending",
            lastError = null,
        )
        val result = t.connect(deviceId, protocolConfig)
        if (result is DeviceOperationResult.Failure) {
            _connectionState.value = _connectionState.value.copy(
                phase = DeviceConnectionState.FAILED,
                failureReason = result.message,
                lastError = result.error,
            )
            _diagnostics.value = _diagnostics.value.copy(
                connectionState = DeviceConnectionState.FAILED,
                streamState = ImuStreamState.FAULT,
                lastError = result.message,
            )
            return result
        }
        connectTimeoutJob?.cancel()
        connectTimeoutJob = scope.launch {
            delay(protocolConfig.connectTimeoutMs)
            if (_connectionState.value.phase == DeviceConnectionState.CONNECTING) {
                t.disconnect()
                val msg = "BLE connection timed out after ${protocolConfig.connectTimeoutMs} ms"
                _connectionState.value = _connectionState.value.copy(
                    phase = DeviceConnectionState.FAILED,
                    failureReason = msg,
                    lastError = DeviceOperationError.CONNECTION_TIMEOUT,
                )
                _diagnostics.value = _diagnostics.value.copy(
                    connectionState = DeviceConnectionState.FAILED,
                    streamState = ImuStreamState.FAULT,
                    lastError = msg,
                )
            }
        }
        return DeviceOperationResult.Success
    }

    override suspend fun cancelConnection(): DeviceOperationResult {
        connectTimeoutJob?.cancel()
        transport?.disconnect()
        controlStatusSubscribed = false
        imuDataSubscribed = false
        _connectionState.value = _connectionState.value.copy(
            phase = DeviceConnectionState.DISCONNECTED,
            selectedDevice = null,
        )
        _diagnostics.value = _diagnostics.value.copy(
            connectionState = DeviceConnectionState.DISCONNECTED,
            streamState = ImuStreamState.DISCONNECTED,
            serviceDiscoveryStatus = "Canceled",
            controlStatusSubscribed = false,
            imuDataSubscribed = false,
        )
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
        transport?.close()
        controlStatusSubscribed = false
        imuDataSubscribed = false
        lastLegacySequenceNumber = null
        seenLegacySequenceNumbers.clear()
        _deviceStatus.value = null
        _discoveredDevices.value = emptyList()
        _connectionState.value = DeviceLinkState(
            phase = DeviceConnectionState.DISCONNECTED,
            providerType = DeviceProviderType.REAL_BLE,
            isTelemetrySimulated = false,
        )
        _diagnostics.value = _diagnostics.value.copy(
            connectionState = DeviceConnectionState.DISCONNECTED,
            streamState = ImuStreamState.DISCONNECTED,
            serviceDiscoveryStatus = "Disconnected",
            notificationSubscriptionStatus = "Not subscribed",
            controlStatusSubscribed = false,
            imuDataSubscribed = false,
            discoveredServiceUuid = null,
        )
    }

    private fun handleTransportEvent(event: BleTransportEvent) {
        when (event) {
            is BleTransportEvent.DeviceDiscovered -> {
                val existing = _discoveredDevices.value
                if (existing.none { it.id == event.device.id }) {
                    _discoveredDevices.value = existing + event.device
                }
            }
            is BleTransportEvent.GattConnected -> {
                _diagnostics.value = _diagnostics.value.copy(
                    deviceName = event.deviceName ?: _diagnostics.value.deviceName,
                    deviceAddress = event.deviceId,
                    serviceDiscoveryStatus = "Negotiating MTU (${protocolConfig.requestedMtu})...",
                )
            }
            is BleTransportEvent.MtuNegotiated -> {
                _diagnostics.value = _diagnostics.value.copy(
                    negotiatedMtu = event.mtu,
                    serviceDiscoveryStatus = "MTU ${event.mtu} (${event.maxPayloadBytes}B payload) — Discovering services...",
                )
            }
            is BleTransportEvent.ServicesDiscovered -> {
                val targetSvc = protocolConfig.serviceUuid
                val matched = event.serviceUuids.firstOrNull { it.equals(targetSvc, ignoreCase = true) }
                _diagnostics.value = _diagnostics.value.copy(
                    discoveredServiceUuid = matched,
                    serviceDiscoveryStatus = if (matched != null) {
                        "Service $matched discovered"
                    } else {
                        "Discovered ${event.serviceUuids.size} service(s) (PULSE service missing)"
                    },
                    notificationSubscriptionStatus = "Subscribing...",
                )
            }
            is BleTransportEvent.NotificationsSubscribed -> {
                onCharacteristicSubscribed(event.characteristicUuid)
            }
            is BleTransportEvent.CharacteristicRead -> {
                enqueueNotification(
                    characteristicUuid = event.characteristicUuid,
                    payload = event.payload,
                    originKind = HardwareDataOrigin.REAL_BLE,
                    emitEvents = true,
                )
            }
            is BleTransportEvent.CommandWriteCompleted -> {
                if (!event.success) {
                    _diagnostics.value = _diagnostics.value.copy(
                        lastError = "Command write failed (GATT status=${event.status})",
                    )
                }
            }
            is BleTransportEvent.NotificationReceived -> {
                enqueueNotification(
                    characteristicUuid = event.characteristicUuid,
                    payload = event.payload,
                    originKind = HardwareDataOrigin.REAL_BLE,
                    emitEvents = true,
                )
            }
            is BleTransportEvent.Disconnected -> {
                connectTimeoutJob?.cancel()
                controlStatusSubscribed = false
                imuDataSubscribed = false
                val nextPhase = if (event.unexpected) {
                    DeviceConnectionState.CONNECTION_LOST
                } else {
                    DeviceConnectionState.DISCONNECTED
                }
                _connectionState.value = _connectionState.value.copy(
                    phase = nextPhase,
                    failureReason = if (event.unexpected) "BLE connection lost (status=${event.status})" else null,
                )
                _diagnostics.value = _diagnostics.value.copy(
                    connectionState = nextPhase,
                    streamState = if (event.unexpected) ImuStreamState.FAULT else ImuStreamState.DISCONNECTED,
                    controlStatusSubscribed = false,
                    imuDataSubscribed = false,
                    notificationSubscriptionStatus = "Unsubscribed",
                    lastError = if (event.unexpected) "Unexpected disconnect (GATT status=${event.status})" else null,
                )
            }
            is BleTransportEvent.Error -> {
                connectTimeoutJob?.cancel()
                controlStatusSubscribed = false
                imuDataSubscribed = false
                _connectionState.value = _connectionState.value.copy(
                    phase = DeviceConnectionState.FAILED,
                    failureReason = event.message,
                    lastError = event.error,
                )
                _diagnostics.value = _diagnostics.value.copy(
                    connectionState = DeviceConnectionState.FAILED,
                    streamState = ImuStreamState.FAULT,
                    controlStatusSubscribed = false,
                    imuDataSubscribed = false,
                    lastError = event.message,
                )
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
            _diagnostics.value = _diagnostics.value.copy(
                controlStatusSubscribed = controlStatusSubscribed,
                imuDataSubscribed = imuDataSubscribed,
                notificationSubscriptionStatus = buildString {
                    append("Ctrl/Status=")
                    append(if (controlStatusSubscribed) "OK" else "Pending")
                    append(" | IMU=")
                    append(if (imuDataSubscribed) "OK" else "Pending")
                },
            )
            if (!bothReady) return
        }

        connectTimeoutJob?.cancel()
        lastLegacySequenceNumber = null
        seenLegacySequenceNumbers.clear()
        val gen = generationCounter.incrementAndGet()
        streamTracker.onNewConnectionGeneration(gen)
        val caps = defaultBleCapabilities(protocolConfig.protocolFamily)
        val calibrated = if (isPulseImu) {
            _deviceStatus.value?.let { it.gyroCal && !it.rawMode && !it.calMotionErr } ?: false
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
        _diagnostics.value = _diagnostics.value.copy(
            dataOrigin = HardwareDataOrigin.REAL_BLE,
            connectionState = DeviceConnectionState.CONNECTED,
            streamState = ImuStreamState.SUBSCRIBED,
            isCalibrated = calibrated,
            calibrationPhase = if (calibrated) CalibrationPhase.CALIBRATED else CalibrationPhase.UNCALIBRATED,
            calibrationStatus = if (isPulseImu) {
                if (calibrated) "Firmware gyro calibrated" else "Subscribed — awaiting initial status / gyro calibration"
            } else if (calibrated) {
                "Hardware calibration confirmed"
            } else {
                "Uncalibrated — automatic rep detection gated in GENUINE mode"
            },
            lastError = null,
        )
    }

    private fun enqueueNotification(
        characteristicUuid: String,
        payload: ByteArray,
        originKind: HardwareDataOrigin,
        emitEvents: Boolean,
    ) {
        val result = notificationQueue.trySend(
            QueuedNotification(
                characteristicUuid = characteristicUuid,
                payload = payload,
                originKind = originKind,
                emitEvents = emitEvents,
                receivedAtMs = timeProviderMs(),
            ),
        )
        if (!result.isSuccess) {
            queueOverflowCounter.incrementAndGet()
        }
    }

    private fun processQueuedNotification(item: QueuedNotification) {
        if (protocolConfig.protocolFamily == BleProtocolFamily.PULSE_IMU_V1) {
            processPulseImuPayload(item)
        } else {
            processLegacyPayload(item.payload, item.originKind, item.emitEvents, item.receivedAtMs)
        }
    }

    private fun processPulseImuPayload(item: QueuedNotification) {
        val nowMs = item.receivedAtMs
        if (firstPacketTimestampMs == null) firstPacketTimestampMs = nowMs
        if (latestSampleRateStartMs == null) latestSampleRateStartMs = nowMs

        val currentDiag = _diagnostics.value
        val newIncoming = currentDiag.incomingPacketCount + 1L
        val elapsedSec = ((nowMs - (firstPacketTimestampMs ?: nowMs)).coerceAtLeast(1000L)) / 1000.0
        val pktRate = newIncoming / elapsedSec

        when (val decoded = pulseImuDecoder.decode(item.characteristicUuid, item.payload)) {
            is DecodedPulseImuPacket.ImuData -> {
                val track = streamTracker.trackPacket(decoded)
                val rawMode = _deviceStatus.value?.rawMode ?: !decoded.gyroCalApplied
                val domainSamples = decoded.toDomainSamples(
                    connectionGeneration = track.connectionGeneration,
                    streamEpoch = track.streamEpoch,
                    unwrappedTimestampsUs = track.unwrappedTimestampsUs,
                    rawMode = rawMode,
                    conservativeTransition = track.conservativeTransition,
                    origin = item.originKind,
                )
                domainSamples.forEach { sample ->
                    if (item.emitEvents) {
                        _imuSamples.tryEmit(sample)
                    }
                    if (recentSamplesBuffer.size >= RECENT_SAMPLES_PREVIEW_LIMIT) {
                        recentSamplesBuffer.removeFirst()
                    }
                    recentSamplesBuffer.addLast(sample)
                }

                totalDecodedSamplesForRate += domainSamples.size
                val sampleElapsedSec = ((nowMs - (latestSampleRateStartMs ?: nowMs)).coerceAtLeast(1000L)) / 1000.0
                val observedSampleHz = totalDecodedSamplesForRate / sampleElapsedSec
                val lastSample = domainSamples.last()

                // Throttle diagnostics UI snapshot updates to <= 10 Hz during high-rate streaming,
                // unless this is the first packet or a gap/duplicate/OOO/error occurred.
                val shouldEmitDiag = (nowMs - lastDiagnosticsEmitMs >= DIAGNOSTICS_THROTTLE_MS) ||
                    currentDiag.latestImuSample == null ||
                    track.isDuplicate ||
                    track.isOutOfOrder ||
                    track.missingPacketGap > 0L

                val updatedDiag = currentDiag.copy(
                    dataOrigin = item.originKind,
                    streamState = if (decoded.calibrating) ImuStreamState.CALIBRATING else ImuStreamState.STREAMING,
                    incomingPacketCount = newIncoming,
                    decodedSampleCount = currentDiag.decodedSampleCount + domainSamples.size,
                    duplicatePacketCount = currentDiag.duplicatePacketCount + if (track.isDuplicate) 1L else 0L,
                    outOfOrderPacketCount = currentDiag.outOfOrderPacketCount + if (track.isOutOfOrder) 1L else 0L,
                    droppedPacketCount = currentDiag.droppedPacketCount + track.missingPacketGap,
                    androidQueueOverflowCount = queueOverflowCounter.get(),
                    packetsPerSecond = pktRate,
                    androidObservedSampleRateHz = observedSampleHz,
                    latestSequenceNumber = decoded.sequenceNumber,
                    latestSensorTimestampUs = lastSample.deviceTimestampUs,
                    latestPacketSizeBytes = decoded.payloadBytes,
                    latestSamplesPerPacket = decoded.sampleCount,
                    latestImuSample = lastSample,
                    recentImuSamples = recentSamplesBuffer.toList(),
                    lastPacketHex = decoded.rawHex,
                    lastRawSensorSummary = "ax=${lastSample.rawAx}, ay=${lastSample.rawAy}, az=${lastSample.rawAz} | gx=${lastSample.rawGx}, gy=${lastSample.rawGy}, gz=${lastSample.rawGz}",
                    lastDecodedValuesSummary = "a=(${"%.2f".format(lastSample.accelXMps2)}, ${"%.2f".format(lastSample.accelYMps2)}, ${"%.2f".format(lastSample.accelZMps2)}) m/s² | g=(${"%.1f".format(lastSample.gyroXDps)}, ${"%.1f".format(lastSample.gyroYDps)}, ${"%.1f".format(lastSample.gyroZDps)}) °/s",
                    lastReceivedTimestampMs = nowMs,
                )
                if (shouldEmitDiag) {
                    lastDiagnosticsEmitMs = nowMs
                    _diagnostics.value = updatedDiag
                } else {
                    // Still keep counters accurate even when throttling heavy UI lists
                    _diagnostics.value = updatedDiag.copy(recentImuSamples = currentDiag.recentImuSamples)
                }
            }

            is DecodedPulseImuPacket.ControlStatus -> {
                val status = decoded.status
                val rebooted = streamTracker.onStatusObserved(status.uptimeMs)
                _deviceStatus.value = status
                evaluatePendingCommand(status)

                val calPhase = resolveCalibrationPhase(status, currentDiag.calibrationPhase)
                val streamState = when {
                    !status.imuOk -> ImuStreamState.FAULT
                    status.calibrating -> ImuStreamState.CALIBRATING
                    status.streaming -> ImuStreamState.STREAMING
                    _connectionState.value.phase == DeviceConnectionState.CONNECTED -> ImuStreamState.PAUSED
                    else -> currentDiag.streamState
                }
                val isCalibrated = status.gyroCal && !status.rawMode && !status.calMotionErr && !status.calibrating
                if (_connectionState.value.phase == DeviceConnectionState.CONNECTED) {
                    _connectionState.value = _connectionState.value.copy(
                        isCalibrated = isCalibrated,
                    )
                }
                _diagnostics.value = currentDiag.copy(
                    dataOrigin = item.originKind,
                    incomingPacketCount = newIncoming,
                    androidQueueOverflowCount = queueOverflowCounter.get(),
                    packetsPerSecond = pktRate,
                    negotiatedMtu = status.negotiatedMtu.takeIf { it > 0 } ?: currentDiag.negotiatedMtu,
                    latestDeviceStatus = status,
                    firmwareDroppedPackets = status.droppedPacketsFirmware,
                    streamState = streamState,
                    calibrationPhase = calPhase,
                    isCalibrated = isCalibrated,
                    calibrationStatus = when (calPhase) {
                        CalibrationPhase.CALIBRATING -> "Calibrating gyro (stationary 1.5s)..."
                        CalibrationPhase.MOTION_REJECTED -> "Calibration rejected (motion detected)"
                        CalibrationPhase.CALIBRATED -> if (status.rawMode) "Gyro calibrated (RAW1 uncompensated mode)" else "Gyro calibrated (RAW0 compensated)"
                        CalibrationPhase.TIMED_OUT -> "Calibration timed out"
                        CalibrationPhase.FAILED -> "Calibration failed"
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
                    lastError = if (!status.imuOk) "IMU fault reported in status (I2C errors=${status.i2cErrorCount})" else currentDiag.lastError,
                )
            }

            is DecodedPulseImuPacket.UnsupportedCharacteristic -> {
                _diagnostics.value = currentDiag.copy(
                    dataOrigin = item.originKind,
                    incomingPacketCount = newIncoming,
                    invalidPacketCount = currentDiag.invalidPacketCount + 1L,
                    androidQueueOverflowCount = queueOverflowCounter.get(),
                    lastPacketHex = decoded.rawHex,
                    lastReceivedTimestampMs = nowMs,
                    lastError = "Unsupported characteristic ${decoded.characteristicUuid}",
                )
            }

            is DecodedPulseImuPacket.Malformed -> {
                _diagnostics.value = currentDiag.copy(
                    dataOrigin = item.originKind,
                    incomingPacketCount = newIncoming,
                    invalidPacketCount = currentDiag.invalidPacketCount + 1L,
                    androidQueueOverflowCount = queueOverflowCounter.get(),
                    lastPacketHex = decoded.rawHex,
                    lastReceivedTimestampMs = nowMs,
                    lastError = "Malformed packet (${decoded.characteristicUuid}): ${decoded.reason}",
                )
            }
        }
    }

    private fun evaluatePendingCommand(status: ImuDeviceStatus) {
        val pending = pendingCommand ?: return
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
        status.gyroCal && previous == CalibrationPhase.CALIBRATING -> CalibrationPhase.CALIBRATED
        status.gyroCal && previous != CalibrationPhase.MOTION_REJECTED -> CalibrationPhase.CALIBRATED
        else -> CalibrationPhase.UNCALIBRATED
    }

    private fun processLegacyPayload(
        payload: ByteArray,
        originKind: HardwareDataOrigin,
        emitEvents: Boolean,
        nowMs: Long,
    ) {
        if (firstPacketTimestampMs == null) firstPacketTimestampMs = nowMs
        val currentDiag = _diagnostics.value
        val newIncoming = currentDiag.incomingPacketCount + 1L
        val elapsedSec = ((nowMs - (firstPacketTimestampMs ?: nowMs)).coerceAtLeast(1000L)) / 1000.0
        val rate = newIncoming / elapsedSec

        when (val decoded = packetDecoder.decode(payload)) {
            is DecodedBlePacket.RepTelemetry -> {
                val (dupDelta, dropDelta) = trackLegacySequence(decoded.sequenceNumber)
                val gen = _connectionState.value.connectionGeneration
                val windowId = activeTrackingWindowId
                if (emitEvents && dupDelta == 0L && windowId.isNotBlank() && originKind == HardwareDataOrigin.REAL_BLE) {
                    val repEvent = decoded.toDeviceRepEvent(
                        connectionGeneration = gen,
                        trackingWindowId = windowId,
                        origin = MeasurementOrigin.SENSOR_TELEMETRY,
                    )
                    _events.tryEmit(DeviceEvent.RepRecorded(repEvent))
                }
                _diagnostics.value = currentDiag.copy(
                    dataOrigin = originKind,
                    incomingPacketCount = newIncoming,
                    duplicatePacketCount = currentDiag.duplicatePacketCount + dupDelta,
                    droppedPacketCount = currentDiag.droppedPacketCount + dropDelta,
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
                    detectedRepCount = if (dupDelta == 0L) currentDiag.detectedRepCount + 1 else currentDiag.detectedRepCount,
                )
            }
            is DecodedBlePacket.SensorSample -> {
                val (dupDelta, dropDelta) = trackLegacySequence(decoded.sequenceNumber)
                _diagnostics.value = currentDiag.copy(
                    dataOrigin = originKind,
                    incomingPacketCount = newIncoming,
                    duplicatePacketCount = currentDiag.duplicatePacketCount + dupDelta,
                    droppedPacketCount = currentDiag.droppedPacketCount + dropDelta,
                    packetsPerSecond = rate,
                    lastPacketHex = decoded.rawHex,
                    lastRawSensorSummary = "ax=${"%.2f".format(decoded.accelXMs2)}, ay=${"%.2f".format(decoded.accelYMs2)}, az=${"%.2f".format(decoded.accelZMs2)}, gz=${decoded.gyroZDps}",
                    lastDecodedValuesSummary = "dist=${decoded.distanceCm ?: "N/A"} cm @ +${decoded.timestampOffsetMs}ms",
                    lastReceivedTimestampMs = nowMs,
                )
            }
            is DecodedBlePacket.BatteryStatus -> {
                val (dupDelta, dropDelta) = trackLegacySequence(decoded.sequenceNumber)
                val gen = _connectionState.value.connectionGeneration
                _connectionState.value = _connectionState.value.copy(batteryPercent = decoded.batteryPercent)
                _events.tryEmit(DeviceEvent.BatteryUpdated(connectionGeneration = gen, percent = decoded.batteryPercent))
                _diagnostics.value = currentDiag.copy(
                    dataOrigin = originKind,
                    incomingPacketCount = newIncoming,
                    duplicatePacketCount = currentDiag.duplicatePacketCount + dupDelta,
                    droppedPacketCount = currentDiag.droppedPacketCount + dropDelta,
                    packetsPerSecond = rate,
                    lastPacketHex = decoded.rawHex,
                    lastRawSensorSummary = "Battery=${decoded.batteryPercent}%",
                    lastDecodedValuesSummary = "BatteryUpdated(${decoded.batteryPercent}%)",
                    lastReceivedTimestampMs = nowMs,
                )
            }
            is DecodedBlePacket.Malformed -> {
                _diagnostics.value = currentDiag.copy(
                    dataOrigin = originKind,
                    incomingPacketCount = newIncoming,
                    invalidPacketCount = currentDiag.invalidPacketCount + 1L,
                    packetsPerSecond = rate,
                    lastPacketHex = decoded.rawHex,
                    lastReceivedTimestampMs = nowMs,
                    lastError = "Malformed packet: ${decoded.reason}",
                )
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
        private const val DIAGNOSTICS_THROTTLE_MS = 100L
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
