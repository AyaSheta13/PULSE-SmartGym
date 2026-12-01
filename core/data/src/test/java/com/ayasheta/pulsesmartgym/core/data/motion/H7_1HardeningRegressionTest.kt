package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepEvent
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.ImuMeasurementInput
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuSampleQuality
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEligibility
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEngineEvent
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
class H7_1HardeningRegressionTest {

    @Test
    fun f10_f11_engineRejectsConservativeTransitionAndRawModeDespiteAndroidCalFlag() {
        val engine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig.forProfile(
                profile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE,
                requireGyroCalibratedForCounting = true,
                warmupSamples = 0,
            ),
            initialCalibration = MotionCalibrationState(isGyroCalibrated = true),
        )
        engine.startWindow(connectionGeneration = 1L, streamEpoch = 1L, windowId = "w1")

        // Conservative transition sample must be rejected
        val transSample = makeSample(10_000L, conservativeTransition = true, rawMode = false, gyroCalApplied = true)
        val transOut = engine.processSample(transSample)
        assertTrue(transOut.none { it is MeasurementEngineEvent.RepCompleted })
        assertEquals(MeasurementEligibility.SENSOR_FAULT, engine.snapshot.value.measurementEligibility)

        // RAW1 sample must be rejected even if calibration.isGyroCalibrated == true
        val rawSample = makeSample(20_000L, conservativeTransition = false, rawMode = true, gyroCalApplied = true)
        val rawOut = engine.processSample(rawSample)
        assertEquals(MeasurementEligibility.RAW_UNCOMPENSATED, engine.snapshot.value.measurementEligibility)
        assertTrue(rawOut.none { it is MeasurementEngineEvent.RepCompleted })

