package com.ayasheta.pulsesmartgym.core.data.motion

import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 6-axis causal 2nd-order Direct Form II Transposed Butterworth low-pass filter.
 * Exact mathematical parity with `BiquadButterworth2` in `imu_core.cpp` and `scipy.signal.lfilter`.
 */
class BiquadButterworthLpf(
    cutoffHz: Double = 5.0,
    samplingHz: Double = 100.0,
) {
    val b0: Double
    val b1: Double
    val b2: Double
    val a1: Double
    val a2: Double
    val zi0: Double
    val zi1: Double

    private var initialized = false
    private val z1 = DoubleArray(6)
    private val z2 = DoubleArray(6)
    private val lastOut = FloatArray(6)

    init {
        require(cutoffHz > 0.0 && samplingHz > 2.0 * cutoffHz) {
            "Invalid Butterworth parameters: cutoffHz=$cutoffHz, samplingHz=$samplingHz"
        }
        val t = 1.0 / samplingHz
        val wc = 2.0 * PI * cutoffHz
        val wa = (2.0 / t) * tan(wc * t / 2.0)
        val k = 2.0 / t
        val sqrt2 = sqrt(2.0)
        val norm = k * k + sqrt2 * wa * k + wa * wa

        b0 = (wa * wa) / norm
        b1 = (2.0 * wa * wa) / norm
        b2 = (wa * wa) / norm
        a1 = 2.0 * (wa * wa - k * k) / norm
        a2 = (k * k - sqrt2 * wa * k + wa * wa) / norm

        // Steady-state step response initial conditions matching scipy.signal.lfilter_zi
        zi0 = 1.0 - b0
        zi1 = b2 - a2
    }

    fun reset() {
        initialized = false
        z1.fill(0.0)
        z2.fill(0.0)
        lastOut.fill(0f)
    }

    fun step(in6: FloatArray, out6: FloatArray) {
        var hasNonFinite = false
        for (ch in 0 until 6) {
            if (!in6[ch].isFinite()) {
                hasNonFinite = true
                break
            }
        }
        if (hasNonFinite) {
            if (!initialized) {
                out6.fill(0f)
                return
            }
            for (ch in 0 until 6) {
                out6[ch] = lastOut[ch]
            }
            return
        }

        if (!initialized) {
            for (ch in 0 until 6) {
                val x0 = in6[ch].toDouble()
                z1[ch] = zi0 * x0
                z2[ch] = zi1 * x0
                lastOut[ch] = in6[ch]
            }
            initialized = true
        }

        for (ch in 0 until 6) {
            val x = in6[ch].toDouble()
            val y = b0 * x + z1[ch]
            z1[ch] = b1 * x - a1 * y + z2[ch]
            z2[ch] = b2 * x - a2 * y
            val yf = y.toFloat()
            out6[ch] = yf
            lastOut[ch] = yf
        }
    }
}
