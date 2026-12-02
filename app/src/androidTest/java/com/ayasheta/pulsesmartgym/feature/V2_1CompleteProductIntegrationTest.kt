package com.ayasheta.pulsesmartgym.feature

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder
import com.ayasheta.pulsesmartgym.core.data.di.PulseDataContainer
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalReadinessResult
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionPipelineAdapter
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.history.WorkoutAnalytics
import com.ayasheta.pulsesmartgym.core.model.history.WorkoutPerformanceAnalytics
import com.ayasheta.pulsesmartgym.core.data.motion.CalibrationQualityValidator
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.motion.MotionAlgorithmVersion
import com.ayasheta.pulsesmartgym.core.model.motion.MotionTrackingStrategyType
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.workout.PlanExerciseDraft
import com.ayasheta.pulsesmartgym.core.model.workout.PlannedSetDraft
import com.ayasheta.pulsesmartgym.core.model.workout.WorkoutPlanDraft
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionPhase
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionScreen
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionUiState
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
class V2_1CompleteProductIntegrationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linearStrategy_cableRow_calibrationCommitOrdering_rawBleToWorkoutToRoomAndAnalytics() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = PulseDataContainer.createIsolatedForTesting(context, seedDefaultPlansOnFirstUse = true)
        try {
            val rawTransport = E2eTransport()
            val realSource = RealBleDeviceDataSource(
                transport = rawTransport,
                initialConfig = BleProtocolConfig.pulseImuV1Config(),
            )
            val deviceRepo = DefaultDeviceRepository(
                fakeDataSource = FakeDeviceDataSource(),
                realBleDataSource = realSource,
            ).apply { selectProvider(DeviceProviderType.REAL_BLE) }

            val coordinator = PhysicalMeasurementCoordinator(
                deviceRepository = deviceRepo,
                calibrationRepository = isolated.container.calibrationRepository,
                pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
                requireRuntimePlacementConfirmation = true,
                maxSampleStalenessMs = 30_000L,
            )

            val pod = DeviceDescriptor(
                id = "AA:BB:CC:DD:EE:77",
                name = "PULSE-IMU-01",
                profileLabel = "BLE GATT",
                signalLabel = "-41 dBm",
                providerType = DeviceProviderType.REAL_BLE,
                isSimulated = false,
            )

            lateinit var ownerId: String
            lateinit var sessionId: String
            lateinit var rowExerciseId: String
            var seq = 0

            runBlocking {
                val auth = isolated.container.authRepository.registerLocalAccount(
                    fullName = "V2.1 Athlete",
                    email = "v21_${System.nanoTime()}@pulse.test",
                    password = "Password123!",
                )
                ownerId = (auth as DomainResult.Success).data.id
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    isolated.container.workoutPlanRepository.observePlans(ownerId).first { it.isNotEmpty() }
                } ?: throw AssertionError("Timed out waiting for seeded plans")
                val plan = (isolated.container.workoutPlanRepository.createPlan(
                    ownerId = ownerId,
                    draft = WorkoutPlanDraft(
                        name = "V2.1 Linear Row Plan",
                        exercises = listOf(
                            PlanExerciseDraft(
                                exerciseId = "ex_cable_row",
                                orderIndex = 0,
                                plannedSets = listOf(PlannedSetDraft(1, 5)),
                            ),
                        ),
                    ),
                ) as DomainResult.Success).data
                val session = (isolated.container.workoutSessionRepository.startSessionFromPlan(
                    ownerId,
                    plan.id,
                ) as DomainResult.Success).data
                sessionId = session.id
                rowExerciseId = session.exercises.first().id

                deviceRepo.startScan()
                rawTransport.emit(BleTransportEvent.DeviceDiscovered(pod))
                deviceRepo.connect(pod.id)
                rawTransport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, 1L))
                rawTransport.emit(BleTransportEvent.MtuNegotiated(247, 244, 1L))
                rawTransport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), 1L))
                rawTransport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 1L))
                rawTransport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, 1L))
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        buildStatus(flags = 0x11, whoAmI = 0x6A),
                        connectionToken = 1L,
                    ),
                )
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(seq++, listOf(doubleArrayOf(10_000.0, 0.0, 0.0, 9.80665), doubleArrayOf(20_000.0, 0.0, 0.0, 9.80665))),
                        connectionToken = 1L,
                    ),
                )

                kotlinx.coroutines.withTimeout(3_000) {
                    deviceRepo.linkState.first { it.phase == com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState.CONNECTED }
                    deviceRepo.diagnostics.first { it.initialStatusValidated }
                }

                val responderJob = launch {
                    rawTransport.writtenCommands.first { it.isNotEmpty() && it[0] == 0x01.toByte() }
                    delay(60)
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                            buildStatus(flags = 0x15, whoAmI = 0x6A),
                            connectionToken = 1L,
                        ),
                    )
                    delay(80)
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                            buildStatus(flags = 0x13, whoAmI = 0x6A),
                            connectionToken = 1L,
                        ),
                    )
                }

                deviceRepo.sendCommand(PulseImuCommand.CAL)
                kotlinx.coroutines.withTimeout(5_000) {
                    deviceRepo.diagnostics.first { it.calibrationPhase == com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase.CALIBRATED }
                }
                for (warmup in 0 until 2) {
                    val warmupBatch = (0 until 5).map { j ->
                        doubleArrayOf(50_000.0 + (warmup * 5 + j) * 10_000.0, 0.0, 0.0, 9.80665)
                    }
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, warmupBatch),
                            connectionToken = 1L,
                        ),
                    )
                }
                delay(30)
                val capturedSamples = mutableListOf<com.ayasheta.pulsesmartgym.core.model.device.ImuSample>()
                val collectJob = launch {
                    deviceRepo.imuSamples.collect { s ->
                        if (s.quality.gyroCalApplied && !s.quality.imuError) {
                            capturedSamples.add(s)
                        }
                    }
                }
                val stationary = (0 until 35).map { i ->
                    doubleArrayOf(200_000.0 + i * 10_000.0, 0.0, 0.0, 9.80665)
                }
                stationary.chunked(5).forEach { batch ->
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, batch),
                            connectionToken = 1L,
                        ),
                    )
                    delay(15)
                }
                kotlinx.coroutines.withTimeout(3_000) {
                    while (capturedSamples.size < 15) delay(20)
                }
                collectJob.cancel()
                responderJob.cancel()

                // Before placement confirmation, runtime readiness MUST still be CalibrationRequired!
                assertTrue(
                    "Runtime placement must NOT be confirmed before setup completes",
                    coordinator.resolveReadiness(ownerId, "ex_cable_row") is PhysicalReadinessResult.CalibrationRequired,
                )

                val entry = PhysicalImuExerciseCatalog.findEntry("ex_cable_row")!!
                val baseline = CalibrationQualityValidator.computeStationaryBaseline(
                    samples = capturedSamples,
                    placement = entry.profile!!.placement,
                )
                val record = ScopedCalibrationRecord(
                    ownerId = ownerId,
                    deviceId = pod.id,
                    firmwareSignature = "PULSE_IMU_V1|whoAmI=106",
                    exerciseId = entry.exerciseId,
                    profileId = entry.profile!!.profileId,
                    profileVersion = entry.profile!!.profileVersion,
                    placement = entry.profile!!.placement,
                    mountingOrientation = MountingOrientation.IDENTITY,
                    gyroBiasXDps = baseline.calibrationState.gyroBiasXDps,
                    gyroBiasYDps = baseline.calibrationState.gyroBiasYDps,
                    gyroBiasZDps = baseline.calibrationState.gyroBiasZDps,
                    referenceRollDeg = baseline.coordinateTransform.referenceRollDeg,
                    referencePitchDeg = baseline.coordinateTransform.referencePitchDeg,
                    confidence = baseline.report.confidence,
                    calibrationRevision = 1L,
                    calibratedAtEpochMs = System.currentTimeMillis(),
                )
                isolated.container.calibrationRepository.saveValidCalibration(record)
                coordinator.confirmPlacementForCurrentSession(
                    ownerId = ownerId,
                    deviceId = pod.id,
                    profileId = record.profileId,
                    profileVersion = record.profileVersion,
                    placement = record.placement,
                    calibrationRevision = record.calibrationRevision,
                    motionFamily = entry.profile!!.motionFamily,
                    record = record,
                )

                // Now runtime readiness MUST be Ready!
                val readinessAfterConfirm = coordinator.resolveReadiness(ownerId, "ex_cable_row")
                assertTrue("Expected Ready after confirm, got $readinessAfterConfirm (diag=${deviceRepo.diagnostics.value})", readinessAfterConfirm is PhysicalReadinessResult.Ready)
            }

            val setVm = SetExecutionViewModel(
                sessionId = sessionId,
                exerciseId = rowExerciseId,
                setIndex = 1,
                authRepository = isolated.container.authRepository,
                workoutSessionRepository = isolated.container.workoutSessionRepository,
                userPreferencesRepository = isolated.container.userPreferencesRepository,
                deviceRepository = deviceRepo,
                executionEnvironment = ExecutionEnvironmentKind.GENUINE,
                physicalMeasurementCoordinator = coordinator,
                calibrationRepository = isolated.container.calibrationRepository,
            )

            composeRule.setContent {
                PulseTheme {
                    SetExecutionScreen(
                        viewModel = setVm,
                        onBackClick = {},
                        onSetFinished = { _, _, _, _ -> },
                        onSessionCompleted = {},
                        onSessionEndedEarly = {},
                    )
                }
            }

            composeRule.waitUntil(5_000) {
                (setVm.uiState.value as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true
            }

            if ((setVm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true) {
                setVm.skipExerciseSetupAndStartSet()
            } else {
                composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            }
            composeRule.waitUntil(5_000) {
                val active = setVm.uiState.value as? SetExecutionUiState.Active
                active?.phase == SetExecutionPhase.InProgress && !active.isStartingPhysical
            }

            // Stream 2 linear Cable Row cycles over raw BLE
            runBlocking {
                val workoutCycles = buildLinearCycles(startTsUs = 4_000_000L, cycles = 2, horizontal = true)
                workoutCycles.chunked(5).forEach { batch ->
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, batch),
                            connectionToken = 1L,
                        ),
                    )
                    delay(4)
                }
            }

            try {
                composeRule.waitUntil(6_000) {
                    val active = setVm.uiState.value as? SetExecutionUiState.Active
                    active != null && active.totalDisplayedReps == 2
                }
            } catch (t: Throwable) {
                throw AssertionError("Linear workout timed out: state=${setVm.uiState.value}", t)
            }

            // Verify visible rep count & strategy-specific linear chart label
            composeRule.onNodeWithTag("set_execution_live_performance").assertIsDisplayed()
            composeRule.onNodeWithTag("text_rep_counter_value").assertTextContains("2")

            if ((setVm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true) {
                setVm.skipExerciseSetupAndStartSet()
            } else {
                composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            }
            composeRule.waitUntil(5_000) {
                runBlocking {
                    val saved = isolated.container.workoutSessionRepository.getSession(ownerId, sessionId)
                    saved?.exercises?.first { it.id == rowExerciseId }?.performedSets?.isNotEmpty() == true
                }
            }

            runBlocking {
                val savedSession = requireNotNull(
                    isolated.container.workoutSessionRepository.getSession(ownerId, sessionId),
                )
                val set = savedSession.exercises.first { it.id == rowExerciseId }.performedSets.first()
                assertEquals(0, set.fullReps)
                assertEquals(0, set.partialReps)
                assertEquals(2, set.repRecords.size)
                assertEquals(RepClassification.COMPLETED_UNCLASSIFIED, set.repRecords[0].classification)
                assertEquals(RepClassification.COMPLETED_UNCLASSIFIED, set.repRecords[1].classification)
                assertNull(set.repRecords[0].angularRomDegrees)
                assertEquals(MeasurementOrigin.SENSOR_TELEMETRY, set.repRecords[0].origin)
                assertEquals(MotionAlgorithmVersion.V2_LINEAR_CYCLE.name, set.repRecords[0].algorithmVersion)
                assertEquals(MotionTrackingStrategyType.LINEAR_CYCLE.name, set.repRecords[0].trackingStrategy)
                assertEquals("LINEAR_CYCLE_QUAT_WORLD_ACCEL_MPS2", set.repRecords[0].metricDefinition)
                assertNotNull(set.repRecords[0].confidence)

                val perf = WorkoutPerformanceAnalytics.summarizeSession(savedSession)
                assertEquals(2, perf.totalRecordedReps)
                assertEquals(0, perf.fullRepCount)
                assertEquals(0, perf.partialRepCount)
                assertNull(perf.averageAngularRomDegrees)

                val histSummary = WorkoutAnalytics.summarizeSession(savedSession)
                assertEquals(2, histSummary.totalReps)
                assertEquals(2, histSummary.totalUnclassifiedReps)
                assertEquals(0, histSummary.totalFullReps)
            }
        } finally {
            isolated.close()
        }
    }

    @Test
    fun compoundStrategy_benchPress_rawBleToWorkoutToRoomAndAnalytics() {
        runStrategyEndToEnd(
            exerciseId = "ex_bench_press",
            planName = "V2.1 Compound Bench Plan",
            expectedAlgorithm = MotionAlgorithmVersion.V2_COMPOUND_MULTI_SIGNAL,
            expectedStrategy = MotionTrackingStrategyType.COMPOUND_PRESS_PULL,
            expectedMetricDefinition = "COMPOUND_QUAT_LINEAR_EXCURSION_DEG",
            expectSessionAngularRom = false,
            practiceSamples = { buildAngularOrCompoundCycles(startTsUs = 700_000L, cycles = 1, peakDeg = 55.0, linearAmpMps2 = 2.2) },
            workoutSamples = { buildAngularOrCompoundCycles(startTsUs = 4_000_000L, cycles = 2, peakDeg = 55.0, linearAmpMps2 = 2.2) },
        )
    }

    @Test
    fun angularStrategy_bicepCurl_rawBleToWorkoutToRoomAndAnalytics() {
        runStrategyEndToEnd(
            exerciseId = "ex_bicep_curl",
            planName = "V2.1 Angular Curl Plan",
            expectedAlgorithm = MotionAlgorithmVersion.V2_QUATERNION_ANGULAR,
            expectedStrategy = MotionTrackingStrategyType.ANGULAR_QUATERNION,
            expectedMetricDefinition = "QUATERNION_EXCURSION_DEG",
            expectSessionAngularRom = true,
            practiceSamples = { buildAngularOrCompoundCycles(startTsUs = 700_000L, cycles = 1, peakDeg = 105.0, linearAmpMps2 = 0.0) },
            workoutSamples = { buildAngularOrCompoundCycles(startTsUs = 4_000_000L, cycles = 2, peakDeg = 105.0, linearAmpMps2 = 0.0) },
        )
    }

    private fun runStrategyEndToEnd(
        exerciseId: String,
        planName: String,
        expectedAlgorithm: MotionAlgorithmVersion,
        expectedStrategy: MotionTrackingStrategyType,
        expectedMetricDefinition: String,
        expectSessionAngularRom: Boolean,
        practiceSamples: () -> List<DoubleArray>,
        workoutSamples: () -> List<DoubleArray>,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = PulseDataContainer.createIsolatedForTesting(context, seedDefaultPlansOnFirstUse = true)
        try {
            val rawTransport = E2eTransport()
            val realSource = RealBleDeviceDataSource(
                transport = rawTransport,
                initialConfig = BleProtocolConfig.pulseImuV1Config(),
            )
            val deviceRepo = DefaultDeviceRepository(
                fakeDataSource = FakeDeviceDataSource(),
                realBleDataSource = realSource,
            ).apply { selectProvider(DeviceProviderType.REAL_BLE) }

            val coordinator = PhysicalMeasurementCoordinator(
                deviceRepository = deviceRepo,
                calibrationRepository = isolated.container.calibrationRepository,
                pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
                requireRuntimePlacementConfirmation = true,
                maxSampleStalenessMs = 30_000L,
            )

            val pod = DeviceDescriptor(
                id = "AA:BB:CC:DD:EE:88",
                name = "PULSE-IMU-01",
                profileLabel = "BLE GATT",
                signalLabel = "-40 dBm",
                providerType = DeviceProviderType.REAL_BLE,
                isSimulated = false,
            )

            lateinit var ownerId: String
            lateinit var sessionId: String
            lateinit var sessionExerciseId: String
            var seq = 0

            runBlocking {
                val auth = isolated.container.authRepository.registerLocalAccount(
                    fullName = "V2.1 Athlete",
                    email = "v21_${System.nanoTime()}@pulse.test",
                    password = "Password123!",
                )
                ownerId = (auth as DomainResult.Success).data.id
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    isolated.container.workoutPlanRepository.observePlans(ownerId).first { it.isNotEmpty() }
                } ?: throw AssertionError("Timed out waiting for seeded plans")
                val plan = (isolated.container.workoutPlanRepository.createPlan(
                    ownerId = ownerId,
                    draft = WorkoutPlanDraft(
                        name = planName,
                        exercises = listOf(
                            PlanExerciseDraft(
                                exerciseId = exerciseId,
                                orderIndex = 0,
                                plannedSets = listOf(PlannedSetDraft(1, 5)),
                            ),
                        ),
                    ),
                ) as DomainResult.Success).data
                val session = (isolated.container.workoutSessionRepository.startSessionFromPlan(
                    ownerId,
                    plan.id,
                ) as DomainResult.Success).data
                sessionId = session.id
                sessionExerciseId = session.exercises.first().id

                deviceRepo.startScan()
                rawTransport.emit(BleTransportEvent.DeviceDiscovered(pod))
                deviceRepo.connect(pod.id)
                rawTransport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, 1L))
                rawTransport.emit(BleTransportEvent.MtuNegotiated(247, 244, 1L))
                rawTransport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), 1L))
                rawTransport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 1L))
                rawTransport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, 1L))
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        buildStatus(flags = 0x11, whoAmI = 0x6A),
                        connectionToken = 1L,
                    ),
                )
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(seq++, listOf(doubleArrayOf(10_000.0, 0.0, 0.0, 9.80665), doubleArrayOf(20_000.0, 0.0, 0.0, 9.80665))),
                        connectionToken = 1L,
                    ),
                )

                kotlinx.coroutines.withTimeout(3_000) {
                    deviceRepo.linkState.first { it.phase == com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState.CONNECTED }
                    deviceRepo.diagnostics.first { it.initialStatusValidated }
                }

                val responderJob = launch {
                    rawTransport.writtenCommands.first { it.isNotEmpty() && it[0] == 0x01.toByte() }
                    delay(60)
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                            buildStatus(flags = 0x15, whoAmI = 0x6A),
                            connectionToken = 1L,
                        ),
                    )
                    delay(80)
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                            buildStatus(flags = 0x13, whoAmI = 0x6A),
                            connectionToken = 1L,
                        ),
                    )
                }

                deviceRepo.sendCommand(PulseImuCommand.CAL)
                kotlinx.coroutines.withTimeout(5_000) {
                    deviceRepo.diagnostics.first { it.calibrationPhase == com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase.CALIBRATED }
                }
                for (warmup in 0 until 2) {
                    val warmupBatch = (0 until 5).map { j ->
                        doubleArrayOf(50_000.0 + (warmup * 5 + j) * 10_000.0, 0.0, 0.0, 9.80665)
                    }
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, warmupBatch),
                            connectionToken = 1L,
                        ),
                    )
                }
                delay(30)
                val capturedSamples = mutableListOf<com.ayasheta.pulsesmartgym.core.model.device.ImuSample>()
                val collectJob = launch {
                    deviceRepo.imuSamples.collect { s ->
                        if (s.quality.gyroCalApplied && !s.quality.imuError) {
                            capturedSamples.add(s)
                        }
                    }
                }
                val stationary = (0 until 35).map { i ->
                    doubleArrayOf(200_000.0 + i * 10_000.0, 0.0, 0.0, 9.80665)
                }
                stationary.chunked(5).forEach { batch ->
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, batch),
                            connectionToken = 1L,
                        ),
                    )
                    delay(15)
                }
                kotlinx.coroutines.withTimeout(3_000) {
                    while (capturedSamples.size < 15) delay(20)
                }
                collectJob.cancel()
                responderJob.cancel()

                val preCheckReadiness = coordinator.resolveReadiness(ownerId, exerciseId)
                assertTrue(
                    "Runtime placement must NOT be confirmed before setup completes, got $preCheckReadiness",
                    preCheckReadiness is PhysicalReadinessResult.CalibrationRequired,
                )

                val entry = PhysicalImuExerciseCatalog.findEntry(exerciseId)!!
                val baseline = CalibrationQualityValidator.computeStationaryBaseline(
                    samples = capturedSamples,
                    placement = entry.profile!!.placement,
                )
                val record = ScopedCalibrationRecord(
                    ownerId = ownerId,
                    deviceId = pod.id,
                    firmwareSignature = "PULSE_IMU_V1|whoAmI=106",
                    exerciseId = entry.exerciseId,
                    profileId = entry.profile!!.profileId,
                    profileVersion = entry.profile!!.profileVersion,
                    placement = entry.profile!!.placement,
                    mountingOrientation = MountingOrientation.IDENTITY,
                    gyroBiasXDps = baseline.calibrationState.gyroBiasXDps,
                    gyroBiasYDps = baseline.calibrationState.gyroBiasYDps,
                    gyroBiasZDps = baseline.calibrationState.gyroBiasZDps,
                    referenceRollDeg = baseline.coordinateTransform.referenceRollDeg,
                    referencePitchDeg = baseline.coordinateTransform.referencePitchDeg,
                    confidence = baseline.report.confidence,
                    calibrationRevision = 1L,
                    calibratedAtEpochMs = System.currentTimeMillis(),
                )
                isolated.container.calibrationRepository.saveValidCalibration(record)
                coordinator.confirmPlacementForCurrentSession(
                    ownerId = ownerId,
                    deviceId = pod.id,
                    profileId = record.profileId,
                    profileVersion = record.profileVersion,
                    placement = record.placement,
                    calibrationRevision = record.calibrationRevision,
                    motionFamily = entry.profile!!.motionFamily,
                    record = record,
                )
                val readinessAfterConfirm = coordinator.resolveReadiness(ownerId, exerciseId)
                assertTrue("Expected Ready for $exerciseId, got $readinessAfterConfirm (diag=${deviceRepo.diagnostics.value})", readinessAfterConfirm is PhysicalReadinessResult.Ready)
            }

            val setVm = SetExecutionViewModel(
                sessionId = sessionId,
                exerciseId = sessionExerciseId,
                setIndex = 1,
                authRepository = isolated.container.authRepository,
                workoutSessionRepository = isolated.container.workoutSessionRepository,
                userPreferencesRepository = isolated.container.userPreferencesRepository,
                deviceRepository = deviceRepo,
                executionEnvironment = ExecutionEnvironmentKind.GENUINE,
                physicalMeasurementCoordinator = coordinator,
                calibrationRepository = isolated.container.calibrationRepository,
            )

            composeRule.setContent {
                PulseTheme {
                    SetExecutionScreen(
                        viewModel = setVm,
                        onBackClick = {},
                        onSetFinished = { _, _, _, _ -> },
                        onSessionCompleted = {},
                        onSessionEndedEarly = {},
                    )
                }
            }

            composeRule.waitUntil(8_000) {
                val active = setVm.uiState.value as? SetExecutionUiState.Active
                active?.canStartDeviceAssisted == true && active.exerciseSetupSheet.visible
            }
            setVm.skipExerciseSetupAndStartSet()
            composeRule.waitUntil(8_000) {
                val active = setVm.uiState.value as? SetExecutionUiState.Active
                active?.phase == SetExecutionPhase.InProgress && !active.isStartingPhysical
            }

            runBlocking {
                workoutSamples().chunked(5).forEach { batch ->
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, batch),
                            connectionToken = 1L,
                        ),
                    )
                    delay(4)
                }
            }

            try {
                composeRule.waitUntil(6_000) {
                    val active = setVm.uiState.value as? SetExecutionUiState.Active
                    active != null && active.totalDisplayedReps == 2
                }
            } catch (t: Throwable) {
                throw AssertionError("Linear workout timed out: state=${setVm.uiState.value}", t)
            }
            composeRule.onNodeWithTag("text_rep_counter_value").assertTextContains("2")
            if ((setVm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true) {
                setVm.skipExerciseSetupAndStartSet()
            } else {
                composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            }
            composeRule.waitUntil(5_000) {
                runBlocking {
                    val saved = isolated.container.workoutSessionRepository.getSession(ownerId, sessionId)
                    saved?.exercises?.first { it.id == sessionExerciseId }?.performedSets?.isNotEmpty() == true
                }
            }

            runBlocking {
                val savedSession = requireNotNull(
                    isolated.container.workoutSessionRepository.getSession(ownerId, sessionId),
                )
                val set = savedSession.exercises.first { it.id == sessionExerciseId }.performedSets.first()
                assertEquals(2, set.fullReps)
                assertEquals(0, set.partialReps)
                assertEquals(2, set.repRecords.size)
                assertEquals(RepClassification.FULL, set.repRecords[0].classification)
                assertTrue((set.repRecords[0].angularRomDegrees ?: 0.0) > 35.0)
                assertEquals(MeasurementOrigin.SENSOR_TELEMETRY, set.repRecords[0].origin)
                assertEquals(expectedAlgorithm.name, set.repRecords[0].algorithmVersion)
                assertEquals(expectedStrategy.name, set.repRecords[0].trackingStrategy)
                assertEquals(expectedMetricDefinition, set.repRecords[0].metricDefinition)
                assertNotNull(set.repRecords[0].confidence)

                val perf = WorkoutPerformanceAnalytics.summarizeSession(savedSession)
                assertEquals(2, perf.totalRecordedReps)
                assertEquals(2, perf.fullRepCount)
                assertNotNull(perf.averageRepDurationMs)
                if (expectSessionAngularRom) {
                    assertTrue((perf.averageAngularRomDegrees ?: 0.0) > 35.0)
                } else {
                    assertNotNull(perf.maxPeakAccelerationMps2)
                }

                val histSummary = WorkoutAnalytics.summarizeSession(savedSession)
                assertEquals(2, histSummary.totalReps)
                assertEquals(2, histSummary.totalFullReps)
                assertEquals(0, histSummary.totalUnclassifiedReps)
            }
        } finally {
            isolated.close()
        }
    }

    private fun buildAngularOrCompoundCycles(
        startTsUs: Long,
        cycles: Int,
        peakDeg: Double,
        linearAmpMps2: Double,
    ): List<DoubleArray> {
        val out = mutableListOf<DoubleArray>()
        var t = startTsUs
        val g = 9.80665
        fun push(deg: Double, rateDps: Double, extraZ: Double) {
            val rad = deg * kotlin.math.PI / 180.0
            val ax = -g * kotlin.math.sin(rad)
            val az = g * kotlin.math.cos(rad) + extraZ
            out.add(doubleArrayOf(t.toDouble(), ax, 0.0, az, 0.0, rateDps, 0.0))
            t += 10_000L
        }
        repeat(25) { push(0.0, 0.0, 0.0) }
        repeat(cycles) {
            for (i in 0 until 100) {
                val frac = (1.0 - kotlin.math.cos(kotlin.math.PI * i / 100)) / 2.0
                val deg = peakDeg * frac
                val rateDps = peakDeg * (kotlin.math.PI / 2.0) * kotlin.math.sin(kotlin.math.PI * i / 100)
                val extraZ = if (linearAmpMps2 != 0.0) linearAmpMps2 * kotlin.math.sin(2.0 * kotlin.math.PI * i / 100) else 0.0
                push(deg, rateDps, extraZ)
            }
            repeat(20) { push(peakDeg, 0.0, 0.0) }
            for (i in 0 until 120) {
                val frac = (1.0 + kotlin.math.cos(kotlin.math.PI * i / 120)) / 2.0
                val deg = peakDeg * frac
                val rateDps = -peakDeg * (kotlin.math.PI / 2.4) * kotlin.math.sin(kotlin.math.PI * i / 120)
                val extraZ = if (linearAmpMps2 != 0.0) -linearAmpMps2 * kotlin.math.sin(2.0 * kotlin.math.PI * i / 120) else 0.0
                push(deg, rateDps, extraZ)
            }
            repeat(50) { push(0.0, 0.0, 0.0) }
        }
        return out
    }

    private fun buildLinearCycles(startTsUs: Long, cycles: Int, horizontal: Boolean): List<DoubleArray> {
        val out = mutableListOf<DoubleArray>()
        var t = startTsUs
        fun push(ax: Double, az: Double) {
            out.add(doubleArrayOf(t.toDouble(), ax, 0.0, 9.80665 + az))
            t += 10_000L
        }
        repeat(45) { push(0.0, 0.0) }
        repeat(cycles) {
            repeat(40) { if (horizontal) push(3.2, 0.0) else push(0.0, 3.2) }
            repeat(40) { if (horizontal) push(-3.2, 0.0) else push(0.0, -3.2) }
            repeat(45) { if (horizontal) push(-2.8, 0.0) else push(0.0, -2.8) }
            repeat(45) { if (horizontal) push(2.8, 0.0) else push(0.0, 2.8) }
            repeat(70) { push(0.0, 0.0) }
        }
        return out
    }

    private fun buildStatus(flags: Int, whoAmI: Int): ByteArray =
        ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(flags.toByte())
            put(whoAmI.toByte())
            putShort(0); putShort(0)
            putShort(0); putShort(0); putShort(0)
            putShort(10000); putShort(247)
            putInt(5000)
        }.array()

    private fun encodeBatch(seq: Int, batch: List<DoubleArray>): ByteArray {
        val t0 = batch.first()[0].toLong()
        val buf = ByteBuffer.allocate(8 + batch.size * 14).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x89.toByte())
        buf.put(batch.size.toByte())
        buf.putShort(seq.toShort())
        buf.putInt(t0.toInt())
        batch.forEach { s ->
            buf.putShort((s[0].toLong() - t0).toInt().toShort())
            buf.putShort((s[1] / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s[2] / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            buf.putShort((s[3] / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
            val gxDps = if (s.size >= 7) s[4] else 0.0
            val gyDps = if (s.size >= 7) s[5] else 0.0
            val gzDps = if (s.size >= 7) s[6] else 0.0
            buf.putShort((gxDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            buf.putShort((gyDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            buf.putShort((gzDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
        }
        return buf.array()
    }

    private class E2eTransport : BleTransport {
        private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 256)
        override val events: Flow<BleTransportEvent> = _events.asSharedFlow()
        val writtenCommands = MutableSharedFlow<ByteArray>(replay = 4, extraBufferCapacity = 16)
        suspend fun emit(event: BleTransportEvent) = _events.emit(event)
        override fun checkAvailabilityAndPermissions() = DeviceOperationResult.Success
        override suspend fun startScan(config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun stopScan() = DeviceOperationResult.Success
        override suspend fun connect(deviceId: String, config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun disconnect() = DeviceOperationResult.Success
        override suspend fun writeCommand(characteristicUuid: String, payload: ByteArray): Boolean {
            writtenCommands.tryEmit(payload)
            return true
        }
        override fun close() = Unit
    }
}
