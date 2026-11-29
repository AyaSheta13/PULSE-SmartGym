package com.ayasheta.pulsesmartgym.feature

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.device.DeviceCapabilities
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceLinkState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.feature.device.DeviceUiState
import com.ayasheta.pulsesmartgym.feature.device.center.MyDeviceScreenContent
import com.ayasheta.pulsesmartgym.feature.device.diagnostics.HardwareDiagnosticsScreen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class H1PulseImuDiagnosticsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun diagnosticsScreen_displaysRealPulseImuTelemetryAndErrorsFromTransport() {
        val transport = UiTestRawTransport()
        val realSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
        )
        val repo = DefaultDeviceRepository(
            fakeDataSource = FakeDeviceDataSource(),
            realBleDataSource = realSource,
        )
        repo.selectProvider(DeviceProviderType.REAL_BLE)

        composeRule.setContent {
            PulseTheme {
                HardwareDiagnosticsScreen(
                    deviceRepository = repo,
                    realBleDeviceDataSource = realSource,
                    onBackClick = {},
                )
            }
        }

        runBlocking {
            repo.startScan()
            transport.emit(
                BleTransportEvent.DeviceDiscovered(
                    DeviceDescriptor(
                        id = "AA:BB:CC:DD:EE:01",
                        name = "PULSE-IMU-01",
                        profileLabel = "BLE GATT",
                        signalLabel = "-49 dBm",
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

            val statusHex = "13 68 00 00 00 00 D3 FF 78 00 F1 FF 10 27 F7 00 3C 3C 00 00"
            transport.emit(
                BleTransportEvent.NotificationReceived(
                    BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                    statusHex.hexToBytes(),
                ),
            )

            val batch5Hex = "89 05 64 00 40 4B 4C 00 00 00 64 00 38 FF 00 40 0A 00 EC FF 1E 00 10 27 C8 00 D4 FE AC 3F 19 00 D8 FF 3C 00 20 4E 2C 01 70 FE 48 3F 32 00 C4 FF 5A 00 30 75 90 01 0C FE E4 3E 4B 00 B0 FF 78 00 40 9C F4 01 A8 FD 80 3E 64 00 9C FF 96 00"
            transport.emit(
                BleTransportEvent.NotificationReceived(
                    BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                    batch5Hex.hexToBytes(),
                ),
            )
        }

        composeRule.waitUntil(5_000) {
            runCatching {
                composeRule.onNodeWithTag("diag_decoded_samples").assertTextContains("5")
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithText("REAL BLE").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_calibration_phase").assertTextContains("CALIBRATED")
        composeRule.onNodeWithTag("diag_stream_state").assertTextContains("STREAMING")
        composeRule.onNodeWithTag("diag_detected_reps").assertTextContains("0")
    }

    @Test
    fun myDeviceScreen_realPulseImuDoesNotClaimAutoTrackingReady() {
        composeRule.setContent {
            PulseTheme {
                MyDeviceScreenContent(
                    uiState = DeviceUiState(
                        activeProviderType = DeviceProviderType.REAL_BLE,
                        linkState = DeviceLinkState(
                            phase = DeviceConnectionState.CONNECTED,
                            providerType = DeviceProviderType.REAL_BLE,
                            isTelemetrySimulated = false,
                            isCalibrated = false,
                            selectedDevice = DeviceDescriptor(
                                id = "AA:BB:CC:DD:EE:01",
                                name = "PULSE-IMU-01",
                                profileLabel = "BLE GATT",
                                signalLabel = "-50 dBm",
                                providerType = DeviceProviderType.REAL_BLE,
                                isSimulated = false,
                                capabilities = DeviceCapabilities(automaticRepEvents = false),
                            ),
                            capabilities = DeviceCapabilities(automaticRepEvents = false),
                        ),
                    ),
                    onBackClick = {},
                    onSelectProvider = {},
                    onSearchAndConnectClick = {},
                    onEnterDemoSimulationClick = {},
                    onStartWorkoutWithAutoTracking = {},
                    onDisconnectClick = {},
                )
            }
        }
        composeRule.onNodeWithText("Raw IMU Telemetry Only (Auto-Tracking Disabled in H2)").assertIsDisplayed()
        composeRule.onNodeWithText("Start Manual Workout").assertIsDisplayed()
    }

    @Test
    fun diagnosticsScreen_h3SyntheticReplay_processesSamplesAndCountsRep() {
        val transport = UiTestRawTransport()
        val realSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
        )
        val repo = DefaultDeviceRepository(
            fakeDataSource = FakeDeviceDataSource(),
            realBleDataSource = realSource,
        )
        repo.selectProvider(DeviceProviderType.REAL_BLE)

        composeRule.setContent {
            PulseTheme {
                HardwareDiagnosticsScreen(
                    deviceRepository = repo,
                    realBleDeviceDataSource = realSource,
                    onBackClick = {},
                )
            }
        }

        composeRule.onNodeWithTag("button_diag_replay_h3").performScrollTo().performClick()
        composeRule.waitUntil(5_000) {
            runCatching {
                composeRule.onNodeWithTag("diag_h3_samples").assertTextContains("300 / 0")
                composeRule.onNodeWithTag("diag_h3_reps").assertTextContains("1 (1/0/0)")
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("diag_h3_fsm_phase").assertIsDisplayed()
    }

    private fun String.hexToBytes(): ByteArray =
        trim().split(" ").map { it.toInt(16).toByte() }.toByteArray()

    private class UiTestRawTransport : BleTransport {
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
