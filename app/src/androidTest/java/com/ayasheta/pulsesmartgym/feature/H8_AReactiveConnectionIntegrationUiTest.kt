package com.ayasheta.pulsesmartgym.feature

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.workout.PlanExerciseDraft
import com.ayasheta.pulsesmartgym.core.model.workout.PlannedSetDraft
import com.ayasheta.pulsesmartgym.core.model.workout.WorkoutPlanDraft
import com.ayasheta.pulsesmartgym.feature.device.DeviceViewModel
import com.ayasheta.pulsesmartgym.feature.device.center.MyDeviceScreen
import com.ayasheta.pulsesmartgym.feature.device.discovery.DeviceDiscoveryScreen
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionPhase
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionScreen
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionUiState
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * H8-A Final Closure Reactive Integration Tests (R08, R09, §11):
 * Drives FakeBleTransport -> RealBleDeviceDataSource -> DefaultDeviceRepository -> DeviceViewModel -> MyDeviceScreen / DeviceDiscoveryScreen
 * without screen recreation, plus visible rep gauge & chart reactivity in SetExecutionScreen.
 */
@RunWith(AndroidJUnit4::class)
class H8_AReactiveConnectionIntegrationUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun r08_r09_myDeviceAndDiscovery_reactToFullRealBleLifecycleWithoutRecreation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val transport = FakeIntegrationTransport()
        val isolated = PulseDataContainer.createIsolatedForTesting(context, seedDefaultPlansOnFirstUse = false)
        val base = isolated.container
        val realSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
        )
        val deviceRepo = DefaultDeviceRepository(
            fakeDataSource = base.fakeDeviceDataSource,
            realBleDataSource = realSource,
        ).apply { selectProvider(DeviceProviderType.REAL_BLE) }
        val deviceVm = DeviceViewModel(
            authRepository = base.authRepository,
            deviceRepository = deviceRepo,
            fakeDeviceDataSource = base.fakeDeviceDataSource,
        )

        try {
            // Mount MyDeviceScreen ONCE
            runBlocking {
                transport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(2, listOf(doubleArrayOf(700_000.0, 0.0, 9.80665, 0.0), doubleArrayOf(710_000.0, 0.0, 9.80665, 0.0))),
                        connectionToken = 1L,
                    ),
                )
            }

            composeRule.setContent {
                PulseTheme {
                    MyDeviceScreen(
                        viewModel = deviceVm,
                        onBackClick = {},
                        onSearchAndConnectClick = {},
                        onStartWorkoutWithAutoTracking = {},
                    )
                }
            }

            // 1. Disconnected
            composeRule.onNodeWithText("No Device Connected").assertIsDisplayed()

            // 2. Scanning -> Searching state on MyDeviceScreen
            runBlocking { deviceRepo.startScan() }
            composeRule.waitUntil(3_000) {
                runCatching {
                    composeRule.onNodeWithText("Searching for PULSE Devices...").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // 3. Discovered -> Connecting
            val pod = DeviceDescriptor(
                id = "AA:BB:CC:DD:EE:55",
                name = "PULSE-IMU-01",
                profileLabel = "BLE",
                signalLabel = "-44 dBm",
                providerType = DeviceProviderType.REAL_BLE,
                isSimulated = false,
            )
            runBlocking {
                transport.emit(BleTransportEvent.DeviceDiscovered(pod))
                deviceRepo.connect(pod.id)
            }
            composeRule.waitUntil(3_000) {
                runCatching {
                    composeRule.onNodeWithText("Connecting to PULSE-IMU-01...").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // 4. Connected (GATT + MTU + Services + Notifications + Status + Sample)
            runBlocking {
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
            }
            composeRule.waitUntil(4_000) {
                runCatching {
                    composeRule.onNodeWithText("PULSE-IMU-01 Connected").assertIsDisplayed()
                    composeRule.onNodeWithText("Healthy").assertIsDisplayed()
                    composeRule.onNodeWithTag("button_start_workout_auto_tracking").performScrollTo().assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // 5. Sensor Fault while BLE stays connected
            runBlocking {
                transport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        buildStatus(flags = 0x00, whoAmI = 0x6A),
                        connectionToken = 1L,
                    ),
                )
            }
            composeRule.waitUntil(4_000) {
                runCatching {
                    composeRule.onNodeWithText("Sensor check failed").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // 6. Connection Lost -> Reconnection -> Explicit Disconnect
            runBlocking {
                transport.emit(BleTransportEvent.Disconnected(status = 8, unexpected = true, connectionToken = 1L))
            }
            composeRule.waitUntil(4_000) {
                runCatching {
                    composeRule.onNodeWithText("Connection Lost").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            runBlocking {
                deviceRepo.reconnect()
                transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, 2L))
                transport.emit(BleTransportEvent.MtuNegotiated(247, 244, 2L))
                transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), 2L))
                transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, 2L))
                transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, 2L))
                transport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        buildStatus(flags = 0x13, whoAmI = 0x6A),
                        connectionToken = 2L,
                    ),
                )
            }
            composeRule.waitUntil(4_000) {
                runCatching {
                    composeRule.onNodeWithText("PULSE-IMU-01 Connected").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            runBlocking { deviceRepo.disconnect() }
            composeRule.waitUntil(4_000) {
                runCatching {
                    composeRule.onNodeWithText("No Device Connected").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
        } finally {
            isolated.close()
        }
    }

    @Test
    fun r09_deviceDiscovery_handlesConnectionLostExplicitly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val transport = FakeIntegrationTransport()
        val isolated = PulseDataContainer.createIsolatedForTesting(context, seedDefaultPlansOnFirstUse = false)
        val base = isolated.container
        val realSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
        )
        val deviceRepo = DefaultDeviceRepository(
            fakeDataSource = base.fakeDeviceDataSource,
            realBleDataSource = realSource,
        ).apply { selectProvider(DeviceProviderType.REAL_BLE) }
        val deviceVm = DeviceViewModel(
            authRepository = base.authRepository,
            deviceRepository = deviceRepo,
            fakeDeviceDataSource = base.fakeDeviceDataSource,
        )

        try {
            runBlocking {
                transport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(2, listOf(doubleArrayOf(700_000.0, 0.0, 9.80665, 0.0), doubleArrayOf(710_000.0, 0.0, 9.80665, 0.0))),
                        connectionToken = 1L,
                    ),
                )
            }

            composeRule.setContent {
                PulseTheme {
                    DeviceDiscoveryScreen(
                        viewModel = deviceVm,
                        onBackClick = {},
                        onContinueToWorkout = {},
                        onViewInDeviceCenter = {},
                        onContinueWithoutDevice = {},
                    )
                }
            }

            val pod = DeviceDescriptor(
                id = "AA:BB:CC:DD:EE:56",
                name = "PULSE-IMU-01",
                profileLabel = "BLE",
                signalLabel = "-44 dBm",
                providerType = DeviceProviderType.REAL_BLE,
                isSimulated = false,
            )
            runBlocking {
                deviceRepo.startScan()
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
            }
            composeRule.waitUntil(4_000) {
                deviceRepo.linkState.value.phase == DeviceConnectionState.CONNECTED
            }

            runBlocking {
                transport.emit(BleTransportEvent.Disconnected(status = 8, unexpected = true, connectionToken = 1L))
            }
            composeRule.waitUntil(4_000) {
                runCatching {
                    composeRule.onNodeWithTag("discovery_connection_lost_card").assertIsDisplayed()
                    composeRule.onNodeWithTag("button_reconnect_lost_device").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
        } finally {
            isolated.close()
        }
    }

    @Test
    fun section11_visibleNumericRepGaugeAndLiveChartUpdateProgressivelyWithoutRecreation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val transport = FakeIntegrationTransport()
        val isolated = PulseDataContainer.createIsolatedForTesting(context, seedDefaultPlansOnFirstUse = true)
        val base = isolated.container
        val realSource = RealBleDeviceDataSource(
            transport = transport,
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
            maxSampleStalenessMs = 30_000L,
        )

        try {
            lateinit var ownerId: String
            lateinit var sessionId: String
            lateinit var squatExId: String
            val deviceId = "AA:BB:CC:DD:EE:57"

            runBlocking {
                val auth = base.authRepository.registerLocalAccount(
                    fullName = "Gauge Athlete",
                    email = "gauge_${System.nanoTime()}@pulse.test",
                    password = "Password123!",
                )
                ownerId = (auth as DomainResult.Success).data.id
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutPlanRepository.observePlans(ownerId).first { it.isNotEmpty() }
                }
                val pod = DeviceDescriptor(
                    id = deviceId,
                    name = "PULSE-IMU-01",
                    profileLabel = "BLE",
                    signalLabel = "-44 dBm",
                    providerType = DeviceProviderType.REAL_BLE,
                    isSimulated = false,
                )
                deviceRepo.startScan()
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
                        encodeBatch(0, listOf(doubleArrayOf(500_000.0, 0.0, 9.80665, 0.0), doubleArrayOf(510_000.0, 0.0, 9.80665, 0.0))),
                        connectionToken = 1L,
                    ),
                )
                kotlinx.coroutines.withTimeout(3_000) {
                    deviceRepo.linkState.first { it.phase == DeviceConnectionState.CONNECTED }
                    deviceRepo.diagnostics.first { it.latestImuSample != null }
                }
                val cal = ScopedCalibrationRecord(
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
                )
                base.calibrationRepository.saveValidCalibration(cal)
                coordinator.confirmPlacementForCurrentSession(
                    ownerId = ownerId,
                    deviceId = deviceId,
                    profileId = cal.profileId,
                    profileVersion = cal.profileVersion,
                    placement = cal.placement,
                    calibrationRevision = cal.calibrationRevision,
                    motionFamily = com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog.findEntry("ex_back_squat")!!.profile!!.motionFamily,
                    record = cal,
                )
                val plan = (base.workoutPlanRepository.createPlan(
                    ownerId = ownerId,
                    draft = WorkoutPlanDraft(
                        name = "Gauge Plan",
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

            runBlocking {
                transport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(2, listOf(doubleArrayOf(700_000.0, 0.0, 9.80665, 0.0), doubleArrayOf(710_000.0, 0.0, 9.80665, 0.0))),
                        connectionToken = 1L,
                    ),
                )
            }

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

            try {
                composeRule.waitUntil(5_000) {
                    (setVm.uiState.value as? SetExecutionUiState.Active)?.canStartDeviceAssisted == true
                }
            } catch (t: Throwable) {
                val readiness = runBlocking { coordinator.resolveReadiness(ownerId, "ex_back_squat") }
                throw AssertionError("state=${setVm.uiState.value}, readiness=$readiness", t)
            }
            composeRule.onNodeWithTag("text_rep_counter_value").assertTextEquals("0")
            runBlocking {
                transport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(2, listOf(doubleArrayOf(700_000.0, 0.0, 9.80665, 0.0), doubleArrayOf(710_000.0, 0.0, 9.80665, 0.0))),
                        connectionToken = 1L,
                    ),
                )
            }
            if ((setVm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true) {
                setVm.skipExerciseSetupAndStartSet()
            } else {
                composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            }
            try {
                composeRule.waitUntil(5_000) {
                    val active = setVm.uiState.value as? SetExecutionUiState.Active
                    active?.phase == SetExecutionPhase.InProgress && active.isDeviceAssisted && !active.isStartingPhysical
                }
            } catch (t: Throwable) {
                throw AssertionError("Timed out waiting for InProgress: state=${setVm.uiState.value}", t)
            }

            // Stream 1 FULL squat rep -> visible gauge MUST change from "0" to "1"
            runBlocking {
                val rep1 = generateSquatSamples(-75.0, 900_000.0)
                var seq = 10
                for (chunk in rep1.chunked(5)) {
                    transport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, chunk),
                            connectionToken = 1L,
                        ),
                    )
                    delay(12L)
                }
            }
            try {
                composeRule.waitUntil(6_000) {
                    runCatching {
                        composeRule.onNodeWithTag("text_rep_counter_value").assertTextEquals("1")
                        true
                    }.getOrDefault(false)
                }
            } catch (t: Throwable) {
                throw AssertionError("Timed out waiting for rep 1: state=${setVm.uiState.value}", t)
            }

            // Invalid small wobble (-5 deg) MUST NOT increment gauge
            runBlocking {
                val wobble = generateSquatSamples(-5.0, 5_000_000.0)
                var seq = 100
                for (chunk in wobble.chunked(5)) {
                    transport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, chunk),
                            connectionToken = 1L,
                        ),
                    )
                    delay(10L)
                }
            }
            composeRule.onNodeWithTag("text_rep_counter_value").assertTextEquals("1")

            // Manual +1 correction MUST update visible gauge from "1" to "2"
            composeRule.onNodeWithTag("button_rep_increment").performClick()
            composeRule.waitUntil(3_000) {
                runCatching {
                    composeRule.onNodeWithTag("text_rep_counter_value").assertTextEquals("2")
                    true
                }.getOrDefault(false)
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

    private fun generateSquatSamples(amplitudeDeg: Double, startTsUs: Double): List<DoubleArray> {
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

    private class FakeIntegrationTransport : BleTransport {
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
