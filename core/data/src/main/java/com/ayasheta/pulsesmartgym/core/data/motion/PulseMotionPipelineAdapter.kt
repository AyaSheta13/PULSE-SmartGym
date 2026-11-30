package com.ayasheta.pulsesmartgym.core.data.motion

import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepository
import com.ayasheta.pulsesmartgym.core.model.device.ImuMeasurementInput
import com.ayasheta.pulsesmartgym.core.model.motion.MeasurementEngineEvent
import com.ayasheta.pulsesmartgym.core.model.motion.MotionCalibrationState
import com.ayasheta.pulsesmartgym.core.model.motion.MotionEngineSnapshot
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingEngine
import com.ayasheta.pulsesmartgym.core.model.motion.RepetitionMeasurement
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Single-owner, serialized motion-processing pipeline adapter.
 *
 * - Serializes all lifecycle & sample-processing mutations onto [engineDispatcher].
 * - Uses a bounded [Channel] (capacity = 64) for workout-critical [PendingRepDelivery] events
 *   with explicit single-consumer acknowledgement and window-boundary isolation.
 * - Separates high-frequency diagnostic [events] from durable repetition deliveries.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PulseMotionPipelineAdapter(
    private val deviceRepository: DeviceRepository,
    val engine: MotionProcessingEngine = PulseMotionProcessingEngine(),
    parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val engineDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    data class PendingRepDelivery(
        val eventId: String,
        val windowId: String,
        val measurement: RepetitionMeasurement,
        val ack: CompletableDeferred<Boolean> = CompletableDeferred(),
    )

    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) + engineDispatcher)
    private val windowSeq = AtomicLong(0L)
    private val eventSeq = AtomicLong(0L)

    /**
     * High-frequency diagnostic events (peaks, resets, rejections); slow collectors drop oldest.
     */
    private val _events = MutableSharedFlow<MeasurementEngineEvent>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: Flow<MeasurementEngineEvent> = _events.asSharedFlow()

    private val _deliveryErrors = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val deliveryErrors: Flow<String> = _deliveryErrors.asSharedFlow()

    private var repChannel = Channel<PendingRepDelivery>(
        capacity = REP_DELIVERY_CAPACITY,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    private val consumerRegistered = AtomicBoolean(false)
    private val pendingDeliveries = java.util.Collections.synchronizedList(mutableListOf<PendingRepDelivery>())

    val snapshot: StateFlow<MotionEngineSnapshot> get() = engine.snapshot

    private var collectionJob: Job? = null
    private var activeWindowId: String = ""
    private var activeGeneration: Long = 0L

    /**
     * Registers the single authoritative workout consumer for repetition deliveries.
     * Returns a [Job] that the caller (e.g. coordinator) cancels when tearing down.
     */
    fun attachAuthoritativeConsumer(
        consumerScope: CoroutineScope,
        onRepDelivered: suspend (PendingRepDelivery) -> Boolean,
    ): Job {
        check(consumerRegistered.compareAndSet(false, true)) {
            "Only one authoritative repetition consumer may be attached at a time"
        }
        return consumerScope.launch {
            try {
                while (true) {
                    val delivery = repChannel.receive()
                    val ok = try {
                        onRepDelivered(delivery)
                    } catch (t: Throwable) {
                        _deliveryErrors.tryEmit("Rep delivery failed for ${delivery.eventId}: ${t.message}")
                        false
                    }
                    delivery.ack.complete(ok)
                    pendingDeliveries.remove(delivery)
                    if (!ok) {
                        _deliveryErrors.tryEmit("Rep delivery unacknowledged for ${delivery.eventId}")
                    }
                }
            } finally {
                consumerRegistered.set(false)
            }
        }
    }

    /**
     * Legacy helper for tests without explicit coordinator attachment.
     */
    val repCompletedEvents: Flow<MeasurementEngineEvent.RepCompleted>
        get() = kotlinx.coroutines.flow.flow {
            check(!consumerRegistered.get()) {
                "Cannot collect legacy repCompletedEvents while an authoritative consumer is registered"
            }
            while (true) {
                val delivery = repChannel.receive()
                delivery.ack.complete(true)
                pendingDeliveries.remove(delivery)
                emit(MeasurementEngineEvent.RepCompleted(delivery.measurement))
            }
        }

    suspend fun configureAndStartWindow(
        config: MotionProcessingConfig = MotionProcessingConfig(),
        calibration: MotionCalibrationState = MotionCalibrationState(),
        windowId: String? = null,
        streamEpoch: Long = 0L,
        startBoundaryTimestampUs: Long? = null,
    ): MotionEngineSnapshot = withContext(engineDispatcher) {
        stopCurrentWindowLocked(reason = "Replaced by new window")
        val requestedGen = deviceRepository.linkState.value.connectionGeneration
        val newWindowId = windowId?.takeIf { it.isNotBlank() } ?: "win-${windowSeq.incrementAndGet()}"

        activeWindowId = newWindowId
        activeGeneration = requestedGen
        engine.configure(config, calibration)
        engine.startWindow(connectionGeneration = requestedGen, streamEpoch = streamEpoch, windowId = newWindowId)

        collectionJob = scope.launch {
            launch {
                deviceRepository.linkState.collect { link ->
                    if (activeWindowId != newWindowId) return@collect
                    if (link.providerType != DeviceProviderType.REAL_BLE ||
                        link.connectionGeneration != activeGeneration ||
                        link.phase == DeviceConnectionState.DISCONNECTED ||
                        link.phase == DeviceConnectionState.CONNECTION_LOST ||
                        link.phase == DeviceConnectionState.FAILED
                    ) {
                        engine.stopWindow()
                    }
                }
            }
            deviceRepository.measurementInputs.collect { input ->
                if (activeWindowId != newWindowId) return@collect
                if (activeGeneration != 0L && input.connectionGeneration != activeGeneration) return@collect
                if (input is ImuMeasurementInput.Sample &&
                    startBoundaryTimestampUs != null &&
                    input.sample.unwrappedTimestampUs <= startBoundaryTimestampUs
                ) {
                    return@collect
                }
                val out = when (input) {
                    is ImuMeasurementInput.Sample -> engine.processSample(input.sample)
                    is ImuMeasurementInput.Discontinuity -> engine.handleDiscontinuity(input.event)
                }
                for (ev in out) {
                    _events.tryEmit(ev)
                    if (ev is MeasurementEngineEvent.RepCompleted) {
                        val eventId = "${newWindowId}_rep_${eventSeq.incrementAndGet()}"
                        val delivery = PendingRepDelivery(
                            eventId = eventId,
                            windowId = newWindowId,
                            measurement = ev.measurement,
                        )
                        pendingDeliveries.add(delivery)
                        if (repChannel.trySend(delivery).isFailure) {
                            _deliveryErrors.tryEmit("Rep delivery queue full ($REP_DELIVERY_CAPACITY) for $eventId")
                            repChannel.send(delivery)
                        }
                    }
                }
            }
        }
        engine.snapshot.value
    }

    suspend fun startAndAwaitReady(
        config: MotionProcessingConfig = MotionProcessingConfig(),
        calibration: MotionCalibrationState = MotionCalibrationState(),
    ): MotionEngineSnapshot = configureAndStartWindow(config, calibration)

    suspend fun stopWindow(): MotionEngineSnapshot = withContext(engineDispatcher) {
        stopCurrentWindowLocked(reason = "Window stopped")
        engine.snapshot.value
    }

    suspend fun finishWindow(): MotionEngineSnapshot = withContext(engineDispatcher) {
        stopCurrentWindowLocked(reason = "Window finished")
        engine.snapshot.value
    }

    /**
     * Stops sample ingestion at the finish cutoff and awaits acknowledgement of all pending
     * repetition deliveries belonging to [windowId] (up to [timeoutMs]) before returning.
     */
    suspend fun finishWindowAndAwaitPending(
        windowId: String,
        timeoutMs: Long = 1_500L,
    ): MotionEngineSnapshot {
        withContext(engineDispatcher) {
            stopCurrentWindowLocked(reason = "Window finished")
        }
        val targets = synchronized(pendingDeliveries) {
            pendingDeliveries.filter { it.windowId == windowId }.toList()
        }
        if (targets.isNotEmpty()) {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
                targets.forEach { it.ack.await() }
            }
        }
        synchronized(pendingDeliveries) {
            pendingDeliveries.removeAll { it.windowId == windowId }
        }
        return engine.snapshot.value
    }

    suspend fun cancelWindow(): MotionEngineSnapshot = withContext(engineDispatcher) {
        stopCurrentWindowLocked(reason = "Window canceled")
        drainPendingRepQueue()
        engine.snapshot.value
    }

    suspend fun resetWindow(reason: String = "Window reset"): MotionEngineSnapshot = withContext(engineDispatcher) {
        drainPendingRepQueue()
        engine.reset(reason)
        engine.snapshot.value
    }

    fun start(
        config: MotionProcessingConfig = MotionProcessingConfig(),
        calibration: MotionCalibrationState = MotionCalibrationState(),
    ) {
        scope.launch { configureAndStartWindow(config, calibration) }
    }

    fun stop() {
        scope.launch { stopWindow() }
    }

    fun reset(reason: String = "Adapter reset") {
        scope.launch { resetWindow(reason) }
    }

    private fun stopCurrentWindowLocked(reason: String) {
        collectionJob?.cancel()
        collectionJob = null
        activeWindowId = ""
        engine.stopWindow()
        // Drain any stale unconsumed deliveries belonging to previous windows
        if (reason == "Window canceled" || reason == "Replaced by new window") {
            drainPendingRepQueue()
        }
    }

    private fun drainPendingRepQueue() {
        while (true) {
            val stale = repChannel.tryReceive().getOrNull() ?: break
            stale.ack.complete(false)
            pendingDeliveries.remove(stale)
        }
        synchronized(pendingDeliveries) {
            pendingDeliveries.forEach { it.ack.complete(false) }
            pendingDeliveries.clear()
        }
    }

    companion object {
        const val REP_DELIVERY_CAPACITY = 64
    }
}
