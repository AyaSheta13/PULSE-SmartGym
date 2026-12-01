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
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuSampleQuality
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationQualityConfig
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
class H5CoordinatorAndCalibrationRegressionTest {

    @Test
    fun calibrationValidator_rejectsConstantRateRotationMixedFlagsAndShortDuration() {
        val base = (0 until 50).map { i ->
            ImuSample(
                deviceTimestampUs = i * 10_000L,
                unwrappedTimestampUs = i * 10_000L,
                sequenceNumber = i,
                batchSampleIndex = 0,
                connectionGeneration = 1L,
                streamEpoch = 0L,
                rawAx = 0, rawAy = 0, rawAz = 0, rawGx = 0, rawGy = 0, rawGz = 0,
                accelXMps2 = 0.0, accelYMps2 = 0.0, accelZMps2 = 9.80665,
                gyroXDps = 0.0, gyroYDps = 0.0, gyroZDps = 0.0,
                quality = ImuSampleQuality(false, false, false, gyroCalApplied = true, rawMode = false),
                origin = HardwareDataOrigin.REAL_BLE,
            )
        }

        // Valid baseline passes
        assertTrue(CalibrationQualityValidator.assessStationaryQuality(base).isValid)

        // Constant-rate rotation (zero std dev, 25 deg/s mean!) must be rejected
        val constRot = base.map { it.copy(gyroZDps = 25.0) }
        val rotReport = CalibrationQualityValidator.assessStationaryQuality(constRot)
        assertFalse(rotReport.isValid)
        assertTrue(rotReport.issues.any { it.contains("Constant angular motion") })

        // Mixed gyroCalApplied must be rejected
        val mixedCal = base.mapIndexed { idx, s ->
            if (idx == 10) s.copy(quality = s.quality.copy(gyroCalApplied = false)) else s
        }
        assertFalse(CalibrationQualityValidator.assessStationaryQuality(mixedCal).isValid)

        // Mixed rawMode must be rejected
        val mixedRaw = base.mapIndexed { idx, s ->
            if (idx == 10) s.copy(quality = s.quality.copy(rawMode = true)) else s
        }
        assertFalse(CalibrationQualityValidator.assessStationaryQuality(mixedRaw).isValid)

        // Conservative transition flag must be rejected
        val conservative = base.mapIndexed { idx, s ->
            if (idx == 5) s.copy(quality = s.quality.copy(conservativeTransition = true)) else s
        }
        assertFalse(CalibrationQualityValidator.assessStationaryQuality(conservative).isValid)

        // Mixed connectionGeneration must be rejected
        val mixedGen = base.mapIndexed { idx, s ->
            if (idx == 20) s.copy(connectionGeneration = 2L) else s
        }
        assertFalse(CalibrationQualityValidator.assessStationaryQuality(mixedGen).isValid)

        // Short capture duration (< 250ms) must be rejected
        val shortDur = base.take(15) // 140 ms
        assertFalse(CalibrationQualityValidator.assessStationaryQuality(shortDur).isValid)
    }

