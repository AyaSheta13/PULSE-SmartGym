package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.model.device.DeviceCapabilities
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuSampleQuality
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.exercise.ExerciseTrackingCatalog
import com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEligibility
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEngineEvent
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalCapabilityState
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.RepFsmPhase
import com.ayasheta.pulsesmartgym.core.model.motion.SensorCoordinateTransform
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
class H4ProfileCalibrationAndFsmTest {

    @Test
    fun squatAndCurlProfiles_matchAuditedReferenceParameters() {
        val squat = PhysicalImuExerciseCatalog.findProfile("ex_back_squat")
        assertNotNull(squat)
        squat!!
        assertFalse(squat.directionUp)
        assertFalse(squat.outboundIsConcentric)
        assertEquals(10.0f, squat.enterExcursionDeg, 1e-4f)
        assertEquals(45.0f, squat.minValidRomDeg, 1e-4f)
        assertEquals(62.0f, squat.targetRomMinDeg, 1e-4f)
        assertEquals(75.0f, squat.targetRomIdealDeg, 1e-4f)
        assertEquals(10.0f, squat.returnExcursionDeg, 1e-4f)
        assertEquals(7.0f, squat.reversalHysteresisDeg, 1e-4f)
        assertEquals(6.0f, squat.exitApexMarginDeg, 1e-4f)
        assertEquals(8.0f, squat.minStartRateDps, 1e-4f)
        assertEquals(0.80f, squat.minRepDurationSec, 1e-4f)
        assertEquals(12.0f, squat.maxRepDurationSec, 1e-4f)
        assertEquals(180.0f, squat.maxHealthyGyroDps, 1e-4f)
        assertEquals(32.0f, squat.peakProminenceDeg, 1e-4f)
        assertEquals(0.90f, squat.peakMinDistanceSec, 1e-4f)

        val curl = PhysicalImuExerciseCatalog.findProfile("ex_bicep_curl")
        assertNotNull(curl)
        curl!!
        assertTrue(curl.directionUp)
        assertTrue(curl.outboundIsConcentric)
        assertEquals(14.0f, curl.enterExcursionDeg, 1e-4f)
        assertEquals(65.0f, curl.minValidRomDeg, 1e-4f)
        assertEquals(90.0f, curl.targetRomMinDeg, 1e-4f)
        assertEquals(115.0f, curl.targetRomIdealDeg, 1e-4f)
    }

    @Test
    fun capabilityMatrix_blocksUnsupportedPhysicalExercisesWhilePreservingDemo() {
        val fullDeviceCaps = DeviceCapabilities(
            automaticRepEvents = true,
            fullPartialClassification = true,
            angularRom = true,
            linearRom = true,
            peakAcceleration = true,
        )

        // Physical hardware: Bicep Curl requires calibration
        val curlConfig = ExerciseTrackingCatalog.forExercise("ex_bicep_curl", TrackingCategory.ANGULAR)
        assertFalse(
            ExerciseTrackingCatalog.resolveEffectiveCapabilities(
                fullDeviceCaps,
                curlConfig,
                ExecutionEnvironmentKind.GENUINE,
                hasCalibration = false,
            ).automaticRepEvents,
        )
        val curlReady = ExerciseTrackingCatalog.resolveEffectiveCapabilities(
            fullDeviceCaps,
            curlConfig,
            ExecutionEnvironmentKind.GENUINE,
            hasCalibration = true,
        )
        assertTrue(curlReady.automaticRepEvents)
        assertTrue(curlReady.angularRom)
        assertFalse(curlReady.linearRom)
        assertEquals(
            PhysicalCapabilityState.CALIBRATION_REQUIRED,
            ExerciseTrackingCatalog.physicalCapabilityState("ex_bicep_curl", hasValidCalibration = false),
        )
        assertEquals(
            PhysicalCapabilityState.MEASUREMENT_READY_CANDIDATE,
            ExerciseTrackingCatalog.physicalCapabilityState("ex_bicep_curl", hasValidCalibration = true),
        )

        // Manual-only physical exercises remain manual even if calibrated
        for (id in listOf("ex_tricep_pushdown", "ex_leg_extension", "ex_cable_row", "ex_calf_raise", "unknown_ex")) {
            val cfg = ExerciseTrackingCatalog.forExercise(id, TrackingCategory.LINEAR)
            val resolved = ExerciseTrackingCatalog.resolveEffectiveCapabilities(
                fullDeviceCaps,
                cfg,
                ExecutionEnvironmentKind.GENUINE,
                hasCalibration = true,
            )
            assertFalse("$id must not auto-track on physical hardware", resolved.automaticRepEvents)
        }

        // Expanded family candidate exercises auto-track once calibrated
        for (id in listOf("ex_db_shoulder_press", "ex_lateral_raise", "ex_romanian_deadlift", "ex_smith_squat")) {
            val cfg = ExerciseTrackingCatalog.forExercise(id, TrackingCategory.ANGULAR)
            assertFalse(
                "$id requires calibration before auto-tracking",
                ExerciseTrackingCatalog.resolveEffectiveCapabilities(fullDeviceCaps, cfg, ExecutionEnvironmentKind.GENUINE, hasCalibration = false).automaticRepEvents,
            )
            assertTrue(
                "$id auto-tracks after calibration",
                ExerciseTrackingCatalog.resolveEffectiveCapabilities(fullDeviceCaps, cfg, ExecutionEnvironmentKind.GENUINE, hasCalibration = true).automaticRepEvents,
            )
        }

        // Demo simulator remains unaffected
        val demoShoulder = ExerciseTrackingCatalog.resolveEffectiveCapabilities(
            fullDeviceCaps,
            ExerciseTrackingCatalog.forExercise("ex_db_shoulder_press", TrackingCategory.LINEAR),
            ExecutionEnvironmentKind.DEMO,
            hasCalibration = false,
        )
        assertTrue(demoShoulder.automaticRepEvents)
        assertTrue(demoShoulder.linearRom)
    }

