package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepository
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.ImuDiscontinuityEvent
import com.ayasheta.pulsesmartgym.core.model.device.ImuMeasurementInput
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuSampleQuality
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEngineEvent
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementQuality
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.RepFsmPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
class H3MotionEngineParityAndRobustnessTest {

    @Test
    fun butterworthCoefficients_matchFirmwareHeaderWithin1e12() {
        val lpf = BiquadButterworthLpf(cutoffHz = 5.0, samplingHz = 100.0)
        assertEquals(0.02008336556421123562, lpf.b0, 1e-12)
        assertEquals(0.04016673112842247124, lpf.b1, 1e-12)
        assertEquals(0.02008336556421123562, lpf.b2, 1e-12)
        assertEquals(-1.56101807580071816339, lpf.a1, 1e-12)
        assertEquals(0.64135153805756317524, lpf.a2, 1e-12)
        assertEquals(0.97991663443578876438, lpf.zi0, 1e-12)
        assertEquals(-0.62126817249335193962, lpf.zi1, 1e-12)
    }

    @Test
    fun full1200SampleTrace_matchesReferenceJsonAndCppTrace() {
        val rawSamples = loadParityReferenceTrace()
        assertEquals(1200, rawSamples.size)

        val cppRows = loadCppParityTrace()
        assertEquals(1200, cppRows.size)

        val expected = loadExpectedOutputs()
        assertEquals(1200, expected.nSamples)

        val calibration = PulseMotionProcessingEngine.estimateStationaryGyroBias(rawSamples.take(150))
        assertEquals(expected.gyroBias[0].toFloat(), calibration.gyroBiasXDps, 1e-4f)
        assertEquals(expected.gyroBias[1].toFloat(), calibration.gyroBiasYDps, 1e-4f)
        assertEquals(expected.gyroBias[2].toFloat(), calibration.gyroBiasZDps, 1e-4f)
        assertTrue(calibration.isGyroCalibrated)

        val engine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig(requireGyroCalibratedForCounting = false),
            initialCalibration = calibration,
        )
        engine.startWindow(connectionGeneration = 1L, streamEpoch = 0L)

        val repEvents = mutableListOf<MeasurementEngineEvent.RepCompleted>()
        val peakEvents = mutableListOf<MeasurementEngineEvent.PeakDetected>()

        var sumErrAx = 0.0
        var sumErrAy = 0.0
        var sumErrAz = 0.0
        var sumErrGx = 0.0
        var sumErrGy = 0.0
        var sumErrGz = 0.0
        var sumErrRoll = 0.0
        var sumErrPitch = 0.0
        var sumErrAlpha = 0.0
        var maxErrFilter = 0.0
        var maxErrAngle = 0.0
        var activeMismatches = 0
        var fsmPhaseMismatches = 0

        rawSamples.forEachIndexed { idx, sample ->
            val events = engine.processSample(sample)
            events.forEach { ev ->
                when (ev) {
                    is MeasurementEngineEvent.RepCompleted -> repEvents.add(ev)
                    is MeasurementEngineEvent.PeakDetected -> peakEvents.add(ev)
                    else -> Unit
                }
            }
            val snap = engine.snapshot.value
            val out = snap.latestSample!!
            val ref = cppRows[idx]

            val errAx = abs(out.axFilt - ref.axFilt)
            val errAy = abs(out.ayFilt - ref.ayFilt)
            val errAz = abs(out.azFilt - ref.azFilt)
            val errGx = abs(out.gxFilt - ref.gxFilt)
            val errGy = abs(out.gyFilt - ref.gyFilt)
            val errGz = abs(out.gzFilt - ref.gzFilt)
            val errRoll = abs(out.rollDeg - ref.rollDeg)
            val errPitch = abs(out.pitchDeg - ref.pitchDeg)
            val errAlpha = abs(out.adaptiveAlpha - ref.adaptiveAlpha)

            sumErrAx += errAx
            sumErrAy += errAy
            sumErrAz += errAz
            sumErrGx += errGx
            sumErrGy += errGy
            sumErrGz += errGz
            sumErrRoll += errRoll
            sumErrPitch += errPitch
            sumErrAlpha += errAlpha

            maxErrFilter = maxOf(
                maxErrFilter,
                errAx.toDouble(),
                errAy.toDouble(),
                errAz.toDouble(),
                errGx.toDouble(),
                errGy.toDouble(),
                errGz.toDouble(),
            )
            maxErrAngle = maxOf(maxErrAngle, errRoll.toDouble(), errPitch.toDouble())

            if (out.isActive != ref.isActive) activeMismatches++
            if (snap.fsmPhase.ordinal != ref.fsmPhaseOrdinal) fsmPhaseMismatches++
            assertEquals("Rep count mismatch at idx=$idx", ref.repCount, snap.completedReps)
        }