    @Test
    fun coordinator_endToEndCurlAndSquat_enforcesWindowBoundariesAndUnsupportedManual() = runTest(UnconfinedTestDispatcher()) {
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
                statusPacket(flags = 0x13, whoAmI = 0x6A),
                connectionToken = 1L,
            ),
        )

        // Manual-only exercise must remain UnsupportedExercise even when calibrated
        val unsupported = coordinator.resolveReadiness("owner-1", "ex_calf_raise")
        assertTrue(unsupported is PhysicalReadinessResult.UnsupportedExercise)

        // F13: Connected & streaming status without any delivered IMU sample -> DeviceNotReady
        val noSampleYet = coordinator.resolveReadiness("owner-1", "ex_bicep_curl")
        assertTrue(noSampleYet is PhysicalReadinessResult.DeviceNotReady)

        // Emit initial stationary compensated IMU sample
        var seq = 0
        val warmupSample = generatePitchCycle(directionUp = true, amplitudesDeg = emptyList(), upSec = 0.0, holdSec = 0.0, downSec = 0.0, preSamples = 2, startTsUs = 900_000L)
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(seq++, warmupSample), 1L))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(2_000) {
                while (repo.diagnostics.value.latestImuSample == null) {
                    delay(10)
                }
            }
        }

        // Missing calibration -> CalibrationRequired
        val needsCal = coordinator.resolveReadiness("owner-1", "ex_bicep_curl")
        assertTrue("Expected CalibrationRequired, got $needsCal", needsCal is PhysicalReadinessResult.CalibrationRequired)

        // Save valid forearm calibration
        val curlCal = ScopedCalibrationRecord(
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
            confidence = 0.95f,
            calibrationRevision = 100L,
            calibratedAtEpochMs = 100L,
        )
        calRepo.saveValidCalibration(curlCal)

        val readyCurl = coordinator.resolveReadiness("owner-1", "ex_bicep_curl")
        assertTrue(readyCurl is PhysicalReadinessResult.Ready)

        val collectedReps = mutableListOf<DeviceRepEvent>()

        // Start Curl window and inject 1 FULL + 1 PARTIAL rep via raw BLE packets
        val startRes = coordinator.startSetWindow(
            ownerId = "owner-1",
            sessionId = "sess-1",
            exerciseId = "se-1",
            sourceExerciseId = "ex_bicep_curl",
            setIndex = 1,
        )
        assertTrue(startRes is StartWindowResult.Started)
        val ctx = (startRes as StartWindowResult.Started).context
        coordinator.registerWorkoutConsumer(
            WorkoutConsumerBinding(
                consumerId = "test-consumer",
                ownerId = "owner-1",
                sessionId = "sess-1",
                exerciseId = "se-1",
                setIndex = 1,
                windowId = ctx.windowId,
            ),
        ) { rep ->
            collectedReps.add(rep)
            DeliveryTerminalOutcome.ACCEPTED
        }

        val curlSamples = generatePitchCycle(directionUp = true, amplitudesDeg = listOf(110.0, 75.0), upSec = 1.0, holdSec = 0.2, downSec = 1.4)
        curlSamples.chunked(5).forEachIndexed { idx, batch ->
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(seq++, batch), 1L))
            if (idx % 10 == 0) {
                kotlinx.coroutines.yield()
            }
        }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val deadline = System.currentTimeMillis() + 3_000L
            while (collectedReps.size < 2 && System.currentTimeMillis() < deadline) {
                delay(10)
            }
        }
        assertEquals(2, collectedReps.size)

        assertEquals(2, collectedReps.size)
        assertEquals(RepClassification.FULL, collectedReps[0].classification)
        assertEquals(RepClassification.PARTIAL, collectedReps[1].classification)
        assertEquals(MeasurementOrigin.SENSOR_TELEMETRY, collectedReps[0].origin)
        assertEquals(ctx.windowId, collectedReps[0].trackingWindowId)
        assertNull(collectedReps[0].linearRomCm)
        assertTrue((collectedReps[0].angularRomDegrees ?: 0.0) > 90.0)
        assertTrue(coordinator.liveChartState.value.isPhysicalLiveActive)
        assertTrue(coordinator.liveChartState.value.points.isNotEmpty())

        // Finish window: delayed packets after finishSetWindow must NOT emit reps
        coordinator.finishSetWindow()
        val afterFinish = generatePitchCycle(directionUp = true, amplitudesDeg = listOf(110.0), upSec = 1.0, holdSec = 0.2, downSec = 1.0, startTsUs = curlSamples.last().unwrappedTimestampUs + 10_000L)
        afterFinish.chunked(5).forEach { batch ->
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(seq++, batch), 1L))
        }
        delay(50)
        assertEquals(2, collectedReps.size)
        coordinator.unregisterWorkoutConsumer("test-consumer", ctx.windowId)
    }

    private fun statusPacket(flags: Int, whoAmI: Int): ByteArray =
        ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(flags.toByte()); put(whoAmI.toByte())
            putShort(0); putShort(0)
            putShort(0); putShort(0); putShort(0)
            putShort(10000); putShort(247); putInt(5000)
        }.array()

    private fun encodeBatch(seq: Int, batch: List<ImuSample>): ByteArray {
        val buf = ByteBuffer.allocate(8 + batch.size * 14).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x89.toByte()); buf.put(batch.size.toByte()); buf.putShort(seq.toShort())
        val t0 = batch.first().unwrappedTimestampUs
        buf.putInt(t0.toInt())
        batch.forEach { s ->
            buf.putShort((s.unwrappedTimestampUs - t0).toInt().toShort())
            buf.putShort((s.accelXMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s.accelYMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s.accelZMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s.gyroXDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            buf.putShort((s.gyroYDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            buf.putShort((s.gyroZDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
        }
        return buf.array()
    }

    private fun generatePitchCycle(
        directionUp: Boolean,
        amplitudesDeg: List<Double>,
        upSec: Double,
        holdSec: Double,
        downSec: Double,
        preSamples: Int = 40,
        startTsUs: Long = 1_000_000L,
    ): List<ImuSample> {
        val out = mutableListOf<ImuSample>()
        var tUs = startTsUs
        val dtUs = 10_000L
        val g = 9.80665
        val sign = if (directionUp) 1.0 else -1.0
        fun add(pitchDeg: Double, rateDps: Double) {
            val rad = pitchDeg * PI / 180.0
            out.add(
                ImuSample(
                    deviceTimestampUs = tUs, unwrappedTimestampUs = tUs,
                    sequenceNumber = out.size, batchSampleIndex = 0,
                    connectionGeneration = 1L, streamEpoch = 0L,
                    rawAx = 0, rawAy = 0, rawAz = 0, rawGx = 0, rawGy = 0, rawGz = 0,
                    accelXMps2 = -g * sin(rad), accelYMps2 = 0.0, accelZMps2 = g * cos(rad),
                    gyroXDps = 0.0, gyroYDps = rateDps, gyroZDps = 0.0,
                    quality = ImuSampleQuality(false, false, false, true, false),
                    origin = HardwareDataOrigin.REAL_BLE,
                ),
            )
            tUs += dtUs
        }
        repeat(preSamples) { add(0.0, 0.0) }
        for (amp in amplitudesDeg) {
            val nUp = (upSec * 100).toInt().coerceAtLeast(1)
            for (i in 0 until nUp) {
                add(sign * amp * (1.0 - cos(PI * i / nUp)) / 2.0, sign * amp * (PI / (2.0 * upSec)) * sin(PI * i / nUp))
            }
            repeat((holdSec * 100).toInt()) { add(sign * amp, 0.0) }
            val nDown = (downSec * 100).toInt().coerceAtLeast(1)
            for (i in 0 until nDown) {
                add(sign * amp * (1.0 + cos(PI * i / nDown)) / 2.0, -sign * amp * (PI / (2.0 * downSec)) * sin(PI * i / nDown))
            }
            repeat(30) { add(0.0, 0.0) }
        }
        return out
    }

    @Test
    fun v2CalibrationReusePolicy_reusesCompatiblePlacementAndInvalidatesOnIncompatibleOrReconnect() = runTest(UnconfinedTestDispatcher()) {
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
            requireRuntimePlacementConfirmation = true,
            maxSampleStalenessMs = 60_000L,
        )

        val devId = "AA:BB:CC:DD:EE:88"
        val pod = DeviceDescriptor(
            id = devId,
            name = "PULSE-IMU-01",
            profileLabel = "BLE",
            signalLabel = "-40 dBm",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
        )
        repo.startScan()
        transport.emit(BleTransportEvent.DeviceDiscovered(pod))
        repo.connect(devId)
        transport.emit(BleTransportEvent.GattConnected(devId, "PULSE-IMU-01", 1L))
        transport.emit(BleTransportEvent.MtuNegotiated(247, 244, 1L))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, 1L))
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, statusPacket(flags = 0x13, whoAmI = 0x6A), 1L))
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(1, generatePitchCycle(true, emptyList(), 0.5, 0.1, 0.5, preSamples = 5)), 1L))

        val curlProfile = PhysicalImuExerciseCatalog.findProfile("ex_bicep_curl")!!
        val curlCal = ScopedCalibrationRecord(
            ownerId = "owner-1",
            deviceId = devId,
            firmwareSignature = "PULSE_IMU_V1|whoAmI=106",
            exerciseId = "ex_bicep_curl",
            profileId = curlProfile.profileId,
            profileVersion = curlProfile.profileVersion,
            placement = SensorPlacement.FOREARM,
            mountingOrientation = MountingOrientation.IDENTITY,
            gyroBiasXDps = 0f,
            gyroBiasYDps = 0f,
            gyroBiasZDps = 0f,
            referenceRollDeg = 0f,
            referencePitchDeg = 0f,
            confidence = 0.95f,
            calibrationRevision = 100L,
            calibratedAtEpochMs = 100L,
        )
        calRepo.saveValidCalibration(curlCal)
        coordinator.confirmPlacementForCurrentSession(
            ownerId = "owner-1",
            deviceId = devId,
            profileId = curlProfile.profileId,
            profileVersion = curlProfile.profileVersion,
            placement = SensorPlacement.FOREARM,
            calibrationRevision = 100L,
            motionFamily = curlProfile.motionFamily,
            record = curlCal,
        )

        // Same placement, motion family & starting posture (FOREARM Bicep Curl -> DB Preacher Curl) -> reuses calibration!
        assertTrue(coordinator.resolveReadiness("owner-1", "ex_db_preacher_curl") is PhysicalReadinessResult.Ready)

        // Different starting posture/direction on same placement (Tricep Pushdown) -> requires fresh setup!
        assertTrue(coordinator.resolveReadiness("owner-1", "ex_tricep_pushdown") is PhysicalReadinessResult.CalibrationRequired)

        // Incompatible placement (THIGH) -> still requires calibration!
        assertTrue(coordinator.resolveReadiness("owner-1", "ex_back_squat") is PhysicalReadinessResult.CalibrationRequired)

        // Reconnect (new connectionGeneration) -> requires fresh confirmation!
        transport.emit(BleTransportEvent.Disconnected(status = 8, unexpected = true, connectionToken = 1L))
        repo.connect(devId)
        transport.emit(BleTransportEvent.GattConnected(devId, "PULSE-IMU-01", 2L))
        transport.emit(BleTransportEvent.MtuNegotiated(247, 244, 2L))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), 2L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 2L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, 2L))
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, statusPacket(flags = 0x13, whoAmI = 0x6A), 2L))
        transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, encodeBatch(2, generatePitchCycle(true, emptyList(), 0.5, 0.1, 0.5, preSamples = 5, startTsUs = 1_200_000L)), 2L))

        assertTrue(coordinator.resolveReadiness("owner-1", "ex_db_preacher_curl") !is PhysicalReadinessResult.Ready)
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
        private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 512)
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