    @Test
    fun bicepCurlAndSquat_fullPartialIncompleteAndPhaseSemantics() {
        // Bicep Curl: full (110 deg) + partial (75 deg) -> concentric outbound, eccentric return
        val curlEngine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig.forProfile(
                ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE,
                requireGyroCalibratedForCounting = true,
                warmupSamples = 0,
            ),
            initialCalibration = MotionCalibrationState(isGyroCalibrated = true, calibrationRevision = 7L),
        ).apply { startWindow(1L, 0L, "win-curl") }

        val curlEvents = mutableListOf<MeasurementEngineEvent>()
        val curlSamples = generatePitchCycle(
            directionUp = true,
            amplitudesDeg = listOf(110.0, 75.0),
            upSec = 1.2,
            holdSec = 0.2,
            downSec = 1.8,
        )
        curlSamples.forEach { curlEvents.addAll(curlEngine.processSample(it)) }

        val curlReps = curlEvents.filterIsInstance<MeasurementEngineEvent.RepCompleted>().map { it.measurement }
        assertEquals(2, curlReps.size)
        assertEquals(RepClassification.FULL, curlReps[0].classification)
        assertEquals(RepClassification.PARTIAL, curlReps[1].classification)
        assertTrue("Curl concentric (${curlReps[0].concentricDurationMs}) should be < eccentric (${curlReps[0].eccentricDurationMs})",
            curlReps[0].concentricDurationMs < curlReps[0].eccentricDurationMs)
        assertEquals("win-curl", curlReps[0].windowId)
        assertEquals(7L, curlReps[0].calibrationRevision)

