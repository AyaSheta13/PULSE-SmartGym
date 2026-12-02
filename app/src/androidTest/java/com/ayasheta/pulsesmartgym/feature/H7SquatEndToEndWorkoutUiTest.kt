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

/**
 * H7 — Squat End-to-End Workout Instrumented Test.
 *
 * Verifies that a genuine physical back-squat rep is:
 *   1. Correctly detected by the StreamingRepetitionFsm (thigh pitch, negative direction, ~-70° ROM)
 *   2. Live chart shows "Live IMU (Thigh)" status label while tracking is active
 *   3. Rep is persisted to Room v7 with angularRomDegrees > 65.0, FULL classification,
 *      and SENSOR_TELEMETRY origin
 *
 * Uses a FakeRawBleTransport to inject simulated PULSE-IMU-01 BLE batch packets.
 * Physical hardware testing is deferred — no real ESP32 required.
 */
@RunWith(AndroidJUnit4::class)
class H7SquatEndToEndWorkoutUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun genuinePhysicalSquatRep_updatesLiveChartAndPersistsToRoom() {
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
            lateinit var squatExerciseId: String

            runBlocking {
                val auth = base.authRepository.registerLocalAccount(
                    fullName = "H7 Squat Athlete",
                    email = "h7squat_${System.nanoTime()}@pulse.test",
                    password = "Password123!",
                )
                ownerId = (auth as DomainResult.Success).data.id

                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutPlanRepository.observePlans(ownerId).first { it.isNotEmpty() }
                } ?: throw AssertionError("Timed out waiting for seeded plans")

                val planRes = base.workoutPlanRepository.createPlan(
                    ownerId = ownerId,
                    draft = WorkoutPlanDraft(
                        name = "H7 Squat Plan",
                        exercises = listOf(
                            PlanExerciseDraft(
                                exerciseId = "ex_back_squat",
                                orderIndex = 0,
                                plannedSets = listOf(PlannedSetDraft(setIndex = 1, targetReps = 5)),
                            ),
                        ),
                    ),
                )
                val plan = (planRes as DomainResult.Success).data
                val session = (base.workoutSessionRepository.startSessionFromPlan(ownerId, plan.id) as DomainResult.Success).data
                sessionId = session.id
                squatExerciseId = session.exercises.first { it.sourceExerciseId == "ex_back_squat" }.id

                // Connect physical BLE transport and emit calibrated status packet
                deviceRepo.startScan()
                val pod = DeviceDescriptor(
                    id = "AA:BB:CC:DD:EE:02",
                    name = "PULSE-IMU-01",
                    profileLabel = "BLE",
                    signalLabel = "-48 dBm",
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

                // Persist valid thigh calibration for ex_back_squat
                base.calibrationRepository.saveValidCalibration(
                    ScopedCalibrationRecord(
                        ownerId = ownerId,
                        deviceId = pod.id,
                        firmwareSignature = "PULSE_IMU_V1|whoAmI=106",
                        exerciseId = "ex_back_squat",
                        profileId = "squat_thigh",
                        profileVersion = 2,
                        placement = SensorPlacement.THIGH,
                        mountingOrientation = MountingOrientation.IDENTITY,
                        gyroBiasXDps = 0f, gyroBiasYDps = 0f, gyroBiasZDps = 0f,
                        referenceRollDeg = 0f, referencePitchDeg = 0f,
                        confidence = 0.97f,
                        calibrationRevision = 2001L,
                        calibratedAtEpochMs = 2001L,
                    ),
                )
            }

            val vm = SetExecutionViewModel(
                sessionId = sessionId,
                exerciseId = squatExerciseId,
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

            // Wait for the UI to show the connection chip (device connected + calibrated)
            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithTag("set_execution_connection_chip").assertIsDisplayed()
                    composeRule.onNodeWithTag("button_set_calibrate_imu").assertDoesNotExist()
                    true
                }.getOrDefault(false)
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

            // Verify the chart status label shows "Live IMU (Thigh)" for squat exercise
            val activeState = vm.uiState.value as? com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionUiState.Active
            val statusLabel = activeState?.liveMotionChartState?.statusLabel
            assertTrue(
                "Expected chart status label to contain 'Thigh', got: $statusLabel",
                statusLabel?.contains("Thigh", ignoreCase = true) == true,
            )

