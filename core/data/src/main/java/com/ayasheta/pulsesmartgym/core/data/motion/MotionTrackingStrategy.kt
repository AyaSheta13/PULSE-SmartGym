package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionFamily
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.MotionAlgorithmVersion
import com.ayasheta.pulsesmartgym.core.model.motion.MotionTrackingStrategyType
import com.ayasheta.pulsesmartgym.core.model.motion.RepFsmPhase
import com.ayasheta.pulsesmartgym.core.model.motion.RepetitionMeasurement
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Result of stepping a V2 motion strategy on one filtered IMU sample.
 */
internal data class StrategyStepResult(
    val selectedSignal: Float,
    val fsmPhase: RepFsmPhase,
    val currentCycleMaxDeg: Float,
    val invertedMotionDetected: Boolean,
    val completedRep: RepetitionMeasurement? = null,
    val rejectedReason: String? = null,
    val rejectedRomDeg: Double? = null,
)

private fun expectedPlaneAxis(profile: ExerciseMotionProfile): Triple<Float, Float, Float> =
    when (profile.motionFamily) {
        ExerciseMotionFamily.SHOULDER_RAISE -> Triple(1f, 0f, 0f)
        else -> Triple(0f, 1f, 0f)
    }

private fun ensureHemisphereContinuity(
    qRel: QuaternionOrientationFilter.Quaternion,
    prevQRel: QuaternionOrientationFilter.Quaternion?,
): QuaternionOrientationFilter.Quaternion {
    if (prevQRel == null) return qRel
    val dot = qRel.w * prevQRel.w + qRel.x * prevQRel.x + qRel.y * prevQRel.y + qRel.z * prevQRel.z
    return if (dot < 0f) {
        QuaternionOrientationFilter.Quaternion(-qRel.w, -qRel.x, -qRel.y, -qRel.z)
    } else {
        qRel
    }
}

private fun signedAngleFromQuat(
    qRel: QuaternionOrientationFilter.Quaternion,
    ux: Float,
    uy: Float,
    uz: Float,
): Float {
    val dot = qRel.x * ux + qRel.y * uy + qRel.z * uz
    return (2f * kotlin.math.atan2(dot, qRel.w)) * (180.0 / Math.PI).toFloat()
}

private fun computeWholeRepConfidence(
    meanPlaneRatio: Float,
    meanAccelConf: Float,
    returnResidualDeg: Float,
    returnThreshDeg: Float,
    romDeg: Float?,
    targetRomIdealDeg: Float,
    durationSec: Float,
    minDurationSec: Float,
    maxDurationSec: Float,
): Float {
    val planeScore = ((meanPlaneRatio - 0.35f) / 0.65f).coerceIn(0.3f, 1.0f)
    val sensorScore = meanAccelConf.coerceIn(0.3f, 1.0f)
    val returnScore = (1f - (abs(returnResidualDeg) / returnThreshDeg.coerceAtLeast(5f)) * 0.4f).coerceIn(0.4f, 1.0f)
    val romScore = if (romDeg != null && targetRomIdealDeg > 0f) {
        (romDeg / targetRomIdealDeg).coerceIn(0.45f, 1.0f)
    } else {
        0.85f
    }
    val durOk = if (durationSec in minDurationSec..maxDurationSec) 1.0f else 0.5f
    return (
        0.30f * planeScore +
            0.20f * sensorScore +
            0.20f * returnScore +
            0.15f * romScore +
            0.15f * durOk
        ).coerceIn(0.30f, 0.99f)
}

/**
 * V2 Angular Quaternion Strategy (V05-V07):
 * - Validates motion against the exercise's expected anatomical plane, rejecting orthogonal
 *   twist/wrong-axis movements instead of accepting raw unsigned geodesic excursion.
 * - Maintains quaternion hemisphere continuity to prevent wrapping/sign jumps.
 * - Computes multi-factor whole-repetition confidence.
 */