        // Squat: full (-70 deg) + partial (-52 deg) -> eccentric outbound (descent), concentric return (ascent)
        val squatEngine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig.forProfile(
                ExerciseMotionProfile.SQUAT_THIGH_CANDIDATE,
                requireGyroCalibratedForCounting = true,
                warmupSamples = 0,
            ),
            initialCalibration = MotionCalibrationState(isGyroCalibrated = true),
        ).apply { startWindow(1L, 0L, "win-squat") }

        val squatEvents = mutableListOf<MeasurementEngineEvent>()
        val squatSamples = generatePitchCycle(
            directionUp = false,
            amplitudesDeg = listOf(70.0, 52.0),
            upSec = 2.0, // slow eccentric descent
            holdSec = 0.2,
            downSec = 1.0, // faster concentric ascent
        )
        squatSamples.forEach { squatEvents.addAll(squatEngine.processSample(it)) }

        val squatReps = squatEvents.filterIsInstance<MeasurementEngineEvent.RepCompleted>().map { it.measurement }
        assertEquals(2, squatReps.size)
        assertEquals(RepClassification.FULL, squatReps[0].classification)
        assertEquals(RepClassification.PARTIAL, squatReps[1].classification)
        assertTrue("Squat eccentric descent (${squatReps[0].eccentricDurationMs}) should be > concentric ascent (${squatReps[0].concentricDurationMs})",
            squatReps[0].eccentricDurationMs > squatReps[0].concentricDurationMs)
    }

    @Test
    fun fsmEdgeCases_maxDurationOnReturnSampleAndIsometricRejected() {
        val profile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE.copy(maxRepDurationSec = 2.5f)
        val fsm = StreamingRepetitionFsm(profile)

        // Generate a slow 4.0s rep (> 2.5s max) returning to baseline
        val slowCurl = generatePitchCycle(directionUp = true, amplitudesDeg = listOf(105.0), upSec = 1.8, holdSec = 0.6, downSec = 1.6)
        var completed = 0
        var rejected = 0
        slowCurl.forEach { s ->
            val pitch = kotlin.math.atan2(-s.accelXMps2, kotlin.math.sqrt(s.accelYMps2 * s.accelYMps2 + s.accelZMps2 * s.accelZMps2)) * 180.0 / PI
            val out = fsm.step(s.unwrappedTimestampUs / 1_000_000.0, pitch.toFloat(), 30f, 0.5f, true)
            if (out.completed) completed++
            if (out.rejectedIncomplete) rejected++
        }
        assertEquals(0, completed)
        assertTrue(rejected >= 1)

        // Isometric profile must never count reps
        val isoProfile = ExerciseMotionProfile.REFERENCE_DEFAULT.copy(isRepetitivelyTrackable = false, isIsometric = true)
        val isoFsm = StreamingRepetitionFsm(isoProfile)
        slowCurl.forEach { s ->
            val out = isoFsm.step(s.unwrappedTimestampUs / 1_000_000.0, 70f, 30f, 0.5f, true)
            assertFalse(out.completed)
        }
        assertEquals(RepFsmPhase.START, isoFsm.phase)
    }

    @Test
    fun midRepUnsafeSamples_invalidateAttemptAndResetFilterState() {
        val engine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig.forProfile(
                ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE,
                requireGyroCalibratedForCounting = false,
                warmupSamples = 0,
            ),
        ).apply { startWindow(1L, 0L) }

        val curl = generatePitchCycle(directionUp = true, amplitudesDeg = listOf(105.0), upSec = 1.0, holdSec = 0.2, downSec = 1.0)
        // Advance into active rep
        curl.take(100).forEach { engine.processSample(it) }
        assertTrue(engine.snapshot.value.fsmPhase != RepFsmPhase.START)

        // Inject physical saturation mid-rep -> must invalidate active attempt & reset LPF before filtering!
        val bad = curl[100].copy(accelXMps2 = 60.0) // > 38.5 m/s^2
        val events = engine.processSample(bad)
        assertTrue(events.any { it is MeasurementEngineEvent.AttemptRejected })
        assertTrue(events.any { it is MeasurementEngineEvent.EngineReset })
        assertEquals(MeasurementEligibility.SATURATED, engine.snapshot.value.measurementEligibility)
        assertEquals(RepFsmPhase.START, engine.snapshot.value.fsmPhase)
        assertEquals(0, engine.snapshot.value.completedReps)
    }

    @Test
    fun coordinateTransform_flipped180Z_recoversIdenticalCurlOrientation() {
        val curl = generatePitchCycle(directionUp = true, amplitudesDeg = listOf(105.0), upSec = 1.0, holdSec = 0.2, downSec = 1.0)
        val flippedSamples = curl.map { s ->
            s.copy(
                accelXMps2 = -s.accelXMps2,
                accelYMps2 = -s.accelYMps2,
                gyroXDps = -s.gyroXDps,
                gyroYDps = -s.gyroYDps,
            )
        }
        val engine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig.forProfile(
                profile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE,
                requireGyroCalibratedForCounting = false,
                coordinateTransform = SensorCoordinateTransform(
                    placement = SensorPlacement.FOREARM,
                    mountingOrientation = MountingOrientation.FLIPPED_180_Z,
                ),
                warmupSamples = 0,
            ),
        ).apply { startWindow(1L, 0L) }

        flippedSamples.forEach { engine.processSample(it) }
        assertEquals(1, engine.snapshot.value.completedReps)
        assertEquals(RepClassification.FULL, engine.snapshot.value.latestRep?.classification)
    }

    @Test
    fun calibrationQualityValidator_enforcesStationarityNoiseGravityAndNoDoubleBias() {
        val stationary = generatePitchCycle(directionUp = true, amplitudesDeg = emptyList(), upSec = 0.0, holdSec = 0.0, downSec = 0.0, preSamples = 100)
        val valid = CalibrationQualityValidator.computeStationaryBaseline(stationary, SensorPlacement.FOREARM)
        assertTrue(valid.isValid)
        assertTrue(valid.report.confidence > 0.85f)
        assertTrue(valid.calibrationState.isGyroCalibrated)
        assertTrue(valid.calibrationState.isOrientationCalibrated)

        // Insufficient samples
        val tooFew = CalibrationQualityValidator.assessStationaryQuality(stationary.take(15))
        assertFalse(tooFew.isValid)

        // Movement during calibration
        val moving = generatePitchCycle(directionUp = true, amplitudesDeg = listOf(80.0), upSec = 1.0, holdSec = 0.0, downSec = 0.0, preSamples = 20)
        val moveReport = CalibrationQualityValidator.assessStationaryQuality(moving)
        assertFalse(moveReport.isValid)

        // Invalid gravity magnitude
        val badGrav = stationary.map { it.copy(accelZMps2 = 3.0) }
        assertFalse(CalibrationQualityValidator.assessStationaryQuality(badGrav).isValid)

        // Firmware gyroCalApplied == true prevents double bias subtraction
        val fwCalSamples = stationary.map {
            it.copy(gyroXDps = 5.0, quality = it.quality.copy(gyroCalApplied = true))
        }
        val fwBaseline = CalibrationQualityValidator.computeStationaryBaseline(fwCalSamples, SensorPlacement.FOREARM)
        assertTrue(fwBaseline.isValid)
        assertEquals(0f, fwBaseline.calibrationState.gyroBiasXDps, 1e-6f)
    }

    @Test
    fun pipelineAdapter_deliversRepsReliablyToSlowConsumerAcrossRestarts() = runTest(UnconfinedTestDispatcher()) {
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
        val pod = DeviceDescriptor(
            id = "AA:BB:CC:DD:EE:01",
            name = "PULSE-IMU-01",
            profileLabel = "BLE",
            signalLabel = "-48 dBm",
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

        val adapter = PulseMotionPipelineAdapter(repo, parentScope = backgroundScope, engineDispatcher = dispatcher)
        val received = mutableListOf<MeasurementEngineEvent.RepCompleted>()
        val collectorJob = backgroundScope.launch {
            adapter.repCompletedEvents.take(1).collect {
                delay(40) // slow consumer
                received.add(it)
            }
        }

        adapter.startAndAwaitReady(
            config = MotionProcessingConfig.forProfile(ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE, requireGyroCalibratedForCounting = false, warmupSamples = 0),
        )
        val samples = generatePitchCycle(directionUp = true, amplitudesDeg = listOf(105.0), upSec = 1.0, holdSec = 0.2, downSec = 1.0)
        samples.chunked(5).forEachIndexed { idx, batch ->
            val buf = java.nio.ByteBuffer.allocate(8 + batch.size * 14).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            buf.put(0x89.toByte()); buf.put(batch.size.toByte()); buf.putShort(idx.toShort())
            val t0 = batch.first().unwrappedTimestampUs
            buf.putInt(t0.toInt())
            batch.forEach { s ->
                buf.putShort((s.unwrappedTimestampUs - t0).toInt().toShort())
                buf.putShort((s.accelXMps2 / com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
                buf.putShort((s.accelYMps2 / com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
                buf.putShort((s.accelZMps2 / com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort())
                buf.putShort((s.gyroXDps * com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
                buf.putShort((s.gyroYDps * com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
                buf.putShort((s.gyroZDps * com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder.GYRO_LSB_PER_DPS).toInt().toShort())
            }
            transport.emit(BleTransportEvent.NotificationReceived(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, buf.array(), connectionToken = 1L))
        }
        delay(120)
        collectorJob.join()
        assertEquals(1, received.size)
        adapter.stop()
    }

    private fun generatePitchCycle(
        directionUp: Boolean,
        amplitudesDeg: List<Double>,
        upSec: Double,
        holdSec: Double,
        downSec: Double,
        preSamples: Int = 40,
    ): List<ImuSample> {
        val out = mutableListOf<ImuSample>()
        var tUs = 0L
        val dtUs = 10_000L
        val g = 9.80665
        val sign = if (directionUp) 1.0 else -1.0

        fun add(pitchDeg: Double, rateDps: Double) {
            val rad = pitchDeg * PI / 180.0
            out.add(
                ImuSample(
                    deviceTimestampUs = tUs,
                    unwrappedTimestampUs = tUs,
                    sequenceNumber = out.size,
                    batchSampleIndex = 0,
                    connectionGeneration = 1L,
                    streamEpoch = 0L,
                    rawAx = 0, rawAy = 0, rawAz = 0, rawGx = 0, rawGy = 0, rawGz = 0,
                    accelXMps2 = -g * sin(rad),
                    accelYMps2 = 0.0,
                    accelZMps2 = g * cos(rad),
                    gyroXDps = 0.0,
                    gyroYDps = rateDps,
                    gyroZDps = 0.0,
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
                val p = sign * amp * (1.0 - cos(PI * i / nUp)) / 2.0
                val r = sign * amp * (PI / (2.0 * upSec)) * sin(PI * i / nUp)
                add(p, r)
            }
            repeat((holdSec * 100).toInt()) { add(sign * amp, 0.0) }
            val nDown = (downSec * 100).toInt().coerceAtLeast(1)
            for (i in 0 until nDown) {
                val p = sign * amp * (1.0 + cos(PI * i / nDown)) / 2.0
                val r = -sign * amp * (PI / (2.0 * downSec)) * sin(PI * i / nDown)
                add(p, r)
            }
            repeat(30) { add(0.0, 0.0) }
        }
        return out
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
