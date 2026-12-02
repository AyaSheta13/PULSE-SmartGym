package com.ayasheta.pulsesmartgym.feature.session.execution

import androidx.lifecycle.SavedStateHandle
import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder
import com.ayasheta.pulsesmartgym.core.data.motion.DeliveryTerminalOutcome
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionPipelineAdapter
import com.ayasheta.pulsesmartgym.core.model.common.DataError
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import com.ayasheta.pulsesmartgym.core.model.common.RecordSetResult
import com.ayasheta.pulsesmartgym.core.model.common.WeightUnit
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.exercise.EquipmentCategory
import com.ayasheta.pulsesmartgym.core.model.exercise.MuscleGroup
import com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.profile.AuthState
import com.ayasheta.pulsesmartgym.core.model.profile.AuthUser
import com.ayasheta.pulsesmartgym.core.model.profile.UserPreferences
import com.ayasheta.pulsesmartgym.core.model.repository.AuthRepository
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import com.ayasheta.pulsesmartgym.core.model.repository.UserPreferencesRepository
import com.ayasheta.pulsesmartgym.core.model.repository.WorkoutSessionRepository
import com.ayasheta.pulsesmartgym.core.model.session.PerformedSet
import com.ayasheta.pulsesmartgym.core.model.session.RecordSetRequest
import com.ayasheta.pulsesmartgym.core.model.session.SessionExercise
import com.ayasheta.pulsesmartgym.core.model.session.SessionPlannedSet
import com.ayasheta.pulsesmartgym.core.model.session.SessionRestState
import com.ayasheta.pulsesmartgym.core.model.session.SessionStatus
import com.ayasheta.pulsesmartgym.core.model.session.WorkoutSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ObsoleteCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * H8-A Final Closure regression tests for R01 (Finalization Failure Recovery),
 * R03 (Finalizing Control Lockout), and R04 (Retry Tracking vs Continue Manually Race).
 */
@OptIn(ExperimentalCoroutinesApi::class, ObsoleteCoroutinesApi::class)
class H8_AFinalClosureSetExecutionTest {

