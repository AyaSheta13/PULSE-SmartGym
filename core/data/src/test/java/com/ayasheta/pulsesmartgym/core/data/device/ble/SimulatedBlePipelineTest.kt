package com.ayasheta.pulsesmartgym.core.data.device.ble

import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.motion.DeliveryTerminalOutcome
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalReadinessResult
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionPipelineAdapter
import com.ayasheta.pulsesmartgym.core.data.motion.StartWindowResult
import com.ayasheta.pulsesmartgym.core.data.motion.WorkoutConsumerBinding
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepEvent
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.ImuStreamState
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.MotionTrackingStrategyType
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimulatedBlePipelineTest {

    private class InMemoryCalRepo : CalibrationRepository {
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
            val prefix = "$ownerId|$deviceId|"
            store.value = store.value.filterKeys { !it.startsWith(prefix) }
        }
        override suspend fun invalidateIfIncompatible(
            ownerId: String,
            deviceId: String,
            exerciseId: String,
            firmwareSignature: String,
            profileId: String,
            profileVersion: Int,
            placement: com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement,
            mountingOrientation: MountingOrientation,
        ): Boolean = false
    }

    @Test
    fun simulatedBleTransport_all17AutoTrackedExercises_flowThroughRealPipelineAndRecoverConnectionDrop() = runBlocking {
        val transport = SimulatedBleTransport(scanDelayMs = 10L, connectStepDelayMs = 10L)
        val simSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            allowZeroTokenCompatibility = false,
            providerType = DeviceProviderType.SIMULATED,
        )
        val repo = DefaultDeviceRepository(
            fakeDataSource = FakeDeviceDataSource(),
            realBleDataSource = RealBleDeviceDataSource(),
            simulatedBleTransport = transport,
            simulatedBleDataSource = simSource,
        )
        repo.selectProvider(DeviceProviderType.SIMULATED)
        val calRepo = InMemoryCalRepo()
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = repo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = repo),
            requireRuntimePlacementConfirmation = true,
            maxSampleStalenessMs = 30_000L,
        )

        repo.startScan()
        val devices = withTimeout(3_000) { repo.discoveredDevices.first { it.isNotEmpty() } }
        val simPod = devices.first { it.id == SimulatedBleTransport.SIM_DEVICE_ID }
        assertTrue(simPod.isSimulated)
        assertEquals(DeviceProviderType.SIMULATED, simPod.providerType)

        repo.connect(simPod.id)
        withTimeout(3_000) {
            repo.linkState.first { it.phase == DeviceConnectionState.CONNECTED }
            repo.diagnostics.first { it.streamState == ImuStreamState.STREAMING && it.latestImuSample != null }
        }
        assertEquals(HardwareDataOrigin.SIMULATED, repo.diagnostics.value.dataOrigin)

        val calCmdResult = repo.sendCommand(PulseImuCommand.CAL)
        assertEquals("CAL failed: $calCmdResult | diag=${repo.diagnostics.value}", com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult.Success, calCmdResult)
        withTimeout(3_000) {
            repo.diagnostics.first { it.calibrationPhase == CalibrationPhase.CALIBRATED }
        }

        val ownerId = "sim_owner"
        val entries = PhysicalImuExerciseCatalog.supportedEntries()
        assertEquals(17, entries.size)

        entries.forEachIndexed { idx, entry ->
            val profile = entry.profile!!
            val cal = ScopedCalibrationRecord(
                ownerId = ownerId,
                deviceId = simPod.id,
                firmwareSignature = "PULSE_IMU_V1|whoAmI=106",
                exerciseId = entry.exerciseId,
                profileId = profile.profileId,
                profileVersion = profile.profileVersion,
                placement = profile.placement,
                mountingOrientation = MountingOrientation.IDENTITY,
                gyroBiasXDps = 0f,
                gyroBiasYDps = 0f,
                gyroBiasZDps = 0f,
                referenceRollDeg = 0f,
                referencePitchDeg = 0f,
                confidence = 0.98f,
                calibrationRevision = idx + 1L,
                calibratedAtEpochMs = System.currentTimeMillis(),
            )
            calRepo.saveValidCalibration(cal)
            coordinator.confirmPlacementForCurrentSession(
                ownerId = ownerId,
                deviceId = simPod.id,
                profileId = cal.profileId,
                profileVersion = cal.profileVersion,
                placement = cal.placement,
                calibrationRevision = cal.calibrationRevision,
                motionFamily = profile.motionFamily,
                record = cal,
            )
            var readiness = coordinator.resolveReadiness(ownerId, entry.exerciseId)
            withTimeout(2_000) {
                while (readiness !is PhysicalReadinessResult.Ready) {
                    delay(25L)
                    readiness = coordinator.resolveReadiness(ownerId, entry.exerciseId)
                }
            }
            assertTrue("Expected Ready for ${entry.exerciseId}, got $readiness", readiness is PhysicalReadinessResult.Ready)

            val delivered = mutableListOf<DeviceRepEvent>()
            val started = coordinator.startSetWindow(
                ownerId = ownerId,
                sessionId = "sim_sess",
                exerciseId = "se_${entry.exerciseId}",
                sourceExerciseId = entry.exerciseId,
                setIndex = idx + 1,
                consumerId = "sim_consumer_${entry.exerciseId}",
                onDelivery = { rep ->
                    synchronized(delivered) { delivered.add(rep) }
                    DeliveryTerminalOutcome.ACCEPTED
                },
            )
            assertTrue("Failed to start window for ${entry.exerciseId}: $started", started is StartWindowResult.Started)
            val windowId = (started as StartWindowResult.Started).context.windowId

            transport.enqueueExerciseRep(entry.exerciseId, fullRep = true)
            val gotRep = kotlinx.coroutines.withTimeoutOrNull(3_000) {
                while (synchronized(delivered) { delivered.isEmpty() }) {
                    delay(15L)
                }
                true
            } ?: false
            assertTrue(
                "No rep delivered for ${entry.exerciseId}. engine=${coordinator.pipelineAdapter.engine.snapshot.value}, diag=${repo.diagnostics.value}",
                gotRep,
            )
            val rep = synchronized(delivered) { delivered.first() }
            assertEquals(DeviceProviderType.SIMULATED, rep.providerType)
            assertEquals(MeasurementOrigin.SIMULATED_TELEMETRY, rep.origin)
            if (profile.strategyType == MotionTrackingStrategyType.LINEAR_CYCLE) {
                assertEquals(RepClassification.COMPLETED_UNCLASSIFIED, rep.classification)
            } else {
                assertEquals(RepClassification.FULL, rep.classification)
            }

            coordinator.finishSetWindow(windowId)
            coordinator.unregisterWorkoutConsumer("sim_consumer_${entry.exerciseId}", windowId)
        }

        // Verify simulated connection loss and recovery
        transport.simulateConnectionLoss()
        withTimeout(3_000) {
            repo.linkState.first { it.phase == DeviceConnectionState.CONNECTION_LOST }
        }
        repo.reconnect()
        withTimeout(3_000) {
            repo.linkState.first { it.phase == DeviceConnectionState.CONNECTED }
        }
        transport.close()
    }
}
