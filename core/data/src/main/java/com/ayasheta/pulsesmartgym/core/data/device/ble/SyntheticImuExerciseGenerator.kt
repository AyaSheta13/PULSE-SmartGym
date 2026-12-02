package com.ayasheta.pulsesmartgym.core.data.device.ble

import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionFamily
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.MotionTrackingStrategyType
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class SyntheticImuSample(
    val accelXMps2: Double,
    val accelYMps2: Double,
    val accelZMps2: Double,
    val gyroXDps: Double,
    val gyroYDps: Double,
    val gyroZDps: Double,
)

/**
 * Generates physically consistent 100 Hz 6-axis IMU trajectories for all 17 auto-tracked
 * exercises in [PhysicalImuExerciseCatalog], feeding real packets through the motion engine.
 */
object SyntheticImuExerciseGenerator {

    private const val GRAVITY = PulseImuPacketDecoder.GRAVITY_MPS2

    fun generateRep(
        exerciseId: String,
        fullRep: Boolean,
    ): List<SyntheticImuSample> {
        val profile = PhysicalImuExerciseCatalog.findProfile(exerciseId)
            ?: ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE
        return when (profile.strategyType) {
            MotionTrackingStrategyType.LINEAR_CYCLE -> generateLinearCycle(
                horizontal = exerciseId == "ex_cable_row",
                fullRep = fullRep,
            )
            MotionTrackingStrategyType.COMPOUND_PRESS_PULL -> generateAngularOrCompoundCycle(
                profile = profile,
                fullRep = fullRep,
                linearAmpMps2 = if (fullRep) 2.2 else 1.5,
            )
            MotionTrackingStrategyType.ANGULAR_QUATERNION,
            MotionTrackingStrategyType.V1_H3_REFERENCE,
            -> generateAngularOrCompoundCycle(
                profile = profile,
                fullRep = fullRep,
                linearAmpMps2 = 0.0,
            )
        }
    }

    private fun generateAngularOrCompoundCycle(
        profile: ExerciseMotionProfile,
        fullRep: Boolean,
        linearAmpMps2: Double,
    ): List<SyntheticImuSample> {
        val out = ArrayList<SyntheticImuSample>(300)
        val rawAmp = if (fullRep) {
            (profile.targetRomIdealDeg.toDouble() + 6.0).coerceAtLeast(profile.targetRomMinDeg.toDouble() + 14.0)
        } else {
            ((profile.minValidRomDeg + profile.targetRomMinDeg) * 0.5).coerceAtLeast(profile.minValidRomDeg.toDouble() + 4.0)
        }
        val ampDeg = if (profile.directionUp || profile.allowAutoPolarity) rawAmp else -rawAmp
        val useXAxis = profile.motionFamily == ExerciseMotionFamily.SHOULDER_RAISE

        fun push(deg: Double, rateDps: Double, extraZ: Double) {
            val rad = deg * PI / 180.0
            if (useXAxis) {
                out.add(
                    SyntheticImuSample(
                        accelXMps2 = 0.0,
                        accelYMps2 = GRAVITY * sin(rad),
                        accelZMps2 = GRAVITY * cos(rad) + extraZ,
                        gyroXDps = rateDps,
                        gyroYDps = 0.0,
                        gyroZDps = 0.0,
                    ),
                )
            } else {
                out.add(
                    SyntheticImuSample(
                        accelXMps2 = -GRAVITY * sin(rad),
                        accelYMps2 = 0.0,
                        accelZMps2 = GRAVITY * cos(rad) + extraZ,
                        gyroXDps = 0.0,
                        gyroYDps = rateDps,
                        gyroZDps = 0.0,
                    ),
                )
            }
        }

        repeat(60) { push(0.0, 0.0, 0.0) }
        for (i in 0 until 100) {
            val frac = (1.0 - cos(PI * i / 100)) / 2.0
            val deg = ampDeg * frac
            val rateDps = ampDeg * (PI / 2.0) * sin(PI * i / 100)
            val extraZ = if (linearAmpMps2 != 0.0) linearAmpMps2 * sin(2.0 * PI * i / 100) else 0.0
            push(deg, rateDps, extraZ)
        }
        repeat(20) { push(ampDeg, 0.0, 0.0) }
        for (i in 0 until 120) {
            val frac = (1.0 + cos(PI * i / 120)) / 2.0
            val deg = ampDeg * frac
            val rateDps = -ampDeg * (PI / 2.4) * sin(PI * i / 120)
            val extraZ = if (linearAmpMps2 != 0.0) -linearAmpMps2 * sin(2.0 * PI * i / 120) else 0.0
            push(deg, rateDps, extraZ)
        }
        repeat(35) { push(0.0, 0.0, 0.0) }
        return out
    }

    private fun generateLinearCycle(
        horizontal: Boolean,
        fullRep: Boolean,
    ): List<SyntheticImuSample> {
        val out = ArrayList<SyntheticImuSample>(280)
        val outAmp = if (fullRep) 3.2 else 2.4
        val retAmp = if (fullRep) 2.8 else 2.1

        fun push(ax: Double, az: Double) {
            out.add(
                SyntheticImuSample(
                    accelXMps2 = ax,
                    accelYMps2 = 0.0,
                    accelZMps2 = GRAVITY + az,
                    gyroXDps = 0.0,
                    gyroYDps = 0.0,
                    gyroZDps = 0.0,
                ),
            )
        }

        repeat(60) { push(0.0, 0.0) }
        repeat(40) { if (horizontal) push(outAmp, 0.0) else push(0.0, outAmp) }
        repeat(40) { if (horizontal) push(-outAmp, 0.0) else push(0.0, -outAmp) }
        repeat(45) { if (horizontal) push(-retAmp, 0.0) else push(0.0, -retAmp) }
        repeat(45) { if (horizontal) push(retAmp, 0.0) else push(0.0, retAmp) }
        repeat(70) { push(0.0, 0.0) }
        return out
    }
}
