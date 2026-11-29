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
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Serializes all [MotionProcessingEngine] lifecycle and sample-processing operations onto a single
 * off-main-thread execution context, preventing concurrent state mutations and stale window leaks.
 *
 * Does NOT persist workout repetitions to Room or bind to SetExecution during H3/H4 (deferred to H5).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PulseMotionPipelineAdapter(
    private val deviceRepository: DeviceRepository,
    val engine: MotionProcessingEngine = PulseMotionProcessingEngine(),
    parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val engineDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) + engineDispatcher)
    private val windowSeq = AtomicLong(0L)

    /**
     * High-frequency diagnostic events (peaks, resets, rejections); slow collectors drop oldest.
     */
    private val _events = MutableSharedFlow<MeasurementEngineEvent>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: Flow<MeasurementEngineEvent> = _events.asSharedFlow()

    /**
     * Durable repetition-completion delivery channel for H5 workout integration; never silently dropped.
     */
    private val _repCompletedChannel = Channel<MeasurementEngineEvent.RepCompleted>(capacity = Channel.UNLIMITED)
    val repCompletedEvents: Flow<MeasurementEngineEvent.RepCompleted> = _repCompletedChannel.receiveAsFlow()

    val snapshot: StateFlow<MotionEngineSnapshot> get() = engine.snapshot

    private var collectionJob: Job? = null
    private var activeWindowId: String = ""
    private var activeGeneration: Long = 0L

    fun start(
        config: MotionProcessingConfig = MotionProcessingConfig(),
        calibration: MotionCalibrationState = MotionCalibrationState(),
    ) {
        val requestedGen = deviceRepository.linkState.value.connectionGeneration
        val newWindowId = "win-${windowSeq.incrementAndGet()}"

        scope.launch {
            collectionJob?.cancel()
            collectionJob = null

            activeWindowId = newWindowId
            activeGeneration = requestedGen
            engine.configure(config, calibration)
            engine.startWindow(connectionGeneration = requestedGen, streamEpoch = 0L, windowId = newWindowId)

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
                    val out = when (input) {
                        is ImuMeasurementInput.Sample -> engine.processSample(input.sample)
                        is ImuMeasurementInput.Discontinuity -> engine.handleDiscontinuity(input.event)
                    }
                    out.forEach { ev ->
                        _events.tryEmit(ev)
                        if (ev is MeasurementEngineEvent.RepCompleted) {
                            _repCompletedChannel.send(ev)
                        }
                    }
                }
            }
        }
    }

    suspend fun startAndAwaitReady(
        config: MotionProcessingConfig = MotionProcessingConfig(),
        calibration: MotionCalibrationState = MotionCalibrationState(),
    ) {
        start(config, calibration)
        withContext(engineDispatcher) { }
    }

    fun stop() {
        scope.launch {
            collectionJob?.cancel()
            collectionJob = null
            activeWindowId = ""
            engine.stopWindow()
        }
    }

    fun reset(reason: String = "Adapter reset") {
        scope.launch {
            engine.reset(reason)
        }
    }
}
