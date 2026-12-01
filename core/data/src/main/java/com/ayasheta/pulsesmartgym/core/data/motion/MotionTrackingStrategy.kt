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
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sign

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

/**
 * V2 Angular Quaternion Strategy:
 * Uses singularity-free 3D quaternion geodesic excursion from q_ref (immune to ±85°/±90° Euler
 * gimbal clamping) while still monitoring signed anatomical-axis rotation for reversed mounting.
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

    private var currentCycleMax = 0f

    fun reset(clearCounters: Boolean) {
        if (clearCounters) {
            angularFsm.reset()
            completedReps = 0
            fullReps = 0
            partialReps = 0
        } else {
            angularFsm.invalidateActiveAttempt()
        }
        currentCycleMax = 0f
        invertedMotionDetected = false
    }

    fun invalidateActiveAttempt(): Boolean {
        currentCycleMax = 0f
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
        val (ux, uy, uz) = when (profile.motionFamily) {
            ExerciseMotionFamily.SHOULDER_RAISE -> Triple(1f, 0f, 0f)
            else -> Triple(0f, 1f, 0f)
        }
        val signedAxisDeg = quatOut.signedAxisAngleDeg(ux, uy, uz)
        val expectedPositive = profile.directionUp
        if (expectedPositive && signedAxisDeg < -profile.enterExcursionDeg) {
            invertedMotionDetected = true
        } else if (!expectedPositive && signedAxisDeg > profile.enterExcursionDeg) {
            invertedMotionDetected = true
        } else if (abs(signedAxisDeg) < profile.enterExcursionDeg * 0.5f) {
            invertedMotionDetected = false
        }

        val signal = if (profile.allowAutoPolarity) quatOut.geodesicAngleDeg else signedAxisDeg
        currentCycleMax = max(currentCycleMax, abs(signal))

        val stepOut = angularFsm.step(
            timestampSec = timestampSec,
            signal = signal,
            gyroMagDps = gyroMagDps,
            dynAccelMps2 = quatOut.linearAccelNormMps2,
            isActive = isActive,
        )

        if (stepOut.rejectedIncomplete) {
            currentCycleMax = 0f
        }

        val completed = if (stepOut.completed) {
            completedReps++
            if (stepOut.classification == RepClassification.FULL) fullReps++ else partialReps++
            currentCycleMax = 0f
            val confidence = (0.7f + 0.3f * quatOut.accelConfidence).coerceIn(0.4f, 1.0f)
            RepetitionMeasurement(
                repNumber = stepOut.repNumber,
                classification = stepOut.classification,
                romDeg = stepOut.romDeg.toDouble(),
                totalDurationMs = (stepOut.totalDurationSec * 1000.0).roundToLong(),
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
        } else {
            null
        }

        return StrategyStepResult(
            selectedSignal = signal,
            fsmPhase = angularFsm.phase,
            currentCycleMaxDeg = currentCycleMax,
            invertedMotionDetected = invertedMotionDetected,
            completedRep = completed,
            rejectedReason = if (stepOut.rejectedIncomplete) stepOut.rejectionReason else null,
            rejectedRomDeg = if (stepOut.rejectedIncomplete) stepOut.romDeg.toDouble() else null,
        )
    }
}

/**
 * V2 Linear Cycle Strategy:
 * Designed for guided machine, cable, or bar-path exercises where angular limb tilt is small
 * or absent (e.g., Lat Pulldown, Cable Row, guided linear travel).
 * Uses world-frame gravity-compensated linear acceleration with zero-velocity updates (ZUPT)
 * to detect outbound drive -> turnaround -> return cycles without fabricating degree ROM.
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
    private var dominantSign = 0f
    private var cycleStartSec = 0.0
    private var turnaroundSec = 0.0
    private var quietTimeSec = 0.0
    private var peakAccelMps2 = 0f
    private var peakVelocityMps = 0f
    private var peakGyroDps = 0f
    private var hasReversedVelocity = false
    private var currentMaxSignal = 0f

    var completedReps: Int = 0
        private set
    var fullReps: Int = 0
        private set
    var partialReps: Int = 0
        private set
    var incompleteAttempts: Int = 0
        private set

    fun reset(clearCounters: Boolean) {
        phase = LinearPhase.IDLE
        velocity = 0f
        dominantSign = 0f
        cycleStartSec = 0.0
        turnaroundSec = 0.0
        quietTimeSec = 0.0
        peakAccelMps2 = 0f
        peakVelocityMps = 0f
        peakGyroDps = 0f
        hasReversedVelocity = false
        currentMaxSignal = 0f
        if (clearCounters) {
            completedReps = 0
            fullReps = 0
            partialReps = 0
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
        // Project world linear accel onto dominant vertical or horizontal drive axis
        val primaryAccel = if (abs(quatOut.worldLinearAccelZ) >= 0.5f * quatOut.linearAccelNormMps2) {
            quatOut.worldLinearAccelZ
        } else {
            // Horizontal cable/row drive: pick larger horizontal component signed by X+Y
            val horiz = if (abs(quatOut.worldLinearAccelX) >= abs(quatOut.worldLinearAccelY)) {
                quatOut.worldLinearAccelX
            } else {
                quatOut.worldLinearAccelY
            }
            horiz
        }

        val linMag = quatOut.linearAccelNormMps2
        val isQuiet = linMag < 0.45f && gyroMagDps < 12f
        if (isQuiet) {
            velocity *= 0.75f
            quietTimeSec += dtSec
        } else {
            quietTimeSec = 0.0
            // Leaky velocity integration to prevent drift
            velocity = (velocity * 0.992f) + primaryAccel * dtSec
        }

        currentMaxSignal = max(currentMaxSignal, linMag)
        var completedRep: RepetitionMeasurement? = null
        var rejectedReason: String? = null

        when (phase) {
            LinearPhase.IDLE -> {
                if (linMag >= profile.linearEnterAccelMps2 && abs(velocity) >= profile.linearMinVelocityMps * 0.6f) {
                    phase = LinearPhase.OUTBOUND
                    dominantSign = if (abs(velocity) > 0.02f) sign(velocity) else sign(primaryAccel).takeIf { it != 0f } ?: 1f
                    cycleStartSec = timestampSec
                    turnaroundSec = timestampSec
                    peakAccelMps2 = linMag
                    peakVelocityMps = abs(velocity)
                    peakGyroDps = gyroMagDps
                    hasReversedVelocity = false
                }
            }

            LinearPhase.OUTBOUND -> {
                val elapsed = timestampSec - cycleStartSec
                peakAccelMps2 = max(peakAccelMps2, linMag)
                peakVelocityMps = max(peakVelocityMps, abs(velocity))
                peakGyroDps = max(peakGyroDps, gyroMagDps)

                if (elapsed > profile.maxRepDurationSec) {
                    incompleteAttempts++
                    rejectedReason = "Linear cycle timed out"
                    reset(clearCounters = false)
                } else if (elapsed >= 0.25 && velocity * dominantSign < -profile.linearMinVelocityMps * 0.5f) {
                    phase = LinearPhase.RETURN
                    turnaroundSec = timestampSec
                    hasReversedVelocity = true
                } else if (elapsed >= 0.25 && isQuiet && quietTimeSec >= 0.30 && peakAccelMps2 < profile.linearPeakAccelMps2) {
                    incompleteAttempts++
                    rejectedReason = "Insufficient linear drive (${String.format("%.2f", peakAccelMps2)} m/s²)"
                    reset(clearCounters = false)
                }
            }

            LinearPhase.RETURN -> {
                val elapsed = timestampSec - cycleStartSec
                peakAccelMps2 = max(peakAccelMps2, linMag)
                peakVelocityMps = max(peakVelocityMps, abs(velocity))
                peakGyroDps = max(peakGyroDps, gyroMagDps)

                val settled = (isQuiet && quietTimeSec >= 0.16) ||
                    (elapsed >= profile.minRepDurationSec && abs(velocity) < profile.linearMinVelocityMps * 0.35f && linMag < 0.7f)

                if (elapsed > profile.maxRepDurationSec) {
                    incompleteAttempts++
                    rejectedReason = "Linear return timed out"
                    reset(clearCounters = false)
                } else if (settled) {
                    if (elapsed >= profile.minRepDurationSec &&
                        hasReversedVelocity &&
                        peakAccelMps2 >= profile.linearPeakAccelMps2
                    ) {
                        completedReps++
                        fullReps++
                        val phase1Ms = ((turnaroundSec - cycleStartSec) * 1000.0).roundToLong().coerceAtLeast(100L)
                        val phase2Ms = ((timestampSec - turnaroundSec) * 1000.0).roundToLong().coerceAtLeast(100L)
                        val totalMs = (elapsed * 1000.0).roundToLong()
                        val concMs = if (profile.outboundIsConcentric) phase1Ms else phase2Ms
                        val eccMs = if (profile.outboundIsConcentric) phase2Ms else phase1Ms
                        val driveRatio = (peakAccelMps2 / profile.linearPeakAccelMps2.coerceAtLeast(0.5f)).coerceIn(0.6f, 1.4f)
                        val formScore = (70f + 25f * driveRatio.coerceAtMost(1f)).roundToInt().coerceIn(50, 98)

                        completedRep = RepetitionMeasurement(
                            repNumber = completedReps,
                            classification = RepClassification.FULL,
                            romDeg = 0.0,
                            totalDurationMs = totalMs,
                            concentricDurationMs = concMs,
                            eccentricDurationMs = eccMs,
                            peakGyroDps = peakGyroDps.toDouble(),
                            peakDynamicAccelMps2 = peakAccelMps2.toDouble(),
                            formScore = formScore,
                            origin = origin,
                            windowId = windowId,
                            profileId = profile.profileId,
                            profileVersion = profile.profileVersion,
                            calibrationRevision = calibrationRevision,
                            timestampUs = timestampUs,
                            connectionGeneration = connectionGeneration,
                            streamEpoch = streamEpoch,
                            confidence = (0.75f + 0.25f * quatOut.accelConfidence).coerceIn(0.5f, 1.0f),
                            strategyType = MotionTrackingStrategyType.LINEAR_CYCLE,
                            algorithmVersion = MotionAlgorithmVersion.V2_LINEAR_CYCLE,
                            metricDefinition = profile.metricDefinition,
                        )
                    } else {
                        incompleteAttempts++
                        rejectedReason = "Incomplete linear cycle"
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
            selectedSignal = linMag,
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
 * V2 Compound Press / Pull Strategy:
 * Fuses quaternion angular excursion with world-frame linear dynamic acceleration so free-weight
 * presses and rows (Bench Press, DB Press, Shoulder Press, Barbell Row, Cable Fly) count
 * reliably without false triggers from stationary posture shifts.
 */
