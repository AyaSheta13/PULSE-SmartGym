package com.ayasheta.pulsesmartgym.feature

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder
import com.ayasheta.pulsesmartgym.core.data.di.PulseDataContainer
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionPipelineAdapter
import com.ayasheta.pulsesmartgym.core.designsystem.component.chips.PulseBluetoothChipStatus
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.data.motion.CalibrationQualityValidator
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * H8-A Reactive Set Execution, Full Squat Calibration-to-Workout E2E,
 * Runtime Health Suspension (TrackingPaused), & Reactive Calibration Readiness UI Tests.
 */
@RunWith(AndroidJUnit4::class)
class H8_AReactiveSetExecutionUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun saveScreenshot(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.getExternalFilesDir(null), "h8a_screenshots").apply { mkdirs() }
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(dir, "$name.png")).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private suspend fun connectFakeBle(
        deviceRepo: DefaultDeviceRepository,
        rawTransport: FakeBleTransport,
        deviceId: String,
        statusFlags: Int,
        connectionToken: Long = 1L,
    ) {
        deviceRepo.startScan()
        val pod = DeviceDescriptor(
            id = deviceId,
            name = "PULSE-IMU-01",
            profileLabel = "BLE",
            signalLabel = "-42 dBm",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
        )
        rawTransport.emit(BleTransportEvent.DeviceDiscovered(pod))
        deviceRepo.connect(pod.id)
        rawTransport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, connectionToken))
        rawTransport.emit(BleTransportEvent.MtuNegotiated(247, 244, connectionToken))
        rawTransport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), connectionToken))
        rawTransport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, connectionToken))
        rawTransport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, connectionToken))
        rawTransport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                buildStatus(flags = statusFlags, whoAmI = 0x6A),
                connectionToken = connectionToken,
            ),
        )
        kotlinx.coroutines.withTimeout(3_000) {
            deviceRepo.linkState.first { it.phase == DeviceConnectionState.CONNECTED }
        }
    }

    @Test
    fun fullSquatFlow_calibrateFromRawBle_reactiveRepsAndChart_thenFinishSet() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawTransport = FakeBleTransport()
        val isolated = PulseDataContainer.createIsolatedForTesting(context, seedDefaultPlansOnFirstUse = true)
        val base = isolated.container
        val realSource = RealBleDeviceDataSource(
            transport = rawTransport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
        )
        val deviceRepo = DefaultDeviceRepository(
            fakeDataSource = base.fakeDeviceDataSource,
            realBleDataSource = realSource,
        ).apply { selectProvider(DeviceProviderType.REAL_BLE) }
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = base.calibrationRepository,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
            chartThrottleMs = 20L,
            maxSampleStalenessMs = 15_000L,
        )

        try {
            lateinit var ownerId: String
            lateinit var sessionId: String
            lateinit var squatExId: String
            val deviceId = "AA:BB:CC:DD:EE:02"

            runBlocking {
                val auth = base.authRepository.registerLocalAccount(
                    fullName = "H8A Squat",
                    email = "h8a_squat_${System.nanoTime()}@pulse.test",
                    password = "Password123!",
                )
                ownerId = (auth as DomainResult.Success).data.id
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutPlanRepository.observePlans(ownerId).first { it.isNotEmpty() }
                } ?: throw AssertionError("Timed out waiting for seeded plans")

                val plan = (base.workoutPlanRepository.createPlan(
                    ownerId = ownerId,
                    draft = WorkoutPlanDraft(
                        name = "H8-A Squat Plan",
                        exercises = listOf(
                            PlanExerciseDraft(
                                exerciseId = "ex_back_squat",
                                orderIndex = 0,
                                plannedSets = listOf(PlannedSetDraft(setIndex = 1, targetReps = 5)),
                            ),
                        ),
                    ),
                ) as DomainResult.Success).data
                val session = (base.workoutSessionRepository.startSessionFromPlan(ownerId, plan.id) as DomainResult.Success).data
                sessionId = session.id
                squatExId = session.exercises.first { it.sourceExerciseId == "ex_back_squat" }.id

                connectFakeBle(deviceRepo, rawTransport, deviceId, statusFlags = 0x11)

                val responderJob = launch {
                    rawTransport.writtenCommands.first { it.isNotEmpty() && it[0] == 0x01.toByte() }
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                            buildStatus(flags = 0x15, whoAmI = 0x6A),
                            connectionToken = 1L,
                        ),
                    )
                    delay(40)
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                            buildStatus(flags = 0x13, whoAmI = 0x6A),
                            connectionToken = 1L,
                        ),
                    )
                }

                deviceRepo.sendCommand(PulseImuCommand.CAL)
                for (warmup in 0 until 2) {
                    val warmupBatch = (0 until 5).map { j ->
                        doubleArrayOf(50_000.0 + (warmup * 5 + j) * 10_000.0, 0.0, 9.80665, 0.0)
                    }
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(warmup, warmupBatch),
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
                val stationary = (0 until 30).map { i ->
                    doubleArrayOf(200_000.0 + i * 10_000.0, 0.0, 9.80665, 0.0)
                }
                stationary.chunked(5).forEachIndexed { idx, batch ->
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(idx + 2, batch),
                            connectionToken = 1L,
                        ),
                    )
                    delay(20)
                }
                kotlinx.coroutines.withTimeout(3_000) {
                    while (capturedSamples.size < 15) delay(20)
                }
                collectJob.cancel()
                responderJob.cancel()

                val entry = PhysicalImuExerciseCatalog.findEntry("ex_back_squat")!!
                val baseline = CalibrationQualityValidator.computeStationaryBaseline(
                    samples = capturedSamples,
                    placement = entry.profile!!.placement,
                )
                val record = ScopedCalibrationRecord(
                    ownerId = ownerId,
                    deviceId = deviceId,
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
                base.calibrationRepository.saveValidCalibration(record)
                coordinator.confirmPlacementForCurrentSession(
                    ownerId = ownerId,
                    deviceId = deviceId,
                    profileId = record.profileId,
                    profileVersion = record.profileVersion,
                    placement = record.placement,
                    calibrationRevision = record.calibrationRevision,
                    motionFamily = entry.profile!!.motionFamily,
                    record = record,
                )
                assertNotNull(base.calibrationRepository.getCalibration(ownerId, deviceId, "ex_back_squat"))
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(
                            11,
                            listOf(
                                doubleArrayOf(660_000.0, 0.0, 9.80665, 0.0),
                                doubleArrayOf(670_000.0, 0.0, 9.80665, 0.0),
                            ),
                        ),
                        connectionToken = 1L,
                    ),
                )
            }

            val setVm = SetExecutionViewModel(
                sessionId = sessionId,
                exerciseId = squatExId,
                setIndex = 1,
                authRepository = base.authRepository,
                workoutSessionRepository = base.workoutSessionRepository,
                userPreferencesRepository = base.userPreferencesRepository,
                deviceRepository = deviceRepo,
                executionEnvironment = ExecutionEnvironmentKind.GENUINE,
                physicalMeasurementCoordinator = coordinator,
                calibrationRepository = base.calibrationRepository,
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

            composeRule.waitUntil(timeoutMillis = 8_000) {
                (setVm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true
            }
            setVm.dismissExerciseSetupSheet()
            composeRule.waitUntil(timeoutMillis = 8_000) {
                (setVm.uiState.value as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true
            }
            saveScreenshot("h8a_squat_ready")
            val keepAliveScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
            var keepAliveSeq = 12
            var keepAliveTsUs = 680_000.0
            val keepAliveJob = keepAliveScope.launch {
                while (true) {
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(
                                keepAliveSeq++,
                                listOf(
                                    doubleArrayOf(keepAliveTsUs, 0.0, 9.80665, 0.0),
                                    doubleArrayOf(keepAliveTsUs + 10_000.0, 0.0, 9.80665, 0.0),
                                ),
                            ),
                            connectionToken = 1L,
                        ),
                    )
                    keepAliveTsUs += 20_000.0
                    delay(200L)
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                (setVm.uiState.value as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true
            }

            if ((setVm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true) {
                setVm.skipExerciseSetupAndStartSet()
            } else {
                composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                (setVm.uiState.value as? SetExecutionUiState.Active)?.phase == SetExecutionPhase.InProgress
            }
            try {
                composeRule.waitUntil(timeoutMillis = 5_000) {
                    runCatching {
                        composeRule.onNodeWithText("Live IMU (Thigh)").performScrollTo().assertIsDisplayed()
                        true
                    }.getOrDefault(false)
                }
            } catch (t: Throwable) {
                val active = setVm.uiState.value as? SetExecutionUiState.Active
                throw AssertionError(
                    "Waiting for IMU failed: phase=${active?.phase}, isDev=${active?.isDeviceAssisted}, canStart=${active?.canStartDeviceAssisted}, " +
                        "notice=${active?.trackingCompatibilityNotice}, pausedReason=${active?.trackingPausedReason}, " +
                        "pts=${active?.liveMotionChartState?.points?.size}, statusLabel=${active?.liveMotionChartState?.statusLabel}, err=${active?.errorMessage}",
                    t,
                )
            }
            keepAliveJob.cancel()
            runBlocking { keepAliveJob.join() }
            saveScreenshot("h8a_squat_waiting_imu")

            // Emit FULL squat rep (-75 deg thigh pitch) and assert live UI recomposition BEFORE emitting PARTIAL rep
            runBlocking {
                val fullSquat = generateMotionSamples(-75.0, keepAliveTsUs + 20_000.0)
                var seq = keepAliveSeq + 1
                for (chunk in fullSquat.chunked(5)) {
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, chunk),
                            connectionToken = 1L,
                        ),
                    )
                    delay(15L)
                }
            }

            composeRule.waitUntil(timeoutMillis = 10_000) {
                runCatching {
                    val active = setVm.uiState.value as? SetExecutionUiState.Active
                    composeRule.onNodeWithText("Rep #1 • Live").performScrollTo().assertIsDisplayed()
                    active != null && active.fullReps == 1 && active.liveMotionChartState.points.size >= 2
                }.getOrDefault(false)
            }
            saveScreenshot("h8a_squat_rep1_live")

            // Emit PARTIAL squat rep (-52 deg, between minValidRomDeg=45 and targetRomMinDeg=62) + invalid wobble (-5 deg)
            runBlocking {
                val partialSquat = generateMotionSamples(-52.0, 5_000_000.0)
                val invalidAttempt = generateMotionSamples(-5.0, 9_000_000.0)
                var seq = 85
                for (chunk in (partialSquat + invalidAttempt).chunked(5)) {
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, chunk),
                            connectionToken = 1L,
                        ),
                    )
                    delay(15L)
                }
            }

            composeRule.waitUntil(timeoutMillis = 10_000) {
                runCatching {
                    val active = setVm.uiState.value as? SetExecutionUiState.Active
                    composeRule.onNodeWithText("Rep #2 • Live").performScrollTo().assertIsDisplayed()
                    active != null && active.fullReps == 1 && active.partialReps == 1
                }.getOrDefault(false)
            }
            saveScreenshot("h8a_squat_rep2_live")

            // Safe manual rep correction during active automatic tracking (§11)
            setVm.incrementRep()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                (setVm.uiState.value as? SetExecutionUiState.Active)?.fullReps == 2
            }

            composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            composeRule.waitForIdle()

            runBlocking {
                val savedSession = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutSessionRepository.observeSession(ownerId, sessionId).first { s ->
                        s?.exercises?.firstOrNull { it.id == squatExId }?.performedSets?.isNotEmpty() == true
                    }
                } ?: throw AssertionError("Timed out waiting for Squat performedSets in Room")
                val set = savedSession.exercises.first { it.id == squatExId }.performedSets.first()
                assertEquals(2, set.fullReps)
                assertEquals(1, set.partialReps)
                assertEquals(3, set.repRecords.size)
                assertEquals(MeasurementOrigin.SENSOR_TELEMETRY, set.repRecords[0].origin)
                assertEquals(MeasurementOrigin.SENSOR_TELEMETRY, set.repRecords[1].origin)
                assertEquals(MeasurementOrigin.MANUAL_CORRECTION, set.repRecords[2].origin)
                assertEquals(null, set.repRecords[2].angularRomDegrees)
                assertEquals("squat_thigh", set.profileId)
            }
        } finally {
            isolated.close()
        }
    }

    @Test
    fun runtimeHealthSuspension_whileBleConnected_showsTrackingPausedAndAllowsManualContinue() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawTransport = FakeBleTransport()
        val isolated = PulseDataContainer.createIsolatedForTesting(context, seedDefaultPlansOnFirstUse = true)
        val base = isolated.container
        val realSource = RealBleDeviceDataSource(
            transport = rawTransport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
        )
        val deviceRepo = DefaultDeviceRepository(
            fakeDataSource = base.fakeDeviceDataSource,
            realBleDataSource = realSource,
        ).apply { selectProvider(DeviceProviderType.REAL_BLE) }
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = base.calibrationRepository,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
            chartThrottleMs = 20L,
            maxSampleStalenessMs = 15_000L,
        )

        try {
            lateinit var ownerId: String
            lateinit var sessionId: String
            lateinit var curlExId: String
            val deviceId = "AA:BB:CC:DD:EE:03"

            runBlocking {
                val auth = base.authRepository.registerLocalAccount(
                    fullName = "H8A Pause",
                    email = "h8a_pause_${System.nanoTime()}@pulse.test",
                    password = "Password123!",
                )
                ownerId = (auth as DomainResult.Success).data.id
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutPlanRepository.observePlans(ownerId).first { it.isNotEmpty() }
                }

                connectFakeBle(deviceRepo, rawTransport, deviceId, statusFlags = 0x13)
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(
                            0,
                            listOf(
                                doubleArrayOf(500_000.0, 0.0, 9.80665, 0.0),
                                doubleArrayOf(510_000.0, 0.0, 9.80665, 0.0),
                            ),
                        ),
                        connectionToken = 1L,
                    ),
                )
                kotlinx.coroutines.withTimeout(2_000) {
                    deviceRepo.diagnostics.first { it.latestImuSample != null }
                }
                base.calibrationRepository.saveValidCalibration(
                    ScopedCalibrationRecord(
                        ownerId = ownerId,
                        deviceId = deviceId,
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
                val plan = (base.workoutPlanRepository.createPlan(
                    ownerId = ownerId,
                    draft = WorkoutPlanDraft(
                        name = "H8-A Pause Plan",
                        exercises = listOf(
                            PlanExerciseDraft(
                                exerciseId = "ex_back_squat",
                                orderIndex = 0,
                                plannedSets = listOf(PlannedSetDraft(1, 5)),
                            ),
                        ),
                    ),
                ) as DomainResult.Success).data
                val session = (base.workoutSessionRepository.startSessionFromPlan(ownerId, plan.id) as DomainResult.Success).data
                sessionId = session.id
                curlExId = session.exercises.first().id
            }

            val setVm = SetExecutionViewModel(
                sessionId = sessionId,
                exerciseId = curlExId,
                setIndex = 1,
                authRepository = base.authRepository,
                workoutSessionRepository = base.workoutSessionRepository,
                userPreferencesRepository = base.userPreferencesRepository,
                deviceRepository = deviceRepo,
                executionEnvironment = ExecutionEnvironmentKind.GENUINE,
                physicalMeasurementCoordinator = coordinator,
                calibrationRepository = base.calibrationRepository,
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

            composeRule.waitUntil(timeoutMillis = 8_000) {
                (setVm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true
            }
            setVm.dismissExerciseSetupSheet()
            composeRule.waitUntil(timeoutMillis = 8_000) {
                (setVm.uiState.value as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true
            }
            if ((setVm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true) {
                setVm.skipExerciseSetupAndStartSet()
            } else {
                composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                (setVm.uiState.value as? SetExecutionUiState.Active)?.phase == SetExecutionPhase.InProgress
            }

            // Inject sensor fault while BLE stays CONNECTED
            runBlocking {
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        buildStatus(flags = 0x00, whoAmI = 0x6A),
                        connectionToken = 1L,
                    ),
                )
            }

            composeRule.waitUntil(timeoutMillis = 6_000) {
                val active = setVm.uiState.value as? SetExecutionUiState.Active
                active?.phase == SetExecutionPhase.TrackingPaused &&
                    active.bluetoothChipStatus == PulseBluetoothChipStatus.CONNECTED
            }
            composeRule.onNodeWithTag("set_execution_tracking_paused_card").performScrollTo().assertIsDisplayed()
            saveScreenshot("h8a_tracking_paused_ble_connected")

            composeRule.onNodeWithTag("button_continue_manually_after_pause").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000) {
                val active = setVm.uiState.value as? SetExecutionUiState.Active
                active?.phase == SetExecutionPhase.InProgress && active.isFallbackManual
            }
        } finally {
            isolated.close()
        }
    }

    @Test
    fun reactiveCalibrationReadiness_updatesWithoutReloadingViewModel() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawTransport = FakeBleTransport()
        val isolated = PulseDataContainer.createIsolatedForTesting(context, seedDefaultPlansOnFirstUse = true)
        val base = isolated.container
        val realSource = RealBleDeviceDataSource(
            transport = rawTransport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
        )
        val deviceRepo = DefaultDeviceRepository(
            fakeDataSource = base.fakeDeviceDataSource,
            realBleDataSource = realSource,
        ).apply { selectProvider(DeviceProviderType.REAL_BLE) }
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = base.calibrationRepository,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
        )

        try {
            lateinit var ownerId: String
            lateinit var sessionId: String
            lateinit var squatExId: String
            val deviceId = "AA:BB:CC:DD:EE:04"

            runBlocking {
                val auth = base.authRepository.registerLocalAccount(
                    fullName = "H8A React",
                    email = "h8a_react_${System.nanoTime()}@pulse.test",
                    password = "Password123!",
                )
                ownerId = (auth as DomainResult.Success).data.id
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutPlanRepository.observePlans(ownerId).first { it.isNotEmpty() }
                }
                connectFakeBle(deviceRepo, rawTransport, deviceId, statusFlags = 0x13)
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(
                            0,
                            listOf(
                                doubleArrayOf(500_000.0, 0.0, 9.80665, 0.0),
                                doubleArrayOf(510_000.0, 0.0, 9.80665, 0.0),
                            ),
                        ),
                        connectionToken = 1L,
                    ),
                )
                kotlinx.coroutines.withTimeout(2_000) {
                    deviceRepo.diagnostics.first { it.latestImuSample != null }
                }

                val plan = (base.workoutPlanRepository.createPlan(
                    ownerId = ownerId,
                    draft = WorkoutPlanDraft(
                        name = "H8-A Reactive Cal Plan",
                        exercises = listOf(
                            PlanExerciseDraft(
                                exerciseId = "ex_back_squat",
                                orderIndex = 0,
                                plannedSets = listOf(PlannedSetDraft(1, 5)),
                            ),
                        ),
                    ),
                ) as DomainResult.Success).data
                val session = (base.workoutSessionRepository.startSessionFromPlan(ownerId, plan.id) as DomainResult.Success).data
                sessionId = session.id
                squatExId = session.exercises.first().id
            }

            val setVm = SetExecutionViewModel(
                sessionId = sessionId,
                exerciseId = squatExId,
                setIndex = 1,
                authRepository = base.authRepository,
                workoutSessionRepository = base.workoutSessionRepository,
                userPreferencesRepository = base.userPreferencesRepository,
                deviceRepository = deviceRepo,
                executionEnvironment = ExecutionEnvironmentKind.GENUINE,
                physicalMeasurementCoordinator = coordinator,
                calibrationRepository = base.calibrationRepository,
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

            composeRule.waitUntil(timeoutMillis = 5_000) {
                val active = setVm.uiState.value as? SetExecutionUiState.Active
                active?.needsCalibrationForExerciseId == "ex_back_squat" && !active.canStartDeviceAssisted
            }

            // Save calibration asynchronously and assert reactive readiness update without ViewModel recreation
            runBlocking {
                base.calibrationRepository.saveValidCalibration(
                    ScopedCalibrationRecord(
                        ownerId = ownerId,
                        deviceId = deviceId,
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
                        confidence = 0.97f,
                        calibrationRevision = 1L,
                        calibratedAtEpochMs = System.currentTimeMillis(),
                    ),
                )
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                val active = setVm.uiState.value as? SetExecutionUiState.Active
                active?.canStartDeviceAssisted == true && active.needsCalibrationForExerciseId == null
            }
        } finally {
            isolated.close()
        }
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

    private fun generateMotionSamples(amplitudeDeg: Double, startTsUs: Double): List<DoubleArray> {
        val out = mutableListOf<DoubleArray>()
        var tUs = startTsUs
        val g = 9.80665
        fun add(pitchDeg: Double, rateDps: Double) {
            val rad = pitchDeg * PI / 180.0
            out.add(doubleArrayOf(tUs, -g * sin(rad), g * cos(rad), rateDps))
            tUs += 10_000.0
        }
        repeat(40) { add(0.0, 0.0) }
        for (i in 0 until 100) {
            add(amplitudeDeg * (1.0 - cos(PI * i / 100)) / 2.0, amplitudeDeg * (PI / 2.0) * sin(PI * i / 100))
        }
        repeat(20) { add(amplitudeDeg, 0.0) }
        for (i in 0 until 140) {
            add(amplitudeDeg * (1.0 + cos(PI * i / 140)) / 2.0, -amplitudeDeg * (PI / 2.8) * sin(PI * i / 140))
        }
        repeat(60) { add(0.0, 0.0) }
        return out
    }

    private class FakeBleTransport : BleTransport {
        private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 512)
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
