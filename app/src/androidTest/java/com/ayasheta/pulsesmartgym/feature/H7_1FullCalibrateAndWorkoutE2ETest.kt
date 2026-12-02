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
import com.ayasheta.pulsesmartgym.core.model.workout.PlanExerciseDraft
import com.ayasheta.pulsesmartgym.core.model.workout.PlannedSetDraft
import com.ayasheta.pulsesmartgym.core.model.workout.WorkoutPlanDraft
import com.ayasheta.pulsesmartgym.core.data.motion.CalibrationQualityValidator
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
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
 * H7.1 — Full End-to-End Flow Without Pre-Seeded Calibration (F20–F21):
 * BLE connect -> CAL command -> stationary capture -> Room v7 calibration ->
 * Curl FULL + PARTIAL reps -> Finish Set -> Room v7 provenance persistence.
 */
@RunWith(AndroidJUnit4::class)
class H7_1FullCalibrateAndWorkoutE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun fullFlow_calibrateFromRawBle_thenExecuteFullAndPartialCurl_persistsProvenance() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawTransport = FakeCalibratingBleTransport()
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
                    fullName = "H7.1 Athlete",
                    email = "h71_${System.nanoTime()}@pulse.test",
                    password = "Password123!",
                )
                ownerId = (auth as DomainResult.Success).data.id
                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutPlanRepository.observePlans(ownerId).first { it.isNotEmpty() }
                } ?: throw AssertionError("Timed out waiting for seeded plans")

                val planRes = base.workoutPlanRepository.createPlan(
                    ownerId = ownerId,
                    draft = WorkoutPlanDraft(
                        name = "H7.1 E2E Plan",
                        exercises = listOf(
                            PlanExerciseDraft(
                                exerciseId = "ex_bicep_curl",
                                orderIndex = 0,
                                plannedSets = listOf(PlannedSetDraft(setIndex = 1, targetReps = 5)),
                            ),
                        ),
                    ),
                )
                val plan = (planRes as DomainResult.Success).data
                val session = (base.workoutSessionRepository.startSessionFromPlan(ownerId, plan.id) as DomainResult.Success).data
                sessionId = session.id
                curlExerciseId = session.exercises.first { it.sourceExerciseId == "ex_bicep_curl" }.id

                // 1. Connect BLE transport
                deviceRepo.startScan()
                val pod = DeviceDescriptor(
                    id = "AA:BB:CC:DD:EE:11",
                    name = "PULSE-IMU-01",
                    profileLabel = "BLE",
                    signalLabel = "-42 dBm",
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
                        buildStatus(flags = 0x11, whoAmI = 0x6A), // imuOk + streaming, uncalibrated initially
                        connectionToken = 1L,
                    ),
                )
                kotlinx.coroutines.withTimeout(2_000) {
                    deviceRepo.linkState.first { it.phase == DeviceConnectionState.CONNECTED }
                }

                // 2. Background sensor prep (CAL + baseline capture + placement confirmation)
                val responderJob = launch {
                    rawTransport.writtenCommands.first { it.isNotEmpty() && it[0] == 0x01.toByte() }
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                            buildStatus(flags = 0x15, whoAmI = 0x6A), // calibrating
                            connectionToken = 1L,
                        ),
                    )
                    delay(40)
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                            buildStatus(flags = 0x13, whoAmI = 0x6A), // calibrated + streaming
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

                val entry = PhysicalImuExerciseCatalog.findEntry("ex_bicep_curl")!!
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
                base.calibrationRepository.saveValidCalibration(record)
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
                assertNotNull(base.calibrationRepository.getCalibration(ownerId, pod.id, "ex_bicep_curl"))
            }

            // 3. Execute workout set with FULL + PARTIAL rep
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
                calibrationRepository = base.calibrationRepository,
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
                (vm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true
            }
            vm.dismissExerciseSetupSheet()
            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithTag("set_execution_connection_chip").assertIsDisplayed()
                    composeRule.onNodeWithTag("button_set_calibrate_imu").assertDoesNotExist()
                    true
                }.getOrDefault(false)
            }

            // Refresh sample freshness immediately before Start Set (F13)
            runBlocking {
                rawTransport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                        encodeBatch(
                            seq = 15,
                            batch = listOf(
                                doubleArrayOf(800_000.0, 0.0, 9.80665, 0.0),
                                doubleArrayOf(810_000.0, 0.0, 9.80665, 0.0),
                            ),
                        ),
                        connectionToken = 1L,
                    ),
                )
                delay(30)
            }

            composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            composeRule.waitUntil(5_000) {
                (vm.uiState.value as? SetExecutionUiState.Active)?.liveMotionChartState?.isPhysicalLiveActive == true
            }

            runBlocking {
                val fullCurl = generateCurlPitchSamples(amplitudeDeg = 110.0, startTsUs = 820_000.0)
                val partialCurl = generateCurlPitchSamples(amplitudeDeg = 78.0, startTsUs = fullCurl.last()[0] + 10_000.0)
                var seq = 20
                (fullCurl + partialCurl).chunked(5).forEach { batch ->
                    rawTransport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            encodeBatch(seq++, batch),
                            connectionToken = 1L,
                        ),
                    )
                    delay(20)
                }
            }

            composeRule.waitUntil(6_000) {
                runCatching {
                    val active = vm.uiState.value as? SetExecutionUiState.Active
                    composeRule.onNodeWithText("Rep #2 • Live").performScrollTo().assertIsDisplayed()
                    active != null && active.fullReps == 1 && active.partialReps == 1
                }.getOrDefault(false)
            }

            composeRule.onNodeWithTag("button_set_execution_primary").performClick()
            composeRule.waitForIdle()

            runBlocking {
                val savedSession = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    base.workoutSessionRepository.observeSession(ownerId, sessionId).first { s ->
                        s?.exercises?.firstOrNull { it.id == curlExerciseId }?.performedSets?.isNotEmpty() == true
                    }
                } ?: throw AssertionError("Timed out waiting for performedSets in Room")
                val set = savedSession.exercises.first { it.id == curlExerciseId }.performedSets.first()
                assertEquals(1, set.fullReps)
                assertEquals(1, set.partialReps)
                assertEquals(2, set.repRecords.size)
                assertEquals(RepClassification.FULL, set.repRecords[0].classification)
                assertEquals(RepClassification.PARTIAL, set.repRecords[1].classification)
                assertEquals(MeasurementOrigin.SENSOR_TELEMETRY, set.repRecords[0].origin)
                assertEquals("bicep_curl_forearm", set.profileId)
                assertEquals("QUATERNION_EXCURSION_DEG", set.repRecords[0].metricDefinition)
                assertTrue(!set.trackingWindowId.isNullOrBlank())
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

    private fun generateCurlPitchSamples(amplitudeDeg: Double, startTsUs: Double): List<DoubleArray> {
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

    private class FakeCalibratingBleTransport : BleTransport {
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
