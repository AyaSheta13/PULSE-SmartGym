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
    fun gattOperationQueue_synchronousIdleDispatchReceivesRealNonZeroOpId() {
        val ambiguousEvents = mutableListOf<Pair<Long, String>>()
        val queue = GattOperationQueue(onAmbiguousSession = { t, r -> ambiguousEvents.add(t to r) })
        var seenOpIdInInitiate = 0L
        var completedOpId = 0L

        val returnedOpId = queue.enqueue(
            token = 1L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "IdleWrite",
            initiate = { id ->
                seenOpIdInInitiate = id
                true
            },
            onComplete = { id, ok, _ ->
                completedOpId = id
                assertFalse(ok)
            },
        )

        assertTrue(returnedOpId > 0L)
        assertEquals(returnedOpId, seenOpIdInInitiate)
        assertTrue(queue.onTimeout(seenOpIdInInitiate, currentToken = 1L))
        assertEquals(returnedOpId, completedOpId)
        assertEquals(1, ambiguousEvents.size)
    }

    @Test
    fun gattOperationQueue_sameCharacteristicLateCallbackInvalidatesSessionAndNeverCompletesWrongWrite() {
        val ambiguousEvents = mutableListOf<Pair<Long, String>>()
        val queue = GattOperationQueue(onAmbiguousSession = { t, r -> ambiguousEvents.add(t to r) })
        val results = mutableListOf<Triple<Long, Boolean, String?>>()
        var opBInitiated = false

        val opA = queue.enqueue(
            token = 1L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "WriteA",
            initiate = { true },
            onComplete = { id, ok, err -> results.add(Triple(id, ok, err)) },
        )
        val opB = queue.enqueue(
            token = 1L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "WriteB",
            initiate = {
                opBInitiated = true
                true
            },
            onComplete = { id, ok, err -> results.add(Triple(id, ok, err)) },
        )

        // Timeout opA: opB on the same characteristic MUST NOT be dispatched on the ambiguous session
        assertTrue(queue.onTimeout(opA, currentToken = 1L))
        assertFalse(opBInitiated)
        assertEquals(null, queue.activeOperationId())
        assertEquals(2, results.size)
        assertFalse(results[0].second)
        assertFalse(results[1].second)
        assertEquals(1, ambiguousEvents.size)

        // Late callback from opA is rejected as ambiguous and never completes a newer connection (token=2)
        val lateRes = queue.onCharacteristicWrite(
            token = 1L,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            gattStatus = 0,
        )
        assertEquals(CallbackMatchStatus.AMBIGUOUS_LATE_OR_MISMATCHED, lateRes.status)

        // Fresh connection token=2 succeeds cleanly on the same characteristic
        val opC = queue.enqueue(
            token = 2L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "WriteC_NewSession",
            initiate = { true },
            onComplete = { id, ok, err -> results.add(Triple(id, ok, err)) },
        )
        // Stale token=1 callback while token=2 is active must be ignored
        val staleRes = queue.onCharacteristicWrite(
            token = 1L,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            gattStatus = 0,
        )
        assertEquals(CallbackMatchStatus.IGNORED_STALE_TOKEN, staleRes.status)
        assertEquals(opC, queue.activeOperationId())

        val matchC = queue.onCharacteristicWrite(
            token = 2L,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            gattStatus = 0,
        )
        assertEquals(CallbackMatchStatus.MATCHED_SUCCESS, matchC.status)
        assertTrue(results.last().second)
    }

    @Test
    fun gattOperationQueue_cancelQueuedOperationBeforeDispatchPreventsExecution() {
        val queue = GattOperationQueue()
        val initiated = mutableListOf<String>()
        val completed = mutableListOf<Pair<String, Boolean>>()

        queue.enqueue(
            token = 1L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "Op1",
            initiate = { initiated.add("Op1"); true },
            onComplete = { _, ok, _ -> completed.add("Op1" to ok) },
        )
        val op2 = queue.enqueue(
            token = 1L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "Op2_Canceled",
            initiate = { initiated.add("Op2"); true },
            onComplete = { _, ok, _ -> completed.add("Op2" to ok) },
        )
        queue.enqueue(
            token = 1L,
            kind = GattOpKind.READ_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "Op3",
            initiate = { initiated.add("Op3"); true },
            onComplete = { _, ok, _ -> completed.add("Op3" to ok) },
        )

        assertEquals(GattCancelResult.REMOVED_BEFORE_DISPATCH, queue.cancel(op2, "Caller timeout"))
        assertEquals(listOf("Op1"), initiated)

        // Complete Op1 -> Op3 runs next, Op2 is NEVER initiated
        queue.onCharacteristicWrite(1L, BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 0)
        assertEquals(listOf("Op1", "Op3"), initiated)
        queue.onCharacteristicRead(1L, BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 0)
        assertEquals(listOf("Op2" to false, "Op1" to true, "Op3" to true), completed)
    }

    @Test
    fun gattOperationQueue_cancelInFlightOperationInvalidatesRemainingQueue() {
        val queue = GattOperationQueue()
        var op2Initiated = false
        val completed = mutableListOf<Pair<String, Boolean>>()

        val op1 = queue.enqueue(
            token = 1L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "Op1",
            initiate = { true },
            onComplete = { _, ok, _ -> completed.add("Op1" to ok) },
        )
        queue.enqueue(
            token = 1L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "Op2",
            initiate = { op2Initiated = true; true },
            onComplete = { _, ok, _ -> completed.add("Op2" to ok) },
        )

        assertEquals(GattCancelResult.IN_FLIGHT_AMBIGUOUS, queue.cancel(op1, "In-flight cancel"))
        assertFalse(op2Initiated)
        assertEquals(null, queue.activeOperationId())
        assertEquals(listOf("Op1" to false, "Op2" to false), completed)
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

    @Test
    fun gattOperationQueue_invalidatedTokenRejectsSubsequentEnqueuesAtomically() {
        val queue = GattOperationQueue(onAmbiguousSession = { _, _ -> })
        assertFalse(queue.isTokenInvalidated(1L))
        queue.invalidateToken(1L, "Test timeout")
        assertTrue(queue.isTokenInvalidated(1L))

        var initiated = false
        var completedOk = true
        val opId = queue.enqueue(
            token = 1L,
            kind = GattOpKind.WRITE_CHARACTERISTIC,
            characteristicUuid = BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
            description = "LateWrite",
            initiate = {
                initiated = true
                true
            },
            onComplete = { _, ok, _ ->
                completedOk = ok
            },
        )
        assertTrue(opId > 0L)
        assertFalse(initiated)
        assertFalse(completedOk)
    }

    @Test
    fun dataSource_rejectsStaleTransportTokenEventsAfterReconnect() = runTest(UnconfinedTestDispatcher()) {
        val transport = H2FakeTransport()
        var nowNs = 1_000_000_000L
        val dataSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            scope = backgroundScope,
            timeProviderMs = { nowNs / 1_000_000L },
            monotonicTimeNs = { nowNs },
        )

        val pod = DeviceDescriptor(
            id = "AA:BB:CC:DD:EE:01",
            name = "PULSE-IMU-01",
            profileLabel = "BLE GATT",
            signalLabel = "-50 dBm",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
        )
        dataSource.startScan()
        transport.emit(BleTransportEvent.DeviceDiscovered(pod))
        dataSource.connect(pod.id) // token becomes 1
        transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, connectionToken = 1L))
        dataSource.disconnect()
        dataSource.connect(pod.id) // token becomes 2
        transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, connectionToken = 2L))

        // Late disconnect/error from token 1 must NOT tear down connection 2
        transport.emit(BleTransportEvent.Disconnected(status = 19, unexpected = true, connectionToken = 1L))
        delay(50)
        assertEquals(DeviceConnectionState.CONNECTING, dataSource.connectionState.value.phase)
    }

    @Test
    fun dataSource_periodicControlStatusStreamingTrue_doesNotClearStalledStreamState() = runTest(UnconfinedTestDispatcher()) {
        val transport = H2FakeTransport()
        var nowNs = 1_000_000_000L
        val dataSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            scope = backgroundScope,
            timeProviderMs = { nowNs / 1_000_000L },
            monotonicTimeNs = { nowNs },
        )
        connectFully(transport, dataSource)

        // Emit one IMU sample to enter STREAMING
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                encodeSingle(seq = 1, t0Us = 1_000_000L),
            ),
        )
        delay(50)
        assertEquals(ImuStreamState.STREAMING, dataSource.diagnostics.value.streamState)

        // Advance monotonic clock past stall threshold (> 1500 ms) so watchdog marks STALLED
        nowNs += 2_000_000_000L
        delay(600)
        assertEquals(ImuStreamState.STALLED, dataSource.diagnostics.value.streamState)

        // Periodic ControlStatus with streaming=true must NOT falsely restore STREAMING without real IMU data
        val statusPayload = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(0x13.toByte()) // flags: IMU_OK(0x01) | GYRO_CAL(0x02) | STREAMING(0x10)
            put(0x6A.toByte()) // whoAmI
            putShort(0) // i2cErrors
            putShort(0) // dropped
            putShort(0); putShort(0); putShort(0) // gyro bias
            putShort(10000) // rate 100.00 Hz
            putShort(247) // mtu
            putInt(5000) // uptime
        }.array()
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                statusPayload,
            ),
        )
        delay(50)
        assertEquals(ImuStreamState.STALLED, dataSource.diagnostics.value.streamState)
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
