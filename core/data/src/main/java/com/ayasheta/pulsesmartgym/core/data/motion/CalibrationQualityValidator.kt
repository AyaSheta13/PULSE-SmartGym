package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationQualityConfig
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationQualityReport
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.SensorCoordinateTransform
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.motion.StationaryBaselineResult
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Port of `Pulse Algo/calibration/calibration_manager.py` quality validation and stationary baseline
 * estimation with additional H5 stationary-motion, timing, and stream-consistency guards.
 */
object CalibrationQualityValidator {

    private const val RAD_TO_DEG = 180.0 / PI

    fun assessStationaryQuality(
        samples: List<ImuSample>,
        config: CalibrationQualityConfig = CalibrationQualityConfig(),
    ): CalibrationQualityReport {
        val n = samples.size
        val issues = mutableListOf<String>()

        if (n == 0) {
            return CalibrationQualityReport(
                isValid = false,
                confidence = 0f,
                issues = listOf("No calibration samples collected."),
                recommendedAction = "Hold sensor still and retry stationary capture.",
                samplesUsed = 0,
                gyroNoiseStdDps = Triple(0f, 0f, 0f),
                accelNoiseStdMps2 = Triple(0f, 0f, 0f),
                accelNormMps2 = 0f,
                gravityErrorMps2 = config.gravityMps2,
            )
        }

        var prevTs: Long? = null
        var hasNonFinite = false
        var hasFault = false
        var hasSaturated = false
        var hasConservative = false
        var hasDiscontinuity = false
        var mixedConnGen = false
        var mixedEpoch = false
        var mixedGyroCal = false
        var mixedRawMode = false

        val firstGen = samples.first().connectionGeneration
        val firstEpoch = samples.first().streamEpoch
        val firstGyroCal = samples.first().quality.gyroCalApplied
        val firstRawMode = samples.first().quality.rawMode

        samples.forEachIndexed { index, s ->
            if (!s.accelXMps2.isFinite() || !s.accelYMps2.isFinite() || !s.accelZMps2.isFinite() ||
                !s.gyroXDps.isFinite() || !s.gyroYDps.isFinite() || !s.gyroZDps.isFinite()
            ) {
                hasNonFinite = true
                return@forEachIndexed
            }
            if (s.quality.imuError || s.quality.calibrating) hasFault = true
            if (s.quality.saturated) hasSaturated = true
            if (s.quality.conservativeTransition) hasConservative = true
            if (index > 0 && s.discontinuityBefore) hasDiscontinuity = true
            if (s.connectionGeneration != firstGen) mixedConnGen = true
            if (s.streamEpoch != firstEpoch) mixedEpoch = true
            if (s.quality.gyroCalApplied != firstGyroCal) mixedGyroCal = true
            if (s.quality.rawMode != firstRawMode) mixedRawMode = true

            val p = prevTs
            if (p != null) {
                val dt = s.unwrappedTimestampUs - p
                if (dt <= 0L || dt > config.maxSampleGapUs) {
                    hasDiscontinuity = true
                }
            }
            prevTs = s.unwrappedTimestampUs
        }

        if (hasNonFinite) {
            return CalibrationQualityReport(
                isValid = false,
                confidence = 0f,
                issues = listOf("Non-finite (NaN/Inf) sensor measurements detected."),
                recommendedAction = "Check IMU connection and repeat stationary calibration.",
                samplesUsed = n,
                gyroNoiseStdDps = Triple(0f, 0f, 0f),
                accelNoiseStdMps2 = Triple(0f, 0f, 0f),
                accelNormMps2 = 0f,
                gravityErrorMps2 = config.gravityMps2,
            )
        }

        if (hasFault) issues.add("IMU sensor fault or active firmware calibration flag detected.")
        if (hasSaturated) issues.add("Sensor saturation detected during stationary capture.")
        if (hasConservative) issues.add("Conservative transition flag detected during calibration capture.")
        if (hasDiscontinuity) issues.add("Stream gap or timestamp discontinuity interrupted calibration.")
        if (mixedConnGen || mixedEpoch) issues.add("Connection generation or stream epoch changed during calibration.")
        if (mixedGyroCal || mixedRawMode) issues.add("Mixed compensated/raw mode samples detected during calibration.")
        if (n < config.minAssessmentSamples) {
            issues.add("Insufficient samples ($n < ${config.minAssessmentSamples}); keep sensor still longer.")
        }
        val durationUs = (samples.last().unwrappedTimestampUs - samples.first().unwrappedTimestampUs).coerceAtLeast(0L)
        if (n >= 2 && durationUs < config.minCaptureDurationUs) {
            issues.add("Capture duration too short (${durationUs / 1000} ms < ${config.minCaptureDurationUs / 1000} ms).")
        }

        var meanAx = 0.0; var meanAy = 0.0; var meanAz = 0.0
        var meanGx = 0.0; var meanGy = 0.0; var meanGz = 0.0
        for (s in samples) {
            meanAx += s.accelXMps2; meanAy += s.accelYMps2; meanAz += s.accelZMps2
            meanGx += s.gyroXDps; meanGy += s.gyroYDps; meanGz += s.gyroZDps
        }
        meanAx /= n; meanAy /= n; meanAz /= n
        meanGx /= n; meanGy /= n; meanGz /= n

        var varAx = 0.0; var varAy = 0.0; var varAz = 0.0
        var varGx = 0.0; var varGy = 0.0; var varGz = 0.0
        for (s in samples) {
            varAx += (s.accelXMps2 - meanAx) * (s.accelXMps2 - meanAx)
            varAy += (s.accelYMps2 - meanAy) * (s.accelYMps2 - meanAy)
            varAz += (s.accelZMps2 - meanAz) * (s.accelZMps2 - meanAz)
            varGx += (s.gyroXDps - meanGx) * (s.gyroXDps - meanGx)
            varGy += (s.gyroYDps - meanGy) * (s.gyroYDps - meanGy)
            varGz += (s.gyroZDps - meanGz) * (s.gyroZDps - meanGz)
        }

        val stdAx = sqrt(varAx / n).toFloat()
        val stdAy = sqrt(varAy / n).toFloat()
        val stdAz = sqrt(varAz / n).toFloat()
        val stdGx = sqrt(varGx / n).toFloat()
        val stdGy = sqrt(varGy / n).toFloat()
        val stdGz = sqrt(varGz / n).toFloat()

        val accNorm = sqrt(meanAx * meanAx + meanAy * meanAy + meanAz * meanAz).toFloat()
        val gravErr = abs(accNorm - config.gravityMps2)
        val meanGyroMag = sqrt(meanGx * meanGx + meanGy * meanGy + meanGz * meanGz).toFloat()

        // Constant-rate rotation guard (low std dev but non-zero angular velocity)
        if (meanGyroMag > config.maxMeanGyroMagDps) {
            issues.add("Constant angular motion detected during stationary capture (|gyro|=${"%.2f".format(meanGyroMag)} deg/s > ${config.maxMeanGyroMagDps} deg/s).")
        }

        val maxGyroStd = maxOf(stdGx, stdGy, stdGz)
        val maxAccStd = maxOf(stdAx, stdAy, stdAz)
        if (maxGyroStd > config.maxGyroNoiseDps || maxAccStd > config.maxAccelMotionStdMps2) {
            if (maxGyroStd > 6.0f || maxAccStd > 1.5f) {
                issues.add("Movement detected during stationary calibration.")
            } else {
                issues.add("High gyroscope/accelerometer noise during calibration.")
            }
        }
        if (accNorm < 1.0f || gravErr > config.maxGravityErrorMps2) {
            issues.add("Invalid stationary gravity magnitude (${"%.2f".format(accNorm)} m/s^2 vs ${config.gravityMps2} m/s^2).")
        }

        val sampleFactor = min(1.0f, n.toFloat() / config.minAssessmentSamples.coerceAtLeast(1))
        val meanGyrStd = (stdGx + stdGy + stdGz) / 3.0
        val noiseFactor = exp(-meanGyrStd / config.maxGyroNoiseDps.coerceAtLeast(1e-6f).toDouble()).toFloat()
        val gravFactor = exp(-gravErr.toDouble() / config.maxGravityErrorMps2.coerceAtLeast(1e-6f).toDouble()).toFloat()
        val confidence = (sampleFactor * (0.5f * noiseFactor + 0.5f * gravFactor)).coerceIn(0f, 1f)

        val isValid = issues.isEmpty()
        val action = if (isValid) {
            "Calibration quality acceptable."
        } else {
            "Repeat calibration while keeping the sensor completely stationary for >= 1.0 s."
        }

        return CalibrationQualityReport(
            isValid = isValid,
            confidence = confidence,
            issues = issues,
            recommendedAction = action,
            samplesUsed = n,
            gyroNoiseStdDps = Triple(stdGx, stdGy, stdGz),
            accelNoiseStdMps2 = Triple(stdAx, stdAy, stdAz),
            accelNormMps2 = accNorm,
            gravityErrorMps2 = gravErr,
        )
    }