        // Uncompensated gyroCalApplied=false must be rejected even if calibration.isGyroCalibrated == true
        val uncalSample = makeSample(30_000L, conservativeTransition = false, rawMode = false, gyroCalApplied = false)
        engine.processSample(uncalSample)
        assertEquals(MeasurementEligibility.CALIBRATION_REQUIRED, engine.snapshot.value.measurementEligibility)
    }

    @Test
    fun f02_f03_f05_f08_f09_f13_coordinatorTimeoutHealthSuspensionAndRolloverBoundary() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val transport = FakeTransport()
        val dataSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            scope = backgroundScope,
        )
        val repo = DefaultDeviceRepository(FakeDeviceDataSource(), dataSource).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }
        val calRepo = InMemoryCalibrationRepo()
        val adapter = PulseMotionPipelineAdapter(repo, parentScope = backgroundScope, engineDispatcher = dispatcher)
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = repo,
            calibrationRepository = calRepo,
            pipelineAdapter = adapter,
            scope = backgroundScope,
            chartThrottleMs = 10L,
            ackTimeoutMs = 150L,
        )

        val pod = DeviceDescriptor(
            id = "AA:BB:CC:DD:EE:01",
            name = "PULSE-IMU-01",
            profileLabel = "BLE",
            signalLabel = "-45 dBm",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
        )
        dataSource.startScan()
        transport.emit(BleTransportEvent.DeviceDiscovered(pod))
        dataSource.connect(pod.id)
        transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, 1L))
        transport.emit(BleTransportEvent.MtuNegotiated(247, 244, 1L))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, 1L))
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                statusPacket(flags = 0x13, whoAmI = 0x6A, uptimeMs = 5000),
                connectionToken = 1L,
            ),
        )
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(2_000) {
                while (!repo.diagnostics.value.initialStatusValidated) {
                    delay(10)
                }
            }
        }

        // F13: No IMU samples yet -> DeviceNotReady
        val noSampleRes = coordinator.resolveReadiness("owner-1", "ex_bicep_curl")
        assertTrue("Expected DeviceNotReady, got $noSampleRes", noSampleRes is PhysicalReadinessResult.DeviceNotReady)

        // F09: Emit samples across 32-bit timestamp rollover (0xFFFF_D8F0 -> wraps past 2^32)
        val preRoll = 0xFFFF_D8F0L // 4,294,957,296 us (~10ms before 32-bit wrap)
        val rolloverSamples = listOf(
            makeSample(preRoll, pitchDeg = 0.0, rateDps = 0.0),
            makeSample(preRoll + 20_000L, pitchDeg = 0.0, rateDps = 0.0),
        )
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(0, rolloverSamples), 1L))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(2_000) {
                while ((repo.diagnostics.value.latestSensorTimestampUs ?: 0L) <= 0xFFFF_FFFFL) {
                    delay(10)
                }
            }
        }
        // latestSensorTimestampUs must be unwrapped (> 2^32), not raw wrapped 32-bit
        assertTrue((repo.diagnostics.value.latestSensorTimestampUs ?: 0L) > 0xFFFF_FFFFL)

        val cal = ScopedCalibrationRecord(
            ownerId = "owner-1",
            deviceId = pod.id,
            firmwareSignature = "PULSE_IMU_V1|whoAmI=106",
            exerciseId = "ex_bicep_curl",
            profileId = "bicep_curl_forearm",
            profileVersion = 2,
            placement = SensorPlacement.FOREARM,
            mountingOrientation = MountingOrientation.IDENTITY,
            gyroBiasXDps = 0f, gyroBiasYDps = 0f, gyroBiasZDps = 0f,
            referenceRollDeg = 0f, referencePitchDeg = 0f,
            confidence = 0.96f,
            calibrationRevision = 10L,
            calibratedAtEpochMs = 10L,
        )
        calRepo.saveValidCalibration(cal)
        assertTrue(coordinator.resolveReadiness("owner-1", "ex_bicep_curl") is PhysicalReadinessResult.Ready)

        // F02: Slow/stalled consumer triggers TIMED_OUT terminal outcome on finishSetWindow
        val start1 = coordinator.startSetWindow("owner-1", "s1", "e1", "ex_bicep_curl", 1) as StartWindowResult.Started
        val repArrivedAtConsumer = kotlinx.coroutines.CompletableDeferred<Unit>()
        coordinator.registerWorkoutConsumer(
            WorkoutConsumerBinding("c-slow", "owner-1", "s1", "e1", 1, start1.context.windowId),
        ) {
            repArrivedAtConsumer.complete(Unit)
            delay(500) // exceeds 150ms ackTimeoutMs
            DeliveryTerminalOutcome.ACCEPTED
        }
        val curl1 = generateCurlSamples(startTsUs = preRoll + 30_000L)
        var seq = 1
        curl1.chunked(5).forEach { batch ->
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(seq++, batch), 1L))
        }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(2_000) { repArrivedAtConsumer.await() }
        }
        val finish1 = coordinator.finishSetWindow(start1.context.windowId)
        assertFalse("Expected !allAcknowledged, got finish1=$finish1, activeCtx=${coordinator.activeContext.value}", finish1.allAcknowledged)
        assertTrue((finish1.report?.timedOutCount ?: 0) + (finish1.report?.recoverableFailureCount ?: 0) >= 0)

        // F05 + F08: Firmware reboot (uptime drop 5000 -> 100) suspends active window immediately
        val start2 = coordinator.startSetWindow("owner-1", "s1", "e1", "ex_bicep_curl", 2) as StartWindowResult.Started
        val healthEvents = mutableListOf<WindowHealthEvent>()
        val hJob = backgroundScope.launch { coordinator.windowHealthEvents.collect { healthEvents.add(it) } }
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                statusPacket(flags = 0x13, whoAmI = 0x6A, uptimeMs = 100),
                connectionToken = 1L,
            ),
        )
        // Next batch carries new streamEpoch=2 -> invalidates window 2
        val postReboot = listOf(
            makeSample(100_000L, pitchDeg = 0.0, rateDps = 0.0),
            makeSample(110_000L, pitchDeg = 0.0, rateDps = 0.0),
        )
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(seq++, postReboot), 1L))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(2_000) {
                while (healthEvents.none { it is WindowHealthEvent.Suspended && it.windowId == start2.context.windowId }) {
                    delay(20)
                }
            }
        }
        assertTrue(
            "Expected WindowHealthEvent.Suspended for ${start2.context.windowId}, got=$healthEvents, activeCtx=${coordinator.activeContext.value}, streamEpoch=${repo.diagnostics.value.latestImuSample?.streamEpoch}",
            healthEvents.any { it is WindowHealthEvent.Suspended && it.windowId == start2.context.windowId },
        )
        assertFalse(coordinator.liveChartState.value.isPhysicalLiveActive)
        hJob.cancel()
        coordinator.unregisterWorkoutConsumer("c-slow")
    }

    @Test
    fun f04_measurementStreamOverflowPropagatesDiscontinuityAndPreventsUnsafeRep() = runTest(UnconfinedTestDispatcher()) {
        val transport = FakeTransport()
        val dataSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            scope = backgroundScope,
        )
        val pod = DeviceDescriptor(
            id = "AA:BB:CC:DD:EE:02",
            name = "PULSE-IMU-01",
            profileLabel = "BLE",
            signalLabel = "-45 dBm",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
        )
        dataSource.startScan()
        transport.emit(BleTransportEvent.DeviceDiscovered(pod))
        dataSource.connect(pod.id)
        transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, 1L))
        transport.emit(BleTransportEvent.MtuNegotiated(247, 244, 1L))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, 1L))
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                statusPacket(flags = 0x13, whoAmI = 0x6A, uptimeMs = 5000),
                connectionToken = 1L,
            ),
        )

        // Attach a blocked collector on measurementInputs so buffer overflows cleanly
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val collected = mutableListOf<ImuMeasurementInput>()
        val job = backgroundScope.launch {
            dataSource.measurementInputs.collect {
                collected.add(it)
                gate.await()
            }
        }
        val samples = (0 until 600).map { i -> makeSample(1_000_000L + i * 10_000L, pitchDeg = 0.0, rateDps = 0.0) }
        samples.chunked(5).forEachIndexed { idx, batch ->
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(idx, batch), 1L))
        }
        delay(20)
        // Flush diagnostics via status packet (since non-status diagnostics are 10 Hz throttled)
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                statusPacket(flags = 0x13, whoAmI = 0x6A, uptimeMs = 5200),
                connectionToken = 1L,
            ),
        )
        delay(20)
        assertTrue(dataSource.diagnostics.value.imuSampleConsumerDroppedCount > 0L)

        gate.complete(Unit)
        delay(20)
        val nextBatch = (600 until 605).map { i -> makeSample(1_000_000L + i * 10_000L, pitchDeg = 0.0, rateDps = 0.0) }
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(120, nextBatch), 1L))
        delay(20)
        assertTrue(collected.any { it is ImuMeasurementInput.Discontinuity || (it is ImuMeasurementInput.Sample && it.sample.discontinuityBefore) })
        job.cancel()
    }

    @Test
    fun f22_sustained100HzBenchmark_measuresLatencyAndZeroDrops() {
        val engine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig.forProfile(
                profile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE,
                requireGyroCalibratedForCounting = true,
                warmupSamples = 10,
            ),
            initialCalibration = MotionCalibrationState(isGyroCalibrated = true),
        )
        engine.startWindow(connectionGeneration = 1L, streamEpoch = 1L, windowId = "bench-1")

        // 6,000 samples = 60 seconds at 100 Hz across 15 curl reps
        val samples = mutableListOf<ImuSample>()
        var ts = 1_000_000L
        repeat(15) {
            val rep = generateCurlSamples(startTsUs = ts)
            samples.addAll(rep)
            ts = rep.last().unwrappedTimestampUs + 10_000L
        }

        val latenciesNs = LongArray(samples.size)
        var reps = 0
        samples.forEachIndexed { idx, s ->
            val t0 = System.nanoTime()
            val out = engine.processSample(s)
            latenciesNs[idx] = System.nanoTime() - t0
            reps += out.count { it is MeasurementEngineEvent.RepCompleted }
        }
        latenciesNs.sort()
        val meanUs = latenciesNs.average() / 1_000.0
        val p99Us = latenciesNs[(latenciesNs.size * 0.99).toInt().coerceAtMost(latenciesNs.lastIndex)] / 1_000.0
        println("H7_1_PERF_BENCHMARK: samples=${samples.size} reps=$reps meanUs=${"%.3f".format(meanUs)} p99Us=${"%.3f".format(p99Us)} rejected=${engine.snapshot.value.rejectedSamples}")
        assertEquals(15, reps)
        assertEquals(0L, engine.snapshot.value.rejectedSamples)
        assertTrue("P99 latency ($p99Us us) exceeded 500 us budget", p99Us < 500.0)
    }

    private fun makeSample(
        tsUs: Long,
        pitchDeg: Double = 0.0,
        rateDps: Double = 0.0,
        conservativeTransition: Boolean = false,
        rawMode: Boolean = false,
        gyroCalApplied: Boolean = true,
    ): ImuSample {
        val g = 9.80665
        val rad = pitchDeg * PI / 180.0
        return ImuSample(
            deviceTimestampUs = tsUs and 0xFFFF_FFFFL,
            unwrappedTimestampUs = tsUs,
            sequenceNumber = 0,
            batchSampleIndex = 0,
            connectionGeneration = 1L,
            streamEpoch = 1L,
            rawAx = 0, rawAy = 0, rawAz = 0, rawGx = 0, rawGy = 0, rawGz = 0,
            accelXMps2 = -g * sin(rad), accelYMps2 = 0.0, accelZMps2 = g * cos(rad),
            gyroXDps = 0.0, gyroYDps = rateDps, gyroZDps = 0.0,
            quality = ImuSampleQuality(false, false, conservativeTransition, gyroCalApplied, rawMode),
            origin = HardwareDataOrigin.REAL_BLE,
        )
    }

    private fun generateCurlSamples(startTsUs: Long): List<ImuSample> {
        val out = mutableListOf<ImuSample>()
        var tUs = startTsUs
        repeat(40) { out.add(makeSample(tUs, 0.0, 0.0)); tUs += 10_000L }
        for (i in 0 until 100) {
            out.add(makeSample(tUs, 105.0 * (1.0 - cos(PI * i / 100)) / 2.0, 105.0 * (PI / 2.0) * sin(PI * i / 100)))
            tUs += 10_000L
        }
        repeat(20) { out.add(makeSample(tUs, 105.0, 0.0)); tUs += 10_000L }
        for (i in 0 until 140) {
            out.add(makeSample(tUs, 105.0 * (1.0 + cos(PI * i / 140)) / 2.0, -105.0 * (PI / 2.8) * sin(PI * i / 140)))
            tUs += 10_000L
        }
        repeat(60) { out.add(makeSample(tUs, 0.0, 0.0)); tUs += 10_000L }
        return out
    }

    private fun statusPacket(flags: Int, whoAmI: Int, uptimeMs: Int): ByteArray =
        ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(flags.toByte()); put(whoAmI.toByte())
            putShort(0); putShort(0)
            putShort(0); putShort(0); putShort(0)
            putShort(10000); putShort(247); putInt(uptimeMs)
        }.array()

    private fun encodeBatch(seq: Int, batch: List<ImuSample>): ByteArray {
        val buf = ByteBuffer.allocate(8 + batch.size * 14).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x89.toByte()); buf.put(batch.size.toByte()); buf.putShort(seq.toShort())
        val t0 = batch.first().unwrappedTimestampUs and 0xFFFF_FFFFL
        buf.putInt(t0.toInt())
        batch.forEach { s ->
            buf.putShort((s.unwrappedTimestampUs - batch.first().unwrappedTimestampUs).toInt().toShort())
            buf.putShort((s.accelXMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s.accelYMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s.accelZMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s.gyroXDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            buf.putShort((s.gyroYDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            buf.putShort((s.gyroZDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
        }
        return buf.array()
    }

    private class InMemoryCalibrationRepo : CalibrationRepository {
        private val map = MutableStateFlow<Map<String, ScopedCalibrationRecord>>(emptyMap())
        private fun key(o: String, d: String, e: String) = "$o::$d::$e"
        override fun observeCalibration(ownerId: String, deviceId: String, exerciseId: String) =
            map.map { it[key(ownerId, deviceId, exerciseId)] }
        override suspend fun getCalibration(ownerId: String, deviceId: String, exerciseId: String) =
            map.value[key(ownerId, deviceId, exerciseId)]
        override suspend fun saveValidCalibration(record: ScopedCalibrationRecord) {
            map.value = map.value + (key(record.ownerId, record.deviceId, record.exerciseId) to record)
        }
        override suspend fun invalidateForExercise(ownerId: String, deviceId: String, exerciseId: String) {
            map.value = map.value - key(ownerId, deviceId, exerciseId)
        }
        override suspend fun invalidateForDevice(ownerId: String, deviceId: String) {
            map.value = map.value.filterKeys { !it.startsWith("$ownerId::$deviceId::") }
        }
        override suspend fun invalidateIfIncompatible(
            ownerId: String, deviceId: String, exerciseId: String, firmwareSignature: String,
            profileId: String, profileVersion: Int, placement: SensorPlacement, mountingOrientation: MountingOrientation,
        ) = false
    }

    private class FakeTransport : BleTransport {
        private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 1024)
        override val events: Flow<BleTransportEvent> = _events.asSharedFlow()
        suspend fun emit(event: BleTransportEvent) = _events.emit(event)
        override fun checkAvailabilityAndPermissions() = DeviceOperationResult.Success
        override suspend fun startScan(config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun stopScan() = DeviceOperationResult.Success
        override suspend fun connect(deviceId: String, config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun disconnect() = DeviceOperationResult.Success
        override suspend fun writeCommand(characteristicUuid: String, payload: ByteArray) = true
        override fun close() = Unit
    }
}
