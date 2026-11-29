package com.ayasheta.pulsesmartgym.core.model.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

interface DeviceRepository {
    val activeProviderType: StateFlow<DeviceProviderType>
    val linkState: StateFlow<DeviceLinkState>
    val discoveredDevices: StateFlow<List<DeviceDescriptor>>
    val events: Flow<DeviceEvent>
    val isDemoSessionActive: StateFlow<Boolean>
    val diagnostics: StateFlow<HardwareDiagnosticsSnapshot>
    val imuSamples: Flow<ImuSample>
        get() = emptyFlow()
    val measurementInputs: Flow<ImuMeasurementInput>
        get() = emptyFlow()
    val deviceStatus: StateFlow<ImuDeviceStatus?>
        get() = MutableStateFlow(null)

    fun selectProvider(providerType: DeviceProviderType)
    suspend fun startScan(): DeviceOperationResult
    suspend fun stopScan(): DeviceOperationResult
    suspend fun connect(deviceId: String): DeviceOperationResult
    suspend fun cancelConnection(): DeviceOperationResult
    suspend fun disconnect(): DeviceOperationResult
    suspend fun reconnect(): DeviceOperationResult
    suspend fun sendCommand(command: PulseImuCommand): DeviceOperationResult =
        DeviceOperationResult.Failure(
            error = DeviceOperationError.INVALID_STATE,
            message = "Commands are not supported by this provider.",
        )
    fun setDemoSessionActive(active: Boolean)
    fun setActiveTrackingWindow(trackingWindowId: String)
    fun onOwnerChanged()
}
