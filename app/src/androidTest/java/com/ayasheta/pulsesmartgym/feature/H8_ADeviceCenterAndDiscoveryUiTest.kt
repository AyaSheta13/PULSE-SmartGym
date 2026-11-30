package com.ayasheta.pulsesmartgym.feature

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.device.DeviceCapabilities
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceLinkState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDiagnosticsSnapshot
import com.ayasheta.pulsesmartgym.core.model.device.ImuDeviceStatus
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuSampleQuality
import com.ayasheta.pulsesmartgym.core.model.device.ImuStreamState
import com.ayasheta.pulsesmartgym.feature.device.DeviceUiState
import com.ayasheta.pulsesmartgym.feature.device.DiscoveryScreenStage
import com.ayasheta.pulsesmartgym.feature.device.center.MyDeviceScreenContent
import com.ayasheta.pulsesmartgym.feature.device.discovery.DeviceDiscoveryScreenContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * H8-A UI State Matrix & Visual QA screenshot capture for MyDeviceScreen & DeviceDiscoveryScreen.
 */
@RunWith(AndroidJUnit4::class)
class H8_ADeviceCenterAndDiscoveryUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun saveScreenshot(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.getExternalFilesDir(null), "h8a_screenshots").apply { mkdirs() }
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(dir, "$name.png")).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private val physicalDevice = DeviceDescriptor(
        id = "AA:BB:CC:DD:EE:01",
        name = "PULSE-IMU-01",
        profileLabel = "BLE",
        signalLabel = "-52 dBm",
        providerType = DeviceProviderType.REAL_BLE,
        isSimulated = false,
    )

    @Test
    fun myDevice_disconnectedRealBle_hasNoCalibrationCtaAndNoSimulatorLeaks() {
        val uiState = DeviceUiState(
            activeProviderType = DeviceProviderType.REAL_BLE,
            linkState = DeviceLinkState(
                providerType = DeviceProviderType.REAL_BLE,
                phase = DeviceConnectionState.DISCONNECTED,
            ),
        )

        composeRule.setContent {
            PulseTheme {
                MyDeviceScreenContent(
                    uiState = uiState,
                    onBackClick = {},
                    onSelectProvider = {},
                    onSearchAndConnectClick = {},
                    onEnterDemoSimulationClick = {},
                    onStartWorkoutWithAutoTracking = {},
                    onDisconnectClick = {},
                )
            }
        }

        composeRule.onNodeWithTag("button_search_connect_device").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasText("Auto-Tracking Disabled in H2", substring = true)).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("button_open_calibration_workflow")).fetchSemanticsNodes().size)
        saveScreenshot("h8a_my_device_disconnected_ble")
    }

    @Test
    fun myDevice_connectedPhysicalHealthy_showsTruthfulReadinessAndCalibrationCta() {
        val sample = ImuSample(
            deviceTimestampUs = 1_000_000L,
            unwrappedTimestampUs = 1_000_000L,
            sequenceNumber = 42,
            batchSampleIndex = 0,
            connectionGeneration = 1L,
            streamEpoch = 1L,
            rawAx = 0,
            rawAy = 0,
            rawAz = 16384,
            rawGx = 0,
            rawGy = 0,
            rawGz = 0,
            accelXMps2 = 0.0,
            accelYMps2 = 0.0,
            accelZMps2 = 9.80665,
            gyroXDps = 0.1,
            gyroYDps = 0.0,
            gyroZDps = -0.1,
            quality = ImuSampleQuality(
                imuError = false,
                saturated = false,
                calibrating = false,
                gyroCalApplied = true,
                rawMode = false,
            ),
            origin = HardwareDataOrigin.REAL_BLE,
        )
        val status = ImuDeviceStatus(
            rawFlags = 0x13,
            imuOk = true,
            gyroCal = true,
            calibrating = false,
            calMotionErr = false,
            streaming = true,
            rawMode = false,
            nonStdWhoAmI = false,
            satSeen = false,
            whoAmI = 0x6A,
            i2cErrorCount = 0,
            droppedPacketsFirmware = 0,
            gyroBiasXDps = 0.0,
            gyroBiasYDps = 0.0,
            gyroBiasZDps = 0.0,
            actualRateHz = 100.0,
            negotiatedMtu = 247,
            uptimeMs = 5000L,
        )
        val uiState = DeviceUiState(
            activeProviderType = DeviceProviderType.REAL_BLE,
            linkState = DeviceLinkState(
                providerType = DeviceProviderType.REAL_BLE,
                phase = DeviceConnectionState.CONNECTED,
                selectedDevice = physicalDevice,
                isCalibrated = true,
                capabilities = DeviceCapabilities(
                    automaticRepEvents = true,
                    fullPartialClassification = true,
                ),
            ),
            diagnostics = HardwareDiagnosticsSnapshot(
                initialStatusValidated = true,
                streamState = ImuStreamState.STREAMING,
                latestImuSample = sample,
            ),
            deviceStatus = status,
        )

        composeRule.setContent {
            PulseTheme {
                MyDeviceScreenContent(
                    uiState = uiState,
                    onBackClick = {},
                    onSelectProvider = {},
                    onSearchAndConnectClick = {},
                    onEnterDemoSimulationClick = {},
                    onStartWorkoutWithAutoTracking = {},
                    onDisconnectClick = {},
                )
            }
        }

        composeRule.onNodeWithText("Healthy").assertIsDisplayed()
        composeRule.onNodeWithText("Active").assertIsDisplayed()
        composeRule.onNodeWithText("Calibrated").assertIsDisplayed()
        composeRule.onNodeWithText("Ready").assertIsDisplayed()
        composeRule.onNodeWithTag("button_open_calibration_workflow").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasText("H2", substring = true)).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasText("BLE GATT", substring = true)).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasText("Developer", substring = true)).fetchSemanticsNodes().size)
        saveScreenshot("h8a_my_device_connected_healthy")
    }

    @Test
    fun deviceDiscovery_connectedRealBle_showsTruthfulBleDetails() {
        val status = ImuDeviceStatus(
            rawFlags = 0x13,
            imuOk = true,
            gyroCal = true,
            calibrating = false,
            calMotionErr = false,
            streaming = true,
            rawMode = false,
            nonStdWhoAmI = false,
            satSeen = false,
            whoAmI = 0x6A,
            i2cErrorCount = 0,
            droppedPacketsFirmware = 0,
            gyroBiasXDps = 0.0,
            gyroBiasYDps = 0.0,
            gyroBiasZDps = 0.0,
            actualRateHz = 100.0,
            negotiatedMtu = 247,
            uptimeMs = 5000L,
        )
        val uiState = DeviceUiState(
            activeProviderType = DeviceProviderType.REAL_BLE,
            discoveryStage = DiscoveryScreenStage.CONNECTED_SUCCESS,
            linkState = DeviceLinkState(
                providerType = DeviceProviderType.REAL_BLE,
                phase = DeviceConnectionState.CONNECTED,
                selectedDevice = physicalDevice,
                isCalibrated = true,
                capabilities = DeviceCapabilities(automaticRepEvents = true),
            ),
            diagnostics = HardwareDiagnosticsSnapshot(
                initialStatusValidated = true,
                streamState = ImuStreamState.STREAMING,
            ),
            deviceStatus = status,
        )

        composeRule.setContent {
            PulseTheme {
                DeviceDiscoveryScreenContent(
                    uiState = uiState,
                    onBackClick = {},
                    onRescanClick = {},
                    onCancelSearchClick = {},
                    onToggleTroubleshooting = {},
                    onSimulateNoDevicesClick = {},
                    onConnectDeviceClick = {},
                    onCancelConnectionClick = {},
                    onSimulateTimeoutClick = {},
                    onRetryConnectionClick = {},
                    onCancelFailedClick = {},
                    onContinueToWorkout = {},
                    onViewInDeviceCenter = {},
                    onContinueWithoutDevice = {},
                    onSwitchToSimulatorClick = {},
                    onRequestPermissionsClick = {},
                    onEnableBluetoothClick = {},
                )
            }
        }

        composeRule.onNodeWithText("Connection Details (PULSE-IMU-01)").assertIsDisplayed()
        composeRule.onNodeWithText("Connected").assertIsDisplayed()
        composeRule.onNodeWithText("Healthy").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasText("Simulated Link", substring = true)).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasText("BLE GATT", substring = true)).fetchSemanticsNodes().size)
        saveScreenshot("h8a_discovery_connected_ble")
    }

    @Test
    fun deviceDiscovery_connectionFailedRealBle_showsRealFailureWithoutSimulatorCode() {
        val uiState = DeviceUiState(
            activeProviderType = DeviceProviderType.REAL_BLE,
            discoveryStage = DiscoveryScreenStage.CONNECTION_FAILED,
            linkState = DeviceLinkState(
                providerType = DeviceProviderType.REAL_BLE,
                phase = DeviceConnectionState.FAILED,
                failureReason = "GATT service discovery timed out.",
            ),
        )

        composeRule.setContent {
            PulseTheme {
                DeviceDiscoveryScreenContent(
                    uiState = uiState,
                    onBackClick = {},
                    onRescanClick = {},
                    onCancelSearchClick = {},
                    onToggleTroubleshooting = {},
                    onSimulateNoDevicesClick = {},
                    onConnectDeviceClick = {},
                    onCancelConnectionClick = {},
                    onSimulateTimeoutClick = {},
                    onRetryConnectionClick = {},
                    onCancelFailedClick = {},
                    onContinueToWorkout = {},
                    onViewInDeviceCenter = {},
                    onContinueWithoutDevice = {},
                    onSwitchToSimulatorClick = {},
                    onRequestPermissionsClick = {},
                    onEnableBluetoothClick = {},
                )
            }
        }

        composeRule.onAllNodes(androidx.compose.ui.test.hasText("GATT service discovery timed out."))[0].assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(androidx.compose.ui.test.hasText("SIM_TIMEOUT_0x18", substring = true)).fetchSemanticsNodes().size)
        saveScreenshot("h8a_discovery_failed_ble")
    }
}
