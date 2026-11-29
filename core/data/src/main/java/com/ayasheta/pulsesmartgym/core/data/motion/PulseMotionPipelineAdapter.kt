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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Connects [DeviceRepository.measurementInputs] (ordered BLE samples + discontinuities) to a
 * single [MotionProcessingEngine] instance off the Android main thread.
 *
 * Does NOT emit workout repetitions to Room or SetExecution in H3 (deferred to H4/H5).
 */
class PulseMotionPipelineAdapter(
    private val deviceRepository: DeviceRepository,
    val engine: MotionProcessingEngine = PulseMotionProcessingEngine(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val _events = MutableSharedFlow<MeasurementEngineEvent>(extraBufferCapacity = 128)
    val events: Flow<MeasurementEngineEvent> = _events.asSharedFlow()

    val snapshot: StateFlow<MotionEngineSnapshot> get() = engine.snapshot

    private var collectionJob: Job? = null

    fun start(
        config: MotionProcessingConfig = MotionProcessingConfig(),
        calibration: MotionCalibrationState = MotionCalibrationState(),
    ) {
        stop()
        engine.configure(config, calibration)
        val gen = deviceRepository.linkState.value.connectionGeneration
        engine.startWindow(connectionGeneration = gen, streamEpoch = 0L)

        collectionJob = scope.launch {
            launch {
                deviceRepository.linkState.collect { link ->
                    if (link.providerType != DeviceProviderType.REAL_BLE ||
                        link.phase == DeviceConnectionState.DISCONNECTED ||
                        link.phase == DeviceConnectionState.CONNECTION_LOST ||
                        link.phase == DeviceConnectionState.FAILED
                    ) {
                        engine.stopWindow()
                    }
                }
            }
            deviceRepository.measurementInputs.collect { input ->
                val out = when (input) {
                    is ImuMeasurementInput.Sample -> engine.processSample(input.sample)
                    is ImuMeasurementInput.Discontinuity -> engine.handleDiscontinuity(input.event)
                }
                out.forEach { _events.tryEmit(it) }
            }
        }
    }

    fun stop() {
        collectionJob?.cancel()
        collectionJob = null
        engine.stopWindow()
    }
}
