package com.ayasheta.pulsesmartgym.core.data.device.ble

import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationError
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import kotlinx.coroutines.flow.Flow

sealed interface BleTransportEvent {
    data class DeviceDiscovered(val device: DeviceDescriptor) : BleTransportEvent
    data class GattConnected(
        val deviceId: String,
        val deviceName: String?,
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
    data class MtuNegotiated(
        val mtu: Int,
        val maxPayloadBytes: Int,
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
    data class ServicesDiscovered(
        val serviceUuids: List<String>,
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
    data class NotificationsSubscribed(
        val characteristicUuid: String,
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
    data class NotificationReceived(
        val characteristicUuid: String,
        val payload: ByteArray,
        val receivedAtEpochMs: Long = System.currentTimeMillis(),
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
    data class CharacteristicRead(
        val characteristicUuid: String,
        val payload: ByteArray,
        val receivedAtEpochMs: Long = System.currentTimeMillis(),
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
    data class CommandWriteCompleted(
        val characteristicUuid: String,
        val payload: ByteArray,
        val success: Boolean,
        val status: Int,
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
    data class Disconnected(
        val status: Int,
        val unexpected: Boolean,
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
    data class TransportOverflow(
        val droppedNotifications: Long,
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
    data class Error(
        val error: DeviceOperationError,
        val message: String,
        val connectionToken: Long = 0L,
    ) : BleTransportEvent
}

interface BleTransport {
    val events: Flow<BleTransportEvent>

    fun checkAvailabilityAndPermissions(): DeviceOperationResult
    suspend fun startScan(config: BleProtocolConfig): DeviceOperationResult
    suspend fun stopScan(): DeviceOperationResult
    suspend fun connect(deviceId: String, config: BleProtocolConfig): DeviceOperationResult
    suspend fun disconnect(): DeviceOperationResult
    suspend fun writeCommand(characteristicUuid: String, payload: ByteArray): Boolean
    suspend fun readCharacteristic(characteristicUuid: String): Boolean = false
    fun close()
}
