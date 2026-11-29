package com.ayasheta.pulsesmartgym.core.data.device.ble

import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationError
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ImuDiscontinuityEvent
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class H2CorrectiveHardeningTest {

    @Test
    fun streamTracker_rejectsDuplicateOutOfOrderAndCrossPacketBackwardTimestamp() {
        val decoder = PulseImuPacketDecoder()
        val tracker = PulseImuStreamTracker()
        tracker.onNewConnectionGeneration(1L)

        val p1 = decoder.decodeImuData(payload = encodeSingle(seq = 10, t0Us = 1_000_000L)) as DecodedPulseImuPacket.ImuData
        val r1 = tracker.trackPacket(p1)
        assertTrue(r1.accepted)

        // Duplicate seq=10 must be rejected
        val rDup = tracker.trackPacket(p1)
        assertFalse(rDup.accepted)
        assertTrue(rDup.isDuplicate)

        // Advance seq=12
        val p3 = decoder.decodeImuData(payload = encodeSingle(seq = 12, t0Us = 1_020_000L)) as DecodedPulseImuPacket.ImuData
        val r3 = tracker.trackPacket(p3)
        assertTrue(r3.accepted)
        assertEquals(1L, r3.missingPacketGap)
        assertTrue(r3.discontinuityBefore)

        // Out-of-order seq=11 must be rejected
        val p2 = decoder.decodeImuData(payload = encodeSingle(seq = 11, t0Us = 1_010_000L)) as DecodedPulseImuPacket.ImuData
        val rOoo = tracker.trackPacket(p2)
        assertFalse(rOoo.accepted)
        assertTrue(rOoo.isOutOfOrder)

        // Advancing seq=13 but backward/overlapping timestamp (1_015_000 <= 1_020_000) must be rejected
        val pBadTs = decoder.decodeImuData(payload = encodeSingle(seq = 13, t0Us = 1_015_000L)) as DecodedPulseImuPacket.ImuData
        val rBadTs = tracker.trackPacket(pBadTs)
        assertFalse(rBadTs.accepted)
        assertTrue(rBadTs.isInvalidTimestamp)
    }

    @Test
    fun gattOperationQueue_ignoresLateCallbacksAfterTimeoutAndMismatchedCharacteristics() {
        val queue = GattOperationQueue()
        val results = mutableListOf<Pair<Boolean, String?>>()

        val op1 = queue.enqueue(
            token = 1L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "Op1",
            initiate = { true },
            onComplete = { ok, err -> results.add(ok to err) },
        )
        val op2 = queue.enqueue(
            token = 1L,
            kind = GattOpKind.READ_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "Op2",
            initiate = { true },
            onComplete = { ok, err -> results.add(ok to err) },
        )

        // Timeout op1 -> op2 becomes active
        assertTrue(queue.onTimeout(op1, currentToken = 1L))
        assertEquals(op2, queue.activeOperationId())
        assertFalse(results[0].first)

        // Late write callback from op1 must NOT complete op2 (which is a READ)!
        val lateRes = queue.onCharacteristicWrite(
            token = 1L,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            gattStatus = 0,
        )
        assertEquals(CallbackMatchStatus.AMBIGUOUS_LATE_OR_MISMATCHED, lateRes.status)
        assertEquals(op2, queue.activeOperationId())

        // Stale token callback must be ignored
        val staleRes = queue.onCharacteristicRead(
            token = 0L,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            gattStatus = 0,
        )
        assertEquals(CallbackMatchStatus.IGNORED_STALE_TOKEN, staleRes.status)

        // Matching read callback completes op2
        val matchRes = queue.onCharacteristicRead(
            token = 1L,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            gattStatus = 0,
        )
        assertEquals(CallbackMatchStatus.MATCHED_SUCCESS, matchRes.status)
        assertEquals(null, queue.activeOperationId())
        assertTrue(results[1].first)
    }

    @Test
    fun dataSource_excludesDuplicatesFromImuStream_andIsolatesReplayAndDisconnect() = runTest(UnconfinedTestDispatcher()) {
        val transport = H2FakeTransport()
        var nowNs = 1_000_000_000L
        val tempDir = Files.createTempDirectory("pulse_h2_capture_test").toFile()
        try {
            val captureWriter = PulseCaptureWriter(tempDir, monotonicTimeNs = { nowNs })
            val dataSource = RealBleDeviceDataSource(
                transport = transport,
                initialConfig = BleProtocolConfig.pulseImuV1Config(),
                captureWriter = captureWriter,
                scope = backgroundScope,
                timeProviderMs = { nowNs / 1_000_000L },
                monotonicTimeNs = { nowNs },
            )

            val receivedSamples = mutableListOf<ImuSample>()
            val discontinuities = mutableListOf<ImuDiscontinuityEvent>()
            backgroundScope.launch { dataSource.imuSamples.collect { receivedSamples.add(it) } }
            backgroundScope.launch { dataSource.discontinuities.collect { discontinuities.add(it) } }

            // Replay while disconnected
            dataSource.replayRawPayloadForDiagnostics(encodeSingle(seq = 1, t0Us = 10_000L))
            assertEquals(0, receivedSamples.size)
            assertEquals(DeviceConnectionState.DISCONNECTED, dataSource.connectionState.value.phase)

            // Connect & start capture
            connectFully(transport, dataSource)
            assertTrue(dataSource.startCapture("h2_test").isSuccess)

            // Replay must be ignored while connected/capturing
            dataSource.replayRawPayloadForDiagnostics(encodeSingle(seq = 99, t0Us = 990_000L))
            assertEquals(0, receivedSamples.size)

            // Emit seq=1 (accepted), seq=1 duplicate (rejected), seq=3 (accepted with gap), seq=2 OOO (rejected)
            nowNs += 10_000_000L
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeSingle(1, 10_000L)))
            nowNs += 10_000_000L
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeSingle(1, 10_000L)))
            nowNs += 10_000_000L
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeSingle(3, 30_000L)))
            nowNs += 10_000_000L
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeSingle(2, 20_000L)))
            delay(150)

            assertEquals(2, receivedSamples.size)
            assertEquals(listOf(1, 3), receivedSamples.map { it.sequenceNumber })
            assertEquals(2L, dataSource.diagnostics.value.acceptedSampleCount)
            assertEquals(1L, dataSource.diagnostics.value.duplicatePacketCount)
            assertEquals(1L, dataSource.diagnostics.value.outOfOrderPacketCount)
            assertEquals(1L, dataSource.diagnostics.value.droppedPacketCount)
            assertTrue(discontinuities.isNotEmpty())

            // Failed RST write must NOT reset stream epoch
            transport.writeSucceeds = false
            val rstFail = dataSource.sendCommand(PulseImuCommand.RST)
            assertTrue(rstFail is DeviceOperationResult.Failure)

            // Disconnect cancels state & prevents stale packets
            dataSource.disconnect()
            assertEquals(DeviceConnectionState.DISCONNECTED, dataSource.connectionState.value.phase)
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeSingle(4, 40_000L)))
            delay(30)
            assertEquals(2, receivedSamples.size)

            val stats = dataSource.stopCapture()
            assertFalse(stats.isCapturing)
            assertEquals(2L, stats.capturedSampleCount)
            val captureDir = File(stats.captureDirPath!!)
            assertTrue(File(captureDir, "samples.csv").exists())
            assertTrue(File(captureDir, "events.jsonl").exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun dataSource_sustained100HzBatchedStreaming_processes1000SamplesWithExactCounts() = runTest(UnconfinedTestDispatcher()) {
        val transport = H2FakeTransport()
        var nowNs = 10_000_000_000L
        val dataSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            scope = backgroundScope,
            timeProviderMs = { nowNs / 1_000_000L },
            monotonicTimeNs = { nowNs },
        )
        connectFully(transport, dataSource)

        var collected = 0
        backgroundScope.launch { dataSource.imuSamples.collect { collected++ } }

        // 200 packets x 5 samples = 1,000 samples at 100 Hz (10s)
        for (pkt in 0 until 200) {
            val t0 = (pkt * 50_000L) + 1_000_000L
            nowNs += 50_000_000L
            transport.emit(
                BleTransportEvent.NotificationReceived(
                    BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                    encodeBatch5(seq = pkt, t0Us = t0),
                ),
            )
        }
        delay(150)
        // Force final snapshot check
        assertEquals(1000, collected)
        assertEquals(200L, dataSource.diagnostics.value.incomingPacketCount)
        assertEquals(1000L, dataSource.diagnostics.value.acceptedSampleCount)
        assertEquals(0L, dataSource.diagnostics.value.androidQueueOverflowCount)
        assertEquals(10.0, dataSource.diagnostics.value.meanSampleIntervalMs!!, 0.01)
        assertEquals(10.0, dataSource.diagnostics.value.p99SampleIntervalMs!!, 0.01)
    }

    private suspend fun connectFully(transport: H2FakeTransport, dataSource: RealBleDeviceDataSource) {
        dataSource.startScan()
        val pod = DeviceDescriptor(
            id = "AA:BB:CC:DD:EE:01",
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

    private fun encodeSingle(seq: Int, t0Us: Long): ByteArray {
        val buf = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x09.toByte())
        buf.put(0x01.toByte())
        buf.putShort(seq.toShort())
        buf.putInt(t0Us.toInt())
        buf.putShort(0); buf.putShort(0); buf.putShort(16384)
        buf.putShort(0); buf.putShort(0); buf.putShort(0)
        return buf.array()
    }

    private fun encodeBatch5(seq: Int, t0Us: Long): ByteArray {
        val buf = ByteBuffer.allocate(78).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x89.toByte())
        buf.put(0x05.toByte())
        buf.putShort(seq.toShort())
        buf.putInt(t0Us.toInt())
        for (i in 0 until 5) {
            buf.putShort((i * 10_000).toShort())
            buf.putShort(0); buf.putShort(0); buf.putShort(16384)
            buf.putShort(0); buf.putShort(0); buf.putShort(0)
        }
        return buf.array()
    }

    private class H2FakeTransport : BleTransport {
        private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 512)
        override val events: Flow<BleTransportEvent> = _events.asSharedFlow()
        var writeSucceeds: Boolean = true

        suspend fun emit(event: BleTransportEvent) = _events.emit(event)
        override fun checkAvailabilityAndPermissions() = DeviceOperationResult.Success
        override suspend fun startScan(config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun stopScan() = DeviceOperationResult.Success
        override suspend fun connect(deviceId: String, config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun disconnect() = DeviceOperationResult.Success
        override suspend fun writeCommand(characteristicUuid: String, payload: ByteArray) = writeSucceeds
        override fun close() = Unit
    }
}
