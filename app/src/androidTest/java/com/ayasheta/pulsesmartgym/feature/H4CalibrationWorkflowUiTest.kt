package com.ayasheta.pulsesmartgym.feature

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleTransportEvent
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseImuPacketDecoder
import com.ayasheta.pulsesmartgym.core.data.di.PulseDataContainer
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.device.DeviceDescriptor
import com.ayasheta.pulsesmartgym.core.model.device.DeviceOperationResult
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationQualityConfig
import com.ayasheta.pulsesmartgym.feature.device.calibration.CalibrationWorkflowScreen
import com.ayasheta.pulsesmartgym.feature.device.calibration.CalibrationWorkflowViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
class H4CalibrationWorkflowUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun calibrationWorkflow_endToEndBleCalAndBaselineCapture_succeedsAndHandlesMotionRejection() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = PulseDataContainer.createIsolatedForTesting(context)
        try {
            val transport = UiCalTransport()
            val realSource = RealBleDeviceDataSource(
                transport = transport,
                initialConfig = BleProtocolConfig.pulseImuV1Config(),
            )
            val repo = DefaultDeviceRepository(
                fakeDataSource = FakeDeviceDataSource(),
                realBleDataSource = realSource,
            ).apply { selectProvider(DeviceProviderType.REAL_BLE) }

            val vm = CalibrationWorkflowViewModel(
                deviceRepository = repo,
                calibrationRepository = isolated.container.calibrationRepository,
                authRepository = isolated.container.authRepository,
                qualityConfig = CalibrationQualityConfig(
                    minAssessmentSamples = 10,
                    productionCaptureSamples = 15,
                    minCaptureDurationUs = 100_000L,
                ),
            )

            composeRule.setContent {
                PulseTheme {
                    CalibrationWorkflowScreen(
                        viewModel = vm,
                        onBackClick = {},
                        onContinueManualWorkout = {},
                    )
                }
            }

            // Connect physical BLE transport & emit healthy status
            runBlocking {
                isolated.container.authRepository.continueAsGuest()
                repo.startScan()
                transport.emit(
                    BleTransportEvent.DeviceDiscovered(
                        DeviceDescriptor(
                            id = "AA:BB:CC:DD:EE:01",
                            name = "PULSE-IMU-01",
                            profileLabel = "BLE GATT",
                            signalLabel = "-45 dBm",
                            providerType = DeviceProviderType.REAL_BLE,
                            isSimulated = false,
                        ),
                    ),
                )
                repo.connect("AA:BB:CC:DD:EE:01")
                transport.emit(BleTransportEvent.GattConnected("AA:BB:CC:DD:EE:01", "PULSE-IMU-01", connectionToken = 1L))
                transport.emit(BleTransportEvent.MtuNegotiated(247, 244, connectionToken = 1L))
                transport.emit(BleTransportEvent.ServicesDiscovered(listOf(BleProtocolConfig.PULSE_IMU_SERVICE_UUID), connectionToken = 1L))
                transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID, connectionToken = 1L))
                transport.emit(BleTransportEvent.NotificationsSubscribed(BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID, connectionToken = 1L))
                transport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        buildStatusPacket(flags = 0x11), // IMU_OK | STREAMING
                        connectionToken = 1L,
                    ),
                )
            }

            composeRule.waitUntil(5_000) {
                runCatching {
                    vm.uiState.value.isPhysicalBleConnected &&
                        vm.uiState.value.isStatusValidated &&
                        vm.uiState.value.isImuHealthy &&
                        vm.uiState.value.isStreamFresh
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag("cal_ex_ex_back_squat").performScrollTo().performClick()
            composeRule.waitForIdle()
            saveCalScreenshot("cal_step1_choose_exercise")
            composeRule.onNodeWithTag("button_cal_next_placement").performScrollTo().performClick()
            composeRule.onNodeWithText("Front or outer mid-thigh").assertIsDisplayed()
            saveCalScreenshot("cal_step2_mount_sensor")
            composeRule.onNodeWithTag("button_cal_next_orientation").performScrollTo().performClick()
            composeRule.onNodeWithTag("cal_orient_IDENTITY").performScrollTo().assertIsDisplayed()
            saveCalScreenshot("cal_step3_choose_orientation")

            // Confirm orientation -> Firmware Gyro Cal
            composeRule.onNodeWithTag("button_cal_next_firmware").performScrollTo().performClick()
            composeRule.onNodeWithTag("button_cal_next_baseline").assertIsNotEnabled()
            saveCalScreenshot("cal_step4_firmware_cal")

            // Send CAL and simulate firmware motion rejection first
            composeRule.onNodeWithTag("button_cal_send_ble_cal").performScrollTo().performClick()
            runBlocking {
                transport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        buildStatusPacket(flags = 0x09), // IMU_OK | CAL_MOTION_ERR
                        connectionToken = 1L,
                    ),
                )
            }
            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithTag("cal_firmware_error").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag("button_cal_next_baseline").assertIsNotEnabled()

            // Retry CAL -> Firmware reports CALIBRATED
            composeRule.onNodeWithTag("button_cal_send_ble_cal").performScrollTo().performClick()
            runBlocking {
                transport.emit(
                    BleTransportEvent.NotificationReceived(
                        BleProtocolConfig.PULSE_IMU_CONTROL_STATUS_CHAR_UUID,
                        buildStatusPacket(flags = 0x13), // IMU_OK | GYRO_CAL | STREAMING
                        connectionToken = 1L,
                    ),
                )
            }
            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithTag("button_cal_next_baseline").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag("button_cal_next_baseline").performScrollTo().performClick()

            // Drain the 2-packet mode-transition grace window from CAL before starting baseline capture
            runBlocking {
                for (warmup in 0 until 2) {
                    val payload = buildStationaryBatch5(seq = warmup + 1, t0Us = (warmup * 50_000L) + 900_000L)
                    transport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            payload,
                            connectionToken = 1L,
                        ),
                    )
                }
            }

            // Start stationary baseline capture and stream 15 stationary samples (3 x 5-sample packets)
            composeRule.onNodeWithTag("button_cal_start_capture").performScrollTo().performClick()
            composeRule.waitForIdle()
            runBlocking {
                kotlinx.coroutines.delay(50)
                for (pkt in 0 until 3) {
                    val payload = buildStationaryBatch5(seq = pkt + 3, t0Us = (pkt * 50_000L) + 1_000_000L)
                    transport.emit(
                        BleTransportEvent.NotificationReceived(
                            BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
                            payload,
                            connectionToken = 1L,
                        ),
                    )
                }
            }

            try {
                composeRule.waitUntil(5_000) {
                    runCatching {
                        composeRule.onNodeWithTag("cal_result_status").assertTextContains("Ready")
                        true
                    }.getOrDefault(false)
                }
            } catch (t: Throwable) {
                throw AssertionError(
                    "Timed out waiting for Ready. Actual state: stage=${vm.uiState.value.stage}, " +
                        "captured=${vm.uiState.value.capturedSamples}/${vm.uiState.value.targetSamples}, " +
                        "isCapturing=${vm.uiState.value.isCapturingBaseline}, " +
                        "isReady=${vm.uiState.value.isReadyForMeasurement}, " +
                        "issues=${vm.uiState.value.qualityReport?.issues}, " +
                        "readinessErr=${vm.uiState.value.readinessError}",
                    t,
                )
            }
            composeRule.onNodeWithTag("button_cal_manual_fallback").assertIsDisplayed()
            saveCalScreenshot("cal_step6_summary")
        } finally {
            isolated.close()
        }
    }

    private fun saveCalScreenshot(name: String) {
        val dir = java.io.File(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),
            "h8a_screenshots",
        ).apply { mkdirs() }
        val bmp = androidx.test.runner.screenshot.Screenshot.capture().bitmap
        java.io.File(dir, "$name.png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun buildStatusPacket(flags: Int): ByteArray =
        ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(flags.toByte())
            put(0x6A.toByte())
            putShort(0); putShort(0)
            putShort(0); putShort(0); putShort(0)
            putShort(10000)
            putShort(247)
            putInt(5000)
        }.array()

    private fun buildStationaryBatch5(seq: Int, t0Us: Long): ByteArray {
        val buf = ByteBuffer.allocate(8 + 5 * 14).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x81.toByte())
        buf.put(5.toByte())
        buf.putShort(seq.toShort())
        buf.putInt(t0Us.toInt())
        val azLsb = (9.80665 / PulseImuPacketDecoder.ACCEL_SCALE_MPS2_PER_LSB).toInt().toShort()
        for (i in 0 until 5) {
            buf.putShort((i * 10_000).toShort())
            buf.putShort(0); buf.putShort(0); buf.putShort(azLsb)
            buf.putShort(0); buf.putShort(0); buf.putShort(0)
        }
        return buf.array()
    }

    private class UiCalTransport : BleTransport {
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