internal class CompoundPressPullTracker(
    private val profile: ExerciseMotionProfile,
) {
    private val angularTracker = AngularQuaternionTracker(profile = profile)
    private var peakLinearAccelInCycle = 0f

    val completedReps: Int get() = angularTracker.completedReps
    val fullReps: Int get() = angularTracker.fullReps
    val partialReps: Int get() = angularTracker.partialReps
    val incompleteAttempts: Int get() = angularTracker.incompleteAttempts
    val invertedMotionDetected: Boolean get() = angularTracker.invertedMotionDetected

    fun reset(clearCounters: Boolean) {
        angularTracker.reset(clearCounters)
        peakLinearAccelInCycle = 0f
    }

    fun invalidateActiveAttempt(): Boolean {
        peakLinearAccelInCycle = 0f
        return angularTracker.invalidateActiveAttempt()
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
        peakLinearAccelInCycle = max(peakLinearAccelInCycle, quatOut.linearAccelNormMps2)
        val res = angularTracker.step(
            timestampUs = timestampUs,
            dtSec = dtSec,
            quatOut = quatOut,
            gyroMagDps = gyroMagDps,
            isActive = isActive,
            origin = origin,
            windowId = windowId,
            calibrationRevision = calibrationRevision,
            connectionGeneration = connectionGeneration,
            streamEpoch = streamEpoch,
        )
        val completed = res.completedRep?.let { rep ->
            val boostedPeakAccel = max(rep.peakDynamicAccelMps2 ?: 0.0, peakLinearAccelInCycle.toDouble())
            peakLinearAccelInCycle = 0f
            rep.copy(
                peakDynamicAccelMps2 = boostedPeakAccel,
                strategyType = MotionTrackingStrategyType.COMPOUND_PRESS_PULL,
                algorithmVersion = MotionAlgorithmVersion.V2_COMPOUND_MULTI_SIGNAL,
            )
        }
        if (res.rejectedReason != null) {
            peakLinearAccelInCycle = 0f
        }
        return res.copy(completedRep = completed)
    }
}