            // Inject 1 FULL squat rep via raw PULSE-IMU-01 BLE batch packets
            // Squat: thigh pitch moves negative (hip flexion), ~-70° ROM, downward-then-up direction
            runBlocking {
                val squat = generateSquatThighPitchSamples(amplitudeDeg = -75.0)
                squat.chunked(5).forEachIndexed { idx, batch ->
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(idx + 1, batch),
                            connectionToken = 1L,
                        ),
                    )
                    kotlinx.coroutines.delay(25)
                }
            }

            // Wait for rep detection
            try {
                composeRule.waitUntil(6_000) {
                    runCatching {
                        composeRule.onNodeWithText("Rep #1 • Live").performScrollTo().assertIsDisplayed()
                        composeRule.onNodeWithTag("motion_trend_measured_canvas").performScrollTo().assertIsDisplayed()
                        true
                    }.getOrDefault(false)
                }
            } catch (t: Throwable) {
                val active = vm.uiState.value as? com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionUiState.Active
                throw AssertionError(
                    "Timed out waiting for Squat Rep #1. fullReps=${active?.fullReps}, " +
                        "partialReps=${active?.partialReps}, repRecords=${active?.repRecords?.size}, " +
                        "points=${active?.liveMotionChartState?.points?.size}, " +
                        "status=${active?.liveMotionChartState?.statusLabel}, err=${active?.errorMessage}",
                    t,
                )
            }

            // Finish set and verify Room v7 persistence with provenance metadata
            composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            composeRule.waitForIdle()

            runBlocking {
                val savedSession = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutSessionRepository.observeSession(ownerId, sessionId).first { s ->
                        s?.exercises?.firstOrNull { it.id == squatExerciseId }?.performedSets?.isNotEmpty() == true
                    }
                } ?: throw AssertionError("Timed out waiting for performedSets in Room; uiState=${vm.uiState.value}")

                val set = savedSession.exercises.first { it.id == squatExerciseId }.performedSets.first()
                assertEquals(1, set.repRecords.size)

                val rep = set.repRecords.first()
                assertEquals(RepClassification.FULL, rep.classification)
                assertEquals(MeasurementOrigin.SENSOR_TELEMETRY, rep.origin)
                assertTrue(
                    "Expected angularRomDegrees > 65.0 for a full squat, got ${rep.angularRomDegrees}",
                    (rep.angularRomDegrees ?: 0.0) > 65.0,
                )
                assertNull(rep.linearRomCm)

                // Verify Room v7 provenance columns are populated
                assertTrue(
                    "Expected profileId to be populated, got ${rep.profileId}",
                    !rep.profileId.isNullOrBlank(),
                )
                assertTrue(
                    "Expected trackingWindowId to be populated, got ${rep.trackingWindowId}",
                    !rep.trackingWindowId.isNullOrBlank(),
                )
            }
        } finally {
            isolated.close()
        }
    }

    // ---------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------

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

    /**
     * Generates synthetic thigh-pitch IMU samples for a squat rep.
     *
     * Squat profile: thigh flexion is pitch in the NEGATIVE direction.
     * - Start upright (0°)
     * - Descend to [amplitudeDeg] (negative, e.g. -75°) over ~1.2s
     * - Hold at bottom for ~0.2s
     * - Ascend back to 0° over ~1.5s
     * - Hold at top for ~0.6s
     *
     * Row format: [timestampUs, accelX_mps2, accelZ_mps2, gyroY_dps]
     */
    private fun generateSquatThighPitchSamples(amplitudeDeg: Double): List<DoubleArray> {
        val out = mutableListOf<DoubleArray>()
        var tUs = 2_000_000.0
        val g = 9.80665
        fun add(pitchDeg: Double, rateDps: Double) {
            val rad = pitchDeg * PI / 180.0
            // For thigh pitch: accelX = -g*sin(pitch), accelZ = g*cos(pitch)
            out.add(doubleArrayOf(tUs, -g * sin(rad), g * cos(rad), rateDps))
            tUs += 10_000.0
        }
        // Pre-samples: standing upright
        repeat(40) { add(0.0, 0.0) }
        // Descent phase: pitch from 0° to amplitudeDeg (negative)
        val nDown = 120
        for (i in 0 until nDown) {
            add(amplitudeDeg * (1.0 - cos(PI * i / nDown)) / 2.0, amplitudeDeg * (PI / 2.4) * sin(PI * i / nDown))
        }
        // Hold at bottom
        repeat(20) { add(amplitudeDeg, 0.0) }
        // Ascent phase: pitch from amplitudeDeg back to 0°
        val nUp = 150
        for (i in 0 until nUp) {
            add(amplitudeDeg * (1.0 + cos(PI * i / nUp)) / 2.0, -amplitudeDeg * (PI / 3.0) * sin(PI * i / nUp))
        }
        // Hold at top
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
