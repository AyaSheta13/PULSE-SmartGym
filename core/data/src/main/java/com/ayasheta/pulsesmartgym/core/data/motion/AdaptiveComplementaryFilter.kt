package com.ayasheta.pulsesmartgym.core.data.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Causal adaptive complementary filter matching `AdaptiveComplementaryFilter` in `imu_core.cpp`.
 */
class AdaptiveComplementaryFilter(
    private val alphaBase: Float = 0.96f,
    private val alphaMax: Float = 0.996f,
    private val dynScaleMps2: Float = 0.65f,
    private val accelSaturationMps2: Float = 38.5f,
    private val gyroSaturationDps: Float = 495.0f,
) {
    var rollDeg: Float = 0.0f
        private set
    var pitchDeg: Float = 0.0f
        private set
    var yawDriftDeg: Float = 0.0f
        private set
    var adaptiveAlpha: Float = alphaBase
        private set
    var accelConfidence: Float = 1.0f
        private set
    var lastSaturated: Boolean = false
        private set
    var lastValid: Boolean = true
        private set

    private var initialized = false

    fun reset() {
        initialized = false
        rollDeg = 0.0f
        pitchDeg = 0.0f
        yawDriftDeg = 0.0f
        adaptiveAlpha = alphaBase
        accelConfidence = 1.0f
        lastSaturated = false
        lastValid = true
    }

    fun step(
        ax: Float,
        ay: Float,
        az: Float,
        gx: Float,
        gy: Float,
        gz: Float,
        dtSec: Float,
    ) {
        if (!dtSec.isFinite() || dtSec <= 0.0f) {
            lastValid = false
            return
        }
        val clampedDt = dtSec.coerceAtMost(0.25f)
        if (!ax.isFinite() || !ay.isFinite() || !az.isFinite() ||
            !gx.isFinite() || !gy.isFinite() || !gz.isFinite()
        ) {
            lastValid = false
            accelConfidence = 0.0f
            return
        }

        val accNorm = sqrt(ax * ax + ay * ay + az * az)
        if (accNorm < 1.0f) {
            lastValid = false
            accelConfidence = 0.0f
            if (initialized) {
                integrateGyroOnly(gx, gy, gz, clampedDt)
            }
            return
        }

        lastValid = true
        val accSat = abs(ax) >= accelSaturationMps2 ||
            abs(ay) >= accelSaturationMps2 ||
            abs(az) >= accelSaturationMps2
        val gyrSat = abs(gx) >= gyroSaturationDps ||
            abs(gy) >= gyroSaturationDps ||
            abs(gz) >= gyroSaturationDps
        lastSaturated = accSat || gyrSat

        val dynAccel = abs(accNorm - GRAVITY_MPS2)
        val ratio = dynAccel / dynScaleMps2
        var accConf = exp(-(ratio * ratio))
        if (accSat) accConf *= 0.25f

        val alpha = alphaMax - (alphaMax - alphaBase) * accConf
        adaptiveAlpha = alpha
        accelConfidence = accConf

        val accPitch = atan2(-ax, sqrt(ay * ay + az * az)) * RAD_TO_DEG
        val accRoll = atan2(ay, az) * RAD_TO_DEG

        if (!initialized) {
            rollDeg = accRoll
            pitchDeg = accPitch
            yawDriftDeg = 0.0f
            initialized = true
            return
        }

        val phi = rollDeg * DEG_TO_RAD
        val thetaSafe = pitchDeg.coerceIn(-80.0f, 80.0f) * DEG_TO_RAD
        val sr = sin(phi)
        val cr = cos(phi)
        val ct = max(cos(thetaSafe), 1e-3f)
        val tt = tan(thetaSafe)

        val pitchDot = gy * cr - gz * sr
        val rollDot = gx + (gy * sr + gz * cr) * tt
        val yawDot = (gy * sr + gz * cr) / ct

        val predPitch = pitchDeg + pitchDot * clampedDt
        val predRoll = rollDeg + rollDot * clampedDt

        val pitchErr = wrapAngle180(accPitch - predPitch)
        val rollErr = wrapAngle180(accRoll - predRoll)

        pitchDeg = wrapAngle180(predPitch + (1.0f - alpha) * pitchErr)
        rollDeg = wrapAngle180(predRoll + (1.0f - alpha) * rollErr)
        yawDriftDeg += yawDot * clampedDt
    }

    private fun integrateGyroOnly(gx: Float, gy: Float, gz: Float, dt: Float) {
        val phi = rollDeg * DEG_TO_RAD
        val thetaSafe = pitchDeg.coerceIn(-80.0f, 80.0f) * DEG_TO_RAD
        val sr = sin(phi)
        val cr = cos(phi)
        val ct = max(cos(thetaSafe), 1e-3f)
        val tt = tan(thetaSafe)

        val pitchDot = gy * cr - gz * sr
        val rollDot = gx + (gy * sr + gz * cr) * tt
        val yawDot = (gy * sr + gz * cr) / ct

        pitchDeg = wrapAngle180(pitchDeg + pitchDot * dt)
        rollDeg = wrapAngle180(rollDeg + rollDot * dt)
        yawDriftDeg += yawDot * dt
    }

    companion object {
        private const val GRAVITY_MPS2 = 9.80665f
        private const val DEG_TO_RAD = (PI / 180.0).toFloat()
        private const val RAD_TO_DEG = (180.0 / PI).toFloat()

        fun wrapAngle180(angleDeg: Float): Float {
            var x = (angleDeg + 180.0f) % 360.0f
            if (x < 0.0f) x += 360.0f
            return x - 180.0f
        }
    }
}
