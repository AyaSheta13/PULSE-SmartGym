package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepEvent
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepository
import com.ayasheta.pulsesmartgym.core.model.device.ImuStreamState
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionFamily
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionEngineSnapshot
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseEntry
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorCoordinateTransform
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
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
    val startBoundaryTimestampUs: Long? = null,
)

data class WorkoutConsumerBinding(
    val consumerId: String,
    val ownerId: String,
    val sessionId: String,
    val exerciseId: String,
    val setIndex: Int,
    val windowId: String,
)

data class LiveMotionChartPoint(
    val elapsedSec: Float,
    val signalDeg: Float,
    val isGapBreak: Boolean = false,
)

data class LiveMotionChartState(
    val windowId: String = "",
    val isPhysicalLiveActive: Boolean = false,
    val signalLabel: String = "",
    val unitLabel: String = "deg",
    val points: List<LiveMotionChartPoint> = emptyList(),
    val statusLabel: String = "Waiting for sensor stream",
)

sealed interface StartWindowResult {
    data class Started(val context: TrackingWindowContext) : StartWindowResult
    data class Failed(val reason: String) : StartWindowResult
}

data class FinishSetWindowResult(
    val allAcknowledged: Boolean,
    val report: FinishWindowReport? = null,
    val failureReason: String? = null,
)

sealed interface ReconnectWindowResult {
    data class Started(val context: TrackingWindowContext) : ReconnectWindowResult
    data class CalibrationRequired(val reason: String) : ReconnectWindowResult
    data class Failed(val reason: String) : ReconnectWindowResult
}

sealed interface WindowHealthEvent {
    data class Suspended(val windowId: String, val reason: String) : WindowHealthEvent
}

enum class WindowLifecycleStatus {
    IDLE,
    STARTING,
    ACTIVE,
    FINALIZING,
    SUSPENDED,
    CANCELED,
}

