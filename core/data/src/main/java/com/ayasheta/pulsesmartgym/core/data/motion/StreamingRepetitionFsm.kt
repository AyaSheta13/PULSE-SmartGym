package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.RepFsmPhase
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Streaming 5-state Repetition FSM matching `RepetitionFSM` in `imu_core.cpp`.
 * Preserves per-sample state across BLE packet/batch boundaries.
 */
class StreamingRepetitionFsm(
    private var profile: ExerciseMotionProfile = ExerciseMotionProfile.REFERENCE_DEFAULT,
) {
    data class StepOutcome(
        val completed: Boolean = false,
        val rejectedIncomplete: Boolean = false,
        val rejectionReason: String? = null,
        val repNumber: Int = 0,
        val classification: RepClassification = RepClassification.FULL,
        val romDeg: Float = 0.0f,
        val totalDurationSec: Float = 0.0f,
        val concentricSec: Float = 0.0f,
        val eccentricSec: Float = 0.0f,
        val peakGyroDps: Float = 0.0f,
        val peakDynamicAccelMps2: Float? = null,
        val formScore: Int = 100,
        val confidence: Float = 1.0f,
        val invertedMotionDetected: Boolean = false,
    )

    var phase: RepFsmPhase = RepFsmPhase.START
        private set
    var repCount: Int = 0
        private set
    var fullCount: Int = 0
        private set
    var partialCount: Int = 0
        private set
    var incompleteCount: Int = 0
        private set

    private var initialized = false
    private var baseline = 0.0f
    private var prevSig = 0.0f
    private var prevT = 0.0
    private var rateEma = 0.0f
    private var repStartT = 0.0
    private var peakT = 0.0
    private var peakExc = 0.0f
    private var lastCompleteT = -999.0
    private var peakGyroInRep = 0.0f
    private var peakDynAccelInRep = 0.0f
    private var noiseFloorDeg = 0.0f
    private var dynamicRangeEstimateDeg = 0.0f
    private var invertedMotionSamples = 0
    private var apexEnteredT = 0.0

    fun configure(newProfile: ExerciseMotionProfile) {
        profile = newProfile
        reset()
    }

    fun reset() {
        phase = RepFsmPhase.START
        initialized = false
        baseline = 0.0f
        prevSig = 0.0f
        prevT = 0.0
        rateEma = 0.0f
        repStartT = 0.0
        peakT = 0.0
        peakExc = 0.0f
        lastCompleteT = -999.0
        peakGyroInRep = 0.0f
        peakDynAccelInRep = 0.0f
        noiseFloorDeg = 0.0f
        dynamicRangeEstimateDeg = 0.0f
        invertedMotionSamples = 0
        apexEnteredT = 0.0
        repCount = 0
        fullCount = 0
        partialCount = 0
        incompleteCount = 0
    }

    /**
     * Cancels an active in-progress attempt without resetting total completed rep counts
     * (used on unsafe gaps, stream epoch changes, or window stop).
     */
    fun invalidateActiveAttempt(): Boolean {
        val hadActive = phase != RepFsmPhase.START && phase != RepFsmPhase.REP_COMPLETED
        if (hadActive) {
            incompleteCount++
        }
        phase = RepFsmPhase.START
        initialized = false
        rateEma = 0.0f
        peakExc = 0.0f
        peakGyroInRep = 0.0f
        peakDynAccelInRep = 0.0f
        return hadActive
    }

    fun step(
        timestampSec: Double,
        signal: Float,
        gyroMagDps: Float,
        dynAccelMps2: Float,
        isActive: Boolean,
    ): StepOutcome {
        val sign = if (profile.directionUp) 1.0f else -1.0f

        if (!initialized) {
            baseline = signal
            prevSig = signal
            prevT = timestampSec
            initialized = true
            return StepOutcome()
        }

        val dt = max(1e-4f, (timestampSec - prevT).toFloat())
        val instRate = (signal - prevSig) / dt
        rateEma = 0.35f * instRate + 0.65f * rateEma
        val directedRate = rateEma * sign
        var exc = (signal - baseline) * sign

        if (phase == RepFsmPhase.REP_COMPLETED) {
            phase = RepFsmPhase.START
        }

        var outcome = StepOutcome()

        when (phase) {
            RepFsmPhase.START -> {
                if (!profile.isRepetitivelyTrackable || profile.isIsometric) {
                    prevSig = signal
                    prevT = timestampSec
                    return StepOutcome()
                }
                if (!isActive && abs(directedRate) < profile.minStartRateDps * 0.35f) {
                    noiseFloorDeg = 0.92f * noiseFloorDeg + 0.08f * abs(signal - prevSig)
                }
                if (exc < 0.0f) {
                    if (exc < -3.0f && directedRate <= -profile.minStartRateDps) {
                        invertedMotionSamples++
                    }
                    baseline = 0.85f * baseline + 0.15f * signal
                    exc = (signal - baseline) * sign
                } else if ((!isActive || abs(directedRate) < profile.minStartRateDps * 0.5f) &&
                    exc < profile.enterExcursionDeg * 0.5f
                ) {
                    invertedMotionSamples = 0
                    baseline = 0.96f * baseline + 0.04f * signal
                    exc = (signal - baseline) * sign
                } else {
                    invertedMotionSamples = 0
                }

                val effectiveEnterExc = if (noiseFloorDeg > 1.5f) {
                    max(profile.enterExcursionDeg, noiseFloorDeg * 2.5f)
                } else {
                    profile.enterExcursionDeg
                }
                val canTrig = (timestampSec - lastCompleteT) >= 0.18
                if (canTrig && exc >= effectiveEnterExc && directedRate >= profile.minStartRateDps) {
                    phase = RepFsmPhase.PHASE_1
                    repStartT = timestampSec
                    peakT = timestampSec
                    peakExc = exc
                    peakGyroInRep = gyroMagDps
                    peakDynAccelInRep = dynAccelMps2
                    invertedMotionSamples = 0
                } else if (repCount == 0 && invertedMotionSamples >= 15) {
                    outcome = StepOutcome(invertedMotionDetected = true)
                }
            }

            RepFsmPhase.PHASE_1 -> {
                peakGyroInRep = max(peakGyroInRep, gyroMagDps)
                peakDynAccelInRep = max(peakDynAccelInRep, dynAccelMps2)
                if (exc > peakExc) {
                    peakExc = exc
                    peakT = timestampSec
                }
                if ((timestampSec - repStartT) > profile.maxRepDurationSec) {
                    incompleteCount++
                    outcome = StepOutcome(rejectedIncomplete = true, romDeg = peakExc)
                    phase = RepFsmPhase.START
                } else if ((peakExc - exc) >= profile.reversalHysteresisDeg ||
                    (exc < profile.enterExcursionDeg * 0.6f && directedRate < -profile.minStartRateDps)
                ) {
                    if (peakExc >= profile.minValidRomDeg) {
                        phase = RepFsmPhase.APEX
                        apexEnteredT = timestampSec
                    } else if (exc <= profile.returnExcursionDeg || directedRate < 0.0f) {
                        incompleteCount++
                        outcome = StepOutcome(rejectedIncomplete = true, romDeg = peakExc)
                        phase = RepFsmPhase.START
                    }
                }
            }

            RepFsmPhase.APEX -> {
                peakGyroInRep = max(peakGyroInRep, gyroMagDps)
                peakDynAccelInRep = max(peakDynAccelInRep, dynAccelMps2)
                if (exc > peakExc) {
                    peakExc = exc
                    peakT = timestampSec
                }
                if ((peakExc - exc) >= profile.exitApexMarginDeg || directedRate < -profile.minStartRateDps) {
                    phase = RepFsmPhase.PHASE_2
                } else if ((timestampSec - apexEnteredT) > profile.maxPauseToleranceSec ||
                    (timestampSec - repStartT) > profile.maxRepDurationSec
                ) {
                    incompleteCount++
                    outcome = StepOutcome(
                        rejectedIncomplete = true,
                        rejectionReason = "Rep paused too long at apex",
                        romDeg = peakExc,
                    )
                    phase = RepFsmPhase.START
                }
            }

            RepFsmPhase.PHASE_2 -> {
                peakGyroInRep = max(peakGyroInRep, gyroMagDps)
                peakDynAccelInRep = max(peakDynAccelInRep, dynAccelMps2)
                if ((timestampSec - repStartT) > profile.maxRepDurationSec) {
                    incompleteCount++
                    outcome = StepOutcome(
                        rejectedIncomplete = true,
                        rejectionReason = "Exceeded maxRepDurationSec (${profile.maxRepDurationSec}s)",
                        romDeg = peakExc,
                    )
                    phase = RepFsmPhase.START
                } else if (exc <= profile.returnExcursionDeg ||
                    (exc <= profile.enterExcursionDeg * 1.15f &&
                        abs(directedRate) < 4.0f &&
                        (timestampSec - peakT) > 0.35)
                ) {
                    val totalDur = (timestampSec - repStartT).toFloat()
                    if (totalDur < profile.minRepDurationSec) {
                        incompleteCount++
                        outcome = StepOutcome(
                            rejectedIncomplete = true,
                            rejectionReason = "Below minRepDurationSec (${profile.minRepDurationSec}s)",
                            romDeg = peakExc,
                        )
                        phase = RepFsmPhase.START
                    } else {
                        repCount++
                        val outboundDur = (peakT - repStartT).toFloat()
                        val returnDur = (timestampSec - peakT).toFloat()
                        val conc = if (profile.outboundIsConcentric) outboundDur else returnDur
                        val ecc = if (profile.outboundIsConcentric) returnDur else outboundDur
                        val classification = if (profile.classifyBelowTargetAsPartial &&
                            peakExc < profile.targetRomMinDeg
                        ) {
                            partialCount++
                            RepClassification.PARTIAL
                        } else {
                            fullCount++
                            RepClassification.FULL
                        }
                        dynamicRangeEstimateDeg = if (dynamicRangeEstimateDeg <= 0f) {
                            peakExc
                        } else {
                            0.7f * dynamicRangeEstimateDeg + 0.3f * peakExc
                        }
                        val confidence = computeRepConfidence(
                            rom = peakExc,
                            endExc = exc,
                            totalDur = totalDur,
                            peakGyro = peakGyroInRep,
                        )
                        outcome = StepOutcome(
                            completed = true,
                            repNumber = repCount,
                            classification = classification,
                            romDeg = peakExc,
                            totalDurationSec = totalDur,
                            concentricSec = conc,
                            eccentricSec = ecc,
                            peakGyroDps = peakGyroInRep,
                            peakDynamicAccelMps2 = peakDynAccelInRep,
                            formScore = scoreRep(peakExc, totalDur, ecc, peakGyroInRep, true),
                            confidence = confidence,
                        )
                        lastCompleteT = timestampSec
                        phase = RepFsmPhase.REP_COMPLETED
                    }
                }
            }

            RepFsmPhase.REP_COMPLETED -> Unit
        }

        prevSig = signal
        prevT = timestampSec
        return outcome
    }

    private fun scoreRep(
        rom: Float,
        dur: Float,
        eccDur: Float,
        peakGyro: Float,
        isComplete: Boolean,
    ): Int {
        var romScore = 100.0f
        if (!isComplete) {
            romScore = 50.0f
        } else if (rom < profile.targetRomMinDeg) {
            val def = (profile.targetRomMinDeg - rom) / max(profile.targetRomMinDeg, 1e-4f)
            romScore = max(30.0f, 100.0f - max(22.0f, def * 130.0f))
        }

        var tempoScore = 100.0f
        if (dur < 1.2f) {
            tempoScore -= 25.0f
        } else if (dur > 4.6f) {
            tempoScore -= 22.0f
        }
        if (dur > 0.0f && (eccDur / dur) < 0.28f) {
            tempoScore -= 18.0f
        }
        tempoScore = tempoScore.coerceIn(0.0f, 100.0f)

        val velScore = if (peakGyro > profile.maxHealthyGyroDps) 65.0f else 100.0f
        var overall = 0.45f * romScore + 0.30f * tempoScore + 0.25f * velScore
        if (!isComplete) overall = minOf(overall, 85.0f)
        return overall.roundToInt().coerceIn(0, 100)
    }

    private fun computeRepConfidence(
        rom: Float,
        endExc: Float,
        totalDur: Float,
        peakGyro: Float,
    ): Float {
        val romFactor = (rom / max(profile.targetRomMinDeg, 1f)).coerceIn(0.4f, 1.0f)
        val rateFactor = (peakGyro / max(profile.minStartRateDps * 2f, 1f)).coerceIn(0.4f, 1.0f)
        val returnError = abs(endExc) / max(profile.enterExcursionDeg, 1f)
        val returnFactor = (1.0f - returnError * 0.4f).coerceIn(0.4f, 1.0f)
        val durFactor = if (totalDur in profile.minRepDurationSec..profile.maxRepDurationSec) 1.0f else 0.5f
        return (0.35f * romFactor + 0.25f * rateFactor + 0.25f * returnFactor + 0.15f * durFactor)
            .coerceIn(0.0f, 1.0f)
    }
}
