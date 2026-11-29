package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.model.device.ImuDiscontinuityEvent
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEngineEvent
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementQuality
import com.ayasheta.pulsesmartgym.core.model.motion.MotionAxisSignal
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionEngineSnapshot
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingEngine
import com.ayasheta.pulsesmartgym.core.model.motion.MotionSample
import com.ayasheta.pulsesmartgym.core.model.motion.RepFsmPhase
import com.ayasheta.pulsesmartgym.core.model.motion.RepetitionMeasurement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Pure-Kotlin deterministic streaming motion-processing engine porting `imu_core.cpp`.
 *
 * Processes one [ImuSample] at a time using device timestamps, preserves state across BLE
 * batches, prevents double gyro-bias subtraction, and invalidates active attempts on unsafe gaps
 * or stream discontinuities.
 */
class PulseMotionProcessingEngine(
    initialConfig: MotionProcessingConfig = MotionProcessingConfig(),
    initialCalibration: MotionCalibrationState = MotionCalibrationState(),
) : MotionProcessingEngine {

    private var config = initialConfig
    private var calibration = initialCalibration

    private var lpf = BiquadButterworthLpf(
        cutoffHz = initialConfig.butterworthCutoffHz.toDouble(),
        samplingHz = initialConfig.nominalSamplingHz.toDouble(),
    )
    private var fusion = AdaptiveComplementaryFilter(
        alphaBase = initialConfig.alphaBase,
        alphaMax = initialConfig.alphaMax,
        dynScaleMps2 = initialConfig.dynScaleMps2,
        accelSaturationMps2 = initialConfig.accelSaturationMps2,
        gyroSaturationDps = initialConfig.gyroSaturationDps,
    )
    private var activityDetector = ActivityDetector(fs = initialConfig.nominalSamplingHz)
    private var peakDetector = OnlinePeakDetector(
        prominence = initialConfig.peakProminenceDeg,
        minDistanceSec = initialConfig.peakMinDistanceSec,
        minHeight = initialConfig.peakMinHeightDeg,
        directionUp = initialConfig.exerciseProfile.directionUp,
    )
    private var fsm = StreamingRepetitionFsm(profile = initialConfig.exerciseProfile)

    private val in6 = FloatArray(6)
    private val out6 = FloatArray(6)

    private var isWindowActive = false
    private var connectionGeneration = 0L
    private var streamEpoch = 0L
    private var lastTimestampUs: Long? = null
    private var processedSamples = 0L
    private var rejectedSamples = 0L
    private var discontinuityResets = 0L
    private var warmupRemaining = 0
    private var latestSample: MotionSample? = null
    private var latestRep: RepetitionMeasurement? = null
    private var lastResetReason: String? = null

    private val _snapshot = MutableStateFlow(MotionEngineSnapshot())
    override val snapshot: StateFlow<MotionEngineSnapshot> = _snapshot.asStateFlow()

    override fun configure(config: MotionProcessingConfig, calibration: MotionCalibrationState) {
        this.config = config
        this.calibration = calibration
        lpf = BiquadButterworthLpf(
            cutoffHz = config.butterworthCutoffHz.toDouble(),
            samplingHz = config.nominalSamplingHz.toDouble(),
        )
        fusion = AdaptiveComplementaryFilter(
            alphaBase = config.alphaBase,
            alphaMax = config.alphaMax,
            dynScaleMps2 = config.dynScaleMps2,
            accelSaturationMps2 = config.accelSaturationMps2,
            gyroSaturationDps = config.gyroSaturationDps,
        )
        activityDetector = ActivityDetector(fs = config.nominalSamplingHz)
        peakDetector = OnlinePeakDetector(
            prominence = config.peakProminenceDeg,
            minDistanceSec = config.peakMinDistanceSec,
            minHeight = config.peakMinHeightDeg,
            directionUp = config.exerciseProfile.directionUp,
        )
        fsm = StreamingRepetitionFsm(profile = config.exerciseProfile)
        reset("Engine reconfigured")
    }

    override fun startWindow(connectionGeneration: Long, streamEpoch: Long) {
        this.connectionGeneration = connectionGeneration
        this.streamEpoch = streamEpoch
        reset("Window started (gen=$connectionGeneration, epoch=$streamEpoch)")
        isWindowActive = true
        publishSnapshot()
    }

    override fun stopWindow() {
        isWindowActive = false
        fsm.invalidateActiveAttempt()
        publishSnapshot()
    }

    override fun reset(reason: String) {
        lpf.reset()
        fusion.reset()
        activityDetector.reset()
        peakDetector.reset()
        fsm.reset()
        lastTimestampUs = null
        processedSamples = 0L
        rejectedSamples = 0L
        warmupRemaining = config.warmupSamples
        latestSample = null
        latestRep = null
        lastResetReason = reason
        publishSnapshot()
    }

    override fun handleDiscontinuity(event: ImuDiscontinuityEvent): List<MeasurementEngineEvent> {
        val events = mutableListOf<MeasurementEngineEvent>()
        val hadAttempt = fsm.invalidateActiveAttempt()
        if (hadAttempt) {
            events.add(MeasurementEngineEvent.AttemptRejected(reason = "Discontinuity: ${event.reason}", romDeg = null))
        }
        resetSignalPipelineOnGap("Discontinuity: ${event.reason}")
        connectionGeneration = event.connectionGeneration
        streamEpoch = event.streamEpoch
        events.add(MeasurementEngineEvent.EngineReset("Discontinuity: ${event.reason}"))
        publishSnapshot()
        return events
    }

    override fun processBatch(samples: List<ImuSample>): List<MeasurementEngineEvent> {
        if (samples.isEmpty()) return emptyList()
        val allEvents = mutableListOf<MeasurementEngineEvent>()
        for (s in samples) {
            allEvents.addAll(processSample(s))
        }
        return allEvents
    }

    override fun processSample(sample: ImuSample): List<MeasurementEngineEvent> {
        if (!isWindowActive) return emptyList()
        val events = mutableListOf<MeasurementEngineEvent>()

        // Connection / epoch boundary check
        if (connectionGeneration != 0L && sample.connectionGeneration != connectionGeneration) {
            rejectedSamples++
            publishSnapshot()
            return emptyList()
        }
        if (streamEpoch != 0L && sample.streamEpoch != streamEpoch) {
            streamEpoch = sample.streamEpoch
            val hadAttempt = fsm.invalidateActiveAttempt()
            if (hadAttempt) {
                events.add(MeasurementEngineEvent.AttemptRejected("Stream epoch changed", null))
            }
            resetSignalPipelineOnGap("Stream epoch changed to ${sample.streamEpoch}")
            events.add(MeasurementEngineEvent.EngineReset("Stream epoch changed"))
        } else if (sample.discontinuityBefore) {
            val hadAttempt = fsm.invalidateActiveAttempt()
            if (hadAttempt) {
                events.add(MeasurementEngineEvent.AttemptRejected("Sample discontinuityBefore", null))
            }
            resetSignalPipelineOnGap("Sample discontinuityBefore")
            events.add(MeasurementEngineEvent.EngineReset("Sample discontinuityBefore"))
        }

        // Timestamp monotonicity and unsafe gap guard
        val prevTs = lastTimestampUs
        val dtSec: Float
        if (prevTs != null) {
            val deltaUs = sample.unwrappedTimestampUs - prevTs
            if (deltaUs <= 0L) {
                rejectedSamples++
                publishSnapshot()
                return events
            }
            if (deltaUs > config.maxSampleGapUs) {
                val hadAttempt = fsm.invalidateActiveAttempt()
                if (hadAttempt) {
                    events.add(MeasurementEngineEvent.AttemptRejected("Unsafe sampling gap (${deltaUs}us)", null))
                }
                resetSignalPipelineOnGap("Sampling gap ${deltaUs}us > ${config.maxSampleGapUs}us")
                events.add(MeasurementEngineEvent.EngineReset("Sampling gap ${deltaUs}us"))
                dtSec = 1.0f / config.nominalSamplingHz
            } else {
                dtSec = (deltaUs / 1_000_000.0).toFloat()
            }
        } else {
            dtSec = 1.0f / config.nominalSamplingHz
        }
        lastTimestampUs = sample.unwrappedTimestampUs

        // Input quality gate
        val ax = sample.accelXMps2.toFloat()
        val ay = sample.accelYMps2.toFloat()
        val az = sample.accelZMps2.toFloat()
        val gx = sample.gyroXDps.toFloat()
        val gy = sample.gyroYDps.toFloat()
        val gz = sample.gyroZDps.toFloat()

        if (!ax.isFinite() || !ay.isFinite() || !az.isFinite() ||
            !gx.isFinite() || !gy.isFinite() || !gz.isFinite()
        ) {
            rejectedSamples++
            publishSnapshot()
            return events
        }
        if (sample.quality.imuError || sample.quality.calibrating) {
            rejectedSamples++
            if (fsm.invalidateActiveAttempt()) {
                events.add(MeasurementEngineEvent.AttemptRejected("IMU error or calibrating", null))
            }
            publishSnapshot()
            return events
        }
        if (config.requireGyroCalibratedForCounting && !sample.quality.gyroCalApplied && !calibration.isGyroCalibrated) {
            rejectedSamples++
            publishSnapshot()
            return events
        }

        // Calibration application: NEVER subtract gyro bias again if firmware already applied it!
        val cAx = (ax - calibration.accelOffsetXMps2) * calibration.accelScaleX
        val cAy = (ay - calibration.accelOffsetYMps2) * calibration.accelScaleY
        val cAz = (az - calibration.accelOffsetZMps2) * calibration.accelScaleZ

        val applyAndroidGyroBias = !sample.quality.gyroCalApplied && calibration.isGyroCalibrated
        val cGx = if (applyAndroidGyroBias) gx - calibration.gyroBiasXDps else gx
        val cGy = if (applyAndroidGyroBias) gy - calibration.gyroBiasYDps else gy
        val cGz = if (applyAndroidGyroBias) gz - calibration.gyroBiasZDps else gz

        // Butterworth LPF (causal 2nd-order)
        in6[0] = cAx; in6[1] = cAy; in6[2] = cAz
        in6[3] = cGx; in6[4] = cGy; in6[5] = cGz
        lpf.step(in6, out6)

        val axF = out6[0]; val ayF = out6[1]; val azF = out6[2]
        val gxF = out6[3]; val gyF = out6[4]; val gzF = out6[5]

        // Adaptive Complementary Fusion
        fusion.step(axF, ayF, azF, gxF, gyF, gzF, dtSec)

        // Activity Detection
        val isActive = activityDetector.step(axF, ayF, azF, gxF, gyF, gzF)

        val selectedSignal = when (config.exerciseProfile.signalType) {
            MotionAxisSignal.PITCH_DEG -> fusion.pitchDeg
            MotionAxisSignal.ROLL_DEG -> fusion.rollDeg
        }

        val quality = when {
            sample.quality.saturated || fusion.lastSaturated -> MeasurementQuality.SATURATED
            warmupRemaining > 0 -> {
                warmupRemaining--
                MeasurementQuality.WARMUP
            }
            else -> MeasurementQuality.VALID
        }

        val motionSample = MotionSample(
            timestampUs = sample.unwrappedTimestampUs,
            axFilt = axF,
            ayFilt = ayF,
            azFilt = azF,
            gxFilt = gxF,
            gyFilt = gyF,
            gzFilt = gzF,
            rollDeg = fusion.rollDeg,
            pitchDeg = fusion.pitchDeg,
            adaptiveAlpha = fusion.adaptiveAlpha,
            accelConfidence = fusion.accelConfidence,
            isActive = isActive,
            selectedSignal = selectedSignal,
            quality = quality,
        )
        latestSample = motionSample
        processedSamples++

        if (quality == MeasurementQuality.VALID) {
            val timestampSec = sample.unwrappedTimestampUs / 1_000_000.0
            peakDetector.step(selectedSignal, timestampSec, isActive)?.let { peak ->
                events.add(
                    MeasurementEngineEvent.PeakDetected(
                        peakIndex = peak.peakIndex,
                        peakTimeSec = peak.peakTimeSec,
                        peakValue = peak.peakValue,
                    ),
                )
            }

            val gyroMag = sqrt(gxF * gxF + gyF * gyF + gzF * gzF)
            val accMag = sqrt(axF * axF + ayF * ayF + azF * azF)
            val dynAccel = abs(accMag - GRAVITY_MPS2)

            val stepOut = fsm.step(
                timestampSec = timestampSec,
                signal = selectedSignal,
                gyroMagDps = gyroMag,
                dynAccelMps2 = dynAccel,
                isActive = isActive,
            )
            if (stepOut.rejectedIncomplete) {
                events.add(
                    MeasurementEngineEvent.AttemptRejected(
                        reason = "Incomplete or too-short attempt",
                        romDeg = stepOut.romDeg.toDouble(),
                    ),
                )
            }
            if (stepOut.completed) {
                val measurement = RepetitionMeasurement(
                    repNumber = stepOut.repNumber,
                    classification = stepOut.classification,
                    romDeg = stepOut.romDeg.toDouble(),
                    totalDurationMs = (stepOut.totalDurationSec * 1000.0).roundToLong(),
                    concentricDurationMs = (stepOut.concentricSec * 1000.0).roundToLong(),
                    eccentricDurationMs = (stepOut.eccentricSec * 1000.0).roundToLong(),
                    peakGyroDps = stepOut.peakGyroDps.toDouble(),
                    peakDynamicAccelMps2 = stepOut.peakDynamicAccelMps2?.toDouble(),
                    formScore = stepOut.formScore,
                    origin = sample.origin,
                )
                latestRep = measurement
                events.add(MeasurementEngineEvent.RepCompleted(measurement))
            }
        }

        publishSnapshot()
        return events
    }

    private fun resetSignalPipelineOnGap(reason: String) {
        lpf.reset()
        fusion.reset()
        activityDetector.reset()
        peakDetector.reset()
        lastTimestampUs = null
        warmupRemaining = config.warmupSamples
        discontinuityResets++
        lastResetReason = reason
    }

    private fun publishSnapshot() {
        _snapshot.value = MotionEngineSnapshot(
            isWindowActive = isWindowActive,
            connectionGeneration = connectionGeneration,
            streamEpoch = streamEpoch,
            fsmPhase = fsm.phase,
            completedReps = fsm.repCount,
            fullReps = fsm.fullCount,
            partialReps = fsm.partialCount,
            incompleteAttempts = fsm.incompleteCount,
            onlinePeaks = peakDetector.count,
            processedSamples = processedSamples,
            rejectedSamples = rejectedSamples,
            discontinuityResets = discontinuityResets,
            latestSample = latestSample,
            latestRep = latestRep,
            lastResetReason = lastResetReason,
        )
    }

    companion object {
        private const val GRAVITY_MPS2 = 9.80665f

        /**
         * Estimates stationary gyro bias (deg/s) from an initial stationary window
         * (e.g., first 150 samples at 100 Hz) matching `CalibrationManager.estimate_gyro_bias`.
         */
        fun estimateStationaryGyroBias(samples: List<ImuSample>): MotionCalibrationState {
            if (samples.isEmpty()) return MotionCalibrationState()
            var sx = 0.0
            var sy = 0.0
            var sz = 0.0
            for (s in samples) {
                sx += s.gyroXDps
                sy += s.gyroYDps
                sz += s.gyroZDps
            }
            val n = samples.size.toDouble()
            return MotionCalibrationState(
                gyroBiasXDps = (sx / n).toFloat(),
                gyroBiasYDps = (sy / n).toFloat(),
                gyroBiasZDps = (sz / n).toFloat(),
                isGyroCalibrated = true,
            )
        }
    }
}