internal class AngularQuaternionTracker(
    private val profile: ExerciseMotionProfile,
) {
    private val angularFsm = StreamingRepetitionFsm(
        profile = profile.copy(
            directionUp = if (profile.allowAutoPolarity) true else profile.directionUp,
        ),
    )

    var completedReps: Int = 0
        private set
    var fullReps: Int = 0
        private set
    var partialReps: Int = 0
        private set
    val incompleteAttempts: Int
        get() = angularFsm.incompleteCount
    var invertedMotionDetected: Boolean = false
        private set

    private var prevQRel: QuaternionOrientationFilter.Quaternion? = null
    private var currentCycleMax = 0f
    private var planeRatioSum = 0f
    private var planeSampleCount = 0
    private var accelConfSum = 0f
    private var accelConfCount = 0

    fun reset(clearCounters: Boolean) {
        if (clearCounters) {
            angularFsm.reset()
            completedReps = 0
            fullReps = 0
            partialReps = 0
        } else {
            angularFsm.invalidateActiveAttempt()
        }
        prevQRel = null
        currentCycleMax = 0f
        planeRatioSum = 0f
        planeSampleCount = 0
        accelConfSum = 0f
        accelConfCount = 0
        invertedMotionDetected = false
    }

    fun invalidateActiveAttempt(): Boolean {
        currentCycleMax = 0f
        planeRatioSum = 0f
        planeSampleCount = 0
        accelConfSum = 0f
        accelConfCount = 0
        return angularFsm.invalidateActiveAttempt()
    }

    fun step(
        timestampUs: Long,
        dtSec: Float,
        quatOut: QuaternionOrientationFilter.Output,
        gyroMagDps: Float,
        isActive: Boolean,
        origin: HardwareDataOrigin,
        windowId: String,
        calibrationRevision: Long,
        connectionGeneration: Long,
        streamEpoch: Long,
    ): StrategyStepResult {
        val timestampSec = timestampUs / 1_000_000.0
        val qContinuous = ensureHemisphereContinuity(quatOut.relativeQuaternion, prevQRel)
        prevQRel = qContinuous

        val (ux, uy, uz) = expectedPlaneAxis(profile)
        val signedAxisDeg = signedAngleFromQuat(qContinuous, ux, uy, uz)
        val geodesicDeg = quatOut.geodesicAngleDeg.coerceAtLeast(0f)

        val expectedPositive = profile.directionUp
        if (expectedPositive && signedAxisDeg < -profile.enterExcursionDeg) {
            invertedMotionDetected = true
        } else if (!expectedPositive && signedAxisDeg > profile.enterExcursionDeg) {
            invertedMotionDetected = true
        } else if (abs(signedAxisDeg) < profile.enterExcursionDeg * 0.5f) {
            invertedMotionDetected = false
        }

        // Plane consistency: fraction of total 3D rotation occurring on the expected exercise plane
        val planeRatio = if (geodesicDeg >= profile.enterExcursionDeg * 0.5f) {
            (abs(signedAxisDeg) / geodesicDeg.coerceAtLeast(1f)).coerceIn(0f, 1f)
        } else {
            1f
        }

        // Only project excursion along the valid exercise plane so pure twisting/wrong-axis motion is rejected
        val signal = if (profile.allowAutoPolarity) {
            if (geodesicDeg >= profile.enterExcursionDeg && planeRatio < 0.45f) {
                abs(signedAxisDeg)
            } else {
                max(abs(signedAxisDeg), geodesicDeg * planeRatio)
            }
        } else {
            signedAxisDeg
        }

        if (angularFsm.phase != RepFsmPhase.START || abs(signal) >= profile.enterExcursionDeg * 0.5f) {
            currentCycleMax = max(currentCycleMax, abs(signal))
            if (geodesicDeg >= profile.enterExcursionDeg * 0.6f) {
                planeRatioSum += planeRatio
                planeSampleCount++
            }
            accelConfSum += quatOut.accelConfidence
            accelConfCount++
        } else {
            planeRatioSum = 0f
            planeSampleCount = 0
            accelConfSum = 0f
            accelConfCount = 0
        }

        val stepOut = angularFsm.step(
            timestampSec = timestampSec,
            signal = signal,
            gyroMagDps = gyroMagDps,
            dynAccelMps2 = quatOut.linearAccelNormMps2,
            isActive = isActive,
        )

        var rejectedReason: String? = if (stepOut.rejectedIncomplete) stepOut.rejectionReason else null
        var rejectedRomDeg: Double? = if (stepOut.rejectedIncomplete) stepOut.romDeg.toDouble() else null
        if (stepOut.rejectedIncomplete) {
            currentCycleMax = 0f
            planeRatioSum = 0f
            planeSampleCount = 0
            accelConfSum = 0f
            accelConfCount = 0
        }

        val completed = if (stepOut.completed) {
            val meanPlane = if (planeSampleCount > 0) planeRatioSum / planeSampleCount else 1f
            val meanAccelConf = if (accelConfCount > 0) accelConfSum / accelConfCount else quatOut.accelConfidence
            val durationSec = stepOut.totalDurationSec
            currentCycleMax = 0f
            planeRatioSum = 0f
            planeSampleCount = 0
            accelConfSum = 0f
            accelConfCount = 0

            if (meanPlane < 0.55f) {
                rejectedReason = "Off-plane movement / sensor twist (plane=${(meanPlane * 100).roundToInt()}%)"
                rejectedRomDeg = stepOut.romDeg.toDouble()
                null
            } else {
                completedReps++
                if (stepOut.classification == RepClassification.FULL) fullReps++ else partialReps++
                val confidence = computeWholeRepConfidence(
                    meanPlaneRatio = meanPlane,
                    meanAccelConf = meanAccelConf,
                    returnResidualDeg = signal,
                    returnThreshDeg = profile.returnExcursionDeg,
                    romDeg = stepOut.romDeg,
                    targetRomIdealDeg = profile.targetRomIdealDeg,
                    durationSec = durationSec,
                    minDurationSec = profile.minRepDurationSec,
                    maxDurationSec = profile.maxRepDurationSec,
                )
                RepetitionMeasurement(
                    repNumber = stepOut.repNumber,
                    classification = stepOut.classification,
                    romDeg = stepOut.romDeg.toDouble(),
                    totalDurationMs = (durationSec * 1000.0).roundToLong(),
                    concentricDurationMs = (stepOut.concentricSec * 1000.0).roundToLong(),
                    eccentricDurationMs = (stepOut.eccentricSec * 1000.0).roundToLong(),
                    peakGyroDps = stepOut.peakGyroDps.toDouble(),
                    peakDynamicAccelMps2 = stepOut.peakDynamicAccelMps2?.toDouble(),
                    formScore = stepOut.formScore,
                    origin = origin,
                    windowId = windowId,
                    profileId = profile.profileId,
                    profileVersion = profile.profileVersion,
                    calibrationRevision = calibrationRevision,
                    timestampUs = timestampUs,
                    connectionGeneration = connectionGeneration,
                    streamEpoch = streamEpoch,
                    confidence = confidence,
                    strategyType = profile.strategyType,
                    algorithmVersion = profile.algorithmVersion,
                    metricDefinition = profile.metricDefinition,
                )
            }
        } else {
            null
        }

        return StrategyStepResult(
            selectedSignal = signal,
            fsmPhase = angularFsm.phase,
            currentCycleMaxDeg = currentCycleMax,
            invertedMotionDetected = invertedMotionDetected,
            completedRep = completed,
            rejectedReason = rejectedReason,
            rejectedRomDeg = rejectedRomDeg,
        )
    }
}

