package com.ayasheta.pulsesmartgym.core.data.device.ble

import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.CommandExecutionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceEvent
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationError
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuStreamState
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PulseImuProtocolDecoderAndTransportTest {

    private val decoder = PulseImuPacketDecoder()

    @Suppress("UNCHECKED_CAST")
    private fun loadFixtures(): Map<String, Map<String, Any?>> {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream("ble_fixtures/pulse_imu_v1_fixtures.json"),
        ) { "Missing ble_fixtures/pulse_imu_v1_fixtures.json" }
        val jsonText = stream.bufferedReader().use { it.readText() }
        val root = SimpleJson.parse(jsonText) as Map<String, Any?>
        val list = root["fixtures"] as List<Map<String, Any?>>
        return list.associateBy { it["id"] as String }
    }

    private fun String.hexToBytes(): ByteArray =
        trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun fixtures_allSingleAndBatchPacketsDecodeWithExactUnitsAndTimestamps() {
        val fixtures = loadFixtures()

        // 1. Single stationary calibrated (20B)
        val singleFx = fixtures.getValue("single_stationary_calibrated")
        val singleDecoded = decoder.decode(
            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
            (singleFx["hex"] as String).hexToBytes(),
        ) as DecodedPulseImuPacket.ImuData
        assertEquals(1, singleDecoded.protocolVersion)
        assertFalse(singleDecoded.isBatch)
        assertTrue(singleDecoded.gyroCalApplied)
        assertEquals(1, singleDecoded.sampleCount)
        assertEquals(1, singleDecoded.sequenceNumber)
        assertEquals(1_000_000L, singleDecoded.t0Us)
        assertEquals(9.80665, singleDecoded.samples[0].accelZMps2, 0.0001)

        // 2. Batch 2 negative axes (36B)
        val b2Fx = fixtures.getValue("batch_2_samples_negative_axes")
        val b2Decoded = decoder.decode(
            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
            (b2Fx["hex"] as String).hexToBytes(),
        ) as DecodedPulseImuPacket.ImuData
        assertEquals(2, b2Decoded.sampleCount)
        assertEquals(42, b2Decoded.sequenceNumber)
        assertEquals(-4.903325, b2Decoded.samples[0].accelXMps2, 0.0001)
        assertEquals(-10.0, b2Decoded.samples[0].gyroZDps, 0.01)
        assertEquals(10_000L, b2Decoded.samples[1].dtUs)

        // 3. Batch 3 (50B) & Batch 4 (64B) & Batch 5 (78B)
        val b3Decoded = decoder.decode(
            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
            (fixtures.getValue("batch_3_samples_50_bytes")["hex"] as String).hexToBytes(),
        ) as DecodedPulseImuPacket.ImuData
        assertEquals(3, b3Decoded.sampleCount)
        assertEquals(50, b3Decoded.payloadBytes)
        assertEquals(listOf(0L, 10_000L, 20_000L), b3Decoded.samples.map { it.dtUs })

        val b4Decoded = decoder.decode(
            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
            (fixtures.getValue("batch_4_samples_64_bytes")["hex"] as String).hexToBytes(),
        ) as DecodedPulseImuPacket.ImuData
        assertEquals(4, b4Decoded.sampleCount)
        assertEquals(64, b4Decoded.payloadBytes)

        val b5Decoded = decoder.decode(
            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
            (fixtures.getValue("batch_5_samples_mtu247")["hex"] as String).hexToBytes(),
        ) as DecodedPulseImuPacket.ImuData
        assertEquals(5, b5Decoded.sampleCount)
        assertEquals(78, b5Decoded.payloadBytes)

        // 4. Min/Max signed int16 axes
        val minMax = decoder.decode(
            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
            (fixtures.getValue("single_min_max_signed_axes")["hex"] as String).hexToBytes(),
        ) as DecodedPulseImuPacket.ImuData
        val s = minMax.samples[0]
        assertEquals(32767.toShort(), s.rawAx)
        assertEquals((-32768).toShort(), s.rawAy)
        assertEquals(32767.toShort(), s.rawAz)
        assertEquals((-32768).toShort(), s.rawGx)
        assertEquals(32767.toShort(), s.rawGy)
        assertEquals((-32768).toShort(), s.rawGz)
    }

    @Test
    fun fixtures_controlStatusAndAllFlagsAndMalformedPackets() {
        val fixtures = loadFixtures()

        // Control & Status all 8 flags set
        val allFlags = decoder.decode(
            BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            (fixtures.getValue("status_all_flags_set")["hex"] as String).hexToBytes(),
        ) as DecodedPulseImuPacket.ControlStatus
        val st = allFlags.status
        assertTrue(st.imuOk && st.gyroCal && st.calibrating && st.calMotionErr)
        assertTrue(st.streaming && st.rawMode && st.nonStdWhoAmI && st.satSeen)
        assertEquals(0x70, st.whoAmI)
        assertEquals(3, st.i2cErrorCount)
        assertEquals(5, st.droppedPacketsFirmware)
        assertEquals(-1.20, st.gyroBiasXDps, 0.001)
        assertEquals(0.45, st.gyroBiasYDps, 0.001)
        assertEquals(3.10, st.gyroBiasZDps, 0.001)
        assertEquals(100.0, st.actualRateHz, 0.01)
        assertEquals(247, st.negotiatedMtu)
        assertEquals(123456L, st.uptimeMs)

        // Unsupported characteristic must never enter IMU decoder
        val unsupported = decoder.decode(
            "00002a19-0000-1000-8000-00805f9b34fb",
            (fixtures.getValue("single_stationary_calibrated")["hex"] as String).hexToBytes(),
        )
        assertTrue(unsupported is DecodedPulseImuPacket.UnsupportedCharacteristic)

        // Malformed fixtures must all be rejected
        val malformedIds = listOf(
            "malformed_truncated_10_bytes",
            "malformed_batch_count_mismatch",
            "malformed_invalid_version_2",
            "malformed_invalid_sample_count_0",
            "malformed_invalid_sample_count_6",
            "malformed_batch_flag_1_with_count_1",
            "malformed_batch_flag_0_with_count_2",
            "malformed_trailing_bytes_21",
            "malformed_trailing_bytes_37",
            "malformed_non_monotonic_batch_offsets",
        )
        malformedIds.forEach { id ->
            val hex = fixtures.getValue(id)["hex"] as String
            val decoded = decoder.decode(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, hex.hexToBytes())
            assertTrue("Expected $id to be Malformed, got $decoded", decoded is DecodedPulseImuPacket.Malformed)
        }
    }

    @Test
    fun fixtures_intraBatchTimestampRolloverAndStreamTrackerEdgeCases() {
        val fixtures = loadFixtures()
        val tracker = PulseImuStreamTracker()
        tracker.onNewConnectionGeneration(1L)

        val rolloverPacket = decoder.decode(
            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
            (fixtures.getValue("batch_timestamp_rollover_within_batch")["hex"] as String).hexToBytes(),
        ) as DecodedPulseImuPacket.ImuData
        assertEquals(0xFFFFF000L, rolloverPacket.samples[0].rawDeviceTimestampUs)
        assertEquals(0x00001710L, rolloverPacket.samples[1].rawDeviceTimestampUs)
        assertEquals(0x00003E20L, rolloverPacket.samples[2].rawDeviceTimestampUs)

        val tracked = tracker.trackPacket(rolloverPacket)
        assertEquals(0xFFFFF000L, tracked.unwrappedTimestampsUs[0])
        assertEquals(0xFFFFF000L + 10_000L, tracked.unwrappedTimestampsUs[1])
        assertEquals(0xFFFFF000L + 20_000L, tracked.unwrappedTimestampsUs[2])
    }

    @Test
    fun transportIntegration_handshakeRequiresBothSubscriptionsAndInitialStatus() = runTest(UnconfinedTestDispatcher()) {
        val transport = FakePulseBleTransport()
        val config = BleProtocolConfig.pulseImuV1Config()
        val dataSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = config,
            scope = backgroundScope,
            timeProviderMs = { 10_000L },
        )

        val repEvents = mutableListOf<DeviceEvent>()
        val imuSamples = mutableListOf<ImuSample>()
        backgroundScope.launch { dataSource.events.collect { repEvents.add(it) } }
        backgroundScope.launch { dataSource.imuSamples.collect { imuSamples.add(it) } }

        assertEquals(DeviceOperationResult.Success, dataSource.startScan())
        val pod = DeviceDescriptor(
            id = "11:22:33:44:55:66",
            name = "PULSE-IMU-01",
            profileLabel = "BLE GATT",
            signalLabel = "-52 dBm",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
        )
        transport.emit(BleTransportEvent.DeviceDiscovered(pod))
        assertEquals(DeviceOperationResult.Success, dataSource.connect(pod.id))
        transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name))
        // Connection alone is NOT connected/ready
        assertEquals(DeviceConnectionState.CONNECTING, dataSource.connectionState.value.phase)

        transport.emit(BleTransportEvent.MtuNegotiated(mtu = 247, maxPayloadBytes = 244))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID)))
        // Only Control & Status subscribed -> still CONNECTING
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID))
        assertEquals(DeviceConnectionState.CONNECTING, dataSource.connectionState.value.phase)

        // IMU Data subscribed -> now CONNECTED
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID))
        assertEquals(DeviceConnectionState.CONNECTED, dataSource.connectionState.value.phase)
        assertTrue(dataSource.diagnostics.value.controlStatusSubscribed)
        assertTrue(dataSource.diagnostics.value.imuDataSubscribed)
        assertEquals(247, dataSource.diagnostics.value.negotiatedMtu)

        // Initial status read arrives
        val fixtures = loadFixtures()
        val statusBytes = (fixtures.getValue("status_ready_calibrated_streaming")["hex"] as String).hexToBytes()
        transport.emit(
            BleTransportEvent.CharacteristicRead(
                characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                payload = statusBytes,
            ),
        )
        delay(50)
        assertNotNull(dataSource.deviceStatus.value)
        assertTrue(dataSource.connectionState.value.isCalibrated)
        assertEquals(CalibrationPhase.CALIBRATED, dataSource.diagnostics.value.calibrationPhase)

        // Inject 5-sample IMU batch -> decoded into 5 ImuSamples, ZERO DeviceRepEvents!
        val batch5Bytes = (fixtures.getValue("batch_5_samples_mtu247")["hex"] as String).hexToBytes()
        transport.emit(
            BleTransportEvent.NotificationReceived(
                characteristicUuid = BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                payload = batch5Bytes,
            ),
        )
        delay(50)
        assertEquals(5, imuSamples.size)
        assertEquals(0, repEvents.size)
        assertEquals(5L, dataSource.diagnostics.value.decodedSampleCount)
        assertEquals(ImuStreamState.STREAMING, dataSource.diagnostics.value.streamState)
    }

    @Test
    fun transportIntegration_commandsCalibrationRejectionTimeoutAndSequenceReset() = runTest(UnconfinedTestDispatcher()) {
        val transport = FakePulseBleTransport()
        val dataSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            scope = backgroundScope,
            timeProviderMs = { 20_000L },
        )
        connectFully(transport, dataSource)
        val fixtures = loadFixtures()

        // Calibration sequence where prior GYRO_CAL=1 was set, then CAL_MOTION_ERR=1 rejects it
        @Suppress("UNCHECKED_CAST")
        val calSeq = fixtures.getValue("status_calibration_sequence_success_and_motion_reject")["packets"] as List<String>

        val calJob = backgroundScope.launch {
            val res = dataSource.sendCommand(PulseImuCommand.CAL)
            assertTrue(res is DeviceOperationResult.Failure)
        }
        delay(50)
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, calSeq[0].hexToBytes()))
        delay(30)
        assertEquals(CalibrationPhase.CALIBRATING, dataSource.diagnostics.value.calibrationPhase)
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, calSeq[1].hexToBytes()))
        calJob.join()
        assertEquals(CalibrationPhase.MOTION_REJECTED, dataSource.diagnostics.value.calibrationPhase)
        assertEquals(CommandExecutionState.FAILED, dataSource.diagnostics.value.lastCommandStatus.state)

        // Now a successful calibration
        val calSuccessJob = backgroundScope.launch {
            val res = dataSource.sendCommand(PulseImuCommand.CAL)
            assertEquals(DeviceOperationResult.Success, res)
        }
        delay(50)
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, calSeq[0].hexToBytes()))
        delay(30)
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, calSeq[2].hexToBytes()))
        calSuccessJob.join()
        assertEquals(CalibrationPhase.CALIBRATED, dataSource.diagnostics.value.calibrationPhase)
        assertEquals(CommandExecutionState.CONFIRMED, dataSource.diagnostics.value.lastCommandStatus.state)

        // RST command prevents seq 50 -> seq 0 from being counted as a gap
        @Suppress("UNCHECKED_CAST")
        val rstPackets = fixtures.getValue("stream_rst_sequence_reset")["packets"] as List<String>
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, rstPackets[0].hexToBytes()))
        delay(30)
        val rstJob = backgroundScope.launch { dataSource.sendCommand(PulseImuCommand.RST) }
        delay(30)
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, calSeq[2].hexToBytes()))
        rstJob.join()
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, rstPackets[1].hexToBytes()))
        delay(30)
        assertEquals(0L, dataSource.diagnostics.value.droppedPacketCount)
    }

    @Test
    fun transportIntegration_bluetoothFailureAndReconnectAndOverflow() = runTest(UnconfinedTestDispatcher()) {
        val transport = FakePulseBleTransport()
        val dataSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            scope = backgroundScope,
        )

        transport.availabilityResult = DeviceOperationResult.Failure(
            error = DeviceOperationError.BLUETOOTH_DISABLED,
            message = "Bluetooth is turned off.",
        )
        val scanFail = dataSource.startScan()
        assertTrue(scanFail is DeviceOperationResult.Failure)
        assertEquals(DeviceConnectionState.FAILED, dataSource.connectionState.value.phase)

        transport.availabilityResult = DeviceOperationResult.Success
        connectFully(transport, dataSource)
        assertEquals(1L, dataSource.connectionState.value.connectionGeneration)

        // Unexpected disconnect -> CONNECTION_LOST
        transport.emit(BleTransportEvent.Disconnected(status = 8, unexpected = true))
        assertEquals(DeviceConnectionState.CONNECTION_LOST, dataSource.connectionState.value.phase)

        // Reconnect increments generation
        assertEquals(DeviceOperationResult.Success, dataSource.reconnect())
        transport.emit(BleTransportEvent.GattConnected("11:22:33:44:55:66", "PULSE-IMU-01"))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID))
        assertEquals(2L, dataSource.connectionState.value.connectionGeneration)
    }

    private suspend fun connectFully(transport: FakePulseBleTransport, dataSource: RealBleDeviceDataSource) {
        dataSource.startScan()
        val pod = DeviceDescriptor(
            id = "11:22:33:44:55:66",
            name = "PULSE-IMU-01",
            profileLabel = "BLE GATT",
            signalLabel = "-50 dBm",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
        )
        transport.emit(BleTransportEvent.DeviceDiscovered(pod))
        dataSource.connect(pod.id)
        transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name))
        transport.emit(BleTransportEvent.MtuNegotiated(247, 244))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID)))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID))
    }

    private class FakePulseBleTransport : BleTransport {
        private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 256)
        override val events: Flow<BleTransportEvent> = _events.asSharedFlow()
        var availabilityResult: DeviceOperationResult = DeviceOperationResult.Success
        val writtenPayloads = mutableListOf<Pair<String, ByteArray>>()

        suspend fun emit(event: BleTransportEvent) {
            _events.emit(event)
        }

        override fun checkAvailabilityAndPermissions(): DeviceOperationResult = availabilityResult
        override suspend fun startScan(config: BleProtocolConfig): DeviceOperationResult = availabilityResult
        override suspend fun stopScan(): DeviceOperationResult = DeviceOperationResult.Success
        override suspend fun connect(deviceId: String, config: BleProtocolConfig): DeviceOperationResult = availabilityResult
        override suspend fun disconnect(): DeviceOperationResult = DeviceOperationResult.Success
        override suspend fun writeCommand(characteristicUuid: String, payload: ByteArray): Boolean {
            writtenPayloads.add(characteristicUuid to payload)
            return true
        }
        override suspend fun readCharacteristic(characteristicUuid: String): Boolean = true
        override fun close() = Unit
    }

    private object SimpleJson {
        fun parse(text: String): Any? = Parser(text).parseValue()

        private class Parser(private val s: String) {
            private var i = 0

            fun parseValue(): Any? {
                skipWs()
                return when (val c = s[i]) {
                    '{' -> parseObject()
                    '[' -> parseArray()
                    '"' -> parseString()
                    't', 'f' -> parseBoolean()
                    'n' -> { i += 4; null }
                    '-', in '0'..'9' -> parseNumber()
                    else -> error("Unexpected char '$c' at $i")
                }
            }

            private fun parseObject(): Map<String, Any?> {
                i++ // {
                val map = LinkedHashMap<String, Any?>()
                skipWs()
                if (s[i] == '}') { i++; return map }
                while (true) {
                    skipWs()
                    val key = parseString()
                    skipWs()
                    i++ // :
                    map[key] = parseValue()
                    skipWs()
                    if (s[i] == '}') { i++; break }
                    i++ // ,
                }
                return map
            }

            private fun parseArray(): List<Any?> {
                i++ // [
                val list = ArrayList<Any?>()
                skipWs()
                if (s[i] == ']') { i++; return list }
                while (true) {
                    list.add(parseValue())
                    skipWs()
                    if (s[i] == ']') { i++; break }
                    i++ // ,
                }
                return list
            }

            private fun parseString(): String {
                i++ // "
                val sb = StringBuilder()
                while (s[i] != '"') {
                    if (s[i] == '\\') {
                        i++
                        sb.append(
                            when (val esc = s[i]) {
                                '"', '\\', '/' -> esc
                                'n' -> '\n'
                                'r' -> '\r'
                                't' -> '\t'
                                else -> esc
                            },
                        )
                    } else {
                        sb.append(s[i])
                    }
                    i++
                }
                i++ // "
                return sb.toString()
            }

            private fun parseBoolean(): Boolean =
                if (s.startsWith("true", i)) { i += 4; true } else { i += 5; false }

            private fun parseNumber(): Number {
                val start = i
                while (i < s.length && s[i] in "-0123456789.eE+") i++
                val token = s.substring(start, i)
                return if (token.contains('.') || token.contains('e') || token.contains('E')) {
                    token.toDouble()
                } else {
                    token.toLong()
                }
            }

            private fun skipWs() {
                while (i < s.length && s[i].isWhitespace()) i++
            }
        }
    }
}