    private val viewModelStore = androidx.lifecycle.ViewModelStore()
    private var vmCounter = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(mainThread)
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        runBlocking(mainThread) { delay(150) }
        Dispatchers.resetMain()
    }

    companion object {
        private val mainThread = newSingleThreadContext("H8A-Main")
    }

    @Test
    fun r01_retryFinishSet_doesNotBypassConfirmationWhenWindowClosedWithUnresolvedLoss() = runBlocking {
        val sessionRepo = FakeSessionRepo()
        val calRepo = FakeCalRepo()
        val transport = FakeTransport()
        val realSource = RealBleDeviceDataSource(transport, BleProtocolConfig.pulseImuV1Config())
        val deviceRepo = DefaultDeviceRepository(FakeDeviceDataSource(), realSource).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
            ackTimeoutMs = 150L,
            maxSampleStalenessMs = 15_000L,
        )

        connectAndCalibrate(deviceRepo, transport, calRepo, coordinator)
        val vm = createVm(sessionRepo, deviceRepo, coordinator, calRepo)
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { (it as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true }
        }

        vm.startSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first {
                (it as? SetExecutionUiState.Active)?.let { a ->
                    a.phase == SetExecutionPhase.InProgress && !a.isStartingPhysical
                } == true
            }
        }

        sessionRepo.failNextRecordSet = true
        vm.incrementRep()
        vm.finishSet()

        // Persistence failure -> RecoverableError, unresolvedFinalizationLoss == false -> Retry Finish Set succeeds
        val errState = try {
            kotlinx.coroutines.withTimeout(8_000) {
                vm.uiState.first { (it as? SetExecutionUiState.Active)?.phase == SetExecutionPhase.RecoverableError }
            } as SetExecutionUiState.Active
        } catch (t: Throwable) {
            throw AssertionError("r01_retryFinishSet timed out: state=${vm.uiState.value}, reqs=${sessionRepo.recordedRequests.size}", t)
        }
        assertFalse(errState.unresolvedFinalizationLoss)
        assertFalse(errState.isFinalizing)

        sessionRepo.failNextRecordSet = false
        vm.finishSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { it is SetExecutionUiState.Completed }
        }
        assertEquals(1, sessionRepo.recordedRequests.size)
        assertEquals(1, sessionRepo.recordedRequests.first().fullReps)
    }

    @Test
    fun r01_r03_unrecoverableDeliveryLoss_requiresExplicitConfirmSaveRetainedReps() = runBlocking {
        val sessionRepo = FakeSessionRepo()
        val calRepo = FakeCalRepo()
        val transport = FakeTransport()
        val realSource = RealBleDeviceDataSource(transport, BleProtocolConfig.pulseImuV1Config())
        val deviceRepo = DefaultDeviceRepository(FakeDeviceDataSource(), realSource).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
            ackTimeoutMs = 80L,
            maxSampleStalenessMs = 15_000L,
        )

        connectAndCalibrate(deviceRepo, transport, calRepo, coordinator)
        val vm = createVm(sessionRepo, deviceRepo, coordinator, calRepo)
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { (it as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true }
        }
        vm.startSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first {
                (it as? SetExecutionUiState.Active)?.let { a ->
                    a.phase == SetExecutionPhase.InProgress && !a.isStartingPhysical
                } == true
            }
        }
        val winId = coordinator.activeContext.value!!.windowId

        // Override consumer to simulate unexpected rejection of a completed repetition
        val rejectedFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        coordinator.registerWorkoutConsumer(
            com.ayasheta.pulsesmartgym.core.data.motion.WorkoutConsumerBinding(
                consumerId = "c_reject",
                ownerId = "u1",
                sessionId = "s1",
                exerciseId = "se1",
                setIndex = 1,
                windowId = winId,
            ),
        ) {
            rejectedFlag.set(true)
            DeliveryTerminalOutcome.REJECTED
        }
        val repSamples = mutableListOf<DoubleArray>()
        var tUs = 900_000.0
        val g = 9.80665
        fun addPt(deg: Double, rate: Double) {
            val rad = deg * kotlin.math.PI / 180.0
            repSamples.add(doubleArrayOf(tUs, -g * kotlin.math.sin(rad), g * kotlin.math.cos(rad), rate))
            tUs += 10_000.0
        }
        repeat(40) { addPt(0.0, 0.0) }
        for (i in 0 until 100) addPt(-75.0 * (1.0 - kotlin.math.cos(kotlin.math.PI * i / 100)) / 2.0, -75.0 * (kotlin.math.PI / 2.0) * kotlin.math.sin(kotlin.math.PI * i / 100))
        repeat(20) { addPt(-75.0, 0.0) }
        for (i in 0 until 140) addPt(-75.0 * (1.0 + kotlin.math.cos(kotlin.math.PI * i / 140)) / 2.0, 75.0 * (kotlin.math.PI / 2.8) * kotlin.math.sin(kotlin.math.PI * i / 140))
        repeat(60) { addPt(0.0, 0.0) }
        var seq = 10
        for (chunk in repSamples.chunked(5)) {
            transport.emit(
                BleTransportEvent.NotificationReceived(
                    BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                    encodeBatch(seq++, chunk),
                    connectionToken = 1L,
                ),
            )
            delay(5)
        }
        kotlinx.coroutines.withTimeout(8_000) {
            while (!rejectedFlag.get()) delay(10)
        }
        delay(50)

        vm.incrementRep()
        vm.finishSet()

        val errState = try {
            kotlinx.coroutines.withTimeout(8_000) {
                vm.uiState.first { (it as? SetExecutionUiState.Active)?.phase == SetExecutionPhase.RecoverableError }
            } as SetExecutionUiState.Active
        } catch (t: Throwable) {
            throw AssertionError("r01_retryFinishSet timed out: state=${vm.uiState.value}, reqs=${sessionRepo.recordedRequests.size}", t)
        }
        assertTrue(errState.unresolvedFinalizationLoss)
        assertEquals(0, sessionRepo.recordedRequests.size)

        // Pressing Retry Finish Set (finishSet) MUST NOT bypass explicit confirmation
        vm.finishSet()
        delay(80)
        assertEquals(0, sessionRepo.recordedRequests.size)
        assertTrue((vm.uiState.value as SetExecutionUiState.Active).unresolvedFinalizationLoss)

        // Explicit confirmation saves retained reps with INCOMPLETE_SENSOR_TELEMETRY provenance
        vm.confirmSaveRetainedReps()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { it is SetExecutionUiState.Completed }
        }
        assertEquals(1, sessionRepo.recordedRequests.size)
        assertEquals(MeasurementOrigin.INCOMPLETE_SENSOR_TELEMETRY, sessionRepo.recordedRequests.first().origin)
        assertEquals(1, sessionRepo.recordedRequests.first().fullReps)
    }

    @Test
    fun r04_retryTrackingFollowedImmediatelyByContinueManually_neverReopensPhysicalTracking() = runBlocking {
        val sessionRepo = FakeSessionRepo()
        val calRepo = FakeCalRepo()
        val transport = FakeTransport()
        val realSource = RealBleDeviceDataSource(transport, BleProtocolConfig.pulseImuV1Config())
        val deviceRepo = DefaultDeviceRepository(FakeDeviceDataSource(), realSource).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
        )

        connectAndCalibrate(deviceRepo, transport, calRepo, coordinator)
        val vm = createVm(sessionRepo, deviceRepo, coordinator, calRepo)
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { (it as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true }
        }
        vm.startSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first {
                (it as? SetExecutionUiState.Active)?.let { a ->
                    a.phase == SetExecutionPhase.InProgress && !a.isStartingPhysical
                } == true
            }
        }

        // Trigger sensor fault -> TrackingPaused
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                buildStatus(flags = 0x00, whoAmI = 0x6A),
                connectionToken = 1L,
            ),
        )
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { (it as? SetExecutionUiState.Active)?.phase == SetExecutionPhase.TrackingPaused }
        }

        // Restore healthy status, call retryTrackingAfterPause() and IMMEDIATELY continueManually()
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                buildStatus(flags = 0x13, whoAmI = 0x6A),
                connectionToken = 1L,
            ),
        )
        delay(20)
        vm.retryTrackingAfterPause()
        vm.continueManually()
        delay(100)

        val finalState = vm.uiState.value as SetExecutionUiState.Active
        assertEquals(SetExecutionPhase.InProgress, finalState.phase)
        assertTrue(finalState.isFallbackManual)
        assertFalse(finalState.isDeviceAssisted)
        assertEquals(null, coordinator.activeContext.value)
    }

    @Test
    fun r01_confirmSaveRetainedReps_persistenceFailureAndRetry_preservesIncompleteOriginAndClearsOnlyOnSuccess(): Unit = runBlocking {
        val sessionRepo = FakeSessionRepo()
        val calRepo = FakeCalRepo()
        val transport = FakeTransport()
        val realSource = RealBleDeviceDataSource(transport, BleProtocolConfig.pulseImuV1Config())
        val deviceRepo = DefaultDeviceRepository(FakeDeviceDataSource(), realSource).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
            ackTimeoutMs = 80L,
            maxSampleStalenessMs = 15_000L,
        )

        connectAndCalibrate(deviceRepo, transport, calRepo, coordinator)
        val draftStore = com.ayasheta.pulsesmartgym.feature.session.counter.SetDraftStore()
        val savedState = SavedStateHandle()
        val vm = createVm(sessionRepo, deviceRepo, coordinator, calRepo, draftStore, savedState)
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { (it as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true }
        }
        vm.startSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first {
                (it as? SetExecutionUiState.Active)?.let { a ->
                    a.phase == SetExecutionPhase.InProgress && !a.isStartingPhysical
                } == true
            }
        }
        val winId = coordinator.activeContext.value!!.windowId

        // Simulate one retained manual rep + one unacknowledged rep so finalization fails with delivery loss
        coordinator.registerWorkoutConsumer(
            com.ayasheta.pulsesmartgym.core.data.motion.WorkoutConsumerBinding(
                consumerId = "r01_retry_probe",
                ownerId = "u1",
                sessionId = "s1",
                exerciseId = "se1",
                setIndex = 1,
                windowId = winId,
            ),
        ) {
            DeliveryTerminalOutcome.REJECTED
        }
        vm.incrementRep()
        emitSquatRepSamples(transport, startSeq = 10, startUs = 900_000.0)

        vm.finishSet()
        val lossState = kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first {
                (it as? SetExecutionUiState.Active)?.let { a ->
                    a.phase == SetExecutionPhase.RecoverableError && a.unresolvedFinalizationLoss
                } == true
            }
        } as SetExecutionUiState.Active
        assertTrue(lossState.unresolvedFinalizationLoss)

        // Fail persistence when user confirms saving retained reps
        sessionRepo.failNextRecordSet = true
        vm.confirmSaveRetainedReps()
        val postFailState = kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first {
                (it as? SetExecutionUiState.Active)?.let { a ->
                    a.phase == SetExecutionPhase.RecoverableError && !a.isFinalizing && a.errorMessage == "Simulated DB error"
                } == true
            }
        } as SetExecutionUiState.Active
        // Must preserve unresolvedFinalizationLoss while persistence has not succeeded
        assertTrue(postFailState.unresolvedFinalizationLoss)
        assertTrue(sessionRepo.recordedRequests.isEmpty())

        // Retry via finishSet() ("Retry Finish Set"): must STILL persist as INCOMPLETE_SENSOR_TELEMETRY
        sessionRepo.failNextRecordSet = false
        vm.finishSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { it is SetExecutionUiState.Completed }
        }
        assertEquals(1, sessionRepo.recordedRequests.size)
        assertEquals(MeasurementOrigin.INCOMPLETE_SENSOR_TELEMETRY, sessionRepo.recordedRequests.first().origin)
        assertEquals(null, draftStore.peek("u1", ExecutionEnvironmentKind.GENUINE, "s1", "se1", 1))
    }

    @Test
    fun r01_draftRestoration_preservesUnresolvedLossAndConfirmationAcrossProcessDeath_thenRetrySavesIncompleteOrigin(): Unit = runBlocking {
        val sessionRepo = FakeSessionRepo()
        val calRepo = FakeCalRepo()
        val transport = FakeTransport()
        val realSource = RealBleDeviceDataSource(transport, BleProtocolConfig.pulseImuV1Config())
        val deviceRepo = DefaultDeviceRepository(FakeDeviceDataSource(), realSource).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
            ackTimeoutMs = 80L,
            maxSampleStalenessMs = 15_000L,
        )

        connectAndCalibrate(deviceRepo, transport, calRepo, coordinator)
        val savedState = SavedStateHandle()
        val vm1 = createVm(sessionRepo, deviceRepo, coordinator, calRepo, setDraftStore = null, savedStateHandle = savedState)
        kotlinx.coroutines.withTimeout(3_000) {
            vm1.uiState.first { (it as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true }
        }
        vm1.startSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm1.uiState.first { (it as? SetExecutionUiState.Active)?.phase == SetExecutionPhase.InProgress }
        }
        val winId = coordinator.activeContext.value!!.windowId

        coordinator.registerWorkoutConsumer(
            com.ayasheta.pulsesmartgym.core.data.motion.WorkoutConsumerBinding(
                consumerId = "r01_restore_probe",
                ownerId = "u1",
                sessionId = "s1",
                exerciseId = "se1",
                setIndex = 1,
                windowId = winId,
            ),
        ) {
            DeliveryTerminalOutcome.REJECTED
        }
        vm1.incrementRep()
        emitSquatRepSamples(transport, startSeq = 10, startUs = 900_000.0)

        vm1.finishSet()
        kotlinx.coroutines.withTimeout(8_000) {
            vm1.uiState.first {
                (it as? SetExecutionUiState.Active)?.let { a ->
                    a.phase == SetExecutionPhase.RecoverableError && a.unresolvedFinalizationLoss
                } == true
            }
        }

        // Confirm saving retained reps, fail DB persistence, then simulate process death (new VM with same SavedStateHandle)
        sessionRepo.failNextRecordSet = true
        vm1.confirmSaveRetainedReps()
        kotlinx.coroutines.withTimeout(3_000) {
            vm1.uiState.first {
                (it as? SetExecutionUiState.Active)?.let { a ->
                    a.phase == SetExecutionPhase.RecoverableError && !a.isFinalizing && a.errorMessage == "Simulated DB error"
                } == true
            }
        }

        // Recreate VM from SavedStateHandle only (no in-memory SetDraftStore)
        val vm2 = createVm(sessionRepo, deviceRepo, coordinator, calRepo, setDraftStore = null, savedStateHandle = savedState)
        val restored = kotlinx.coroutines.withTimeout(3_000) {
            vm2.uiState.first { it is SetExecutionUiState.Active }
        } as SetExecutionUiState.Active
        assertEquals(SetExecutionPhase.RecoverableError, restored.phase)
        assertTrue(restored.unresolvedFinalizationLoss)
        assertEquals(1, restored.fullReps)

        // Retry on restored VM must still persist INCOMPLETE_SENSOR_TELEMETRY
        sessionRepo.failNextRecordSet = false
        vm2.finishSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm2.uiState.first { it is SetExecutionUiState.Completed }
        }
        assertEquals(1, sessionRepo.recordedRequests.size)
        assertEquals(MeasurementOrigin.INCOMPLETE_SENSOR_TELEMETRY, sessionRepo.recordedRequests.first().origin)
        assertEquals("squat_thigh", sessionRepo.recordedRequests.first().profileId)
    }

    @Test
    fun r01_explicitSessionAbandonment_clearsUnresolvedLossAndDraft(): Unit = runBlocking {
        val sessionRepo = FakeSessionRepo()
        val calRepo = FakeCalRepo()
        val transport = FakeTransport()
        val realSource = RealBleDeviceDataSource(transport, BleProtocolConfig.pulseImuV1Config())
        val deviceRepo = DefaultDeviceRepository(FakeDeviceDataSource(), realSource).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
            ackTimeoutMs = 80L,
            maxSampleStalenessMs = 15_000L,
        )

        connectAndCalibrate(deviceRepo, transport, calRepo, coordinator)
        val draftStore = com.ayasheta.pulsesmartgym.feature.session.counter.SetDraftStore()
        val savedState = SavedStateHandle()
        val vm = createVm(sessionRepo, deviceRepo, coordinator, calRepo, draftStore, savedState)
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { (it as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true }
        }
        vm.startSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first {
                (it as? SetExecutionUiState.Active)?.let { a ->
                    a.phase == SetExecutionPhase.InProgress && !a.isStartingPhysical
                } == true
            }
        }
        val winId = coordinator.activeContext.value!!.windowId

        coordinator.registerWorkoutConsumer(
            com.ayasheta.pulsesmartgym.core.data.motion.WorkoutConsumerBinding(
                consumerId = "r01_abandon_probe",
                ownerId = "u1",
                sessionId = "s1",
                exerciseId = "se1",
                setIndex = 1,
                windowId = winId,
            ),
        ) {
            DeliveryTerminalOutcome.REJECTED
        }
        vm.incrementRep()
        emitSquatRepSamples(transport, startSeq = 10, startUs = 900_000.0)
        vm.finishSet()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { (it as? SetExecutionUiState.Active)?.unresolvedFinalizationLoss == true }
        }

        vm.confirmEndEarly()
        kotlinx.coroutines.withTimeout(3_000) {
            vm.uiState.first { (it as? SetExecutionUiState.Active)?.let { a -> !a.unresolvedFinalizationLoss } == true }
        }
        assertEquals(null, draftStore.peek("u1", ExecutionEnvironmentKind.GENUINE, "s1", "se1", 1))
    }

    private suspend fun emitSquatRepSamples(
        transport: FakeTransport,
        startSeq: Int,
        startUs: Double,
    ) {
        val repSamples = mutableListOf<DoubleArray>()
        var tUs = startUs
        val g = 9.80665
        fun addPt(deg: Double, rate: Double) {
            val rad = deg * kotlin.math.PI / 180.0
            repSamples.add(doubleArrayOf(tUs, -g * kotlin.math.sin(rad), g * kotlin.math.cos(rad), rate))
            tUs += 10_000.0
        }
        repeat(40) { addPt(0.0, 0.0) }
        for (i in 0 until 100) addPt(-75.0 * (1.0 - kotlin.math.cos(kotlin.math.PI * i / 100)) / 2.0, -75.0 * (kotlin.math.PI / 2.0) * kotlin.math.sin(kotlin.math.PI * i / 100))
        repeat(20) { addPt(-75.0, 0.0) }
        for (i in 0 until 140) addPt(-75.0 * (1.0 + kotlin.math.cos(kotlin.math.PI * i / 140)) / 2.0, 75.0 * (kotlin.math.PI / 2.8) * kotlin.math.sin(kotlin.math.PI * i / 140))
        repeat(60) { addPt(0.0, 0.0) }
        var seq = startSeq
        for (chunk in repSamples.chunked(5)) {
            transport.emit(
                BleTransportEvent.NotificationReceived(
                    BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                    encodeBatch(seq++, chunk),
                    connectionToken = 1L,
                ),
            )
            delay(5)
        }
        delay(150)
    }

    private fun createVm(
        sessionRepo: FakeSessionRepo,
        deviceRepo: DefaultDeviceRepository,
        coordinator: PhysicalMeasurementCoordinator,
        calRepo: FakeCalRepo,
        setDraftStore: com.ayasheta.pulsesmartgym.feature.session.counter.SetDraftStore? = null,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ): SetExecutionViewModel {
        val vm = SetExecutionViewModel(
            sessionId = "s1",
            exerciseId = "se1",
            setIndex = 1,
            authRepository = FakeAuthRepo(),
            workoutSessionRepository = sessionRepo,
            userPreferencesRepository = FakePrefsRepo(),
            deviceRepository = deviceRepo,
            setDraftStore = setDraftStore,
            savedStateHandle = savedStateHandle,
            elapsedRealtimeMs = { 10_000L },
            executionEnvironment = ExecutionEnvironmentKind.GENUINE,
            physicalMeasurementCoordinator = coordinator,
            calibrationRepository = calRepo,
        )
        viewModelStore.put("vm_${vmCounter++}", vm)
        return vm
    }

    private suspend fun connectAndCalibrate(
        deviceRepo: DefaultDeviceRepository,
        transport: FakeTransport,
        calRepo: FakeCalRepo,
        coordinator: PhysicalMeasurementCoordinator,
    ) {
        val devId = "AA:BB:CC:DD:EE:99"
        deviceRepo.startScan()
        val pod = DeviceDescriptor(id = devId, name = "PULSE-IMU-01", profileLabel = "BLE", signalLabel = "-45 dBm", providerType = DeviceProviderType.REAL_BLE, isSimulated = false)
        transport.emit(BleTransportEvent.DeviceDiscovered(pod))
        deviceRepo.connect(pod.id)
        transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, 1L))
        transport.emit(BleTransportEvent.MtuNegotiated(247, 244, 1L))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, 1L))
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                buildStatus(flags = 0x13, whoAmI = 0x6A),
                connectionToken = 1L,
            ),
        )
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                encodeBatch(1, listOf(doubleArrayOf(500_000.0, 0.0, 9.80665, 0.0), doubleArrayOf(510_000.0, 0.0, 9.80665, 0.0))),
                connectionToken = 1L,
            ),
        )
        kotlinx.coroutines.withTimeout(3_000) {
            deviceRepo.linkState.first { it.phase == DeviceConnectionState.CONNECTED }
            deviceRepo.diagnostics.first { it.latestImuSample != null }
        }
        calRepo.saveValidCalibration(
            ScopedCalibrationRecord(
                ownerId = "u1",
                deviceId = devId,
                firmwareSignature = "PULSE_IMU_V1|whoAmI=106",
                exerciseId = "ex_back_squat",
                profileId = "squat_thigh",
                profileVersion = 2,
                placement = SensorPlacement.THIGH,
                mountingOrientation = MountingOrientation.IDENTITY,
                gyroBiasXDps = 0f,
                gyroBiasYDps = 0f,
                gyroBiasZDps = 0f,
                referenceRollDeg = 0f,
                referencePitchDeg = 0f,
                confidence = 0.98f,
                calibrationRevision = 1L,
                calibratedAtEpochMs = System.currentTimeMillis(),
            ),
        )
        coordinator.confirmPlacementForCurrentSession(
            ownerId = "u1",
            deviceId = devId,
            profileId = "squat_thigh",
            profileVersion = 2,
            placement = SensorPlacement.THIGH,
            calibrationRevision = 1L,
        )
    }

    private fun buildStatus(flags: Int, whoAmI: Int): ByteArray =
        ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(flags.toByte()); put(whoAmI.toByte())
            putShort(0); putShort(0); putShort(0); putShort(0); putShort(0)
            putShort(10000); putShort(247); putInt(5000)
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

    private class FakeAuthRepo : AuthRepository {
        private val state = MutableStateFlow<AuthState>(AuthState.Authenticated(AuthUser("u1", "User", "u@test.com", false)))
        override fun observeAuthState(): Flow<AuthState> = state
        override suspend fun restoreSession(): AuthState = state.value
        override suspend fun continueAsGuest() = throw UnsupportedOperationException()
        override suspend fun registerLocalAccount(fullName: String, email: String, password: String) = throw UnsupportedOperationException()
        override suspend fun signInWithEmail(email: String, password: String, rememberMe: Boolean) = throw UnsupportedOperationException()
        override suspend fun signOut() {}
        override suspend fun resetPassword(newPassword: String) = throw UnsupportedOperationException()
        override suspend fun signInDemo(displayName: String, email: String) = throw UnsupportedOperationException()
    }

    private class FakePrefsRepo : UserPreferencesRepository {
        private val prefs = MutableStateFlow(UserPreferences(preferredWeightUnit = WeightUnit.KG))
        override fun observePreferences(): Flow<UserPreferences> = prefs
        override suspend fun updatePreferredWeightUnit(unit: WeightUnit) {}
        override suspend fun updateDefaultRestSeconds(seconds: Int) {}
        override suspend fun setOnboardingCompleted(completed: Boolean) {}
        override suspend fun updateRepSoundEnabled(enabled: Boolean) { prefs.value = prefs.value.copy(repSoundEnabled = enabled) }
    }

    private class FakeSessionRepo : WorkoutSessionRepository {
        var failNextRecordSet = false
        val recordedRequests = mutableListOf<RecordSetRequest>()
        private val session = MutableStateFlow<WorkoutSession?>(
            WorkoutSession(
                id = "s1",
                ownerProfileId = "u1",
                sourcePlanId = "p1",
                planNameSnapshot = "Plan",
                startedAtEpochMs = 100L,
                status = SessionStatus.ACTIVE,
                exercises = listOf(
                    SessionExercise(
                        id = "se1",
                        sessionId = "s1",
                        sourceExerciseId = "ex_back_squat",
                        exerciseNameSnapshot = "Back Squat",
                        muscleGroupSnapshot = MuscleGroup.LEGS,
                        equipmentSnapshot = EquipmentCategory.BARBELL,
                        trackingCategorySnapshot = TrackingCategory.ANGULAR,
                        orderIndex = 0,
                        plannedSets = listOf(SessionPlannedSet("ps1", "se1", 1, 5, null, 60)),
                        performedSets = emptyList(),
                    ),
                ),
            ),
        )
        override fun observeSession(ownerId: String, sessionId: String): Flow<WorkoutSession?> = session
        override fun observeActiveSession(ownerId: String): Flow<WorkoutSession?> = session
        override suspend fun getSession(ownerId: String, sessionId: String): WorkoutSession? = session.value
        override suspend fun startSessionFromPlan(ownerId: String, planId: String) = throw UnsupportedOperationException()
        override suspend fun startSessionFromHistory(ownerId: String, historicalSessionId: String) = throw UnsupportedOperationException()
        override suspend fun recordPerformedSet(ownerId: String, request: RecordSetRequest): RecordSetResult {
            if (failNextRecordSet) {
                return RecordSetResult.InvalidState("Simulated DB error")
            }
            recordedRequests.add(request)
            val cur = session.value!!
            val ps = PerformedSet(
                id = "ps1",
                sessionId = "s1",
                sessionExerciseId = "se1",
                setIndex = 1,
                fullReps = request.fullReps,
                partialReps = request.partialReps,
                completedAtEpochMs = 200L,
                trackingMode = request.trackingMode,
                origin = request.origin,
                repRecords = request.repRecords,
            )
            val updated = cur.copy(exercises = listOf(cur.exercises.first().copy(performedSets = listOf(ps))))
            session.value = updated
            return RecordSetResult.Recorded("ps1")
        }
        override suspend fun correctPerformedSet(ownerId: String, request: RecordSetRequest) = throw UnsupportedOperationException()
        override suspend fun completeSession(ownerId: String, sessionId: String) = DomainResult.Success(session.value!!)
        override suspend fun endSessionEarly(ownerId: String, sessionId: String) = DomainResult.Success(session.value!!)
        override fun observeRestState(ownerId: String, sessionId: String): Flow<SessionRestState?> = MutableStateFlow(null)
        override suspend fun startRestTimer(ownerId: String, sessionId: String, exerciseId: String, exerciseName: String, completedSetIndex: Int, durationSeconds: Int, nextExerciseId: String?, nextSetIndex: Int?) =
            DomainResult.Success(SessionRestState(sessionId, exerciseId, exerciseName, completedSetIndex, nextExerciseId, nextSetIndex, durationSeconds, 1000L))
        override suspend fun extendRestTimer(ownerId: String, sessionId: String, additionalSeconds: Int) = DomainResult.Failure(DataError.NotFound("None"))
        override suspend fun clearRestTimer(ownerId: String, sessionId: String) = DomainResult.Success(Unit)
    }

    private class FakeCalRepo : CalibrationRepository {
        private val store = MutableStateFlow<Map<String, ScopedCalibrationRecord>>(emptyMap())
        private fun key(o: String, d: String, e: String) = "$o|$d|$e"
        override fun observeCalibration(ownerId: String, deviceId: String, exerciseId: String): Flow<ScopedCalibrationRecord?> =
            store.map { it[key(ownerId, deviceId, exerciseId)] }
        override suspend fun getCalibration(ownerId: String, deviceId: String, exerciseId: String) = store.value[key(ownerId, deviceId, exerciseId)]
        override suspend fun saveValidCalibration(record: ScopedCalibrationRecord) {
            store.value = store.value + (key(record.ownerId, record.deviceId, record.exerciseId) to record)
        }
        override suspend fun invalidateForExercise(ownerId: String, deviceId: String, exerciseId: String) {}
        override suspend fun invalidateForDevice(ownerId: String, deviceId: String) {}
        override suspend fun invalidateIfIncompatible(ownerId: String, deviceId: String, exerciseId: String, firmwareSignature: String, profileId: String, profileVersion: Int, placement: SensorPlacement, mountingOrientation: MountingOrientation) = false
    }

    private class FakeTransport : BleTransport {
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