    fun computeStationaryBaseline(
        samples: List<ImuSample>,
        placement: SensorPlacement,
        mountingOrientation: MountingOrientation = MountingOrientation.IDENTITY,
        calibrationRevision: Long = System.currentTimeMillis(),
        config: CalibrationQualityConfig = CalibrationQualityConfig(),
    ): StationaryBaselineResult {
        val report = assessStationaryQuality(samples, config)
        if (!report.isValid) {
            return StationaryBaselineResult(
                isValid = false,
                report = report,
                calibrationState = MotionCalibrationState(isGyroCalibrated = false),
                coordinateTransform = SensorCoordinateTransform(
                    placement = placement,
                    mountingOrientation = mountingOrientation,
                ),
            )
        }

        val n = samples.size.toDouble()
        var meanAx = 0.0; var meanAy = 0.0; var meanAz = 0.0
        var meanGx = 0.0; var meanGy = 0.0; var meanGz = 0.0
        val allFirmwareCal = samples.all { it.quality.gyroCalApplied }
        for (s in samples) {
            meanAx += s.accelXMps2; meanAy += s.accelYMps2; meanAz += s.accelZMps2
            meanGx += s.gyroXDps; meanGy += s.gyroYDps; meanGz += s.gyroZDps
        }
        meanAx /= n; meanAy /= n; meanAz /= n
        meanGx /= n; meanGy /= n; meanGz /= n

        val transformBase = SensorCoordinateTransform(
            placement = placement,
            mountingOrientation = mountingOrientation,
        )
        val (tAx, tAy, tAz) = transformBase.transformAccel(meanAx.toFloat(), meanAy.toFloat(), meanAz.toFloat())
        val refPitchDeg = (atan2(-tAx.toDouble(), sqrt(tAy.toDouble() * tAy + tAz.toDouble() * tAz)) * RAD_TO_DEG).toFloat()
        val refRollDeg = (atan2(tAy.toDouble(), tAz.toDouble()) * RAD_TO_DEG).toFloat()

        // Never double-subtract gyro bias if firmware already applied gyro calibration to all samples.
        val calState = MotionCalibrationState(
            gyroBiasXDps = if (allFirmwareCal) 0f else meanGx.toFloat(),
            gyroBiasYDps = if (allFirmwareCal) 0f else meanGy.toFloat(),
            gyroBiasZDps = if (allFirmwareCal) 0f else meanGz.toFloat(),
            isGyroCalibrated = true,
            isOrientationCalibrated = true,
            calibrationRevision = calibrationRevision,
        )
        val transformWithRef = transformBase.copy(
            referenceRollDeg = refRollDeg,
            referencePitchDeg = refPitchDeg,
            applyReferenceZeroing = false,
        )

        return StationaryBaselineResult(
            isValid = true,
            report = report,
            calibrationState = calState,
            coordinateTransform = transformWithRef,
        )
    }
}
