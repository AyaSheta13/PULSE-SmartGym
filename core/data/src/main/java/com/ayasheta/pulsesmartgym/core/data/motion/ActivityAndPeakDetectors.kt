package com.ayasheta.pulsesmartgym.core.data.motion

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Dual-threshold hysteresis activity detector matching `ActivityDetector` in `imu_core.cpp`.
 */
class ActivityDetector(
    private val fs: Float = 100.0f,
) {
    private var initialized = false
    var isActive: Boolean = false
        private set
    private var aEnv = 0.0f
    private var gEnv = 0.0f
    private var pendingCount = 0
    private var hangoverCount = 0

    fun reset() {
        initialized = false
        isActive = false
        aEnv = 0.0f
        gEnv = 0.0f
        pendingCount = 0
        hangoverCount = 0
    }

    fun step(
        ax: Float,
        ay: Float,
        az: Float,
        gx: Float,
        gy: Float,
        gz: Float,
    ): Boolean {
        val aMag = sqrt(ax * ax + ay * ay + az * az)
        val aDyn = abs(aMag - GRAVITY_MPS2)
        val gMag = sqrt(gx * gx + gy * gy + gz * gz)

        if (!initialized) {
            aEnv = aDyn
            gEnv = gMag
            initialized = true
        } else {
            aEnv = EMA_ALPHA * aDyn + (1.0f - EMA_ALPHA) * aEnv
            gEnv = EMA_ALPHA * gMag + (1.0f - EMA_ALPHA) * gEnv
        }

        val aboveEnter = (aEnv >= 0.65f) || (gEnv >= 12.0f)
        val belowExit = (aEnv < 0.30f) && (gEnv < 5.5f)

        val minActiveSamples = max(1, (0.30f * fs).roundToInt())
        val hangoverSamples = max(1, (0.45f * fs).roundToInt())

        if (!isActive) {
            if (aboveEnter) {
                pendingCount++
                if (pendingCount >= minActiveSamples) {
                    isActive = true
                    hangoverCount = 0
                }
            } else {
                pendingCount = 0
            }
        } else {
            if (belowExit) {
                hangoverCount++
                if (hangoverCount >= hangoverSamples) {
                    isActive = false
                    pendingCount = 0
                    hangoverCount = 0
                }
            } else {
                hangoverCount = 0
            }
        }
        return isActive
    }

    companion object {
        private const val GRAVITY_MPS2 = 9.80665f
        private const val EMA_ALPHA = 0.15f
    }
}

/**
 * Causal online peak detector matching `OnlinePeakDetector` in `imu_core.cpp`.
 */
class OnlinePeakDetector(
    private val prominence: Float = 45.0f,
    private val minDistanceSec: Float = 0.80f,
    private val minHeight: Float = -1e9f,
    private val directionUp: Boolean = true,
) {
    data class PeakEvent(
        val peakIndex: Int,
        val confirmIndex: Int,
        val peakTimeSec: Double,
        val confirmTimeSec: Double,
        val latencySec: Float,
        val peakValue: Float,
    )

    private val hysteresis = 0.55f * prominence
    private val resetHysteresis = 0.45f * 0.55f * prominence

    private var initialized = false
    private var lookForPeak = true
    private var sampleIdx = 0
    private var candMax = -1e9f
    private var candMaxT = 0.0
    private var candMaxIdx = 0
    private var troughBefore = 1e9f
    private var candMin = 1e9f
    private var lastPeakT = -1e9
    var count: Int = 0
        private set

    fun reset() {
        initialized = false
        lookForPeak = true
        sampleIdx = 0
        candMax = -1e9f
        candMaxT = 0.0
        candMaxIdx = 0
        troughBefore = 1e9f
        candMin = 1e9f
        lastPeakT = -1e9
        count = 0
    }

    fun step(
        sample: Float,
        timestampSec: Double,
        isActive: Boolean,
    ): PeakEvent? {
        if (!sample.isFinite() || !timestampSec.isFinite()) {
            sampleIdx++
            return null
        }

        val value = if (directionUp) sample else -sample
        val idx = sampleIdx++

        if (!initialized) {
            candMax = value
            candMaxT = timestampSec
            candMaxIdx = idx
            troughBefore = value
            candMin = value
            initialized = true
            return null
        }

        if (!isActive) {
            if (lookForPeak) {
                troughBefore = value
                candMax = value
                candMaxT = timestampSec
                candMaxIdx = idx
            } else {
                candMin = min(candMin, value)
            }
            return null
        }

        var event: PeakEvent? = null
        if (lookForPeak) {
            if (value > candMax) {
                candMax = value
                candMaxT = timestampSec
                candMaxIdx = idx
            } else if (value < troughBefore && (candMax - troughBefore) < prominence) {
                troughBefore = value
                candMax = value
                candMaxT = timestampSec
                candMaxIdx = idx
            }

            val drop = candMax - value
            val rise = candMax - troughBefore
            val heightOk = if (directionUp) candMax >= minHeight else -candMax <= minHeight
            val spacingOk = (candMaxT - lastPeakT) >= minDistanceSec.toDouble()

            if (drop >= hysteresis) {
                if (rise >= prominence && heightOk && spacingOk) {
                    event = PeakEvent(
                        peakIndex = candMaxIdx,
                        confirmIndex = idx,
                        peakTimeSec = candMaxT,
                        confirmTimeSec = timestampSec,
                        latencySec = max(0.0, timestampSec - candMaxT).toFloat(),
                        peakValue = if (directionUp) candMax else -candMax,
                    )
                    count++
                    lastPeakT = candMaxT
                }
                lookForPeak = false
                candMin = value
            }
        } else {
            if (value < candMin) {
                candMin = value
            }
            if ((value - candMin) >= resetHysteresis) {
                lookForPeak = true
                troughBefore = candMin
                candMax = value
                candMaxT = timestampSec
                candMaxIdx = idx
            }
        }
        return event
    }
}
