package com.ayasheta.pulsesmartgym.core.data.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Singularity-free 6-axis Mahony-style complementary quaternion orientation estimator.
 *
 * Eliminates Euler ±80°/±90° gimbal clamping during hanging-arm curls, overhead presses,
 * and deep flexion movements, while providing:
 * - World-frame linear acceleration (gravity-compensated via q)
 * - Geodesic excursion angle from calibrated reference posture q_ref
 * - Signed axis-projected rotation angle in [-180°, +180°]
 */
class QuaternionOrientationFilter(
    private val gravityMps2: Float = 9.80665f,
    private val baseKp: Float = 1.6f,
    private val dynamicKp: Float = 0.25f,
) {
    data class Quaternion(
        val w: Float = 1f,
        val x: Float = 0f,
        val y: Float = 0f,
        val z: Float = 0f,
    ) {
        fun normalized(): Quaternion {
            val n = sqrt(w * w + x * x + y * y + z * z)
            return if (n > 1e-6f) Quaternion(w / n, x / n, y / n, z / n) else Quaternion()
        }

        fun conjugate(): Quaternion = Quaternion(w, -x, -y, -z)

        operator fun times(other: Quaternion): Quaternion = Quaternion(
            w = w * other.w - x * other.x - y * other.y - z * other.z,
            x = w * other.x + x * other.w + y * other.z - z * other.y,
            y = w * other.y - x * other.z + y * other.w + z * other.x,
            z = w * other.z + x * other.y - y * other.x + z * other.w,
        )

        fun rotateVector(vx: Float, vy: Float, vz: Float): Triple<Float, Float, Float> {
            val p = Quaternion(0f, vx, vy, vz)
            val res = this * p * conjugate()
            return Triple(res.x, res.y, res.z)
        }
    }

    data class Output(
        val quaternion: Quaternion,
        val relativeQuaternion: Quaternion,
        val geodesicAngleDeg: Float,
        val verticalAccelMps2: Float,
        val linearAccelNormMps2: Float,
        val worldLinearAccelX: Float,
        val worldLinearAccelY: Float,
        val worldLinearAccelZ: Float,
        val accelConfidence: Float,
    ) {
        /**
         * Signed rotation angle (degrees) around unit axis ([ux], [uy], [uz]) from q_ref.
         */
        fun signedAxisAngleDeg(ux: Float, uy: Float, uz: Float): Float {
            val dot = relativeQuaternion.x * ux + relativeQuaternion.y * uy + relativeQuaternion.z * uz
            val rad = 2f * atan2(dot, relativeQuaternion.w)
            return rad * RAD_TO_DEG
        }
    }

    private var q = Quaternion()
    private var qRef = Quaternion()
    private var initialized = false
    private var refCaptured = false

    fun reset() {
        q = Quaternion()
        qRef = Quaternion()
        initialized = false
        refCaptured = false
    }

    fun initializeFromRollPitchDeg(rollDeg: Float, pitchDeg: Float, captureAsReference: Boolean = true) {
        val rollRad = rollDeg * DEG_TO_RAD * 0.5f
        val pitchRad = pitchDeg * DEG_TO_RAD * 0.5f
        val cr = cos(rollRad)
        val sr = sin(rollRad)
        val cp = cos(pitchRad)
        val sp = sin(pitchRad)
        // ZYX Euler with yaw = 0
        q = Quaternion(
            w = cr * cp,
            x = sr * cp,
            y = cr * sp,
            z = -sr * sp,
        ).normalized()
        initialized = true
        if (captureAsReference) {
            qRef = q
            refCaptured = true
        }
    }

    fun captureReference() {
        qRef = q
        refCaptured = true
    }

    fun step(
        dtSec: Float,
        axMps2: Float,
        ayMps2: Float,
        azMps2: Float,
        gxDps: Float,
        gyDps: Float,
        gzDps: Float,
    ): Output {
        val accelNorm = sqrt(axMps2 * axMps2 + ayMps2 * ayMps2 + azMps2 * azMps2)
        if (!initialized) {
            if (accelNorm > 1f) {
                // Align body gravity vector with world +Z
                val invN = 1f / accelNorm
                val gxB = axMps2 * invN
                val gyB = ayMps2 * invN
                val gzB = azMps2 * invN
                val roll = atan2(gyB, gzB)
                val pitch = atan2(-gxB, sqrt(gyB * gyB + gzB * gzB))
                initializeFromRollPitchDeg(roll * RAD_TO_DEG, pitch * RAD_TO_DEG, captureAsReference = !refCaptured)
            } else {
                initialized = true
                if (!refCaptured) {
                    qRef = q
                    refCaptured = true
                }
            }
        }

        val dt = dtSec.coerceIn(0.0005f, 0.1f)
        var wx = gxDps * DEG_TO_RAD
        var wy = gyDps * DEG_TO_RAD
        var wz = gzDps * DEG_TO_RAD

        // Accel confidence gating
        val accelError = abs(accelNorm - gravityMps2)
        val accelValid = accelNorm in 2.0f..25.0f
        val accelConf = if (!accelValid) {
            0f
        } else {
            (1f - (accelError / 4.0f)).coerceIn(0f, 1f)
        }

        if (accelValid && accelNorm > 1e-4f) {
            val invN = 1f / accelNorm
            val axH = axMps2 * invN
            val ayH = ayMps2 * invN
            val azH = azMps2 * invN

            // Predicted gravity direction in body frame from current q (world +Z rotated by q*)
            val vx = 2f * (q.x * q.z - q.w * q.y)
            val vy = 2f * (q.w * q.x + q.y * q.z)
            val vz = q.w * q.w - q.x * q.x - q.y * q.y + q.z * q.z

            // Cross product a_hat x v_g
            val ex = ayH * vz - azH * vy
            val ey = azH * vx - axH * vz
            val ez = axH * vy - ayH * vx

            val kp = dynamicKp + (baseKp - dynamicKp) * accelConf
            wx += kp * ex
            wy += kp * ey
            wz += kp * ez
        }

        // Exact axis-angle exponential quaternion integration
        val omegaNorm = sqrt(wx * wx + wy * wy + wz * wz)
        if (omegaNorm > 1e-6f) {
            val halfTheta = 0.5f * omegaNorm * dt
            val sinHalf = sin(halfTheta) / omegaNorm
            val dq = Quaternion(
                w = cos(halfTheta),
                x = wx * sinHalf,
                y = wy * sinHalf,
                z = wz * sinHalf,
            )
            q = (q * dq).normalized()
        }

        val qRelRaw = (qRef.conjugate() * q).normalized()
        // Keep shortest-arc hemisphere for smooth geodesic angle
        val qRel = if (qRelRaw.w < 0f) {
            Quaternion(-qRelRaw.w, -qRelRaw.x, -qRelRaw.y, -qRelRaw.z)
        } else {
            qRelRaw
        }
        val geodesicDeg = 2f * acos(qRel.w.coerceIn(-1f, 1f)) * RAD_TO_DEG

        // World-frame linear acceleration
        val (wxAcc, wyAcc, wzAcc) = q.rotateVector(axMps2, ayMps2, azMps2)
        val linX = wxAcc
        val linY = wyAcc
        val linZ = wzAcc - gravityMps2
        val linNorm = sqrt(linX * linX + linY * linY + linZ * linZ)

        return Output(
            quaternion = q,
            relativeQuaternion = qRel,
            geodesicAngleDeg = geodesicDeg,
            verticalAccelMps2 = linZ,
            linearAccelNormMps2 = linNorm,
            worldLinearAccelX = linX,
            worldLinearAccelY = linY,
            worldLinearAccelZ = linZ,
            accelConfidence = accelConf,
        )
    }

    private companion object {
        const val DEG_TO_RAD = (PI / 180.0).toFloat()
        const val RAD_TO_DEG = (180.0 / PI).toFloat()
    }
}
