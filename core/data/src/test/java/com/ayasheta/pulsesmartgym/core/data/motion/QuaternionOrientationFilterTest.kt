package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.SensorCoordinateTransform
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Independent mathematical verification of [QuaternionOrientationFilter].
 *
 * Note on 6-axis IMU observability: Without a magnetometer, absolute heading/yaw around the
 * world vertical (+Z) axis is unobservable from gravity alone. Relative yaw changes are
 * integrated from gyro Z over short rep windows, while gravity-error feedback corrects roll/pitch.
 */
class QuaternionOrientationFilterTest {

    private val g = 9.80665f

    private fun qNorm(q: QuaternionOrientationFilter.Quaternion): Float =
        sqrt(q.w * q.w + q.x * q.x + q.y * q.y + q.z * q.z)

    private fun rotateWorldGravityToBody(
        q: QuaternionOrientationFilter.Quaternion,
    ): Triple<Float, Float, Float> = q.conjugate().rotateVector(0f, 0f, g)

    private fun axisAngleQuat(
        ux: Float,
        uy: Float,
        uz: Float,
        angleDeg: Float,
    ): QuaternionOrientationFilter.Quaternion {
        val rad = angleDeg * (PI.toFloat() / 180f) * 0.5f
        val s = sin(rad)
        return QuaternionOrientationFilter.Quaternion(
            w = cos(rad),
            x = ux * s,
            y = uy * s,
            z = uz * s,
        ).normalized()
    }

    @Test
    fun staticOrientations_maintainUnitNormAndZeroExcursionFromReference() {
        val cases = listOf(0f to 0f, 30f to -20f, -45f to 60f, 0f to 85f)
        for ((roll, pitch) in cases) {
            val filter = QuaternionOrientationFilter()
            filter.initializeFromRollPitchDeg(roll, pitch, captureAsReference = true)
            val rollRad = roll * (PI.toFloat() / 180f)
            val pitchRad = pitch * (PI.toFloat() / 180f)
            val ax = -g * sin(pitchRad)
            val ay = g * cos(pitchRad) * sin(rollRad)
            val az = g * cos(pitchRad) * cos(rollRad)
            lateinit var out: QuaternionOrientationFilter.Output
            repeat(50) {
                out = filter.step(0.01f, ax, ay, az, 0f, 0f, 0f)
            }
            assertEquals(1f, qNorm(out.quaternion), 1e-4f)
            assertTrue("Expected geodesic < 2 deg, got ${out.geodesicAngleDeg}", out.geodesicAngleDeg < 2.0f)
            assertTrue("Expected linAccel < 0.25, got ${out.linearAccelNormMps2}", out.linearAccelNormMps2 < 0.25f)
        }
    }

    @Test
    fun pureAxisRotations_X_Y_Z_andCombinedAxes_trackSignedAnglesAccurately() {
        // Pure X (roll) 75 deg, Pure Y (pitch) 80 deg, Pure Z (yaw) 60 deg, Combined X+Y
        val axes = listOf(
            Triple(1f, 0f, 0f) to 75f,
            Triple(0f, 1f, 0f) to 80f,
            Triple(0f, 0f, 1f) to 60f,
            Triple(0.7071f, 0.7071f, 0f) to 70f,
        )
        for ((axis, targetDeg) in axes) {
            val (ux, uy, uz) = axis
            val filter = QuaternionOrientationFilter()
            filter.initializeFromRollPitchDeg(0f, 0f, captureAsReference = true)
            val dt = 0.01f
            val steps = 100
            val rateDps = targetDeg / (steps * dt)
            lateinit var out: QuaternionOrientationFilter.Output
            for (i in 1..steps) {
                val qTrue = axisAngleQuat(ux, uy, uz, rateDps * i * dt)
                val (ax, ay, az) = rotateWorldGravityToBody(qTrue)
                out = filter.step(dt, ax, ay, az, ux * rateDps, uy * rateDps, uz * rateDps)
            }
            assertEquals(1f, qNorm(out.quaternion), 1e-4f)
            assertEquals(targetDeg, out.geodesicAngleDeg, 2.5f)
            val signed = out.signedAxisAngleDeg(ux, uy, uz)
            assertEquals(targetDeg, signed, 2.5f)
        }
    }

    @Test
    fun hangingArmRotationCrossing90Deg_avoidsGimbalClamping() {
        val filter = QuaternionOrientationFilter()
        filter.initializeFromRollPitchDeg(0f, 86f, captureAsReference = true)
        val dt = 0.01f
        val rateDps = 110f // 1.0s -> 110 deg excursion crossing 90 deg vertical
        lateinit var out: QuaternionOrientationFilter.Output
        for (i in 1..100) {
            val qTrue = axisAngleQuat(0f, 1f, 0f, 86f + rateDps * i * dt)
            val (ax, ay, az) = rotateWorldGravityToBody(qTrue)
            out = filter.step(dt, ax, ay, az, 0f, rateDps, 0f)
        }
        assertEquals(110f, out.geodesicAngleDeg, 2.5f)
        assertEquals(110f, out.signedAxisAngleDeg(0f, 1f, 0f), 2.5f)
    }

