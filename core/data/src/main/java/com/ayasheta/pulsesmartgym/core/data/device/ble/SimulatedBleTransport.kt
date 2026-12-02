package com.ayasheta.pulsesmartgym.core.data.device.ble

import com.ayasheta.pulsesmartgym.core.data.device.DeviceSimulationScenario
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationError
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Simulated [BleTransport] emitting genuine PULSE-IMU-01 GATT events, 20-byte status packets,
 * and 100 Hz 0x81/0x89 IMU batches through [RealBleDeviceDataSource] and the production motion engine.
 */
class SimulatedBleTransport(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val scanDelayMs: Long = 200L,
    private val connectStepDelayMs: Long = 600L,
) : BleTransport {

    private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 512)
    override val events: Flow<BleTransportEvent> = _events.asSharedFlow()

    @Volatile
    private var scenario: DeviceSimulationScenario = DeviceSimulationScenario.DEFAULT_AVAILABLE

    private val tokenGen = AtomicLong(0L)
    private val seqGen = AtomicInteger(0)
    private val gyroCalibrated = AtomicBoolean(false)
    private val startTimeMs = System.currentTimeMillis()
    private var currentTimestampUs = 100_000L

    private val queuedSamples = ArrayDeque<SyntheticImuSample>()
    private val queueLock = Any()

    private var scanJob: Job? = null
    private var connectJob: Job? = null
    private var streamJob: Job? = null
    private var calJob: Job? = null

    fun setScenario(newScenario: DeviceSimulationScenario) {
        scenario = newScenario
    }

    override fun checkAvailabilityAndPermissions(): DeviceOperationResult = DeviceOperationResult.Success

    override suspend fun startScan(config: BleProtocolConfig): DeviceOperationResult {
        scanJob?.cancel()
        scanJob = scope.launch {
            delay(scanDelayMs)
            when (scenario) {
                DeviceSimulationScenario.NO_DEVICES -> Unit
                DeviceSimulationScenario.DEFAULT_AVAILABLE,
                DeviceSimulationScenario.CONNECTION_TIMEOUT,
                DeviceSimulationScenario.CONNECTION_FAILURE,
                DeviceSimulationScenario.RECONNECT_FAILURE,
                -> {
                    _events.emit(
                        BleTransportEvent.DeviceDiscovered(
                            DeviceDescriptor(
                                id = SIM_DEVICE_ID,
                                name = SIM_DEVICE_NAME,
                                profileLabel = "Simulated BLE IMU",
                                signalLabel = "-42 dBm",
                                providerType = DeviceProviderType.SIMULATED,
                                isSimulated = true,
                            ),
                        ),
                    )
                    _events.emit(
                        BleTransportEvent.DeviceDiscovered(
                            DeviceDescriptor(
                                id = "sim_pulse_002",
                                name = "PULSE-002",
                                profileLabel = "Simulated BLE IMU",
                                signalLabel = "-58 dBm",
                                providerType = DeviceProviderType.SIMULATED,
                                isSimulated = true,
                            ),
                        ),
                    )
                }
            }
        }
        return DeviceOperationResult.Success
    }

    override suspend fun stopScan(): DeviceOperationResult {
        scanJob?.cancel()
        scanJob = null
        return DeviceOperationResult.Success
    }

    override suspend fun connect(deviceId: String, config: BleProtocolConfig): DeviceOperationResult {
        scanJob?.cancel()
        connectJob?.cancel()
        streamJob?.cancel()
        calJob?.cancel()
        synchronized(queueLock) { queuedSamples.clear() }

        val token = tokenGen.incrementAndGet()
        val deviceName = if (deviceId == "sim_pulse_002") "PULSE-002" else SIM_DEVICE_NAME

        connectJob = scope.launch {
            delay(connectStepDelayMs)
            if (scenario == DeviceSimulationScenario.CONNECTION_TIMEOUT) {
                delay(connectStepDelayMs)
                _events.emit(
                    BleTransportEvent.Error(
                        error = DeviceOperationError.CONNECTION_TIMEOUT,
                        message = "Simulated handshake timed out.",
                        connectionToken = token,
                    ),
                )
                return@launch
            }
            if (scenario == DeviceSimulationScenario.CONNECTION_FAILURE ||
                scenario == DeviceSimulationScenario.RECONNECT_FAILURE
            ) {
                delay(connectStepDelayMs)
                _events.emit(
                    BleTransportEvent.Error(
                        error = DeviceOperationError.HANDSHAKE_FAILED,
                        message = "Simulated connection failed.",
                        connectionToken = token,
                    ),
                )
                return@launch
            }
            _events.emit(BleTransportEvent.GattConnected(deviceId, deviceName, token))
            delay(connectStepDelayMs)
            _events.emit(BleTransportEvent.MtuNegotiated(247, 244, token))
            delay(connectStepDelayMs)
            _events.emit(
                BleTransportEvent.ServicesDiscovered(
                    listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID),
                    token,
                ),
            )
            delay(connectStepDelayMs)
            _events.emit(
                BleTransportEvent.NotificationsSubscribed(
                    BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                    token,
                ),
            )
            _events.emit(
                BleTransportEvent.NotificationsSubscribed(
                    BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                    token,
                ),
            )
            _events.emit(
                BleTransportEvent.NotificationReceived(
                    characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                    payload = buildStatusPacket(flags = if (gyroCalibrated.get()) 0x13 else 0x11),
                    connectionToken = token,
                ),
            )
            startStreamingLoop(token)
        }
        return DeviceOperationResult.Success
    }

    override suspend fun disconnect(): DeviceOperationResult {
        val token = tokenGen.get()
        scanJob?.cancel()
        connectJob?.cancel()
        streamJob?.cancel()
        calJob?.cancel()
        synchronized(queueLock) { queuedSamples.clear() }
        gyroCalibrated.set(false)
        _events.emit(BleTransportEvent.Disconnected(status = 0, unexpected = false, connectionToken = token))
        return DeviceOperationResult.Success
    }

    override suspend fun writeCommand(characteristicUuid: String, payload: ByteArray): Boolean {
        val token = tokenGen.get()
        _events.emit(
            BleTransportEvent.CommandWriteCompleted(
                characteristicUuid = characteristicUuid,
                payload = payload,
                success = true,
                status = 0,
                connectionToken = token,
            ),
        )
        if (payload.isNotEmpty() && payload[0] == 0x01.toByte()) {
            calJob?.cancel()
            calJob = scope.launch {
                synchronized(queueLock) { queuedSamples.clear() }
                _events.emit(
                    BleTransportEvent.NotificationReceived(
                        characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        payload = buildStatusPacket(flags = 0x15),
                        connectionToken = token,
                    ),
                )
                delay(350L)
                gyroCalibrated.set(true)
                _events.emit(
                    BleTransportEvent.NotificationReceived(
                        characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        payload = buildStatusPacket(flags = 0x13),
                        connectionToken = token,
                    ),
                )
            }
        }
        return true
    }

    fun simulateHandshakeTimeout() {
        val token = tokenGen.get()
        connectJob?.cancel()
        streamJob?.cancel()
        scope.launch {
            _events.emit(
                BleTransportEvent.Error(
                    error = DeviceOperationError.CONNECTION_TIMEOUT,
                    message = "Device connection handshake timed out.",
                    connectionToken = token,
                ),
            )
        }
    }

    fun simulateConnectionLoss() {
        val token = tokenGen.get()
        connectJob?.cancel()
        streamJob?.cancel()
        calJob?.cancel()
        synchronized(queueLock) { queuedSamples.clear() }
        scope.launch {
            _events.emit(
                BleTransportEvent.Disconnected(
                    status = 8,
                    unexpected = true,
                    connectionToken = token,
                ),
            )
        }
    }

    fun enqueueExerciseRep(exerciseId: String, fullRep: Boolean) {
        val samples = SyntheticImuExerciseGenerator.generateRep(exerciseId, fullRep)
        synchronized(queueLock) {
            queuedSamples.addAll(samples)
        }
    }

    override fun close() {
        scanJob?.cancel()
        connectJob?.cancel()
        streamJob?.cancel()
        calJob?.cancel()
    }

    private fun startStreamingLoop(token: Long) {
        streamJob?.cancel()
        streamJob = scope.launch {
            while (isActive && tokenGen.get() == token) {
                val batch = ArrayList<SyntheticImuSample>(5)
                var hadQueued = false
                synchronized(queueLock) {
                    repeat(5) {
                        if (queuedSamples.isNotEmpty()) {
                            hadQueued = true
                            batch.add(queuedSamples.removeFirst())
                        } else {
                            batch.add(
                                SyntheticImuSample(
                                    accelXMps2 = 0.0,
                                    accelYMps2 = 0.0,
                                    accelZMps2 = PulseImuPacketDecoder.GRAVITY_MPS2,
                                    gyroXDps = 0.0,
                                    gyroYDps = 0.0,
                                    gyroZDps = 0.0,
                                ),
                            )
                        }
                    }
                }
                val startUs = currentTimestampUs
                currentTimestampUs += 50_000L
                _events.emit(
                    BleTransportEvent.NotificationReceived(
                        characteristicUuid = BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        payload = encodeBatchPacket(
                            seq = seqGen.getAndIncrement(),
                            startTsUs = startUs,
                            samples = batch,
                            gyroCalApplied = gyroCalibrated.get(),
                        ),
                        connectionToken = token,
                    ),
                )
                delay(if (hadQueued) 2L else 50L)
            }
        }
    }

    private fun buildStatusPacket(flags: Int): ByteArray =
        ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(flags.toByte())
            put(0x6A.toByte())
            putShort(0) // i2cErrorCount
            putShort(0) // droppedPacketsFirmware
            putShort(0); putShort(0); putShort(0) // gyro bias
            putShort(10000) // 100.00 Hz
            putShort(247) // MTU
            putInt(((System.currentTimeMillis() - startTimeMs).coerceAtLeast(1L)).toInt())
        }.array()

    private fun encodeBatchPacket(
        seq: Int,
        startTsUs: Long,
        samples: List<SyntheticImuSample>,
        gyroCalApplied: Boolean,
    ): ByteArray {
        val flags = if (gyroCalApplied) 0x89 else 0x81
        val buf = ByteBuffer.allocate(8 + samples.size * 14).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(flags.toByte())
        buf.put(samples.size.toByte())
        buf.putShort(seq.toShort())
        buf.putInt(startTsUs.toInt())
        samples.forEachIndexed { idx, s ->
            buf.putShort((idx * 10_000).toShort())
            buf.putShort((s.accelXMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s.accelYMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s.accelZMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s.gyroXDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            buf.putShort((s.gyroYDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            buf.putShort((s.gyroZDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
        }
        return buf.array()
    }

    companion object {
        const val SIM_DEVICE_ID = "sim_pulse_001"
        const val SIM_DEVICE_NAME = "PULSE-001"
    }
}
