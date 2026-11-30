package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.motion.MotionEngineSnapshot
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * H8-A Final Closure regression tests for R01 (FinishWindowReport), R02 (Atomic Startup),
 * R06 (Authoritative windowLifecycleState), and R07 (Runtime Placement & Sample Freshness).
 */
class H8_AFinalClosureCoordinatorTest {

    @Test
    fun r01_finishWindowReport_distinguishesUnexpectedRejectionFromIntentionalRejection() {
        val unexpected = FinishWindowReport(
            snapshot = MotionEngineSnapshot(),
            allAcknowledged = false,
            timedOutCount = 0,
            rejectedCount = 1,
            canceledCount = 0,
            recoverableFailureCount = 0,
            outcomes = mapOf("e1" to DeliveryTerminalOutcome.REJECTED),
            intentionalRejectedCount = 0,
        )
        assertTrue(unexpected.hasUnresolvedOrLostDeliveries)

        val intentionalOnly = FinishWindowReport(
            snapshot = MotionEngineSnapshot(),
            allAcknowledged = true,
            timedOutCount = 0,
            rejectedCount = 0,
            canceledCount = 0,
            recoverableFailureCount = 0,
            outcomes = mapOf("e2" to DeliveryTerminalOutcome.INTENTIONALLY_REJECTED),
            intentionalRejectedCount = 1,
        )
        assertFalse(intentionalOnly.hasUnresolvedOrLostDeliveries)
    }

