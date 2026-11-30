package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepEvent
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepository
import com.ayasheta.pulsesmartgym.core.model.device.ImuStreamState
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEngineEvent
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionEngineSnapshot
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseEntry
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorCoordinateTransform
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

data class TrackingWindowContext(
    val ownerId: String,
    val sessionId: String,
    val exerciseId: String,
    val sourceExerciseId: String,
    val setIndex: Int,
    val windowId: String,
    val connectionGeneration: Long,
    val streamEpoch: Long,
    val profileId: String,
    val profileVersion: Int,
    val calibrationRevision: Long,
    val origin: MeasurementOrigin,
    val startedAtMs: Long,
)

data class LiveMotionChartPoint(
    val elapsedSec: Float,
    val signalDeg: Float,
    val isGapBreak: Boolean = false,
)

data class LiveMotionChartState(
    val isPhysicalLiveActive: Boolean = false,
    val signalLabel: String = "",
    val unitLabel: String = "deg",
    val points: List<LiveMotionChartPoint> = emptyList(),
    val statusLabel: String = "Waiting for sensor stream",
)

sealed interface PhysicalReadinessResult {
    data class Ready(
        val entry: PhysicalImuExerciseEntry,
        val profile: ExerciseMotionProfile,
        val calibration: ScopedCalibrationRecord,
    ) : PhysicalReadinessResult

    data class CalibrationRequired(
        val entry: PhysicalImuExerciseEntry,
        val reason: String,
    ) : PhysicalReadinessResult

    data class UnsupportedExercise(val reason: String) : PhysicalReadinessResult
    data class DeviceNotReady(val reason: String) : PhysicalReadinessResult
}

/**
 * Single authoritative production coordinator binding physical BLE telemetry, [CalibrationRepository],
 * [PhysicalImuExerciseCatalog], and [PulseMotionPipelineAdapter] to workout set execution.
 */