data class WindowLifecycleSnapshot(
    val windowId: String? = null,
    val status: WindowLifecycleStatus = WindowLifecycleStatus.IDLE,
    val reason: String? = null,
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
 *
 * Note on acceleration metric definition: `peakAccelerationMetersPerSecondSquared` carries
 * `abs(norm(filteredAccel) - gravity)` dynamic acceleration magnitude residual (`PITCH_DEG_DYNAMIC_ACCEL_RESIDUAL`),
 * not gravity-vector-compensated linear acceleration.
 */
class PhysicalMeasurementCoordinator(
    private val deviceRepository: DeviceRepository,
    private val calibrationRepository: CalibrationRepository,
    val pipelineAdapter: PulseMotionPipelineAdapter,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val chartThrottleMs: Long = 250L,
    private val ackTimeoutMs: Long = 3_000L,
    private val maxSampleStalenessMs: Long = 3_000L,
    private val timeProviderMs: () -> Long = { System.currentTimeMillis() },
    private val requireRuntimePlacementConfirmation: Boolean = false,
) {
    data class ConfirmedMountingContext(
        val ownerId: String,
        val deviceId: String,
        val profileId: String,
        val profileVersion: Int,
        val placement: SensorPlacement,
        val connectionGeneration: Long,
        val streamEpoch: Long,
        val firmwareUptimeMs: Long,
        val calibrationRevision: Long,
        val motionFamily: ExerciseMotionFamily? = null,
        val record: ScopedCalibrationRecord? = null,
    )

    private data class RegisteredConsumer(
        val binding: WorkoutConsumerBinding,
        val onDelivery: suspend (DeviceRepEvent) -> DeliveryTerminalOutcome,
    )

    private val mutex = Mutex()
    private val consumerLock = Any()
    private val windowCounter = AtomicLong(0L)

    @Volatile
    private var activeConsumer: RegisteredConsumer? = null

    @Volatile
    private var confirmedMountingContext: ConfirmedMountingContext? = null

    private val _activeContext = MutableStateFlow<TrackingWindowContext?>(null)
    val activeContext: StateFlow<TrackingWindowContext?> = _activeContext.asStateFlow()

    private val _liveChartState = MutableStateFlow(LiveMotionChartState())
    val liveChartState: StateFlow<LiveMotionChartState> = _liveChartState.asStateFlow()

    private val _deliveryErrors = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val deliveryErrors: SharedFlow<String> = _deliveryErrors.asSharedFlow()

    private val _diagnosticRepEvents = MutableSharedFlow<DeviceRepEvent>(extraBufferCapacity = 32)
    val diagnosticRepEvents: SharedFlow<DeviceRepEvent> = _diagnosticRepEvents.asSharedFlow()

    private val _windowHealthEvents = MutableSharedFlow<WindowHealthEvent>(extraBufferCapacity = 16)
    val windowHealthEvents: SharedFlow<WindowHealthEvent> = _windowHealthEvents.asSharedFlow()

    private val _windowLifecycleState = MutableStateFlow(WindowLifecycleSnapshot())
    val windowLifecycleState: StateFlow<WindowLifecycleSnapshot> = _windowLifecycleState.asStateFlow()

    val engineSnapshot: StateFlow<MotionEngineSnapshot> get() = pipelineAdapter.snapshot

    private var consumerJob: Job? = null
    private var chartJob: Job? = null
    private var healthMonitorJob: Job? = null

    init {
        scope.launch {
            pipelineAdapter.deliveryErrors.collect { err ->
                _deliveryErrors.tryEmit(err)
            }
        }
        scope.launch {
            pipelineAdapter.windowInvalidatedEvents.collect { inv ->
                val current = _activeContext.value
                if (current != null && current.windowId == inv.windowId) {
                    suspendWindowForHealthLoss(inv.windowId, inv.reason)
                }
            }
        }
        consumerJob = pipelineAdapter.attachAuthoritativeConsumer(scope) { delivery ->
            val ctx = _activeContext.value ?: return@attachAuthoritativeConsumer DeliveryTerminalOutcome.REJECTED
            val m = delivery.measurement
            // F15: Validate measurement metadata at delivery boundary; never overwrite mismatches
            val strategyValid = when (m.strategyType) {
                com.ayasheta.pulsesmartgym.core.model.motion.MotionTrackingStrategyType.LINEAR_CYCLE ->
                    m.romDeg == null &&
                        m.totalDurationMs > 0L &&
                        (m.peakDynamicAccelMps2?.let { it.isFinite() && it > 0.0 } == true)
                else ->
                    m.romDeg != null && m.romDeg!!.isFinite() && m.romDeg!! > 0.0
            }
            if (delivery.windowId != ctx.windowId ||
                m.windowId != ctx.windowId ||
                m.connectionGeneration != ctx.connectionGeneration ||
                m.streamEpoch != ctx.streamEpoch ||
                m.profileId != ctx.profileId ||
                m.profileVersion != ctx.profileVersion ||
                m.calibrationRevision != ctx.calibrationRevision ||
                !strategyValid
            ) {
                _deliveryErrors.tryEmit("Metadata mismatch for ${delivery.eventId} (win=${m.windowId}, gen=${m.connectionGeneration}, epoch=${m.streamEpoch})")
                return@attachAuthoritativeConsumer DeliveryTerminalOutcome.REJECTED
            }

            val link = deviceRepository.linkState.value
            if ((link.providerType != DeviceProviderType.REAL_BLE && link.providerType != DeviceProviderType.SIMULATED) ||
                link.phase != DeviceConnectionState.CONNECTED ||
                link.connectionGeneration != ctx.connectionGeneration
            ) {
                return@attachAuthoritativeConsumer DeliveryTerminalOutcome.REJECTED
            }

            val consumer = synchronized(consumerLock) { activeConsumer }
                ?: return@attachAuthoritativeConsumer DeliveryTerminalOutcome.RECOVERABLE_FAILURE
            if (consumer.binding.ownerId != ctx.ownerId ||
                consumer.binding.sessionId != ctx.sessionId ||
                consumer.binding.exerciseId != ctx.exerciseId ||
                consumer.binding.setIndex != ctx.setIndex ||
                consumer.binding.windowId != ctx.windowId
            ) {
                _deliveryErrors.tryEmit("Consumer binding mismatch for ${delivery.eventId}")
                return@attachAuthoritativeConsumer DeliveryTerminalOutcome.REJECTED
            }

            val repEvent = DeviceRepEvent(
                eventId = delivery.eventId,
                providerType = link.providerType,
                connectionGeneration = m.connectionGeneration,
                trackingWindowId = m.windowId,
                classification = m.classification,
                totalDurationMs = m.totalDurationMs,
                concentricDurationMs = m.concentricDurationMs,
                eccentricDurationMs = m.eccentricDurationMs,
                angularRomDegrees = m.romDeg,
                linearRomCm = null,
                peakAccelerationMetersPerSecondSquared = m.peakDynamicAccelMps2,
                origin = if (link.providerType == DeviceProviderType.SIMULATED) {
                    MeasurementOrigin.SIMULATED_TELEMETRY
                } else {
                    MeasurementOrigin.SENSOR_TELEMETRY
                },
                streamEpoch = m.streamEpoch,
                profileId = m.profileId,
                profileVersion = m.profileVersion,
                calibrationRevision = m.calibrationRevision,
                recordedAtEpochMs = timeProviderMs(),
                metricDefinition = m.metricDefinition,
                algorithmVersion = m.algorithmVersion.name,
                trackingStrategy = m.strategyType.name,
                confidence = m.confidence,
                qualityNote = m.rejectionReason,
            )
            _diagnosticRepEvents.tryEmit(repEvent)

            val outcome = withTimeoutOrNull(ackTimeoutMs) {
                try {
                    consumer.onDelivery(repEvent)
                } catch (t: Throwable) {
                    _deliveryErrors.tryEmit("Consumer threw on ${delivery.eventId}: ${t.message}")
                    DeliveryTerminalOutcome.RECOVERABLE_FAILURE
                }
            } ?: DeliveryTerminalOutcome.TIMED_OUT

            outcome
        }
    }

    /**
     * F03: Registers the single authoritative workout consumer bound to owner, session, exercise,
     * set, and tracking window. Any prior consumer is superseded.
     */
    fun registerWorkoutConsumer(
        binding: WorkoutConsumerBinding,
        onDelivery: suspend (DeviceRepEvent) -> DeliveryTerminalOutcome,
    ) {
        synchronized(consumerLock) {
            activeConsumer = RegisteredConsumer(binding = binding, onDelivery = onDelivery)
        }
    }

    /**
     * F03: Unregisters only if [consumerId] (and optional [expectedWindowId]) still owns registration.
     */
    fun unregisterWorkoutConsumer(consumerId: String, expectedWindowId: String? = null) {
        synchronized(consumerLock) {
            val cur = activeConsumer ?: return
            if (cur.binding.consumerId == consumerId &&
                (expectedWindowId == null || cur.binding.windowId == expectedWindowId)
            ) {
                activeConsumer = null
            }
        }
    }

    fun confirmPlacementForCurrentSession(
        ownerId: String,
        deviceId: String,
        profileId: String,
        profileVersion: Int,
        placement: SensorPlacement,
        calibrationRevision: Long,
        motionFamily: ExerciseMotionFamily? = null,
        record: ScopedCalibrationRecord? = null,
    ) {
        val link = deviceRepository.linkState.value
        val status = deviceRepository.deviceStatus.value
        val diag = deviceRepository.diagnostics.value
        val latestSample = diag.latestImuSample
        confirmedMountingContext = ConfirmedMountingContext(
            ownerId = ownerId,
            deviceId = deviceId,
            profileId = profileId,
            profileVersion = profileVersion,
            placement = placement,
            connectionGeneration = link.connectionGeneration,
            streamEpoch = latestSample?.streamEpoch ?: 0L,
            firmwareUptimeMs = status?.uptimeMs ?: 0L,
            calibrationRevision = calibrationRevision,
            motionFamily = motionFamily,
            record = record,
        )
    }

    fun invalidateRuntimePlacementConfirmation() {
        confirmedMountingContext = null
    }

    suspend fun resolveReadiness(
        ownerId: String,
        sourceExerciseId: String?,
    ): PhysicalReadinessResult {
        if (ownerId.isBlank()) {
            return PhysicalReadinessResult.DeviceNotReady("Sign in to use physical IMU tracking.")
        }
        val entry = PhysicalImuExerciseCatalog.findEntry(sourceExerciseId)
        val profile = entry?.profile
        if (entry == null || profile == null) {
            return PhysicalReadinessResult.UnsupportedExercise(
                entry?.limitationNotes ?: "This exercise is manual-only on physical PULSE-IMU-01 hardware.",
            )
        }

        val link = deviceRepository.linkState.value
        val deviceId = link.selectedDevice?.id
        if ((link.providerType != DeviceProviderType.REAL_BLE && link.providerType != DeviceProviderType.SIMULATED) ||
            link.phase != DeviceConnectionState.CONNECTED ||
            link.connectionGeneration <= 0L ||
            deviceId.isNullOrBlank()
        ) {
            return PhysicalReadinessResult.DeviceNotReady("Connect your PULSE sensor to enable automatic tracking.")
        }

        val status = deviceRepository.deviceStatus.value
        val diag = deviceRepository.diagnostics.value
        if (status == null || !status.imuOk || status.calMotionErr) {
            return PhysicalReadinessResult.DeviceNotReady("Checking sensor health...")
        }
        if (status.rawMode || diag.latestDeviceStatus?.rawMode == true) {
            return PhysicalReadinessResult.DeviceNotReady("Sensor needs calibration before auto-tracking.")
        }
        if (diag.calibrationPhase != CalibrationPhase.CALIBRATED) {
            return PhysicalReadinessResult.CalibrationRequired(
                entry = entry,
                reason = "Calibrate your sensor for ${entry.exerciseName} to enable automatic rep counting.",
            )
        }
        if (diag.streamState != ImuStreamState.STREAMING) {
            return PhysicalReadinessResult.DeviceNotReady("Waiting for live sensor stream...")
        }
        // F13: Require actual non-null fresh eligible sensor sample
        val latestSample = diag.latestImuSample
            ?: return PhysicalReadinessResult.DeviceNotReady("Waiting for live sensor data...")
        if (latestSample.connectionGeneration != link.connectionGeneration) {
            return PhysicalReadinessResult.DeviceNotReady("Waiting for sample from current sensor connection...")
        }
        if (latestSample.quality.imuError ||
            latestSample.quality.saturated ||
            latestSample.quality.conservativeTransition ||
            latestSample.quality.rawMode ||
            !latestSample.quality.gyroCalApplied
        ) {
            return PhysicalReadinessResult.DeviceNotReady("Stabilizing sensor stream...")
        }
        val lastSampleRxMs = diag.lastSampleReceivedTimestampMs ?: diag.lastReceivedTimestampMs
        if (lastSampleRxMs != null && (timeProviderMs() - lastSampleRxMs) > maxSampleStalenessMs) {
            return PhysicalReadinessResult.DeviceNotReady("Sensor signal paused — waiting for fresh data...")
        }

        val fwSig = "PULSE_IMU_V1|whoAmI=${status.whoAmI}"
        val confirmed = confirmedMountingContext
        val confirmedMatchesConnection = confirmed != null &&
            confirmed.ownerId == ownerId &&
            confirmed.deviceId == deviceId &&
            confirmed.placement == profile.placement &&
            confirmed.connectionGeneration == link.connectionGeneration &&
            confirmed.streamEpoch == latestSample.streamEpoch &&
            status.uptimeMs >= confirmed.firmwareUptimeMs

        var record = calibrationRepository.getCalibration(ownerId, deviceId, entry.exerciseId)
        if (record == null &&
            confirmedMatchesConnection &&
            confirmed?.record != null &&
            confirmed.record.firmwareSignature == fwSig &&
            isCalibrationReusableForProfile(confirmed.record.exerciseId, confirmed.motionFamily, profile)
        ) {
            // Reuse compatible same-placement & same-posture calibration within the active connection
            record = confirmed.record.copy(
                exerciseId = entry.exerciseId,
                profileId = profile.profileId,
                profileVersion = profile.profileVersion,
            )
        }

        if (record == null) {
            return PhysicalReadinessResult.CalibrationRequired(
                entry = entry,
                reason = "Placement & baseline calibration required for ${entry.exerciseName} (${profile.placement.displayName}).",
            )
        }

        if (record.firmwareSignature != fwSig ||
            record.profileId != profile.profileId ||
            record.profileVersion != profile.profileVersion ||
            record.placement != profile.placement ||
            record.calibrationRevision <= 0L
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

        if (requireRuntimePlacementConfirmation) {
            val sameProfileConfirmed = confirmedMatchesConnection &&
                confirmed!!.profileId == profile.profileId &&
                confirmed.profileVersion == profile.profileVersion &&
                confirmed.calibrationRevision == record.calibrationRevision
            val reusablePlacementConfirmed = confirmedMatchesConnection &&
                isCalibrationReusableForProfile(confirmed!!.record?.exerciseId, confirmed.motionFamily, profile) &&
                confirmed.calibrationRevision == record.calibrationRevision
            if (!sameProfileConfirmed && !reusablePlacementConfirmed) {
                return PhysicalReadinessResult.CalibrationRequired(
                    entry = entry,
                    reason = "Placement confirmation or recalibration required for ${entry.exerciseName} (${profile.placement.displayName}) in this connection.",
                )
            }
        }

        return PhysicalReadinessResult.Ready(entry, profile, record)
    }

    private fun isCalibrationReusableForProfile(
        confirmedExerciseId: String?,
        confirmedFamily: ExerciseMotionFamily?,
        targetProfile: ExerciseMotionProfile,
    ): Boolean {
        val sourceProfile = PhysicalImuExerciseCatalog.findProfile(confirmedExerciseId)
        if (sourceProfile != null) {
            return sourceProfile.placement == targetProfile.placement &&
                sourceProfile.motionFamily == targetProfile.motionFamily &&
                sourceProfile.strategyType == targetProfile.strategyType &&
                sourceProfile.directionUp == targetProfile.directionUp
        }
        return confirmedFamily != null && confirmedFamily == targetProfile.motionFamily
    }

    /**
     * F14: Production callers cannot override validated [ExerciseMotionProfile] or [ScopedCalibrationRecord].
     */
    suspend fun startSetWindow(
        ownerId: String,
        sessionId: String,
        exerciseId: String,
        sourceExerciseId: String,
        setIndex: Int,
        consumerId: String? = null,
        onDelivery: (suspend (DeviceRepEvent) -> DeliveryTerminalOutcome)? = null,
        onWindowAllocated: ((TrackingWindowContext) -> Boolean)? = null,
    ): StartWindowResult = mutex.withLock {
        val readiness = resolveReadiness(ownerId, sourceExerciseId)
        if (readiness !is PhysicalReadinessResult.Ready) {
            val reason = when (readiness) {
                is PhysicalReadinessResult.CalibrationRequired -> readiness.reason
                is PhysicalReadinessResult.DeviceNotReady -> readiness.reason
                is PhysicalReadinessResult.UnsupportedExercise -> readiness.reason
                is PhysicalReadinessResult.Ready -> ""
            }
            return@withLock StartWindowResult.Failed(reason)
        }
        val activeProfile = readiness.profile
        val activeCal = readiness.calibration

        val diag = deviceRepository.diagnostics.value
        if (diag.streamState != ImuStreamState.STREAMING) {
            when (val cmdRes = deviceRepository.sendCommand(PulseImuCommand.START)) {
                is DeviceOperationResult.Failure -> {
                    return@withLock StartWindowResult.Failed(
                        cmdRes.message ?: "Failed to start PULSE-IMU-01 streaming.",
                    )
                }
                DeviceOperationResult.Success -> Unit
            }
        }

        chartJob?.cancel()
        healthMonitorJob?.cancel()
        val link = deviceRepository.linkState.value
        val latestSample = diag.latestImuSample
        val streamEpoch = latestSample?.streamEpoch ?: 0L
        val boundaryTsUs = latestSample?.unwrappedTimestampUs ?: diag.latestSensorTimestampUs
        val newWindowId = "${sessionId}_${exerciseId}_${setIndex}_${UUID.randomUUID().toString().take(8)}_${windowCounter.incrementAndGet()}"

        deviceRepository.setActiveTrackingWindow(newWindowId)

        val ctx = TrackingWindowContext(
            ownerId = ownerId,
            sessionId = sessionId,
            exerciseId = exerciseId,
            sourceExerciseId = sourceExerciseId,
            setIndex = setIndex,
            windowId = newWindowId,
            connectionGeneration = link.connectionGeneration,
            streamEpoch = streamEpoch,
            profileId = activeProfile.profileId,
            profileVersion = activeProfile.profileVersion,
            calibrationRevision = activeCal.calibrationRevision,
            origin = if (deviceRepository.linkState.value.providerType == DeviceProviderType.SIMULATED) {
                MeasurementOrigin.SIMULATED_TELEMETRY
            } else {
                MeasurementOrigin.SENSOR_TELEMETRY
            },
            startedAtMs = timeProviderMs(),
            startBoundaryTimestampUs = boundaryTsUs,
        )
        _activeContext.value = ctx
        _windowLifecycleState.value = WindowLifecycleSnapshot(
            windowId = newWindowId,
            status = WindowLifecycleStatus.STARTING,
        )

        val config = MotionProcessingConfig.forProfile(
            profile = activeProfile,
            requireGyroCalibratedForCounting = true,
            allowRawModeSamples = false,
            coordinateTransform = SensorCoordinateTransform(
                placement = activeCal.placement,
                mountingOrientation = activeCal.mountingOrientation,
                referenceRollDeg = activeCal.referenceRollDeg,
                referencePitchDeg = activeCal.referencePitchDeg,
                applyReferenceZeroing = false,
            ),
            warmupSamples = 10,
            configRevision = activeProfile.profileVersion.toLong(),
        )
        val calState = MotionCalibrationState(
            gyroBiasXDps = activeCal.gyroBiasXDps,
            gyroBiasYDps = activeCal.gyroBiasYDps,
            gyroBiasZDps = activeCal.gyroBiasZDps,
            isGyroCalibrated = true,
            isOrientationCalibrated = true,
            calibrationRevision = activeCal.calibrationRevision,
        )

        if (consumerId != null && onDelivery != null) {
            registerWorkoutConsumer(
                binding = WorkoutConsumerBinding(
                    consumerId = consumerId,
                    ownerId = ownerId,
                    sessionId = sessionId,
                    exerciseId = exerciseId,
                    setIndex = setIndex,
                    windowId = newWindowId,
                ),
                onDelivery = onDelivery,
            )
        }

        if (onWindowAllocated != null && !onWindowAllocated(ctx)) {
            if (consumerId != null) {
                unregisterWorkoutConsumer(consumerId, newWindowId)
            }
            _activeContext.value = null
            deviceRepository.setActiveTrackingWindow("")
            _windowLifecycleState.value = WindowLifecycleSnapshot(
                windowId = newWindowId,
                status = WindowLifecycleStatus.CANCELED,
                reason = "Startup invalidated before pipeline start",
            )
            return@withLock StartWindowResult.Failed("Measurement startup canceled before activation.")
        }

        pipelineAdapter.configureAndStartWindow(
            config = config,
            calibration = calState,
            windowId = newWindowId,
            streamEpoch = streamEpoch,
            startBoundaryTimestampUs = boundaryTsUs,
        )
        _windowLifecycleState.value = WindowLifecycleSnapshot(
            windowId = newWindowId,
            status = WindowLifecycleStatus.ACTIVE,
        )
        startChartSampler(newWindowId, activeProfile)
        startHealthMonitor(ctx)
        StartWindowResult.Started(ctx)
    }

    /**
     * F07: Explicit reconnection completion workflow. Awaits GATT connection, subscriptions,
     * initial status, healthy IMU, fresh compensated samples, and valid calibration before
     * initializing a new measurement window.
     */
    suspend fun awaitReconnectAndStartWindow(
        ownerId: String,
        sessionId: String,
        exerciseId: String,
        sourceExerciseId: String,
        setIndex: Int,
        timeoutMs: Long = 10_000L,
        consumerId: String? = null,
        onDelivery: (suspend (DeviceRepEvent) -> DeliveryTerminalOutcome)? = null,
        onWindowAllocated: ((TrackingWindowContext) -> Boolean)? = null,
    ): ReconnectWindowResult {
        val readyOrCal = withTimeoutOrNull(timeoutMs) {
            combine(
                deviceRepository.linkState,
                deviceRepository.deviceStatus,
                deviceRepository.diagnostics,
            ) { _, _, _ ->
                resolveReadiness(ownerId, sourceExerciseId)
            }.first { res ->
                when (res) {
                    is PhysicalReadinessResult.Ready,
                    is PhysicalReadinessResult.CalibrationRequired,
                    is PhysicalReadinessResult.UnsupportedExercise,
                    -> true
                    is PhysicalReadinessResult.DeviceNotReady -> {
                        val phase = deviceRepository.linkState.value.phase
                        phase == DeviceConnectionState.FAILED || phase == DeviceConnectionState.DISCONNECTED
                    }
                }
            }
        } ?: return ReconnectWindowResult.Failed("Timed out waiting for healthy compensated IMU stream after reconnect.")

        return when (readyOrCal) {
            is PhysicalReadinessResult.Ready -> {
                when (val started = startSetWindow(ownerId, sessionId, exerciseId, sourceExerciseId, setIndex, consumerId, onDelivery, onWindowAllocated)) {
                    is StartWindowResult.Started -> ReconnectWindowResult.Started(started.context)
                    is StartWindowResult.Failed -> ReconnectWindowResult.Failed(started.reason)
                }
            }
            is PhysicalReadinessResult.CalibrationRequired -> ReconnectWindowResult.CalibrationRequired(readyOrCal.reason)
            is PhysicalReadinessResult.UnsupportedExercise -> ReconnectWindowResult.Failed(readyOrCal.reason)
            is PhysicalReadinessResult.DeviceNotReady -> ReconnectWindowResult.Failed(readyOrCal.reason)
        }
    }

    suspend fun finishSetWindow(expectedWindowId: String? = null): FinishSetWindowResult = mutex.withLock {
        val current = _activeContext.value ?: return@withLock FinishSetWindowResult(allAcknowledged = true)
        if (expectedWindowId != null && current.windowId != expectedWindowId) {
            return@withLock FinishSetWindowResult(allAcknowledged = true)
        }
        healthMonitorJob?.cancel()
        healthMonitorJob = null
        chartJob?.cancel()
        chartJob = null
        _windowLifecycleState.value = WindowLifecycleSnapshot(
            windowId = current.windowId,
            status = WindowLifecycleStatus.FINALIZING,
        )

        val report = pipelineAdapter.finishWindowAndAwaitPending(
            windowId = current.windowId,
            timeoutMs = ackTimeoutMs + 500L,
        )
        _activeContext.value = null
        deviceRepository.setActiveTrackingWindow("")
        _windowLifecycleState.value = WindowLifecycleSnapshot(
            windowId = current.windowId,
            status = WindowLifecycleStatus.IDLE,
        )
        _liveChartState.value = LiveMotionChartState(
            windowId = current.windowId,
            isPhysicalLiveActive = false,
            statusLabel = "Set finished",
        )
        val failure = if (report.hasUnresolvedOrLostDeliveries) {
            "Pending repetition acknowledgement did not complete cleanly (timedOut=${report.timedOutCount}, rejected=${report.rejectedCount}, canceled=${report.canceledCount}, failed=${report.recoverableFailureCount})."
        } else {
            null
        }
        FinishSetWindowResult(
            allAcknowledged = !report.hasUnresolvedOrLostDeliveries,
            report = report,
            failureReason = failure,
        )
    }

    suspend fun cancelSetWindow(expectedWindowId: String? = null) = mutex.withLock {
        val current = _activeContext.value ?: return@withLock
        if (expectedWindowId != null && current.windowId != expectedWindowId) return@withLock
        healthMonitorJob?.cancel()
        healthMonitorJob = null
        chartJob?.cancel()
        chartJob = null
        _activeContext.value = null
        deviceRepository.setActiveTrackingWindow("")
        pipelineAdapter.cancelWindow()
        _windowLifecycleState.value = WindowLifecycleSnapshot(
            windowId = current.windowId,
            status = WindowLifecycleStatus.CANCELED,
        )
        _liveChartState.value = LiveMotionChartState(
            windowId = current.windowId,
            isPhysicalLiveActive = false,
            statusLabel = "Window canceled",
        )
    }

    private suspend fun suspendWindowForHealthLoss(windowId: String, reason: String) {
        val didSuspend = mutex.withLock {
            val current = _activeContext.value ?: return@withLock false
            if (current.windowId != windowId) return@withLock false
            healthMonitorJob = null
            chartJob?.cancel()
            chartJob = null
            _activeContext.value = null
            deviceRepository.setActiveTrackingWindow("")
            pipelineAdapter.stopWindow()
            _windowLifecycleState.value = WindowLifecycleSnapshot(
                windowId = windowId,
                status = WindowLifecycleStatus.SUSPENDED,
                reason = reason,
            )
            _liveChartState.value = _liveChartState.value.copy(
                windowId = windowId,
                isPhysicalLiveActive = false,
                statusLabel = "Sensor paused: $reason",
            )
            true
        }
        if (didSuspend) {
            _windowHealthEvents.tryEmit(WindowHealthEvent.Suspended(windowId, reason))
        }
    }

    private fun startHealthMonitor(ctx: TrackingWindowContext) {
        healthMonitorJob?.cancel()
        healthMonitorJob = scope.launch {
            while (isActive) {
                delay(250L)
                val current = _activeContext.value ?: break
                if (current.windowId != ctx.windowId) break
                val link = deviceRepository.linkState.value
                val status = deviceRepository.deviceStatus.value
                val diag = deviceRepository.diagnostics.value
                val sampleRxMs = diag.lastSampleReceivedTimestampMs ?: diag.lastReceivedTimestampMs
                val failureReason = when {
                    (link.providerType != DeviceProviderType.REAL_BLE && link.providerType != DeviceProviderType.SIMULATED) ->
                        "Provider switched away from BLE"
                    link.connectionGeneration != ctx.connectionGeneration -> "BLE connection generation changed"
                    link.phase != DeviceConnectionState.CONNECTED -> "BLE link ${link.phase.name.lowercase()}"
                    status == null || !status.imuOk || status.calMotionErr -> "IMU hardware fault"
                    status.rawMode || diag.latestDeviceStatus?.rawMode == true -> "IMU entered RAW mode"
                    diag.calibrationPhase != CalibrationPhase.CALIBRATED -> "Firmware gyro calibration lost"
                    diag.streamState != ImuStreamState.STREAMING -> "IMU stream ${diag.streamState.name.lowercase()}"
                    diag.latestImuSample != null && diag.latestImuSample!!.streamEpoch != ctx.streamEpoch ->
                        "Stream epoch changed"
                    sampleRxMs != null &&
                        (timeProviderMs() - sampleRxMs) > maxSampleStalenessMs ->
                        "Sensor stream stalled"
                    else -> null
                }
                if (failureReason != null) {
                    suspendWindowForHealthLoss(ctx.windowId, failureReason)
                    break
                }
            }
        }
    }

    private fun startChartSampler(windowId: String, profile: ExerciseMotionProfile) {
        val signalLabel = profile.signalLabel
        val unitLabel = profile.signalUnitLabel
        val buffer = ArrayDeque<LiveMotionChartPoint>(MAX_LIVE_CHART_POINTS)
        var firstTsUs: Long? = null
        var lastTsUs: Long? = null
        var lastResets = pipelineAdapter.snapshot.value.discontinuityResets

        _liveChartState.value = LiveMotionChartState(
            windowId = windowId,
            isPhysicalLiveActive = true,
            signalLabel = signalLabel,
            unitLabel = unitLabel,
            points = emptyList(),
            statusLabel = "Live IMU (${profile.placement.displayName})",
        )

        chartJob = scope.launch {
            while (isActive) {
                delay(chartThrottleMs)
                val activeCtx = _activeContext.value
                if (activeCtx == null || activeCtx.windowId != windowId) {
                    _liveChartState.value = _liveChartState.value.copy(isPhysicalLiveActive = false)
                    break
                }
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
                    val dynamicStatus = when {
                        snap.invertedMotionDetected -> "Check orientation — reversed motion"
                        snap.lastRejectionReason != null && snap.completedReps == 0 -> snap.lastRejectionReason!!
                        else -> "Live IMU (${profile.placement.displayName})"
                    }
                    _liveChartState.value = LiveMotionChartState(
                        windowId = windowId,
                        isPhysicalLiveActive = true,
                        signalLabel = signalLabel,
                        unitLabel = unitLabel,
                        points = buffer.toList(),
                        statusLabel = dynamicStatus,
                    )
                }
            }
        }
    }

    companion object {
        const val MAX_LIVE_CHART_POINTS = 240
        const val METRIC_DEFINITION_PITCH_DEG_DYNAMIC_ACCEL_RESIDUAL =
            "PITCH_DEG_DYNAMIC_ACCEL_RESIDUAL"
    }
}
