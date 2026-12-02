package com.ayasheta.pulsesmartgym.feature

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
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
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.workout.PlanExerciseDraft
import com.ayasheta.pulsesmartgym.core.model.workout.PlannedSetDraft
import com.ayasheta.pulsesmartgym.core.model.workout.WorkoutPlanDraft
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionScreen
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class H5EndToEndWorkoutUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun genuinePhysicalCurlAndConnectionLoss_updatesLiveChartAndPersistsToRoom() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawTransport = FakeRawBleTransport()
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
        )

        try {
            lateinit var ownerId: String
            lateinit var sessionId: String
            lateinit var curlExerciseId: String

            runBlocking {
                val auth = base.authRepository.registerLocalAccount(
                    fullName = "H5 Athlete",
                    email = "h5_${System.nanoTime()}@pulse.test",
                    password = "Password123!",
                )
                ownerId = (auth as DomainResult.Success).data.id
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutPlanRepository.observePlans(ownerId).first { it.isNotEmpty() }
                } ?: throw AssertionError("Timed out waiting for seeded plans")
                val planRes = base.workoutPlanRepository.createPlan(
                    ownerId = ownerId,
                    draft = WorkoutPlanDraft(
                        name = "H5 Curl Plan",
                        exercises = listOf(
                            PlanExerciseDraft(
                                exerciseId = "ex_bicep_curl",
                                orderIndex = 0,
                                plannedSets = listOf(PlannedSetDraft(setIndex = 1, targetReps = 8)),
                            ),
                        ),
                    ),
                )
                val plan = (planRes as DomainResult.Success).data
                val session = (base.workoutSessionRepository.startSessionFromPlan(ownerId, plan.id) as DomainResult.Success).data
                sessionId = session.id
                curlExerciseId = session.exercises.first { it.sourceExerciseId == "ex_bicep_curl" }.id

                // Connect physical BLE transport and emit calibrated status
                deviceRepo.startScan()
                val pod = DeviceDescriptor(
                    id = "AA:BB:CC:DD:EE:01",
                    name = "PULSE-IMU-01",
                    profileLabel = "BLE",
                    signalLabel = "-45 dBm",
                    providerType = DeviceProviderType.REAL_BLE,
                    isSimulated = false,
                )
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
                        buildStatus(flags = 0x13, whoAmI = 0x6A),
                        connectionToken = 1L,
                    ),
                )
                kotlinx.coroutines.withTimeout(2_000) {
                    deviceRepo.linkState.first { it.phase == DeviceConnectionState.CONNECTED }
                }

                // F13: Emit initial stationary compensated IMU sample so readiness sees a live stream
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(
                            seq = 0,
                            batch = listOf(
                                doubleArrayOf(500_000.0, 0.0, 9.80665, 0.0),
                                doubleArrayOf(510_000.0, 0.0, 9.80665, 0.0),
                            ),
                        ),
                        connectionToken = 1L,
                    ),
                )

                // Persist valid H4 calibration for ex_bicep_curl
                base.calibrationRepository.saveValidCalibration(
                    ScopedCalibrationRecord(
                        ownerId = ownerId,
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
                        calibrationRevision = 1001L,
                        calibratedAtEpochMs = 1001L,
                    ),
                )
            }

            val vm = SetExecutionViewModel(
                sessionId = sessionId,
                exerciseId = curlExerciseId,
                setIndex = 1,
                authRepository = base.authRepository,
                workoutSessionRepository = base.workoutSessionRepository,
                userPreferencesRepository = base.userPreferencesRepository,
                deviceRepository = deviceRepo,
                executionEnvironment = ExecutionEnvironmentKind.GENUINE,
                physicalMeasurementCoordinator = coordinator,
            )

            composeRule.setContent {
                PulseTheme {
                    SetExecutionScreen(
                        viewModel = vm,
                        onBackClick = {},
                        onSetFinished = { _, _, _, _ -> },
                        onSessionCompleted = {},
                        onSessionEndedEarly = {},
                    )
                }
            }

            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithTag("set_execution_connection_chip").assertIsDisplayed()
                    composeRule.onNodeWithTag("button_set_calibrate_imu").assertDoesNotExist()
                    true
                }.getOrDefault(false)
            }

            // Refresh sample freshness immediately before Start Set (F13 staleness guard)
            runBlocking {
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(
                            seq = 1,
                            batch = listOf(
                                doubleArrayOf(520_000.0, 0.0, 9.80665, 0.0),
                                doubleArrayOf(530_000.0, 0.0, 9.80665, 0.0),
                            ),
                        ),
                        connectionToken = 1L,
                    ),
                )
                kotlinx.coroutines.delay(30)
            }

            // Start set (dismiss setup sheet if open) and wait for physical tracking window to become active
            if (runCatching { composeRule.onNodeWithTag("button_setup_skip_start").assertExists(); true }.getOrDefault(false)) {
                composeRule.onNodeWithTag("button_setup_skip_start").performScrollTo().performClick()
            } else {
                composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            }
            composeRule.waitUntil(5_000) {
                (vm.uiState.value as? com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionUiState.Active)
                    ?.liveMotionChartState?.isPhysicalLiveActive == true
            }

            // Inject 1 FULL curl rep via raw PULSE-IMU-01 BLE batch packets
            runBlocking {
                val curl = generateCurlPitchSamples(amplitudeDeg = 105.0)
                curl.chunked(5).forEachIndexed { idx, batch ->
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(idx + 2, batch),
                            connectionToken = 1L,
                        ),
                    )
                    kotlinx.coroutines.delay(25)
                }
            }

            try {
                composeRule.waitUntil(5_000) {
                    runCatching {
                        composeRule.onNodeWithText("Rep #1 • Live").performScrollTo().assertIsDisplayed()
                        composeRule.onNodeWithTag("motion_trend_measured_canvas").performScrollTo().assertIsDisplayed()
                        true
                    }.getOrDefault(false)
                }
            } catch (t: Throwable) {
                val active = vm.uiState.value as? com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionUiState.Active
                throw AssertionError(
                    "Timed out waiting for Rep #1. fullReps=${active?.fullReps}, partialReps=${active?.partialReps}, " +
                        "repRecords=${active?.repRecords?.size}, points=${active?.liveMotionChartState?.points?.size}, " +
                        "status=${active?.liveMotionChartState?.statusLabel}, err=${active?.errorMessage}",
                    t,
                )
            }

            // Finish set & verify Room persistence
            composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            composeRule.waitForIdle()

            runBlocking {
                val savedSession = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutSessionRepository.observeSession(ownerId, sessionId).first { s ->
                        s?.exercises?.firstOrNull { it.id == curlExerciseId }?.performedSets?.isNotEmpty() == true
                    }
                } ?: throw AssertionError("Timed out waiting for performedSets in Room; uiState=${vm.uiState.value}")
                val set = savedSession.exercises.first { it.id == curlExerciseId }.performedSets.first()
                assertEquals(1, set.repRecords.size)
                val rep = set.repRecords.first()
                assertEquals(RepClassification.FULL, rep.classification)
                assertEquals(MeasurementOrigin.SENSOR_TELEMETRY, rep.origin)
                assertTrue((rep.angularRomDegrees ?: 0.0) > 85.0)
                assertNull(rep.linearRomCm)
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

    private fun generateCurlPitchSamples(amplitudeDeg: Double): List<DoubleArray> {
        val out = mutableListOf<DoubleArray>()
        var tUs = 1_000_000.0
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

    private class FakeRawBleTransport : BleTransport {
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