class PhysicalMeasurementCoordinator(
    private val deviceRepository: DeviceRepository,
    private val calibrationRepository: CalibrationRepository,
    val pipelineAdapter: PulseMotionPipelineAdapter,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val chartThrottleMs: Long = 50L,
) {
    private val mutex = Mutex()
    private val windowCounter = AtomicLong(0L)

    private val _activeContext = MutableStateFlow<TrackingWindowContext?>(null)
    val activeContext: StateFlow<TrackingWindowContext?> = _activeContext.asStateFlow()

    private val _liveChartState = MutableStateFlow(LiveMotionChartState())
    val liveChartState: StateFlow<LiveMotionChartState> = _liveChartState.asStateFlow()

    private val _repEvents = MutableSharedFlow<DeviceRepEvent>(extraBufferCapacity = 64)
    val repEvents: SharedFlow<DeviceRepEvent> = _repEvents.asSharedFlow()

    val engineSnapshot: StateFlow<MotionEngineSnapshot> get() = pipelineAdapter.snapshot

    private var consumerJob: Job? = null
    private var chartJob: Job? = null

    init {
        consumerJob = pipelineAdapter.attachAuthoritativeConsumer(scope) { delivery ->
            val ctx = _activeContext.value ?: return@attachAuthoritativeConsumer false
            if (delivery.windowId != ctx.windowId) {
                return@attachAuthoritativeConsumer false
            }
            val link = deviceRepository.linkState.value
            if (link.providerType != DeviceProviderType.REAL_BLE ||
                link.phase != DeviceConnectionState.CONNECTED ||
                link.connectionGeneration != ctx.connectionGeneration
            ) {
                return@attachAuthoritativeConsumer false
            }
            val repEvent = DeviceRepEvent(
                eventId = delivery.eventId,
                providerType = DeviceProviderType.REAL_BLE,
                connectionGeneration = ctx.connectionGeneration,
                trackingWindowId = ctx.windowId,
                classification = delivery.measurement.classification,
                totalDurationMs = delivery.measurement.totalDurationMs,
                concentricDurationMs = delivery.measurement.concentricDurationMs,
                eccentricDurationMs = delivery.measurement.eccentricDurationMs,
                angularRomDegrees = delivery.measurement.romDeg,
                linearRomCm = null,
                peakAccelerationMetersPerSecondSquared = delivery.measurement.peakDynamicAccelMps2,
                origin = MeasurementOrigin.SENSOR_TELEMETRY,
            )
            _repEvents.emit(repEvent)
            true
        }
    }

    suspend fun resolveReadiness(
        ownerId: String,
        sourceExerciseId: String?,
    ): PhysicalReadinessResult {
        val entry = PhysicalImuExerciseCatalog.findEntry(sourceExerciseId)
        val profile = entry?.profile
        if (entry == null || profile == null) {
            return PhysicalReadinessResult.UnsupportedExercise(
                entry?.limitationNotes ?: "This exercise is manual-only on physical PULSE-IMU-01 hardware.",
            )
        }

        val link = deviceRepository.linkState.value
        val deviceId = link.selectedDevice?.id
        if (link.providerType != DeviceProviderType.REAL_BLE ||
            link.phase != DeviceConnectionState.CONNECTED ||
            deviceId.isNullOrBlank()
        ) {
            return PhysicalReadinessResult.DeviceNotReady("Connect PULSE-IMU-01 via BLE to use automatic tracking.")
        }

        val status = deviceRepository.deviceStatus.value
        val diag = deviceRepository.diagnostics.value
        if (status == null || !status.imuOk || status.calMotionErr) {
            return PhysicalReadinessResult.DeviceNotReady("IMU hardware status is not healthy or not yet validated.")
        }
        if (diag.calibrationPhase != CalibrationPhase.CALIBRATED) {
            return PhysicalReadinessResult.CalibrationRequired(
                entry = entry,
                reason = "Firmware gyroscope calibration required for ${entry.exerciseName}.",
            )
        }

        val fwSig = "PULSE_IMU_V1|whoAmI=${status.whoAmI}"
        val record = calibrationRepository.getCalibration(ownerId, deviceId, entry.exerciseId)
            ?: return PhysicalReadinessResult.CalibrationRequired(
                entry = entry,
                reason = "Placement & baseline calibration required for ${entry.exerciseName} (${profile.placement.displayName}).",
            )

        if (record.firmwareSignature != fwSig ||
            record.profileId != profile.profileId ||
            record.profileVersion != profile.profileVersion ||
            record.placement != profile.placement
        ) {
            calibrationRepository.invalidateIfIncompatible(
                ownerId = ownerId,
                deviceId = deviceId,
                exerciseId = entry.exerciseId,
                firmwareSignature = fwSig,
                profileId = profile.profileId,
                profileVersion = profile.profileVersion,
                placement = profile.placement,
                mountingOrientation = record.mountingOrientation,
            )
            return PhysicalReadinessResult.CalibrationRequired(
                entry = entry,
                reason = "Stored calibration is incompatible with current device/profile; recalibrate ${entry.exerciseName}.",
            )
        }

        return PhysicalReadinessResult.Ready(entry, profile, record)
    }

    suspend fun startSetWindow(
        ownerId: String,
        sessionId: String,
        exerciseId: String,
        sourceExerciseId: String,
        setIndex: Int,
        profile: ExerciseMotionProfile,
        calibration: ScopedCalibrationRecord,
    ): TrackingWindowContext = mutex.withLock {
        chartJob?.cancel()
        val link = deviceRepository.linkState.value
        val diag = deviceRepository.diagnostics.value
        val newWindowId = "${sessionId}_${exerciseId}_${setIndex}_${windowCounter.incrementAndGet()}"

        deviceRepository.setActiveTrackingWindow(newWindowId)
        if (diag.streamState != ImuStreamState.STREAMING) {
            deviceRepository.sendCommand(PulseImuCommand.START)
        }

        val ctx = TrackingWindowContext(
            ownerId = ownerId,
            sessionId = sessionId,
            exerciseId = exerciseId,
            sourceExerciseId = sourceExerciseId,
            setIndex = setIndex,
            windowId = newWindowId,
            connectionGeneration = link.connectionGeneration,
            streamEpoch = 0L,
            profileId = profile.profileId,
            profileVersion = profile.profileVersion,
            calibrationRevision = calibration.calibrationRevision,
            origin = MeasurementOrigin.SENSOR_TELEMETRY,
            startedAtMs = System.currentTimeMillis(),
        )
        _activeContext.value = ctx

        val config = MotionProcessingConfig.forProfile(
            profile = profile,
            requireGyroCalibratedForCounting = true,
            coordinateTransform = SensorCoordinateTransform(
                placement = calibration.placement,
                mountingOrientation = calibration.mountingOrientation,
                referenceRollDeg = calibration.referenceRollDeg,
                referencePitchDeg = calibration.referencePitchDeg,
                applyReferenceZeroing = false,
            ),
            warmupSamples = 10,
            configRevision = profile.profileVersion.toLong(),
        )
        val calState = MotionCalibrationState(
            gyroBiasXDps = calibration.gyroBiasXDps,
            gyroBiasYDps = calibration.gyroBiasYDps,
            gyroBiasZDps = calibration.gyroBiasZDps,
            isGyroCalibrated = true,
            isOrientationCalibrated = true,
            calibrationRevision = calibration.calibrationRevision,
        )

        pipelineAdapter.configureAndStartWindow(config = config, calibration = calState, windowId = newWindowId)
        startChartSampler(profile)
        ctx
    }

    suspend fun finishSetWindow() = mutex.withLock {
        chartJob?.cancel()
        chartJob = null
        _activeContext.value = null
        pipelineAdapter.finishWindow()
        _liveChartState.value = LiveMotionChartState(isPhysicalLiveActive = false, statusLabel = "Set finished")
    }

    suspend fun cancelSetWindow() = mutex.withLock {
        chartJob?.cancel()
        chartJob = null
        _activeContext.value = null
        pipelineAdapter.cancelWindow()
        _liveChartState.value = LiveMotionChartState(isPhysicalLiveActive = false, statusLabel = "Window canceled")
    }

    private fun startChartSampler(profile: ExerciseMotionProfile) {
        val signalLabel = if (profile.placement.wireKey == "thigh") {
            "Thigh Pitch Excursion (°)"
        } else {
            "Forearm Pitch Excursion (°)"
        }
        val buffer = ArrayDeque<LiveMotionChartPoint>(MAX_LIVE_CHART_POINTS)
        var firstTsUs: Long? = null
        var lastTsUs: Long? = null
        var lastResets = pipelineAdapter.snapshot.value.discontinuityResets

        _liveChartState.value = LiveMotionChartState(
            isPhysicalLiveActive = true,
            signalLabel = signalLabel,
            unitLabel = "deg",
            points = emptyList(),
            statusLabel = "Live IMU (${profile.placement.displayName})",
        )

        chartJob = scope.launch {
            while (isActive) {
                delay(chartThrottleMs)
                val snap = pipelineAdapter.snapshot.value
                val sample = snap.latestSample
                if (sample != null && sample.timestampUs != lastTsUs) {
                    val t0 = firstTsUs ?: sample.timestampUs.also { firstTsUs = it }
                    val elapsedSec = ((sample.timestampUs - t0) / 1_000_000.0).toFloat().coerceAtLeast(0f)
                    val gapBreak = snap.discontinuityResets != lastResets
                    lastResets = snap.discontinuityResets
                    lastTsUs = sample.timestampUs

                    if (buffer.size >= MAX_LIVE_CHART_POINTS) {
                        buffer.removeFirst()
                    }
                    buffer.addLast(
                        LiveMotionChartPoint(
                            elapsedSec = elapsedSec,
                            signalDeg = sample.selectedSignal,
                            isGapBreak = gapBreak,
                        ),
                    )
                    _liveChartState.value = LiveMotionChartState(
                        isPhysicalLiveActive = true,
                        signalLabel = signalLabel,
                        unitLabel = "deg",
                        points = buffer.toList(),
                        statusLabel = "Live IMU (${profile.placement.displayName})",
                    )
                }
            }
        }
    }

    companion object {
        const val MAX_LIVE_CHART_POINTS = 240
    }
}