        val finalSnap = engine.snapshot.value
        val finalSample = finalSnap.latestSample!!
        val expectedPitch = expected.finalPitchDeg.toFloat()
        val expectedRoll = expected.finalRollDeg.toFloat()
        val expectedPeaks = expected.onlinePeaks
        val expectedReps = expected.fsmReps
        val expectedIncomplete = expected.fsmIncomplete

        println(
            "H3_PARITY_METRICS: " +
                ("maeAx=%.6f maeAy=%.6f maeAz=%.6f maeGx=%.6f maeGy=%.6f maeGz=%.6f ")
                    .format(
                        sumErrAx / rawSamples.size,
                        sumErrAy / rawSamples.size,
                        sumErrAz / rawSamples.size,
                        sumErrGx / rawSamples.size,
                        sumErrGy / rawSamples.size,
                        sumErrGz / rawSamples.size,
                    ) +
                ("maeRoll=%.6f maePitch=%.6f maeAlpha=%.6f maxFilterErr=%.6f maxAngleErr=%.6f activeMismatches=%d fsmMismatches=%d")
                    .format(
                        sumErrRoll / rawSamples.size,
                        sumErrPitch / rawSamples.size,
                        sumErrAlpha / rawSamples.size,
                        maxErrFilter,
                        maxErrAngle,
                        activeMismatches,
                        fsmPhaseMismatches,
                    ),
        )