    @Test
    fun r02_atomicStartupHandshake_abortsCleanlyWhenOnWindowAllocatedRejects() = runBlocking {
        val nowMs = AtomicLong(System.currentTimeMillis())
        val transport = TestBleTransport()
        val realSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
        )
        val repo = DefaultDeviceRepository(FakeDeviceDataSource(), realSource).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }
        val calRepo = InMemoryCalibrationRepo()
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = repo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = repo),
            timeProviderMs = { nowMs.get() },
            requireRuntimePlacementConfirmation = true,
        )

        connectAndStreamSample(repo, transport, "AA:BB:CC:DD:EE:10", 1L, uptimeMs = 5_000)
        calRepo.saveValidCalibration(
            ScopedCalibrationRecord(
                ownerId = "u1",
                deviceId = "AA:BB:CC:DD:EE:10",
                firmwareSignature = "PULSE_IMU_V1|whoAmI=106",
                exerciseId = "ex_bicep_curl",
                profileId = "bicep_curl_forearm",
                profileVersion = 2,
                placement = SensorPlacement.FOREARM,
                mountingOrientation = MountingOrientation.IDENTITY,
                gyroBiasXDps = 0f,
                gyroBiasYDps = 0f,
                gyroBiasZDps = 0f,
                referenceRollDeg = 0f,
                referencePitchDeg = 0f,
                confidence = 0.98f,
                calibrationRevision = 1L,
                calibratedAtEpochMs = nowMs.get(),
            ),
        )
        coordinator.confirmPlacementForCurrentSession(
            ownerId = "u1",
            deviceId = "AA:BB:CC:DD:EE:10",
            profileId = "bicep_curl_forearm",
            profileVersion = 2,
            placement = SensorPlacement.FOREARM,
            calibrationRevision = 1L,
        )

        val result = coordinator.startSetWindow(
            ownerId = "u1",
            sessionId = "s1",
            exerciseId = "ex1",
            sourceExerciseId = "ex_bicep_curl",
            setIndex = 1,
            consumerId = "c1",
            onDelivery = { DeliveryTerminalOutcome.ACCEPTED },
            onWindowAllocated = { false },
        )
        assertTrue(result is StartWindowResult.Failed)
        assertEquals(WindowLifecycleStatus.CANCELED, coordinator.windowLifecycleState.value.status)
        assertEquals(null, coordinator.activeContext.value)
    }

    @Test
    fun r06_and_r07_lifecycleStateSuspendsOnFault_andStatusPacketDoesNotRefreshSampleFreshness() = runBlocking {
        val nowMs = AtomicLong(System.currentTimeMillis())
        val transport = TestBleTransport()
        val realSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
        )
        val repo = DefaultDeviceRepository(FakeDeviceDataSource(), realSource).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }
        val calRepo = InMemoryCalibrationRepo()
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = repo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = repo),
            maxSampleStalenessMs = 1_500L,
            timeProviderMs = { nowMs.get() },
            requireRuntimePlacementConfirmation = true,
        )

        val devId = "AA:BB:CC:DD:EE:11"
        connectAndStreamSample(repo, transport, devId, 1L, uptimeMs = 5_000)
        calRepo.saveValidCalibration(
            ScopedCalibrationRecord(
                ownerId = "u1",
                deviceId = devId,
                firmwareSignature = "PULSE_IMU_V1|whoAmI=106",
                exerciseId = "ex_bicep_curl",
                profileId = "bicep_curl_forearm",
                profileVersion = 2,
                placement = SensorPlacement.FOREARM,
                mountingOrientation = MountingOrientation.IDENTITY,
                gyroBiasXDps = 0f,
                gyroBiasYDps = 0f,
                gyroBiasZDps = 0f,
                referenceRollDeg = 0f,
                referencePitchDeg = 0f,
                confidence = 0.98f,
                calibrationRevision = 1L,
                calibratedAtEpochMs = nowMs.get(),
            ),
        )
        // Before confirmPlacementForCurrentSession: must require placement confirmation (R07)
        assertTrue(coordinator.resolveReadiness("u1", "ex_bicep_curl") is PhysicalReadinessResult.CalibrationRequired)

        coordinator.confirmPlacementForCurrentSession(
            ownerId = "u1",
            deviceId = devId,
            profileId = "bicep_curl_forearm",
            profileVersion = 2,
            placement = SensorPlacement.FOREARM,
            calibrationRevision = 1L,
        )
        assertTrue(coordinator.resolveReadiness("u1", "ex_bicep_curl") is PhysicalReadinessResult.Ready)

        // Advance coordinator clock past staleness and send ONLY a status packet -> sample freshness MUST STILL be stale (R07)
        nowMs.set(System.currentTimeMillis() + 5_000L)
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                buildStatus(flags = 0x13, whoAmI = 0x6A, uptimeMs = 7_500),
                connectionToken = 1L,
            ),
        )
        delay(40)
        assertTrue(coordinator.resolveReadiness("u1", "ex_bicep_curl") is PhysicalReadinessResult.DeviceNotReady)

        // Emit fresh IMU sample -> Ready again, and start window (consecutive set reuse preserved)
        nowMs.set(System.currentTimeMillis())
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                encodeBatch(2, listOf(doubleArrayOf(600_000.0, 0.0, 9.80665, 0.0), doubleArrayOf(610_000.0, 0.0, 9.80665, 0.0))),
                connectionToken = 1L,
            ),
        )
        delay(40)
        val started = coordinator.startSetWindow(
            ownerId = "u1",
            sessionId = "s1",
            exerciseId = "ex1",
            sourceExerciseId = "ex_bicep_curl",
            setIndex = 1,
            consumerId = "c1",
            onDelivery = { DeliveryTerminalOutcome.ACCEPTED },
        )
        assertTrue(started is StartWindowResult.Started)
        assertEquals(WindowLifecycleStatus.ACTIVE, coordinator.windowLifecycleState.value.status)

        // Firmware reboot (uptimeMs drops from 7500 -> 100) + sensor fault -> WindowLifecycleStatus.SUSPENDED (R06)
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                buildStatus(flags = 0x00, whoAmI = 0x6A, uptimeMs = 100),
                connectionToken = 1L,
            ),
        )
        kotlinx.coroutines.withTimeout(3_000) {
            coordinator.windowLifecycleState.first { it.status == WindowLifecycleStatus.SUSPENDED }
        }
        // After firmware reboot, placement confirmation is invalidated (R07)
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                buildStatus(flags = 0x13, whoAmI = 0x6A, uptimeMs = 200),
                connectionToken = 1L,
            ),
        )
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                encodeBatch(3, listOf(doubleArrayOf(620_000.0, 0.0, 9.80665, 0.0), doubleArrayOf(630_000.0, 0.0, 9.80665, 0.0))),
                connectionToken = 1L,
            ),
        )
        delay(40)
        assertTrue(coordinator.resolveReadiness("u1", "ex_bicep_curl") is PhysicalReadinessResult.CalibrationRequired)
    }

    private suspend fun connectAndStreamSample(
        repo: DefaultDeviceRepository,
        transport: TestBleTransport,
        deviceId: String,
        token: Long,
        uptimeMs: Int,
    ) {
        repo.startScan()
        val pod = DeviceDescriptor(
            id = deviceId,
            name = "PULSE-IMU-01",
            profileLabel = "BLE",
            signalLabel = "-45 dBm",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
        )
        transport.emit(BleTransportEvent.DeviceDiscovered(pod))
        repo.connect(pod.id)
        transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, token))
        transport.emit(BleTransportEvent.MtuNegotiated(247, 244, token))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), token))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, token))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, token))
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                buildStatus(flags = 0x13, whoAmI = 0x6A, uptimeMs = uptimeMs),
                connectionToken = token,
            ),
        )
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                encodeBatch(1, listOf(doubleArrayOf(500_000.0, 0.0, 9.80665, 0.0), doubleArrayOf(510_000.0, 0.0, 9.80665, 0.0))),
                connectionToken = token,
            ),
        )
        kotlinx.coroutines.withTimeout(3_000) {
            repo.linkState.first { it.phase == DeviceConnectionState.CONNECTED }
            repo.diagnostics.first { it.latestImuSample != null }
        }
    }

    private fun buildStatus(flags: Int, whoAmI: Int, uptimeMs: Int): ByteArray =
        ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(flags.toByte()); put(whoAmI.toByte())
            putShort(0); putShort(0); putShort(0); putShort(0); putShort(0)
            putShort(10000); putShort(247); putInt(uptimeMs)
        }.array()

    private fun encodeBatch(seq: Int, batch: List<DoubleArray>): ByteArray {
        val buf = ByteBuffer.allocate(8 + batch.size * 14).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x89.toByte()); buf.put(batch.size.toByte()); buf.putShort(seq.toShort())
        val t0 = batch.first()[0].toLong()
        buf.putInt(t0.toInt())
        batch.forEach { row ->
            buf.putShort((row[0].toLong() - t0).toInt().toShort())
            buf.putShort((row[1] / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort(0)
            buf.putShort((row[2] / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort(0)
            buf.putShort((row[3] * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            buf.putShort(0)
        }
        return buf.array()
    }

    private class InMemoryCalibrationRepo : CalibrationRepository {
        private val store = MutableStateFlow<Map<String, ScopedCalibrationRecord>>(emptyMap())
        private fun key(o: String, d: String, e: String) = "$o|$d|$e"
        override fun observeCalibration(ownerId: String, deviceId: String, exerciseId: String): Flow<ScopedCalibrationRecord?> =
            store.map { it[key(ownerId, deviceId, exerciseId)] }
        override suspend fun getCalibration(ownerId: String, deviceId: String, exerciseId: String): ScopedCalibrationRecord? =
            store.value[key(ownerId, deviceId, exerciseId)]
        override suspend fun saveValidCalibration(record: ScopedCalibrationRecord) {
            store.value = store.value + (key(record.ownerId, record.deviceId, record.exerciseId) to record)
        }
        override suspend fun invalidateForExercise(ownerId: String, deviceId: String, exerciseId: String) {
            store.value = store.value - key(ownerId, deviceId, exerciseId)
        }
        override suspend fun invalidateForDevice(ownerId: String, deviceId: String) {
            store.value = store.value.filterKeys { !it.startsWith("$ownerId|$deviceId|") }
        }
        override suspend fun invalidateIfIncompatible(
            ownerId: String,
            deviceId: String,
            exerciseId: String,
            firmwareSignature: String,
            profileId: String,
            profileVersion: Int,
            placement: SensorPlacement,
            mountingOrientation: MountingOrientation,
        ): Boolean {
            val cur = getCalibration(ownerId, deviceId, exerciseId) ?: return false
            if (cur.firmwareSignature != firmwareSignature || cur.profileId != profileId || cur.profileVersion != profileVersion || cur.placement != placement) {
                invalidateForExercise(ownerId, deviceId, exerciseId)
                return true
            }
            return false
        }
    }

    private class TestBleTransport : BleTransport {
        private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 128)
        override val events: Flow<BleTransportEvent> = _events.asSharedFlow()
        suspend fun emit(e: BleTransportEvent) = _events.emit(e)
        override fun checkAvailabilityAndPermissions() = DeviceOperationResult.Success
        override suspend fun startScan(config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun stopScan() = DeviceOperationResult.Success
        override suspend fun connect(deviceId: String, config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun disconnect() = DeviceOperationResult.Success
        override suspend fun writeCommand(characteristicUuid: String, payload: ByteArray) = true
        override fun close() = Unit
    }
}