    @Test
    fun slowAndFastMovements_gravityCorrectionAndDynamicAcceleration() {
        // Slow (30 deg/s over 3s) and Fast (240 deg/s over 0.4s)
        for ((rate, steps) in listOf(30f to 300, 240f to 40)) {
            val filter = QuaternionOrientationFilter()
            filter.initializeFromRollPitchDeg(0f, 0f, captureAsReference = true)
            val dt = 0.01f
            lateinit var out: QuaternionOrientationFilter.Output
            for (i in 1..steps) {
                val qTrue = axisAngleQuat(0f, 1f, 0f, rate * i * dt)
                val (ax, ay, az) = rotateWorldGravityToBody(qTrue)
                out = filter.step(dt, ax, ay, az, 0f, rate, 0f)
            }
            assertEquals(rate * steps * dt, out.geodesicAngleDeg, 3.0f)
        }

        // Gravity correction pulls drifted quaternion back toward gravity when stationary
        val driftFilter = QuaternionOrientationFilter()
        driftFilter.initializeFromRollPitchDeg(0f, 15f, captureAsReference = false)
        lateinit var corrected: QuaternionOrientationFilter.Output
        repeat(400) {
            corrected = driftFilter.step(0.01f, 0f, 0f, g, 0f, 0f, 0f)
        }
        assertTrue(
            "Expected gravity feedback to reduce residual tilt, got ${corrected.signedAxisAngleDeg(0f, 1f, 0f)}",
            abs(corrected.signedAxisAngleDeg(0f, 1f, 0f)) < 2.0f,
        )

        // Dynamic world acceleration: body tilted 45 deg + world +3.0 m/s^2 vertical
        val dynFilter = QuaternionOrientationFilter()
        dynFilter.initializeFromRollPitchDeg(0f, 45f, captureAsReference = true)
        val q45 = axisAngleQuat(0f, 1f, 0f, 45f)
        val (axDyn, ayDyn, azDyn) = q45.conjugate().rotateVector(0f, 0f, g + 3.0f)
        val dynOut = dynFilter.step(0.01f, axDyn, ayDyn, azDyn, 0f, 0f, 0f)
        assertEquals(3.0f, dynOut.verticalAccelMps2, 0.35f)
        assertTrue(dynOut.accelConfidence < 0.5f)
    }

    @Test
    fun gyroBiasClampingResetAndMountingTransformations() {
        // Timestamp dtSec clamping (huge dtSec coerced cleanly, unit norm preserved)
        val filter = QuaternionOrientationFilter()
        filter.initializeFromRollPitchDeg(0f, 0f, captureAsReference = true)
        val clampedOut = filter.step(5.0f, 0f, 0f, g, 0f, 10f, 0f)
        assertEquals(1f, qNorm(clampedOut.quaternion), 1e-4f)
        assertTrue(clampedOut.geodesicAngleDeg < 5.0f)

        filter.reset()
        val afterReset = filter.step(0.01f, 0f, 0f, g, 0f, 0f, 0f)
        assertEquals(0f, afterReset.geodesicAngleDeg, 0.5f)

        // Mounting transform FLIPPED_180_Z preserves signed pitch rotation
        val transform = SensorCoordinateTransform(
            placement = SensorPlacement.FOREARM,
            mountingOrientation = MountingOrientation.FLIPPED_180_Z,
        )
        val mountFilter = QuaternionOrientationFilter()
        mountFilter.initializeFromRollPitchDeg(0f, 0f, captureAsReference = true)
        val dt = 0.01f
        lateinit var mountOut: QuaternionOrientationFilter.Output
        for (i in 1..100) {
            val qTrue = axisAngleQuat(0f, 1f, 0f, 90f * (i / 100f))
            val (bx, by, bz) = rotateWorldGravityToBody(qTrue)
            // Physical sensor is mounted 180 deg around Z -> raw X/Y negated
            val (tx, ty, tz) = transform.transformAccel(-bx, -by, bz)
            val (gx, gy, gz) = transform.transformGyro(0f, -90f, 0f)
            mountOut = mountFilter.step(dt, tx, ty, tz, gx, gy, gz)
        }
        assertEquals(90f, mountOut.signedAxisAngleDeg(0f, 1f, 0f), 2.5f)
    }
}
