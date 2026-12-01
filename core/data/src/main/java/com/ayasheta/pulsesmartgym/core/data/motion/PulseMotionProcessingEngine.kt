package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.model.device.ImuDiscontinuityEvent
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEligibility
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEngineEvent
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementQuality
import com.ayasheta.pulsesmartgym.core.model.motion.MotionAxisSignal
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionEngineSnapshot
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingEngine
import com.ayasheta.pulsesmartgym.core.model.motion.MotionSample
import com.ayasheta.pulsesmartgym.core.model.motion.MotionTrackingStrategyType
import com.ayasheta.pulsesmartgym.core.model.motion.RepFsmPhase
import com.ayasheta.pulsesmartgym.core.model.motion.RepetitionMeasurement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Deterministic, pure-Kotlin streaming IMU motion-processing engine ported from
 * `Pulse Algo/firmware/esp32_gym_imu/src/imu_core.cpp`.
 */
class PulseMotionProcessingEngine(
    initialConfig: MotionProcessingConfig = MotionProcessingConfig(),
    initialCalibration: MotionCalibrationState = MotionCalibrationState(),
) : MotionProcessingEngine {

    private var config: MotionProcessingConfig = initialConfig
    private var calibration: MotionCalibrationState = initialCalibration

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
    private var quaternionFilter = QuaternionOrientationFilter()
    private var angularTracker = AngularQuaternionTracker(profile = initialConfig.exerciseProfile)
    private var linearTracker = LinearCycleTracker(profile = initialConfig.exerciseProfile)
    private var compoundTracker = CompoundPressPullTracker(profile = initialConfig.exerciseProfile)
    private var lastStrategyStep: StrategyStepResult? = null

    private var isWindowActive = false
    private var windowId: String = ""
    private var connectionGeneration = 0L
    private var streamEpoch = 0L
    private var lastTimestampUs: Long? = null
    private var processedSamples = 0L
    private var rejectedSamples = 0L
    private var discontinuityResets = 0L
    private var warmupRemaining = initialConfig.warmupSamples
    private var latestSample: MotionSample? = null
    private var latestRep: RepetitionMeasurement? = null
    private var lastResetReason: String? = null
    private var measurementEligibility: MeasurementEligibility = MeasurementEligibility.WINDOW_INACTIVE
    private var lastRejectionReason: String? = null

    private val in6 = FloatArray(6)
    private val out6 = FloatArray(6)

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
        quaternionFilter = QuaternionOrientationFilter()
        angularTracker = AngularQuaternionTracker(profile = config.exerciseProfile)
        linearTracker = LinearCycleTracker(profile = config.exerciseProfile)
        compoundTracker = CompoundPressPullTracker(profile = config.exerciseProfile)
        reset("Engine reconfigured")
    }

    override fun startWindow(connectionGeneration: Long, streamEpoch: Long, windowId: String) {
        this.connectionGeneration = connectionGeneration
        this.streamEpoch = streamEpoch
        this.windowId = windowId.ifBlank { "win-$connectionGeneration-$streamEpoch" }
        reset("Window started (gen=$connectionGeneration, epoch=$streamEpoch, id=${this.windowId})")
        isWindowActive = true
        measurementEligibility = resolveBaseEligibility()
        publishSnapshot()
    }

    override fun stopWindow() {
        isWindowActive = false
        invalidateActiveStrategyAttempt()
        measurementEligibility = MeasurementEligibility.WINDOW_INACTIVE
        publishSnapshot()
    }

    override fun reset(reason: String) {
        lpf.reset()
        fusion.reset()
        activityDetector.reset()
        peakDetector.reset()
        fsm.reset()
        resetQuaternionAndTrackers(clearCounters = true)
        lastStrategyStep = null
        lastTimestampUs = null
        processedSamples = 0L
        rejectedSamples = 0L
        warmupRemaining = config.warmupSamples
        latestSample = null
        latestRep = null
        lastResetReason = reason
        lastRejectionReason = null
        measurementEligibility = if (isWindowActive) resolveBaseEligibility() else MeasurementEligibility.WINDOW_INACTIVE
        publishSnapshot()
    }

    override fun handleDiscontinuity(event: ImuDiscontinuityEvent): List<MeasurementEngineEvent> {
        val events = mutableListOf<MeasurementEngineEvent>()
        val hadAttempt = invalidateActiveStrategyAttempt()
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
        if (!isWindowActive) {
            measurementEligibility = MeasurementEligibility.WINDOW_INACTIVE
            return emptyList()
        }
        val events = mutableListOf<MeasurementEngineEvent>()

        // 1. Transport / connection / epoch boundary check
        if (connectionGeneration != 0L && sample.connectionGeneration != connectionGeneration) {
            rejectedSamples++
            lastRejectionReason = "Stale connection generation ${sample.connectionGeneration} != $connectionGeneration"
            publishSnapshot()
            return emptyList()
        }
        if (streamEpoch != 0L && sample.streamEpoch != streamEpoch) {
            streamEpoch = sample.streamEpoch
            if (invalidateActiveStrategyAttempt()) {
                events.add(MeasurementEngineEvent.AttemptRejected("Stream epoch changed", null))
            }
            resetSignalPipelineOnGap("Stream epoch changed to ${sample.streamEpoch}")
            events.add(MeasurementEngineEvent.EngineReset("Stream epoch changed"))
        } else if (sample.discontinuityBefore) {
            if (invalidateActiveStrategyAttempt()) {
                events.add(MeasurementEngineEvent.AttemptRejected("Sample discontinuityBefore", null))
            }
            resetSignalPipelineOnGap("Sample discontinuityBefore")
            events.add(MeasurementEngineEvent.EngineReset("Sample discontinuityBefore"))
        }

        // 2. Finite & sensor quality gate BEFORE filtering/fusion so bad data never contaminates LPF
        val rawAx = sample.accelXMps2.toFloat()
        val rawAy = sample.accelYMps2.toFloat()
        val rawAz = sample.accelZMps2.toFloat()
        val rawGx = sample.gyroXDps.toFloat()
        val rawGy = sample.gyroYDps.toFloat()
        val rawGz = sample.gyroZDps.toFloat()

        if (!rawAx.isFinite() || !rawAy.isFinite() || !rawAz.isFinite() ||
            !rawGx.isFinite() || !rawGy.isFinite() || !rawGz.isFinite()
        ) {
            rejectUnsafeSample(events, MeasurementEligibility.SENSOR_FAULT, "Non-finite IMU sample")
            return events
        }
        if (sample.quality.imuError || sample.quality.calibrating) {
            rejectUnsafeSample(
                events,
                MeasurementEligibility.SENSOR_FAULT,
                if (sample.quality.imuError) "IMU sensor error flag" else "Firmware calibration in progress",
            )
            return events
        }
        if (sample.quality.conservativeTransition && !config.allowRawModeSamples) {
            rejectUnsafeSample(events, MeasurementEligibility.SENSOR_FAULT, "Conservative mode-transition sample rejected")
            return events
        }
        if (!config.allowRawModeSamples && sample.quality.rawMode) {
            rejectUnsafeSample(events, MeasurementEligibility.RAW_UNCOMPENSATED, "Uncompensated raw mode sample")
            return events
        }
        if (config.requireGyroCalibratedForCounting && (!sample.quality.gyroCalApplied || !calibration.isGyroCalibrated)) {
            rejectUnsafeSample(events, MeasurementEligibility.CALIBRATION_REQUIRED, "Gyroscope calibration required")
            return events
        }

        // 3. Timestamp monotonicity and unsafe gap guard
        val prevTs = lastTimestampUs
        val dtSec: Float
        if (prevTs != null) {
            val deltaUs = sample.unwrappedTimestampUs - prevTs
            if (deltaUs <= 0L) {
                rejectedSamples++
                measurementEligibility = MeasurementEligibility.INVALID_TIMESTAMP
                lastRejectionReason = "Non-monotonic timestamp deltaUs=$deltaUs"
                if (invalidateActiveStrategyAttempt()) {
                    events.add(MeasurementEngineEvent.AttemptRejected("Invalid timestamp", null))
                }
                publishSnapshot()
                return events
            }
            if (deltaUs > config.maxSampleGapUs) {
                if (invalidateActiveStrategyAttempt()) {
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

        // 4. Calibration application in sensor frame (NEVER double-subtract gyro bias!)
        val sAx = (rawAx - calibration.accelOffsetXMps2) * calibration.accelScaleX
        val sAy = (rawAy - calibration.accelOffsetYMps2) * calibration.accelScaleY
        val sAz = (rawAz - calibration.accelOffsetZMps2) * calibration.accelScaleZ

        val applyAndroidGyroBias = !sample.quality.gyroCalApplied && calibration.isGyroCalibrated
        val sGx = if (applyAndroidGyroBias) rawGx - calibration.gyroBiasXDps else rawGx
        val sGy = if (applyAndroidGyroBias) rawGy - calibration.gyroBiasYDps else rawGy
        val sGz = if (applyAndroidGyroBias) rawGz - calibration.gyroBiasZDps else rawGz

        // 5. Saturation gate BEFORE Butterworth LPF / fusion so saturated spikes never leak into state
        val isSaturatedInput = sample.quality.saturated ||
            abs(sAx) > config.accelSaturationMps2 ||
            abs(sAy) > config.accelSaturationMps2 ||
            abs(sAz) > config.accelSaturationMps2 ||
            abs(sGx) > config.gyroSaturationDps ||
            abs(sGy) > config.gyroSaturationDps ||
            abs(sGz) > config.gyroSaturationDps
        if (isSaturatedInput) {
            rejectUnsafeSample(events, MeasurementEligibility.SATURATED, "Sensor saturation exceeded")
            return events
        }

        // 6. Mounting / placement coordinate transform (sensor frame -> exercise anatomical frame)
        val (cAx, cAy, cAz) = config.coordinateTransform.transformAccel(sAx, sAy, sAz)
        val (cGx, cGy, cGz) = config.coordinateTransform.transformGyro(sGx, sGy, sGz)

        // 7. Butterworth LPF (causal 2nd-order)
        in6[0] = cAx; in6[1] = cAy; in6[2] = cAz
        in6[3] = cGx; in6[4] = cGy; in6[5] = cGz
        lpf.step(in6, out6)

        val axF = out6[0]; val ayF = out6[1]; val azF = out6[2]
        val gxF = out6[3]; val gyF = out6[4]; val gzF = out6[5]

        // 8. Activity Detection
        val isActive = activityDetector.step(axF, ayF, azF, gxF, gyF, gzF)
        val strategy = config.exerciseProfile.strategyType

        val quality = if (warmupRemaining > 0) {
            warmupRemaining--
            MeasurementQuality.WARMUP
        } else {
            MeasurementQuality.VALID
        }

        if (strategy == MotionTrackingStrategyType.V1_H3_REFERENCE) {
            // Exact H3 C++ parity path
            fusion.step(axF, ayF, azF, gxF, gyF, gzF, dtSec)
            val relRoll = if (config.coordinateTransform.applyReferenceZeroing) {
                AdaptiveComplementaryFilter.wrapAngle180(fusion.rollDeg - config.coordinateTransform.referenceRollDeg)
            } else {
                fusion.rollDeg
            }
            val relPitch = if (config.coordinateTransform.applyReferenceZeroing) {
                AdaptiveComplementaryFilter.wrapAngle180(fusion.pitchDeg - config.coordinateTransform.referencePitchDeg)
            } else {
                fusion.pitchDeg
            }
            val selectedSignal = when (config.exerciseProfile.signalType) {
                MotionAxisSignal.PITCH_DEG -> relPitch
                MotionAxisSignal.ROLL_DEG -> relRoll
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
            measurementEligibility = resolveBaseEligibility()
            lastRejectionReason = null

            if (quality == MeasurementQuality.VALID &&
                config.exerciseProfile.isRepetitivelyTrackable &&
                !config.exerciseProfile.isIsometric
            ) {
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
                    lastRejectionReason = stepOut.rejectionReason
                    events.add(
                        MeasurementEngineEvent.AttemptRejected(
                            reason = stepOut.rejectionReason ?: "Incomplete or invalid attempt",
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
                        windowId = windowId,
                        profileId = config.exerciseProfile.profileId,
                        profileVersion = config.exerciseProfile.profileVersion,
                        calibrationRevision = calibration.calibrationRevision,
                        timestampUs = sample.unwrappedTimestampUs,
                        connectionGeneration = connectionGeneration,
                        streamEpoch = streamEpoch,
                        strategyType = MotionTrackingStrategyType.V1_H3_REFERENCE,
                        algorithmVersion = config.exerciseProfile.algorithmVersion,
                        metricDefinition = config.exerciseProfile.metricDefinition,
                    )
                    latestRep = measurement
                    events.add(MeasurementEngineEvent.RepCompleted(measurement))
                }
            }
        } else {
            // V2 Quaternion & Multi-Strategy Path
            val quatOut = quaternionFilter.step(dtSec, axF, ayF, azF, gxF, gyF, gzF)
            val gyroMag = sqrt(gxF * gxF + gyF * gyF + gzF * gzF)

            var stepResult: StrategyStepResult? = null
            if (quality == MeasurementQuality.VALID &&
                config.exerciseProfile.isRepetitivelyTrackable &&
                !config.exerciseProfile.isIsometric
            ) {
                stepResult = when (strategy) {
                    MotionTrackingStrategyType.ANGULAR_QUATERNION -> angularTracker.step(
                        timestampUs = sample.unwrappedTimestampUs,
                        dtSec = dtSec,
                        quatOut = quatOut,
                        gyroMagDps = gyroMag,
                        isActive = isActive,
                        origin = sample.origin,
                        windowId = windowId,
                        calibrationRevision = calibration.calibrationRevision,
                        connectionGeneration = connectionGeneration,
                        streamEpoch = streamEpoch,
                    )
                    MotionTrackingStrategyType.LINEAR_CYCLE -> linearTracker.step(
                        timestampUs = sample.unwrappedTimestampUs,
                        dtSec = dtSec,
                        quatOut = quatOut,
                        gyroMagDps = gyroMag,
                        origin = sample.origin,
                        windowId = windowId,
                        calibrationRevision = calibration.calibrationRevision,
                        connectionGeneration = connectionGeneration,
                        streamEpoch = streamEpoch,
                    )
                    MotionTrackingStrategyType.COMPOUND_PRESS_PULL -> compoundTracker.step(
                        timestampUs = sample.unwrappedTimestampUs,
                        dtSec = dtSec,
                        quatOut = quatOut,
                        gyroMagDps = gyroMag,
                        isActive = isActive,
                        origin = sample.origin,
                        windowId = windowId,
                        calibrationRevision = calibration.calibrationRevision,
                        connectionGeneration = connectionGeneration,
                        streamEpoch = streamEpoch,
                    )
                    MotionTrackingStrategyType.V1_H3_REFERENCE -> null
                }
                lastStrategyStep = stepResult

                if (stepResult?.rejectedReason != null) {
                    lastRejectionReason = stepResult.rejectedReason
                    events.add(
                        MeasurementEngineEvent.AttemptRejected(
                            reason = stepResult.rejectedReason,
                            romDeg = stepResult.rejectedRomDeg,
                        ),
                    )
                }
                stepResult?.completedRep?.let { rep ->
                    latestRep = rep
                    events.add(MeasurementEngineEvent.RepCompleted(rep))
                }
            }

            val selectedSignal = stepResult?.selectedSignal ?: when (strategy) {
                MotionTrackingStrategyType.LINEAR_CYCLE -> quatOut.linearAccelNormMps2
                else -> quatOut.geodesicAngleDeg
            }

            val motionSample = MotionSample(
                timestampUs = sample.unwrappedTimestampUs,
                axFilt = axF,
                ayFilt = ayF,
                azFilt = azF,
                gxFilt = gxF,
                gyFilt = gyF,
                gzFilt = gzF,
                rollDeg = quatOut.signedAxisAngleDeg(1f, 0f, 0f),
                pitchDeg = quatOut.signedAxisAngleDeg(0f, 1f, 0f),
                adaptiveAlpha = 1f - quatOut.accelConfidence,
                accelConfidence = quatOut.accelConfidence,
                isActive = isActive,
                selectedSignal = selectedSignal,
                quality = quality,
            )
            latestSample = motionSample
            processedSamples++
            measurementEligibility = resolveBaseEligibility()
            if (stepResult?.rejectedReason == null) {
                lastRejectionReason = null
            }
        }

        publishSnapshot()
        return events
    }

    private fun rejectUnsafeSample(
        events: MutableList<MeasurementEngineEvent>,
        eligibility: MeasurementEligibility,
        reason: String,
    ) {
        rejectedSamples++
        measurementEligibility = eligibility
        lastRejectionReason = reason
        if (invalidateActiveStrategyAttempt()) {
            events.add(MeasurementEngineEvent.AttemptRejected(reason = reason, romDeg = null))
        }
        resetSignalPipelineOnGap(reason)
        events.add(MeasurementEngineEvent.EngineReset(reason))
        publishSnapshot()
    }

    private fun resolveBaseEligibility(): MeasurementEligibility {
        if (!isWindowActive) return MeasurementEligibility.WINDOW_INACTIVE
        if (!config.exerciseProfile.isRepetitivelyTrackable || config.exerciseProfile.isIsometric) {
            return MeasurementEligibility.UNSUPPORTED_EXERCISE
        }
        return MeasurementEligibility.ELIGIBLE
    }

    private fun invalidateActiveStrategyAttempt(): Boolean {
        lastStrategyStep = null
        return when (config.exerciseProfile.strategyType) {
            MotionTrackingStrategyType.V1_H3_REFERENCE -> fsm.invalidateActiveAttempt()
            MotionTrackingStrategyType.ANGULAR_QUATERNION -> angularTracker.invalidateActiveAttempt()
            MotionTrackingStrategyType.LINEAR_CYCLE -> linearTracker.invalidateActiveAttempt()
            MotionTrackingStrategyType.COMPOUND_PRESS_PULL -> compoundTracker.invalidateActiveAttempt()
        }
    }

    private fun resetQuaternionAndTrackers(clearCounters: Boolean) {
        quaternionFilter.reset()
        if (config.coordinateTransform.applyReferenceZeroing) {
            quaternionFilter.initializeFromRollPitchDeg(
                rollDeg = config.coordinateTransform.referenceRollDeg,
                pitchDeg = config.coordinateTransform.referencePitchDeg,
                captureAsReference = true,
            )
        }
        angularTracker.reset(clearCounters)
        linearTracker.reset(clearCounters)
        compoundTracker.reset(clearCounters)
    }

    private fun resetSignalPipelineOnGap(reason: String) {
        lpf.reset()
        fusion.reset()
        activityDetector.reset()
        peakDetector.reset()
        resetQuaternionAndTrackers(clearCounters = false)
        lastTimestampUs = null
        warmupRemaining = config.warmupSamples
        discontinuityResets++
        lastResetReason = reason
    }

    private fun publishSnapshot() {
        val strategy = config.exerciseProfile.strategyType
        val completedReps: Int
        val fullReps: Int
        val partialReps: Int
        val incompleteAttempts: Int
        val phase: RepFsmPhase
        val invertedDetected: Boolean
        when (strategy) {
            MotionTrackingStrategyType.V1_H3_REFERENCE -> {
                completedReps = fsm.repCount
                fullReps = fsm.fullCount
                partialReps = fsm.partialCount
                incompleteAttempts = fsm.incompleteCount
                phase = fsm.phase
                invertedDetected = false
            }
            MotionTrackingStrategyType.ANGULAR_QUATERNION -> {
                completedReps = angularTracker.completedReps
                fullReps = angularTracker.fullReps
                partialReps = angularTracker.partialReps
                incompleteAttempts = angularTracker.incompleteAttempts
                phase = lastStrategyStep?.fsmPhase ?: RepFsmPhase.START
                invertedDetected = angularTracker.invertedMotionDetected
            }
            MotionTrackingStrategyType.LINEAR_CYCLE -> {
                completedReps = linearTracker.completedReps
                fullReps = linearTracker.fullReps
                partialReps = linearTracker.partialReps
                incompleteAttempts = linearTracker.incompleteAttempts
                phase = lastStrategyStep?.fsmPhase ?: RepFsmPhase.START
                invertedDetected = false
            }
            MotionTrackingStrategyType.COMPOUND_PRESS_PULL -> {
                completedReps = compoundTracker.completedReps
                fullReps = compoundTracker.fullReps
                partialReps = compoundTracker.partialReps
                incompleteAttempts = compoundTracker.incompleteAttempts
                phase = lastStrategyStep?.fsmPhase ?: RepFsmPhase.START
                invertedDetected = compoundTracker.invertedMotionDetected
            }
        }
        _snapshot.value = MotionEngineSnapshot(
            isWindowActive = isWindowActive,
            windowId = windowId,
            connectionGeneration = connectionGeneration,
            streamEpoch = streamEpoch,
            profileId = config.exerciseProfile.profileId,
            profileVersion = config.exerciseProfile.profileVersion,
            configRevision = config.configRevision,
            calibrationRevision = calibration.calibrationRevision,
            fsmPhase = phase,
            measurementEligibility = measurementEligibility,
            lastRejectionReason = lastRejectionReason,
            completedReps = completedReps,
            fullReps = fullReps,
            partialReps = partialReps,
            incompleteAttempts = incompleteAttempts,
            onlinePeaks = peakDetector.count,
            processedSamples = processedSamples,
            rejectedSamples = rejectedSamples,
            discontinuityResets = discontinuityResets,
            latestSample = latestSample,
            latestRep = latestRep,
            lastResetReason = lastResetReason,
            invertedMotionDetected = invertedDetected,
            currentCycleMaxDeg = lastStrategyStep?.currentCycleMaxDeg ?: 0f,
            strategyType = strategy,
            signalLabel = config.exerciseProfile.signalLabel,
            signalUnitLabel = config.exerciseProfile.signalUnitLabel,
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