/**
 * V2 Linear Cycle Strategy (V01, V02, V04):
 * - Locks a stable 3D world-frame movement-axis vector over the initial outbound drive onset
 *   instead of switching X/Y/Z per sample.
 * - Uses timestamp-dependent leaky velocity integration with stationary-only ZUPT (never
 *   zeroing velocity during constant-speed mid-rep motion).
 * - Emits [RepClassification.COMPLETED_UNCLASSIFIED] with `romDeg = null` and `formScore = null`.
 */
internal class LinearCycleTracker(
    private val profile: ExerciseMotionProfile,
) {
    private enum class LinearPhase {
        IDLE,
        OUTBOUND,
        RETURN,
    }

    private var phase = LinearPhase.IDLE
    private var velocity = 0f
    private var axisX = 0f
    private var axisY = 0f
    private var axisZ = 1f
    private var onsetSumX = 0f
    private var onsetSumY = 0f
    private var onsetSumZ = 0f
    private var onsetSamples = 0
    private var cycleStartSec = 0.0
    private var turnaroundSec = 0.0
    private var quietTimeSec = 0.0
    private var peakOutboundAccel = 0f
    private var peakReturnAccel = 0f
    private var peakOutboundVel = 0f
    private var peakReturnVel = 0f
    private var peakGyroDps = 0f
    private var hasReversedVelocity = false
    private var currentMaxSignal = 0f
    private var accelConfSum = 0f
    private var accelConfCount = 0

    var completedReps: Int = 0
        private set
    val fullReps: Int = 0
    val partialReps: Int = 0
    var incompleteAttempts: Int = 0
        private set

    fun reset(clearCounters: Boolean) {
        phase = LinearPhase.IDLE
        velocity = 0f
        axisX = 0f
        axisY = 0f
        axisZ = 1f
        onsetSumX = 0f
        onsetSumY = 0f
        onsetSumZ = 0f
        onsetSamples = 0
        cycleStartSec = 0.0
        turnaroundSec = 0.0
        quietTimeSec = 0.0
        peakOutboundAccel = 0f
        peakReturnAccel = 0f
        peakOutboundVel = 0f
        peakReturnVel = 0f
        peakGyroDps = 0f
        hasReversedVelocity = false
        currentMaxSignal = 0f
        accelConfSum = 0f
        accelConfCount = 0
        if (clearCounters) {
            completedReps = 0
            incompleteAttempts = 0
        }
    }

    fun invalidateActiveAttempt(): Boolean {
        val wasActive = phase != LinearPhase.IDLE
        reset(clearCounters = false)
        return wasActive
    }

    fun step(
        timestampUs: Long,
        dtSec: Float,
        quatOut: QuaternionOrientationFilter.Output,
        gyroMagDps: Float,
        origin: HardwareDataOrigin,
        windowId: String,
        calibrationRevision: Long,
        connectionGeneration: Long,
        streamEpoch: Long,
    ): StrategyStepResult {
        val timestampSec = timestampUs / 1_000_000.0
        val linX = quatOut.worldLinearAccelX
        val linY = quatOut.worldLinearAccelY
        val linZ = quatOut.worldLinearAccelZ
        val linMag = quatOut.linearAccelNormMps2

        // Stationary detection requires BOTH low dynamic acceleration AND low angular rate sustained >= 0.14s
        val isQuasiStatic = linMag < 0.35f && gyroMagDps < 10.0f
        if (isQuasiStatic) {
            quietTimeSec += dtSec
        } else {
            quietTimeSec = 0.0
        }

        val aProj = if (phase == LinearPhase.IDLE) {
            linMag
        } else {
            linX * axisX + linY * axisY + linZ * axisZ
        }

        // Timestamp-dependent leaky velocity integration; ZUPT only when sustained stationary
        if (phase != LinearPhase.IDLE) {
            val decay = exp(-dtSec / 4.5f)
            velocity = velocity * decay + aProj * dtSec
            if (isQuasiStatic && quietTimeSec >= 0.14) {
                velocity = 0f
            }
        }

        var completedRep: RepetitionMeasurement? = null
        var rejectedReason: String? = null

        when (phase) {
            LinearPhase.IDLE -> {
                if (linMag >= profile.linearEnterAccelMps2) {
                    onsetSumX += linX
                    onsetSumY += linY
                    onsetSumZ += linZ
                    onsetSamples++
                    if (onsetSamples >= 3) {
                        val norm = sqrt(onsetSumX * onsetSumX + onsetSumY * onsetSumY + onsetSumZ * onsetSumZ)
                        if (norm > 1e-3f) {
                            axisX = onsetSumX / norm
                            axisY = onsetSumY / norm
                            axisZ = onsetSumZ / norm
                            phase = LinearPhase.OUTBOUND
                            cycleStartSec = timestampSec - (onsetSamples - 1) * dtSec
                            turnaroundSec = timestampSec
                            // Seed initial velocity from the 3 onset samples
                            velocity = (norm / onsetSamples) * (onsetSamples * dtSec)
                            peakOutboundAccel = linMag
                            peakReturnAccel = 0f
                            peakOutboundVel = abs(velocity)
                            peakReturnVel = 0f
                            peakGyroDps = gyroMagDps
                            hasReversedVelocity = false
                            currentMaxSignal = linMag
                            accelConfSum = quatOut.accelConfidence
                            accelConfCount = 1
                        }
                    }
                } else {
                    onsetSumX = 0f
                    onsetSumY = 0f
                    onsetSumZ = 0f
                    onsetSamples = 0
                }
            }

            LinearPhase.OUTBOUND -> {
                val elapsed = timestampSec - cycleStartSec
                currentMaxSignal = max(currentMaxSignal, linMag)
                peakOutboundAccel = max(peakOutboundAccel, linMag)
                peakOutboundVel = max(peakOutboundVel, velocity)
                peakGyroDps = max(peakGyroDps, gyroMagDps)
                accelConfSum += quatOut.accelConfidence
                accelConfCount++

                if (elapsed > profile.maxRepDurationSec) {
                    incompleteAttempts++
                    rejectedReason = "Linear cycle timed out"
                    reset(clearCounters = false)
                } else if (elapsed >= 0.25 && velocity < -profile.linearMinVelocityMps * 0.6f) {
                    phase = LinearPhase.RETURN
                    turnaroundSec = timestampSec
                    hasReversedVelocity = true
                    peakReturnAccel = linMag
                    peakReturnVel = abs(velocity)
                } else if (elapsed >= 0.30 && isQuasiStatic && quietTimeSec >= 0.30) {
                    // One-way motion or insufficient drive without return
                    incompleteAttempts++
                    rejectedReason = "One-way motion or insufficient linear drive"
                    reset(clearCounters = false)
                }
            }

            LinearPhase.RETURN -> {
                val elapsed = timestampSec - cycleStartSec
                currentMaxSignal = max(currentMaxSignal, linMag)
                peakReturnAccel = max(peakReturnAccel, linMag)
                if (velocity < 0f) {
                    peakReturnVel = max(peakReturnVel, abs(velocity))
                }
                peakGyroDps = max(peakGyroDps, gyroMagDps)
                accelConfSum += quatOut.accelConfidence
                accelConfCount++

                val settled = (isQuasiStatic && quietTimeSec >= 0.16) ||
                    (elapsed >= profile.minRepDurationSec && abs(velocity) < profile.linearMinVelocityMps * 0.35f && linMag < 0.6f)

                if (elapsed > profile.maxRepDurationSec) {
                    incompleteAttempts++
                    rejectedReason = "Linear return timed out"
                    reset(clearCounters = false)
                } else if (settled) {
                    val peakDyn = max(peakOutboundAccel, peakReturnAccel)
                    val velRatio = if (peakOutboundVel > 0.05f) {
                        min(peakOutboundVel, peakReturnVel) / max(peakOutboundVel, peakReturnVel)
                    } else {
                        0f
                    }
                    if (elapsed >= profile.minRepDurationSec &&
                        hasReversedVelocity &&
                        peakDyn >= profile.linearPeakAccelMps2 &&
                        velRatio >= 0.30f
                    ) {
                        completedReps++
                        val phase1Ms = ((turnaroundSec - cycleStartSec) * 1000.0).roundToLong().coerceAtLeast(100L)
                        val phase2Ms = ((timestampSec - turnaroundSec) * 1000.0).roundToLong().coerceAtLeast(100L)
                        val totalMs = (elapsed * 1000.0).roundToLong()
                        val concMs = if (profile.outboundIsConcentric) phase1Ms else phase2Ms
                        val eccMs = if (profile.outboundIsConcentric) phase2Ms else phase1Ms
                        val meanAccelConf = if (accelConfCount > 0) accelConfSum / accelConfCount else quatOut.accelConfidence
                        val conf = (0.40f * velRatio.coerceIn(0.3f, 1f) +
                            0.35f * (peakDyn / profile.linearPeakAccelMps2).coerceIn(0.5f, 1f) +
                            0.25f * meanAccelConf).coerceIn(0.35f, 0.98f)

                        completedRep = RepetitionMeasurement(
                            repNumber = completedReps,
                            classification = RepClassification.COMPLETED_UNCLASSIFIED,
                            romDeg = null,
                            totalDurationMs = totalMs,
                            concentricDurationMs = concMs,
                            eccentricDurationMs = eccMs,
                            peakGyroDps = peakGyroDps.toDouble(),
                            peakDynamicAccelMps2 = peakDyn.toDouble(),
                            formScore = null,
                            origin = origin,
                            windowId = windowId,
                            profileId = profile.profileId,
                            profileVersion = profile.profileVersion,
                            calibrationRevision = calibrationRevision,
                            timestampUs = timestampUs,
                            connectionGeneration = connectionGeneration,
                            streamEpoch = streamEpoch,
                            confidence = conf,
                            strategyType = MotionTrackingStrategyType.LINEAR_CYCLE,
                            algorithmVersion = MotionAlgorithmVersion.V2_LINEAR_CYCLE,
                            metricDefinition = "LINEAR_CYCLE_QUAT_WORLD_ACCEL_MPS2",
                        )
                    } else {
                        incompleteAttempts++
                        rejectedReason = "Incomplete or oscillatory linear cycle"
                    }
                    reset(clearCounters = false)
                }
            }
        }

        val fsmPhase = when (phase) {
            LinearPhase.IDLE -> RepFsmPhase.START
            LinearPhase.OUTBOUND -> RepFsmPhase.PHASE_1
            LinearPhase.RETURN -> RepFsmPhase.PHASE_2
        }

        return StrategyStepResult(
            selectedSignal = if (phase == LinearPhase.IDLE) linMag else abs(aProj),
            fsmPhase = fsmPhase,
            currentCycleMaxDeg = currentMaxSignal,
            invertedMotionDetected = false,
            completedRep = completedRep,
            rejectedReason = rejectedReason,
            rejectedRomDeg = null,
        )
    }
}

