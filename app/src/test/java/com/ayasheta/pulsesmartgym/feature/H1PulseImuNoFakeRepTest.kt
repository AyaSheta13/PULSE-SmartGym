package com.ayasheta.pulsesmartgym.feature

import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceEvent
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuStreamState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class H1PulseImuNoFakeRepTest {

    @Test
    fun realPulseImuPayloads_updateImuStreamAndDiagnostics_withoutGeneratingReps() = runTest(UnconfinedTestDispatcher()) {
        val transport = TestTransport()
        val realSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            scope = backgroundScope,
            timeProviderMs = { 5_000L },
        )
        val repo = DefaultDeviceRepository(
            fakeDataSource = FakeDeviceDataSource(),
            realBleDataSource = realSource,
            scope = backgroundScope,
        )
        repo.selectProvider(DeviceProviderType.REAL_BLE)
        repo.setActiveTrackingWindow("session1_ex1_1")

        val repEvents = mutableListOf<DeviceEvent>()
        val imuSamples = mutableListOf<ImuSample>()
        backgroundScope.launch { repo.events.collect { repEvents.add(it) } }
        backgroundScope.launch { repo.imuSamples.collect { imuSamples.add(it) } }

        repo.startScan()
        transport.emit(
            BleTransportEvent.DeviceDiscovered(
                DeviceDescriptor(
                    id = "AA:BB:CC:DD:EE:01",
                    name = "PULSE-IMU-01",
                    profileLabel = "BLE GATT",
                    signalLabel = "-50 dBm",
                    providerType = DeviceProviderType.REAL_BLE,
                    isSimulated = false,
                ),
            ),
        )
        repo.connect("AA:BB:CC:DD:EE:01")
        transport.emit(BleTransportEvent.GattConnected("AA:BB:CC:DD:EE:01", "PULSE-IMU-01"))
        transport.emit(BleTransportEvent.MtuNegotiated(247, 244))
        transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID)))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID))
        transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID))

        assertEquals(DeviceConnectionState.CONNECTED, repo.linkState.value.phase)
        assertFalse(repo.linkState.value.capabilities.automaticRepEvents)
        assertFalse(repo.linkState.value.capabilities.batteryTelemetry)

        // Inject 20B Control & Status (ready, calibrated, streaming)
        val statusHex = "13 68 00 00 00 00 D3 FF 78 00 F1 FF 10 27 F7 00 3C 3C 00 00"
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                statusHex.hexToBytes(),
            ),
        )

        // Inject 20B IMU sample
        val imuHex = "09 01 01 00 40 42 0F 00 00 00 00 00 00 40 00 00 00 00 00 00"
        transport.emit(
            BleTransportEvent.NotificationReceived(
                BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                imuHex.hexToBytes(),
            ),
        )
        delay(50)

        assertEquals(1, imuSamples.size)
        assertEquals(0, repEvents.size)
        assertEquals(1L, repo.diagnostics.value.decodedSampleCount)
        assertEquals(0, repo.diagnostics.value.detectedRepCount)
        assertEquals(CalibrationPhase.CALIBRATED, repo.diagnostics.value.calibrationPhase)
        assertEquals(ImuStreamState.STREAMING, repo.diagnostics.value.streamState)
        assertTrue(repo.deviceStatus.value?.imuOk == true)
        repo.disconnect()
    }

    private fun String.hexToBytes(): ByteArray =
        trim().split(" ").map { it.toInt(16).toByte() }.toByteArray()

    private class TestTransport : BleTransport {
        private val _events = MutableSharedFlow<BleTransportEvent>(extraBufferCapacity = 64)
        override val events: Flow<BleTransportEvent> = _events.asSharedFlow()
        suspend fun emit(event: BleTransportEvent) = _events.emit(event)
        override fun checkAvailabilityAndPermissions() = DeviceOperationResult.Success
        override suspend fun startScan(config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun stopScan() = DeviceOperationResult.Success
        override suspend fun connect(deviceId: String, config: BleProtocolConfig) = DeviceOperationResult.Success
        override suspend fun disconnect() = DeviceOperationResult.Success
        override suspend fun writeCommand(characteristicUuid: String, payload: ByteArray) = true
        override fun close() = Unit
    }
}