        assertEquals(expectedPitch, finalSample.pitchDeg, 1e-2f)
        assertEquals(expectedRoll, finalSample.rollDeg, 1e-2f)
        assertEquals(expectedPeaks, finalSnap.onlinePeaks)
        assertEquals(expectedReps, finalSnap.completedReps)
        assertEquals(expectedIncomplete, finalSnap.incompleteAttempts)
        assertEquals(expectedReps, repEvents.size)
        assertEquals(expectedPeaks, peakEvents.size)
        assertTrue("Max filter error $maxErrFilter exceeded 5e-3", maxErrFilter < 5e-3)
        assertTrue("Max angle error $maxErrAngle exceeded 5e-3", maxErrAngle < 5e-3)
        assertEquals(0, activeMismatches)
        assertEquals(0, fsmPhaseMismatches)
    }

    @Test
    fun batchVsSingleSampleInvariance_producesIdenticalOutputs() {
        val rawSamples = loadParityReferenceTrace()
        val cal = PulseMotionProcessingEngine.estimateStationaryGyroBias(rawSamples.take(150))

        val singleEngine = PulseMotionProcessingEngine(initialCalibration = cal).apply {
            startWindow(1L, 0L)
        }
        rawSamples.forEach { singleEngine.processSample(it) }

        val batch5Engine = PulseMotionProcessingEngine(initialCalibration = cal).apply {
            startWindow(1L, 0L)
        }
        rawSamples.chunked(5).forEach { batch5Engine.processBatch(it) }

        val mixedEngine = PulseMotionProcessingEngine(initialCalibration = cal).apply {
            startWindow(1L, 0L)
        }
        var cursor = 0
        val chunkSizes = intArrayOf(1, 3, 5, 7, 2, 10)
        var step = 0
        while (cursor < rawSamples.size) {
            val len = minOf(chunkSizes[step % chunkSizes.size], rawSamples.size - cursor)
            mixedEngine.processBatch(rawSamples.subList(cursor, cursor + len))
            cursor += len
            step++
        }

        val s1 = singleEngine.snapshot.value
        val s5 = batch5Engine.snapshot.value
        val sm = mixedEngine.snapshot.value

        assertEquals(s1.completedReps, s5.completedReps)
        assertEquals(s1.completedReps, sm.completedReps)
        assertEquals(s1.onlinePeaks, s5.onlinePeaks)
        assertEquals(s1.onlinePeaks, sm.onlinePeaks)
        assertEquals(s1.latestSample!!.pitchDeg, s5.latestSample!!.pitchDeg, 1e-6f)
        assertEquals(s1.latestSample!!.pitchDeg, sm.latestSample!!.pitchDeg, 1e-6f)
        assertEquals(s1.latestSample!!.rollDeg, s5.latestSample!!.rollDeg, 1e-6f)
        assertEquals(s1.latestSample!!.rollDeg, sm.latestSample!!.rollDeg, 1e-6f)
    }

    @Test
    fun streamingRobustness_gapDiscontinuityFlagsAndCalibrationGuards() {
        val curlSamples = generateSyntheticCurlSamples(reps = 1, stationaryPreSamples = 50, postSamples = 40)

        // 1. Unsafe timestamp gap mid-rep cancels active attempt without phantom rep
        val gapEngine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig(exerciseProfile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE),
            initialCalibration = MotionCalibrationState(isGyroCalibrated = true),
        ).apply { startWindow(1L, 0L) }

        val midIdx = 95 // mid-Phase1/Apex
        curlSamples.take(midIdx).forEach { gapEngine.processSample(it) }
        assertTrue(gapEngine.snapshot.value.fsmPhase != RepFsmPhase.START)

        val jumped = curlSamples[midIdx].copy(
            unwrappedTimestampUs = curlSamples[midIdx - 1].unwrappedTimestampUs + 250_000L, // 250ms > 100ms
            deviceTimestampUs = curlSamples[midIdx - 1].deviceTimestampUs + 250_000L,
        )
        val gapEvents = gapEngine.processSample(jumped)
        assertTrue(gapEvents.any { it is MeasurementEngineEvent.AttemptRejected })
        assertTrue(gapEvents.any { it is MeasurementEngineEvent.EngineReset })
        assertEquals(0, gapEngine.snapshot.value.completedReps)
        assertEquals(1, gapEngine.snapshot.value.incompleteAttempts)
        assertEquals(1L, gapEngine.snapshot.value.discontinuityResets)
        assertEquals(RepFsmPhase.START, gapEngine.snapshot.value.fsmPhase)

        // 2. Explicit handleDiscontinuity resets active attempt
        val discEngine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig(exerciseProfile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE),
            initialCalibration = MotionCalibrationState(isGyroCalibrated = true),
        ).apply { startWindow(1L, 0L) }
        curlSamples.take(midIdx).forEach { discEngine.processSample(it) }
        val discEvents = discEngine.handleDiscontinuity(
            ImuDiscontinuityEvent(1L, 0L, reason = "Packet gap 2", missingPackets = 2L),
        )
        assertTrue(discEvents.any { it is MeasurementEngineEvent.EngineReset })
        assertEquals(1, discEngine.snapshot.value.incompleteAttempts)
        assertEquals(RepFsmPhase.START, discEngine.snapshot.value.fsmPhase)

        // 3. IMU error and saturated samples are rejected cleanly
        val badEngine = PulseMotionProcessingEngine().apply { startWindow(1L, 0L) }
        val base = curlSamples.first()
        badEngine.processSample(base.copy(quality = base.quality.copy(imuError = true)))
        assertEquals(1L, badEngine.snapshot.value.rejectedSamples)

        badEngine.processSample(
            base.copy(
                unwrappedTimestampUs = base.unwrappedTimestampUs + 10_000L,
                quality = base.quality.copy(saturated = true),
            ),
        )
        assertTrue(
            badEngine.snapshot.value.latestSample?.quality == MeasurementQuality.SATURATED ||
                badEngine.snapshot.value.rejectedSamples == 2L,
        )

        // 4. gyroCalApplied == true prevents double bias subtraction
        val doubleBiasEngine = PulseMotionProcessingEngine(
            initialCalibration = MotionCalibrationState(gyroBiasXDps = 50.0f, isGyroCalibrated = true),
        ).apply { startWindow(1L, 0L) }
        doubleBiasEngine.processSample(
            base.copy(
                gyroXDps = 1.0,
                quality = base.quality.copy(gyroCalApplied = true),
            ),
        )
        assertEquals(1.0f, doubleBiasEngine.snapshot.value.latestSample!!.gxFilt, 1e-4f)

        // 5. requireGyroCalibratedForCounting blocks uncalibrated counting
        val uncalEngine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig(requireGyroCalibratedForCounting = true),
            initialCalibration = MotionCalibrationState(isGyroCalibrated = false),
        ).apply { startWindow(1L, 0L) }
        val uncalSamples = curlSamples.map { it.copy(quality = it.quality.copy(gyroCalApplied = false)) }
        uncalSamples.forEach { uncalEngine.processSample(it) }
        assertEquals(0, uncalEngine.snapshot.value.completedReps)
        assertEquals(uncalSamples.size.toLong(), uncalEngine.snapshot.value.rejectedSamples)

        // 6. Stationary trace produces 0 reps
        val stationaryEngine = PulseMotionProcessingEngine().apply { startWindow(1L, 0L) }
        generateSyntheticCurlSamples(reps = 0, stationaryPreSamples = 500, postSamples = 0).forEach {
            stationaryEngine.processSample(it)
        }
        assertEquals(0, stationaryEngine.snapshot.value.completedReps)
        assertEquals(0, stationaryEngine.snapshot.value.onlinePeaks)

        // 7. stopWindow invalidates incomplete attempt
        val stopEngine = PulseMotionProcessingEngine(
            initialConfig = MotionProcessingConfig(exerciseProfile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE),
        ).apply { startWindow(1L, 0L) }
        curlSamples.take(midIdx).forEach { stopEngine.processSample(it) }
        stopEngine.stopWindow()
        assertFalse(stopEngine.snapshot.value.isWindowActive)
        assertEquals(1, stopEngine.snapshot.value.incompleteAttempts)
        assertEquals(RepFsmPhase.START, stopEngine.snapshot.value.fsmPhase)
    }

    @Test
    fun endToEndRawBlePackets_toMotionEngine_completesQuantizedRep() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val transport = FakeBleTransport()
        val dataSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            scope = backgroundScope,
            timeProviderMs = { System.currentTimeMillis() },
            monotonicTimeNs = { System.nanoTime() },
        )
        val repo = DefaultDeviceRepository(
            fakeDataSource = FakeDeviceDataSource(),
            realBleDataSource = dataSource,
        ).apply {
            selectProvider(DeviceProviderType.REAL_BLE)
        }

        val pod = DeviceDescriptor(
            id = "AA:BB:CC:DD:EE:01",
            name = "PULSE-IMU-01",
            profileLabel = "BLE GATT",
            signalLabel = "-48 dBm",
            providerType = DeviceProviderType.REAL_BLE,
            isSimulated = false,
        )
        dataSource.startScan()
        transport.emit(BleTransportEvent.DeviceDiscovered(pod))
        dataSource.connect(pod.id)
        transport.emit(BleTransportEvent.GattConnected(pod.id, pod.name, connectionToken = 1L))
        transport.emit(BleTransportEvent.MtuNegotiated(247, 244, connectionToken = 1L))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), connectionToken = 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, connectionToken = 1L))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, connectionToken = 1L))

        val adapter = PulseMotionPipelineAdapter(
            deviceRepository = repo,
            parentScope = backgroundScope,
            engineDispatcher = dispatcher,
        )
        adapter.startAndAwaitReady(
            config = MotionProcessingConfig(exerciseProfile = ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE),
            calibration = MotionCalibrationState(isGyroCalibrated = true),
        )
        delay(20)

        val samples = generateSyntheticCurlSamples(reps = 1, stationaryPreSamples = 40, postSamples = 40)
        samples.chunked(5).forEachIndexed { pktIdx, batch ->
            val payload = encodeBatch5FromSamples(seq = pktIdx, batch = batch)
            transport.emit(
                BleTransportEvent.NotificationReceived(
                    characteristicUuid = BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                    payload = payload,
                    connectionToken = 1L,
                ),
            )
        }

        delay(100)
        val snap = adapter.snapshot.value
        assertEquals(samples.size.toLong(), snap.processedSamples)
        assertEquals(1, snap.completedReps)
        assertEquals(1, snap.fullReps)
        assertEquals(RepClassification.FULL, snap.latestRep?.classification)
        assertTrue((snap.latestRep?.romDeg ?: 0.0) > 90.0)
        adapter.stop()
    }

    @Test
    fun performanceBenchmark_10000SamplesAt100Hz_withinLatencyBudget() {
        val template = loadParityReferenceTrace()
        val cal = PulseMotionProcessingEngine.estimateStationaryGyroBias(template.take(150))
        val engine = PulseMotionProcessingEngine(initialCalibration = cal).apply {
            startWindow(1L, 0L)
        }

        // Warmup JVM
        template.forEach { engine.processSample(it) }
        engine.reset("warmup")
        engine.startWindow(1L, 0L)

        val totalSamples = 10_000
        val latenciesNs = LongArray(totalSamples)
        var lastTs = 0L
        val runtime = Runtime.getRuntime()
        val memBefore = runtime.totalMemory() - runtime.freeMemory()

        for (i in 0 until totalSamples) {
            val base = template[i % template.size]
            val sample = base.copy(
                unwrappedTimestampUs = lastTs,
                deviceTimestampUs = lastTs,
            )
            lastTs += 10_000L
            val t0 = System.nanoTime()
            engine.processSample(sample)
            latenciesNs[i] = System.nanoTime() - t0
        }

        val memAfter = runtime.totalMemory() - runtime.freeMemory()
        latenciesNs.sort()
        val meanNs = latenciesNs.average()
        val p99Ns = latenciesNs[(totalSamples * 0.99).toInt()]
        val maxNs = latenciesNs.last()
        val heapDeltaKb = (memAfter - memBefore) / 1024.0

        println(
            "H3_PERF_BENCHMARK: samples=%d meanUs=%.3f p99Us=%.3f maxUs=%.3f heapDeltaKb=%.1f reps=%d"
                .format(totalSamples, meanNs / 1000.0, p99Ns / 1000.0, maxNs / 1000.0, heapDeltaKb, engine.snapshot.value.completedReps),
        )

        // Budget at 100 Hz is 10,000 us (10 ms) per sample; engine should stay well under 500 us mean
        assertTrue("Mean sample latency ${meanNs / 1000.0} us exceeded 500 us", meanNs < 500_000.0)
        assertEquals(totalSamples.toLong(), engine.snapshot.value.processedSamples)
    }

    private fun generateSyntheticCurlSamples(
        reps: Int,
        stationaryPreSamples: Int,
        postSamples: Int,
    ): List<ImuSample> {
        val out = mutableListOf<ImuSample>()
        var tUs = 0L
        val dtUs = 10_000L
        val dtSec = 0.01
        val g = 9.80665

        fun addSample(pitchDeg: Double, gyroY: Double) {
            val rad = pitchDeg * PI / 180.0
            val ax = -g * sin(rad)
            val ay = 0.0
            val az = g * cos(rad)
            out.add(
                ImuSample(
                    deviceTimestampUs = tUs,
                    unwrappedTimestampUs = tUs,
                    sequenceNumber = out.size,
                    batchSampleIndex = 0,
                    connectionGeneration = 1L,
                    streamEpoch = 0L,
                    rawAx = 0, rawAy = 0, rawAz = 0, rawGx = 0, rawGy = 0, rawGz = 0,
                    accelXMps2 = ax, accelYMps2 = ay, accelZMps2 = az,
                    gyroXDps = 0.0, gyroYDps = gyroY, gyroZDps = 0.0,
                    quality = ImuSampleQuality(false, false, false, true, false),
                    origin = HardwareDataOrigin.REAL_BLE,
                ),
            )
            tUs += dtUs
        }

        repeat(stationaryPreSamples) { addSample(0.0, 0.0) }
        repeat(reps) {
            // 1.0s up (0 -> 110 deg), 0.2s hold, 1.0s down (110 -> 0 deg)
            val upSteps = 100
            for (i in 0 until upSteps) {
                val p = 110.0 * (1.0 - cos(PI * i / upSteps)) / 2.0
                val rate = 110.0 * (PI / (2.0 * upSteps * dtSec)) * sin(PI * i / upSteps)
                addSample(p, rate)
            }
            repeat(20) { addSample(110.0, 0.0) }
            val downSteps = 100
            for (i in 0 until downSteps) {
                val p = 110.0 * (1.0 + cos(PI * i / downSteps)) / 2.0
                val rate = -110.0 * (PI / (2.0 * downSteps * dtSec)) * sin(PI * i / downSteps)
                addSample(p, rate)
            }
            repeat(30) { addSample(0.0, 0.0) }
        }
        repeat(postSamples) { addSample(0.0, 0.0) }
        return out
    }

    private fun encodeBatch5FromSamples(seq: Int, batch: List<ImuSample>): ByteArray {
        val count = batch.size
        val buf = ByteBuffer.allocate(8 + count * 14).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x89.toByte()) // v1, batch, gyroCalApplied
        buf.put(count.toByte())
        buf.putShort(seq.toShort())
        val t0 = batch.first().unwrappedTimestampUs
        buf.putInt(t0.toInt())
        for (s in batch) {
            val dt = (s.unwrappedTimestampUs - t0).toInt().coerceIn(0, 65535)
            buf.putShort(dt.toShort())
            buf.putShort((s.accelXMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).roundToInt().toShort())
            buf.putShort((s.accelYMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).roundToInt().toShort())
            buf.putShort((s.accelZMps2 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).roundToInt().toShort())
            buf.putShort((s.gyroXDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).roundToInt().toShort())
            buf.putShort((s.gyroYDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).roundToInt().toShort())
            buf.putShort((s.gyroZDps * PulseImuPacketDecoder.GYRO_LSB_PER_DPS).roundToInt().toShort())
        }
        return buf.array()
    }

    private fun resolveFixture(name: String): File {
        val direct = File("src/test/resources/motion_fixtures/$name")
        if (direct.exists()) return direct
        val fromRoot = File("core/data/src/test/resources/motion_fixtures/$name")
        if (fromRoot.exists()) return fromRoot
        error("Fixture not found: $name (cwd=${File(".").absolutePath})")
    }

    private fun loadParityReferenceTrace(): List<ImuSample> {
        val lines = resolveFixture("parity_reference_trace.csv").readLines().drop(1)
        return lines.filter { it.isNotBlank() }.mapIndexed { idx, line ->
            val p = line.split(',')
            val tUs = (p[0].toDouble() * 1_000_000.0).roundToInt().toLong()
            ImuSample(
                deviceTimestampUs = tUs,
                unwrappedTimestampUs = tUs,
                sequenceNumber = idx,
                batchSampleIndex = 0,
                connectionGeneration = 1L,
                streamEpoch = 0L,
                rawAx = 0, rawAy = 0, rawAz = 0, rawGx = 0, rawGy = 0, rawGz = 0,
                accelXMps2 = p[1].toDouble(),
                accelYMps2 = p[2].toDouble(),
                accelZMps2 = p[3].toDouble(),
                gyroXDps = p[4].toDouble(),
                gyroYDps = p[5].toDouble(),
                gyroZDps = p[6].toDouble(),
                quality = ImuSampleQuality(false, false, false, gyroCalApplied = false, rawMode = false),
                origin = HardwareDataOrigin.REAL_BLE,
            )
        }
    }

    private data class CppParityRow(
        val axFilt: Float,
        val ayFilt: Float,
        val azFilt: Float,
        val gxFilt: Float,
        val gyFilt: Float,
        val gzFilt: Float,
        val rollDeg: Float,
        val pitchDeg: Float,
        val adaptiveAlpha: Float,
        val isActive: Boolean,
        val fsmPhaseOrdinal: Int,
        val repCount: Int,
    )

    private fun loadCppParityTrace(): List<CppParityRow> {
        return resolveFixture("cpp_parity_trace.csv").readLines().drop(1)
            .filter { it.isNotBlank() }
            .map { line ->
                val p = line.split(',')
                CppParityRow(
                    axFilt = p[2].toFloat(),
                    ayFilt = p[3].toFloat(),
                    azFilt = p[4].toFloat(),
                    gxFilt = p[5].toFloat(),
                    gyFilt = p[6].toFloat(),
                    gzFilt = p[7].toFloat(),
                    rollDeg = p[8].toFloat(),
                    pitchDeg = p[9].toFloat(),
                    adaptiveAlpha = p[10].toFloat(),
                    isActive = p[11].toInt() == 1,
                    fsmPhaseOrdinal = p[12].toInt(),
                    repCount = p[13].toInt(),
                )
            }
    }

    private data class ExpectedOutputs(
        val nSamples: Int,
        val gyroBias: List<Double>,
        val finalPitchDeg: Double,
        val finalRollDeg: Double,
        val onlinePeaks: Int,
        val fsmReps: Int,
        val fsmIncomplete: Int,
    )

    private fun loadExpectedOutputs(): ExpectedOutputs {
        val text = resolveFixture("parity_expected_outputs.json").readText()
        fun intVal(key: String): Int =
            Regex(""""$key"\s*:\s*(-?\d+)""").find(text)?.groupValues?.get(1)?.toInt()
                ?: error("Missing int key: $key")
        fun doubleVal(key: String): Double =
            Regex(""""$key"\s*:\s*(-?\d+(?:\.\d+)?)""").find(text)?.groupValues?.get(1)?.toDouble()
                ?: error("Missing double key: $key")
        val biasMatch = Regex(""""gyro_bias"\s*:\s*\[([^\]]+)\]""").find(text)
            ?: error("Missing gyro_bias")
        val bias = biasMatch.groupValues[1].split(",").map { it.trim().toDouble() }
        return ExpectedOutputs(
            nSamples = intVal("n_samples"),
            gyroBias = bias,
            finalPitchDeg = doubleVal("final_pitch_deg"),
            finalRollDeg = doubleVal("final_roll_deg"),
            onlinePeaks = intVal("online_peaks"),
            fsmReps = intVal("fsm_reps"),
            fsmIncomplete = intVal("fsm_incomplete"),
        )
    }

    private class FakeBleTransport : BleTransport {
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