/**
 * V2 Compound Press / Pull Strategy (V03):
 * Combines relative quaternion orientation, movement-plane consistency, angular velocity,
 * and gravity-compensated world-frame linear acceleration during active segmentation.
 * - Resets pre-rep acceleration at rep onset so unrelated prior motion never contaminates measurements.
 * - Supports slow controlled repetitions without imposing a harsh linear-acceleration gate.
 */
internal class CompoundPressPullTracker(
    private val profile: ExerciseMotionProfile,
) {
    private val angularFsm = StreamingRepetitionFsm(
        profile = profile.copy(directionUp = true),
    )

    var completedReps: Int = 0
        private set
    var fullReps: Int = 0
        private set
    var partialReps: Int = 0
        private set
    val incompleteAttempts: Int
        get() = angularFsm.incompleteCount
    var invertedMotionDetected: Boolean = false
        private set

    private var prevQRel: QuaternionOrientationFilter.Quaternion? = null
    private var prevPhase = RepFsmPhase.START
    private var currentCycleMax = 0f
    private var peakLinearAccelInRep = 0f
    private var planeRatioSum = 0f
    private var planeSampleCount = 0
    private var accelConfSum = 0f
    private var accelConfCount = 0

    fun reset(clearCounters: Boolean) {
        if (clearCounters) {
            angularFsm.reset()
            completedReps = 0
            fullReps = 0
            partialReps = 0
        } else {
            angularFsm.invalidateActiveAttempt()
        }
        prevQRel = null
        prevPhase = RepFsmPhase.START
        currentCycleMax = 0f
        peakLinearAccelInRep = 0f
        planeRatioSum = 0f
        planeSampleCount = 0
        accelConfSum = 0f
        accelConfCount = 0
        invertedMotionDetected = false
    }

    fun invalidateActiveAttempt(): Boolean {
        prevPhase = RepFsmPhase.START
        currentCycleMax = 0f
        peakLinearAccelInRep = 0f
        planeRatioSum = 0f
        planeSampleCount = 0
        accelConfSum = 0f
        accelConfCount = 0
        return angularFsm.invalidateActiveAttempt()
    }

    fun step(
        timestampUs: Long,
        dtSec: Float,
        quatOut: QuaternionOrientationFilter.Output,
        gyroMagDps: Float,
        isActive: Boolean,
        origin: HardwareDataOrigin,
        windowId: String,
        calibrationRevision: Long,
        connectionGeneration: Long,
        streamEpoch: Long,
    ): StrategyStepResult {
        val timestampSec = timestampUs / 1_000_000.0
        val qContinuous = ensureHemisphereContinuity(quatOut.relativeQuaternion, prevQRel)
        prevQRel = qContinuous

        val (ux, uy, uz) = expectedPlaneAxis(profile)
        val signedAxisDeg = signedAngleFromQuat(qContinuous, ux, uy, uz)
        val geodesicDeg = quatOut.geodesicAngleDeg.coerceAtLeast(0f)

        val expectedPositive = profile.directionUp
        if (expectedPositive && signedAxisDeg < -profile.enterExcursionDeg) {
            invertedMotionDetected = true
        } else if (!expectedPositive && signedAxisDeg > profile.enterExcursionDeg) {
            invertedMotionDetected = true
        } else if (abs(signedAxisDeg) < profile.enterExcursionDeg * 0.5f) {
            invertedMotionDetected = false
        }

        val planeRatio = if (geodesicDeg >= profile.enterExcursionDeg * 0.5f) {
            (abs(signedAxisDeg) / geodesicDeg.coerceAtLeast(1f)).coerceIn(0f, 1f)
        } else {
            1f
        }
        val signal = max(abs(signedAxisDeg), geodesicDeg * planeRatio)

        // Multi-signal activity evidence: either angular rate OR world-frame linear drive
        val compoundActive = isActive ||
            gyroMagDps >= profile.minStartRateDps ||
            quatOut.linearAccelNormMps2 >= 0.45f

        val stepOut = angularFsm.step(
            timestampSec = timestampSec,
            signal = signal,
            gyroMagDps = gyroMagDps,
            dynAccelMps2 = quatOut.linearAccelNormMps2,
            isActive = compoundActive,
        )

        // Reset rep-local peak linear accel strictly when transitioning out of START
        if (prevPhase == RepFsmPhase.START && angularFsm.phase != RepFsmPhase.START) {
            peakLinearAccelInRep = quatOut.linearAccelNormMps2
            currentCycleMax = abs(signal)
            planeRatioSum = planeRatio
            planeSampleCount = 1
            accelConfSum = quatOut.accelConfidence
            accelConfCount = 1
        } else if (angularFsm.phase != RepFsmPhase.START) {
            peakLinearAccelInRep = max(peakLinearAccelInRep, quatOut.linearAccelNormMps2)
            currentCycleMax = max(currentCycleMax, abs(signal))
            if (geodesicDeg >= profile.enterExcursionDeg * 0.6f) {
                planeRatioSum += planeRatio
                planeSampleCount++
            }
            accelConfSum += quatOut.accelConfidence
            accelConfCount++
        }
        prevPhase = angularFsm.phase

        var rejectedReason: String? = if (stepOut.rejectedIncomplete) stepOut.rejectionReason else null
        var rejectedRomDeg: Double? = if (stepOut.rejectedIncomplete) stepOut.romDeg.toDouble() else null
        if (stepOut.rejectedIncomplete) {
            peakLinearAccelInRep = 0f
            currentCycleMax = 0f
            planeRatioSum = 0f
            planeSampleCount = 0
            accelConfSum = 0f
            accelConfCount = 0
        }

        val completed = if (stepOut.completed) {
            val meanPlane = if (planeSampleCount > 0) planeRatioSum / planeSampleCount else 1f
            val meanAccelConf = if (accelConfCount > 0) accelConfSum / accelConfCount else quatOut.accelConfidence
            val peakLin = max(stepOut.peakDynamicAccelMps2 ?: 0f, peakLinearAccelInRep)
            peakLinearAccelInRep = 0f
            currentCycleMax = 0f
            planeRatioSum = 0f
            planeSampleCount = 0
            accelConfSum = 0f
            accelConfCount = 0

            if (meanPlane < 0.50f) {
                rejectedReason = "Off-plane press/pull movement (plane=${(meanPlane * 100).roundToInt()}%)"
                rejectedRomDeg = stepOut.romDeg.toDouble()
                null
            } else {
                completedReps++
                if (stepOut.classification == RepClassification.FULL) fullReps++ else partialReps++
                val confidence = computeWholeRepConfidence(
                    meanPlaneRatio = meanPlane,
                    meanAccelConf = meanAccelConf,
                    returnResidualDeg = signal,
                    returnThreshDeg = profile.returnExcursionDeg,
                    romDeg = stepOut.romDeg,
                    targetRomIdealDeg = profile.targetRomIdealDeg,
                    durationSec = stepOut.totalDurationSec,
                    minDurationSec = profile.minRepDurationSec,
                    maxDurationSec = profile.maxRepDurationSec,
                )
                RepetitionMeasurement(
                    repNumber = stepOut.repNumber,
                    classification = stepOut.classification,
                    romDeg = stepOut.romDeg.toDouble(),
                    totalDurationMs = (stepOut.totalDurationSec * 1000.0).roundToLong(),
                    concentricDurationMs = (stepOut.concentricSec * 1000.0).roundToLong(),
                    eccentricDurationMs = (stepOut.eccentricSec * 1000.0).roundToLong(),
                    peakGyroDps = stepOut.peakGyroDps.toDouble(),
                    peakDynamicAccelMps2 = peakLin.toDouble(),
                    formScore = stepOut.formScore,
                    origin = origin,
                    windowId = windowId,
                    profileId = profile.profileId,
                    profileVersion = profile.profileVersion,
                    calibrationRevision = calibrationRevision,
                    timestampUs = timestampUs,
                    connectionGeneration = connectionGeneration,
                    streamEpoch = streamEpoch,
                    confidence = confidence,
                    strategyType = MotionTrackingStrategyType.COMPOUND_PRESS_PULL,
                    algorithmVersion = MotionAlgorithmVersion.V2_COMPOUND_MULTI_SIGNAL,
                    metricDefinition = "COMPOUND_QUAT_LINEAR_EXCURSION_DEG",
                )
            }
        } else {
            null
        }

        return StrategyStepResult(
            selectedSignal = signal,
            fsmPhase = angularFsm.phase,
            currentCycleMaxDeg = currentCycleMax,
            invertedMotionDetected = invertedMotionDetected,
            completedRep = completed,
            rejectedReason = rejectedReason,
            rejectedRomDeg = rejectedRomDeg,
        )
    }
}
