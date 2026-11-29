package com.ayasheta.pulsesmartgym.feature.device.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionProcessingEngine
import com.ayasheta.pulsesmartgym.core.designsystem.component.button.Button as PulsePrimaryButton
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepository
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDataOrigin
import com.ayasheta.pulsesmartgym.core.model.device.HardwareDiagnosticsSnapshot
import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import com.ayasheta.pulsesmartgym.core.model.device.ImuSampleQuality
import com.ayasheta.pulsesmartgym.core.model.device.PulseImuCommand
import com.ayasheta.pulsesmartgym.core.model.motion.MotionEngineSnapshot
import com.ayasheta.pulsesmartgym.core.model.motion.MotionProcessingConfig
import com.ayasheta.pulsesmartgym.feature.workout.components.WorkoutPalette
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.launch

@Composable
fun HardwareDiagnosticsScreen(
    deviceRepository: DeviceRepository,
    realBleDeviceDataSource: RealBleDeviceDataSource,
    onBackClick: () -> Unit,
) {
    val diagnostics by deviceRepository.diagnostics.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var replaySeq by remember { mutableStateOf(1) }
    var copiedFeedback by remember { mutableStateOf(false) }
    val isolatedMotionEngine = remember {
        PulseMotionProcessingEngine().apply {
            configure(MotionProcessingConfig())
        }
    }
    val motionSnapshot by isolatedMotionEngine.snapshot.collectAsStateWithLifecycle()

    HardwareDiagnosticsContent(
        diagnostics = diagnostics,
        motionSnapshot = motionSnapshot,
        copiedFeedback = copiedFeedback,
        onBackClick = onBackClick,
        onSendCommand = { cmd ->
            copiedFeedback = false
            scope.launch {
                deviceRepository.sendCommand(cmd)
            }
        },
        onStartCapture = {
            copiedFeedback = false
            realBleDeviceDataSource.startCapture("pulse_h2")
        },
        onStopCapture = {
            copiedFeedback = false
            scope.launch {
                realBleDeviceDataSource.stopCapture()
            }
        },
        onExportCapture = {
            val dirPath = diagnostics.lastCaptureDirPath
            if (!dirPath.isNullOrBlank()) {
                exportCaptureDirectory(context, File(dirPath))
            }
        },
        onReplaySampleImu = {
            val payload = encodeSamplePulseImuSinglePacket(sequenceNumber = replaySeq++)
            realBleDeviceDataSource.replayRawPayloadForDiagnostics(
                payload = payload,
                characteristicUuid = BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
            )
            copiedFeedback = false
        },
        onReplayMalformedPacket = {
            val badPayload = byteArrayOf(0x01, 0x01, 0x00, 0x01, 0xFF.toByte())
            realBleDeviceDataSource.replayRawPayloadForDiagnostics(
                payload = badPayload,
                characteristicUuid = BleProtocolConfig.PULSE_IMU_DATA_CHAR_UUID,
            )
            copiedFeedback = false
        },
        onResetCounters = {
            realBleDeviceDataSource.resetDiagnosticsCounters()
            isolatedMotionEngine.reset("Diagnostics reset")
            copiedFeedback = false
        },
        onReplayMotionDemo = {
            isolatedMotionEngine.startWindow(connectionGeneration = 0L, streamEpoch = 1L)
            val samples = generateSyntheticCurlSamples()
            isolatedMotionEngine.processBatch(samples)
        },
        onCopyReport = {
            val reportText = formatDiagnosticsReport(diagnostics)
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("PULSE Hardware Diagnostics", reportText))
            copiedFeedback = true
        },
    )
}

@Composable
fun HardwareDiagnosticsContent(
    diagnostics: HardwareDiagnosticsSnapshot,
    motionSnapshot: MotionEngineSnapshot = MotionEngineSnapshot(),
    copiedFeedback: Boolean,
    onBackClick: () -> Unit,
    onSendCommand: (PulseImuCommand) -> Unit = {},
    onStartCapture: () -> Unit = {},
    onStopCapture: () -> Unit = {},
    onExportCapture: () -> Unit = {},
    onReplaySampleImu: () -> Unit,
    onReplayMalformedPacket: () -> Unit,
    onReplayMotionDemo: () -> Unit = {},
    onResetCounters: () -> Unit,
    onCopyReport: () -> Unit,
) {
    val originBadge = when (diagnostics.dataOrigin) {
        HardwareDataOrigin.REAL_BLE -> "REAL BLE" to Color(0xFF16A34A)
        HardwareDataOrigin.RAW_REPLAY -> "RAW REPLAY (DEV)" to Color(0xFF2563EB)
        HardwareDataOrigin.SIMULATED -> "SIMULATED" to Color(0xFFD97706)
        HardwareDataOrigin.NONE -> "NO TELEMETRY" to Color(0xFF6B7280)
    }
    val isConnected = diagnostics.connectionState == DeviceConnectionState.CONNECTED
    val status = diagnostics.latestDeviceStatus
    val sample = diagnostics.latestImuSample

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFFAF8F7))
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onBackClick)
                            .testTag("button_diagnostics_back"),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            text = "<",
                            style = PulseTheme.typography.cardTitle.copy(
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.TextPrimary,
                            ),
                        )
                    }
                    BasicText(
                        text = "Hardware Diagnostics (Dev)",
                        style = PulseTheme.typography.cardTitle.copy(
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = WorkoutPalette.TextPrimary,
                        ),
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(originBadge.second.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .testTag("diagnostics_origin_badge"),
                ) {
                    BasicText(
                        text = originBadge.first,
                        style = PulseTheme.typography.label.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = originBadge.second,
                        ),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DiagCard(title = "Connection & GATT Pipeline") {
                DiagRow("Provider", diagnostics.providerType.name)
                DiagRow("Connection State", diagnostics.connectionState.name, tag = "diag_connection_state")
                DiagRow("Stream State", diagnostics.streamState.name, tag = "diag_stream_state")
                DiagRow("Device Name", diagnostics.deviceName ?: "—")
                DiagRow("Device Address", diagnostics.deviceAddress ?: "—")
                DiagRow("Protocol Confirmed", if (diagnostics.protocolConfirmed) "Yes (PULSE-IMU-01 v1)" else "No")
                DiagRow("Discovered Service", diagnostics.discoveredServiceUuid ?: diagnostics.serviceDiscoveryStatus)
                DiagRow(
                    "Subscriptions",
                    "Ctrl=${if (diagnostics.controlStatusSubscribed) "OK" else "No"} | IMU=${if (diagnostics.imuDataSubscribed) "OK" else "No"}",
                )
                DiagRow(
                    "Status / IMU Health",
                    "Init=${diagnostics.initialStatusValidated} | Healthy=${diagnostics.imuHealthy}",
                )
                DiagRow(
                    "MTU (Req / Neg)",
                    "${diagnostics.requestedMtu ?: "—"} / ${diagnostics.negotiatedMtu ?: "—"}",
                    tag = "diag_mtu",
                )
                DiagRow(
                    "Last Command",
                    diagnostics.lastCommandStatus.command?.let {
                        "${it.label}: ${diagnostics.lastCommandStatus.state.name}"
                    } ?: "—",
                    tag = "diag_last_command",
                )
                DiagRow("Last Error", diagnostics.lastError ?: "None", tag = "diag_last_error")
            }

            DiagCard(title = "Live IMU (100 Hz 6-Axis)") {
                DiagRow(
                    "AX / AY / AZ (raw)",
                    sample?.let { "${it.rawAx}, ${it.rawAy}, ${it.rawAz}" } ?: "—",
                    tag = "diag_imu_accel_raw",
                )
                DiagRow(
                    "AX / AY / AZ (m/s²)",
                    sample?.let {
                        "${"%.2f".format(it.accelXMps2)}, ${"%.2f".format(it.accelYMps2)}, ${"%.2f".format(it.accelZMps2)}"
                    } ?: "—",
                    tag = "diag_imu_accel_mps2",
                )
                DiagRow(
                    "GX / GY / GZ (raw)",
                    sample?.let { "${it.rawGx}, ${it.rawGy}, ${it.rawGz}" } ?: "—",
                    tag = "diag_imu_gyro_raw",
                )
                DiagRow(
                    "GX / GY / GZ (°/s)",
                    sample?.let {
                        "${"%.2f".format(it.gyroXDps)}, ${"%.2f".format(it.gyroYDps)}, ${"%.2f".format(it.gyroZDps)}"
                    } ?: "—",
                    tag = "diag_imu_gyro_dps",
                )
                DiagRow(
                    "Device / Observed Rate",
                    "${status?.let { "%.2f Hz".format(it.actualRateHz) } ?: "—"} / ${"%.2f Hz".format(diagnostics.androidObservedSampleRateHz)}",
                    tag = "diag_sample_rates",
                )
                DiagRow(
                    "Seq / Timestamp (us)",
                    "${diagnostics.latestSequenceNumber ?: "—"} / ${diagnostics.latestSensorTimestampUs ?: "—"}",
                )
                DiagRow(
                    "Packet Size / Samples",
                    "${diagnostics.latestPacketSizeBytes ?: "—"} B / ${diagnostics.latestSamplesPerPacket ?: "—"}",
                )
                if (diagnostics.recentImuSamples.size >= 2) {
                    Spacer(Modifier.height(4.dp))
                    ImuSixAxisPreview(samples = diagnostics.recentImuSamples)
                }
            }

            DiagCard(title = "Device Health & Calibration") {
                DiagRow("Calibration Phase", diagnostics.calibrationPhase.name, tag = "diag_calibration_phase")
                DiagRow("Calibration Detail", diagnostics.calibrationStatus)
                DiagRow(
                    "WHO_AM_I / IMU_OK",
                    status?.let { "0x%02X / ${it.imuOk}".format(it.whoAmI) } ?: "—",
                )
                DiagRow(
                    "GYRO_CAL / CALIBRATING",
                    status?.let { "${it.gyroCal} / ${it.calibrating}" } ?: "—",
                )
                DiagRow(
                    "CAL_MOTION_ERR / SAT_SEEN",
                    status?.let { "${it.calMotionErr} / ${it.satSeen}" } ?: "—",
                )
                DiagRow(
                    "RAW_MODE / STREAMING",
                    status?.let { "${it.rawMode} / ${it.streaming}" } ?: "—",
                    tag = "diag_streaming_status",
                )
                DiagRow(
                    "Gyro Bias (°/s)",
                    status?.let {
                        "${"%.2f".format(it.gyroBiasXDps)}, ${"%.2f".format(it.gyroBiasYDps)}, ${"%.2f".format(it.gyroBiasZDps)}"
                    } ?: "—",
                )
                DiagRow(
                    "Uptime / I2C Errors",
                    status?.let { "${it.uptimeMs} ms / ${it.i2cErrorCount}" } ?: "—",
                )
            }

            DiagCard(title = "Stream Integrity & Counters") {
                DiagRow("Incoming Notifications", diagnostics.incomingPacketCount.toString(), tag = "diag_incoming_packets")
                DiagRow("Decoded Samples", diagnostics.decodedSampleCount.toString(), tag = "diag_decoded_samples")
                DiagRow("Accepted Samples", diagnostics.acceptedSampleCount.toString(), tag = "diag_accepted_samples")
                DiagRow("Rejected Packets", diagnostics.rejectedPacketCount.toString(), tag = "diag_rejected_packets")
                DiagRow("Invalid Packets", diagnostics.invalidPacketCount.toString(), tag = "diag_invalid_packets")
                DiagRow("Duplicate Packets", diagnostics.duplicatePacketCount.toString(), tag = "diag_duplicate_packets")
                DiagRow("Out-of-Order Packets", diagnostics.outOfOrderPacketCount.toString())
                DiagRow("Invalid Timestamps", diagnostics.invalidTimestampPacketCount.toString())
                DiagRow("Observed Packet Gaps", diagnostics.droppedPacketCount.toString(), tag = "diag_packet_gaps")
                DiagRow("Firmware Notify Drops", diagnostics.firmwareDroppedPackets.toString())
                DiagRow("Android Queue Overflow", diagnostics.androidQueueOverflowCount.toString())
                DiagRow("Consumer Stream Drops", diagnostics.imuSampleConsumerDroppedCount.toString())
                DiagRow(
                    "Interval Mean / P99 (ms)",
                    "${diagnostics.meanSampleIntervalMs?.let { "%.2f".format(it) } ?: "—"} / ${diagnostics.p99SampleIntervalMs?.let { "%.2f".format(it) } ?: "—"}",
                )
                DiagRow("Detected Reps (Legacy)", diagnostics.detectedRepCount.toString(), tag = "diag_detected_reps")
                DiagRow("Last Timestamp (ms)", diagnostics.lastReceivedTimestampMs?.toString() ?: "—")
            }

            DiagCard(title = "Last Raw & Decoded Packet") {
                BasicText(
                    text = "Raw Hex: ${diagnostics.lastPacketHex ?: "None"}",
                    style = PulseTheme.typography.label.copy(
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = WorkoutPalette.TextPrimary,
                    ),
                    modifier = Modifier.testTag("diag_last_packet_hex"),
                )
                BasicText(
                    text = "Raw Sensor: ${diagnostics.lastRawSensorSummary ?: "—"}",
                    style = PulseTheme.typography.label.copy(
                        fontSize = 12.sp,
                        color = WorkoutPalette.TextMuted,
                    ),
                )
                BasicText(
                    text = "Decoded: ${diagnostics.lastDecodedValuesSummary ?: "—"}",
                    style = PulseTheme.typography.label.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = WorkoutPalette.TextPrimary,
                    ),
                    modifier = Modifier.testTag("diag_last_decoded"),
                )
            }

            DiagCard(title = "Physical Device Commands (Control & Status)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryActionButton(
                        label = "Calibrate (CAL)",
                        enabled = isConnected,
                        onClick = { onSendCommand(PulseImuCommand.CAL) },
                        modifier = Modifier.weight(1f).testTag("button_cmd_cal"),
                    )
                    SecondaryActionButton(
                        label = "Reset (RST)",
                        enabled = isConnected,
                        onClick = { onSendCommand(PulseImuCommand.RST) },
                        modifier = Modifier.weight(1f).testTag("button_cmd_rst"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryActionButton(
                        label = "RAW0 (Comp)",
                        enabled = isConnected,
                        onClick = { onSendCommand(PulseImuCommand.RAW0) },
                        modifier = Modifier.weight(1f).testTag("button_cmd_raw0"),
                    )
                    SecondaryActionButton(
                        label = "RAW1 (Raw)",
                        enabled = isConnected,
                        onClick = { onSendCommand(PulseImuCommand.RAW1) },
                        modifier = Modifier.weight(1f).testTag("button_cmd_raw1"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryActionButton(
                        label = "Start Stream",
                        enabled = isConnected,
                        onClick = { onSendCommand(PulseImuCommand.START) },
                        modifier = Modifier.weight(1f).testTag("button_cmd_start"),
                    )
                    SecondaryActionButton(
                        label = "Stop Stream",
                        enabled = isConnected,
                        onClick = { onSendCommand(PulseImuCommand.STOP) },
                        modifier = Modifier.weight(1f).testTag("button_cmd_stop"),
                    )
                }
                SecondaryActionButton(
                    label = if (copiedFeedback) "Copied Diagnostics Report!" else "Copy Diagnostics Report",
                    onClick = onCopyReport,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("button_diag_copy"),
                )
            }

            DiagCard(title = "H2 Physical Raw Data Capture") {
                DiagRow("Capture State", if (diagnostics.isCapturing) "RECORDING" else "Idle", tag = "diag_capture_state")
                DiagRow("Elapsed", "${diagnostics.captureElapsedMs / 1000.0} s")
                DiagRow("Captured Packets / Samples", "${diagnostics.capturedPacketCount} / ${diagnostics.capturedSampleCount}")
                DiagRow("Write Errors / Overflows", "${diagnostics.captureErrorCount} / ${diagnostics.captureOverflowCount}")
                if (!diagnostics.lastCaptureDirPath.isNullOrBlank()) {
                    DiagRow("Capture Dir", File(diagnostics.lastCaptureDirPath!!).name)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryActionButton(
                        label = "Start Capture",
                        enabled = !diagnostics.isCapturing,
                        onClick = onStartCapture,
                        modifier = Modifier.weight(1f).testTag("button_capture_start"),
                    )
                    SecondaryActionButton(
                        label = "Stop Capture",
                        enabled = diagnostics.isCapturing,
                        onClick = onStopCapture,
                        modifier = Modifier.weight(1f).testTag("button_capture_stop"),
                    )
                }
                SecondaryActionButton(
                    label = "Export Capture (.zip)",
                    enabled = !diagnostics.isCapturing && !diagnostics.lastCaptureDirPath.isNullOrBlank(),
                    onClick = onExportCapture,
                    modifier = Modifier.fillMaxWidth().testTag("button_capture_export"),
                )
            }

            DiagCard(title = "H3 Motion Engine Diagnostics (Dev / Isolated)") {
                DiagRow("Profile & Revision", "${motionSnapshot.profileId} v${motionSnapshot.profileVersion} (cfg ${motionSnapshot.configRevision})")
                DiagRow("Measurement Eligibility", motionSnapshot.measurementEligibility.name)
                DiagRow("Rejection Reason", motionSnapshot.lastRejectionReason ?: "—")
                DiagRow("Physical Validation", "Pending H6 physical trials")
                DiagRow("FSM Phase", motionSnapshot.fsmPhase.name, tag = "diag_h3_fsm_phase")
                DiagRow(
                    "Processed / Rejected",
                    "${motionSnapshot.processedSamples} / ${motionSnapshot.rejectedSamples}",
                    tag = "diag_h3_samples",
                )
                DiagRow("Discontinuity Resets", motionSnapshot.discontinuityResets.toString())
                DiagRow(
                    "Roll / Pitch (°)",
                    motionSnapshot.latestSample?.let {
                        "${"%.2f".format(it.rollDeg)} / ${"%.2f".format(it.pitchDeg)}"
                    } ?: "—",
                )
                DiagRow(
                    "Reps (Full / Partial / Inc)",
                    "${motionSnapshot.completedReps} (${motionSnapshot.fullReps}/${motionSnapshot.partialReps}/${motionSnapshot.incompleteAttempts})",
                    tag = "diag_h3_reps",
                )
                DiagRow("Online Peaks", motionSnapshot.onlinePeaks.toString())
                DiagRow(
                    "Last Rep",
                    motionSnapshot.latestRep?.let {
                        "ROM=${"%.1f".format(it.romDeg)}° | ${it.totalDurationMs}ms | ${it.classification}"
                    } ?: "—",
                )
                SecondaryActionButton(
                    label = "Replay Reference Rep Through H3 Engine",
                    enabled = !isConnected && !diagnostics.isCapturing,
                    onClick = onReplayMotionDemo,
                    modifier = Modifier.fillMaxWidth().testTag("button_diag_replay_h3"),
                )
            }

            DiagCard(title = "H4 Developer Tuning (Isolated Overrides)") {
                var tuningProfileId by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("bicep_curl_forearm") }
                var minValidRomDeg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(65f) }
                var maxRepDurSec by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(9.0f) }
                var tuningRev by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(1L) }
                var isOverride by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

                DiagRow("Mode", if (isOverride) "EXPERIMENTAL OVERRIDE" else "REFERENCE DEFAULTS")
                DiagRow("Profile / Config Rev", "$tuningProfileId (rev $tuningRev)")
                DiagRow("Min Valid ROM / Max Dur", "${"%.0f".format(minValidRomDeg)}° / ${"%.1f".format(maxRepDurSec)}s")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryActionButton(
                        label = if (tuningProfileId == "bicep_curl_forearm") "Switch to Squat" else "Switch to Curl",
                        enabled = !motionSnapshot.isWindowActive,
                        onClick = {
                            val nextIsSquat = tuningProfileId == "bicep_curl_forearm"
                            val p = if (nextIsSquat) {
                                com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile.SQUAT_THIGH_CANDIDATE
                            } else {
                                com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE
                            }
                            tuningProfileId = p.profileId
                            minValidRomDeg = p.minValidRomDeg
                            maxRepDurSec = p.maxRepDurationSec
                            tuningRev++
                            isOverride = false
                            onReplayMotionDemo()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryActionButton(
                        label = "Reset Reference",
                        enabled = !motionSnapshot.isWindowActive,
                        onClick = {
                            val p = if (tuningProfileId == "squat_thigh") {
                                com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile.SQUAT_THIGH_CANDIDATE
                            } else {
                                com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionProfile.BICEP_CURL_FOREARM_CANDIDATE
                            }
                            minValidRomDeg = p.minValidRomDeg
                            maxRepDurSec = p.maxRepDurationSec
                            tuningRev++
                            isOverride = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            DiagCard(title = "Developer Replay Tools (Isolated from Genuine Data)") {
                val replayEnabled = !isConnected && !diagnostics.isCapturing
                PulsePrimaryButton(
                    caption = if (replayEnabled) "Replay PULSE-IMU-01 Sample Packet" else "Replay Disabled During Physical Session",
                    onClick = { if (replayEnabled) onReplaySampleImu() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("button_diag_replay_valid"),
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryActionButton(
                        label = "Inject Malformed",
                        enabled = replayEnabled,
                        onClick = onReplayMalformedPacket,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("button_diag_replay_malformed"),
                    )
                    SecondaryActionButton(
                        label = "Reset Counters",
                        onClick = onResetCounters,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("button_diag_reset"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ImuSixAxisPreview(samples: List<ImuSample>) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF8F7F5))
            .padding(6.dp),
    ) {
        val count = samples.size
        if (count < 2) return@Canvas
        val midY = size.height / 2f
        drawLine(
            color = Color(0xFFE2DDD7),
            start = Offset(0f, midY),
            end = Offset(size.width, midY),
            strokeWidth = 1.dp.toPx(),
        )
        fun drawAxis(color: Color, selector: (ImuSample) -> Double, scale: Float) {
            val path = Path()
            samples.forEachIndexed { idx, s ->
                val x = (idx.toFloat() / (count - 1).coerceAtLeast(1)) * size.width
                val norm = (selector(s).toFloat() / scale).coerceIn(-1f, 1f)
                val y = midY - norm * (size.height * 0.44f)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path = path, color = color, style = Stroke(width = 1.5.dp.toPx()))
        }
        drawAxis(Color(0xFFEF4444), { it.accelXMps2 }, 20f)
        drawAxis(Color(0xFF22C55E), { it.accelYMps2 }, 20f)
        drawAxis(Color(0xFF3B82F6), { it.accelZMps2 }, 20f)
    }
}

@Composable
private fun DiagCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White)
            .border(BorderStroke(1.dp, Color(0xFFECE6E0)), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(
            text = title,
            style = PulseTheme.typography.cardTitle.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = WorkoutPalette.TextPrimary,
            ),
        )
        content()
    }
}

@Composable
private fun DiagRow(
    label: String,
    value: String,
    tag: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = label,
            style = PulseTheme.typography.label.copy(
                fontSize = 12.sp,
                color = WorkoutPalette.TextMuted,
            ),
        )
        BasicText(
            text = value,
            style = PulseTheme.typography.label.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = WorkoutPalette.TextPrimary,
            ),
            modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
        )
    }
}

@Composable
private fun SecondaryActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) Color(0xFFF3F2F0) else Color(0xFFF7F6F4))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = PulseTheme.typography.label.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) WorkoutPalette.TextPrimary else WorkoutPalette.TextMuted,
            ),
        )
    }
}

private fun generateSyntheticCurlSamples(): List<ImuSample> {
    val list = ArrayList<ImuSample>(300)
    for (i in 0 until 300) {
        val tSec = i * 0.01
        val pitchRad = if (i in 50..250) {
            val u = (i - 50) / 200.0
            (Math.PI / 2.0) * kotlin.math.sin(Math.PI * u)
        } else {
            0.0
        }
        val pitchDotDps = if (i in 50..250) {
            val u = (i - 50) / 200.0
            (90.0 * Math.PI / 2.0) * kotlin.math.cos(Math.PI * u)
        } else {
            0.0
        }
        val g = 9.80665
        val ax = -g * kotlin.math.sin(pitchRad)
        val az = g * kotlin.math.cos(pitchRad)
        list.add(
            ImuSample(
                deviceTimestampUs = (i * 10_000L),
                unwrappedTimestampUs = (i * 10_000L),
                sequenceNumber = i,
                batchSampleIndex = 0,
                connectionGeneration = 0L,
                streamEpoch = 1L,
                rawAx = 0,
                rawAy = 0,
                rawAz = 0,
                rawGx = 0,
                rawGy = 0,
                rawGz = 0,
                accelXMps2 = ax,
                accelYMps2 = 0.0,
                accelZMps2 = az,
                gyroXDps = 0.0,
                gyroYDps = pitchDotDps,
                gyroZDps = 0.0,
                quality = ImuSampleQuality(
                    imuError = false,
                    saturated = false,
                    calibrating = false,
                    gyroCalApplied = true,
                    rawMode = false,
                ),
                origin = HardwareDataOrigin.RAW_REPLAY,
            ),
        )
    }
    return list
}

private fun encodeSamplePulseImuSinglePacket(sequenceNumber: Int): ByteArray {
    val buf = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
    buf.put(0x09.toByte()) // version=1, gyroCalApplied=1, single
    buf.put(0x01.toByte()) // sample_count=1
    buf.putShort(sequenceNumber.toShort())
    buf.putInt((sequenceNumber * 10_000))
    buf.putShort(120)
    buf.putShort(-80)
    buf.putShort(16384)
    buf.putShort(15)
    buf.putShort(-10)
    buf.putShort(5)
    return buf.array()
}

fun formatDiagnosticsReport(d: HardwareDiagnosticsSnapshot): String = buildString {
    appendLine("PULSE Hardware Diagnostics Report")
    appendLine("dataOrigin=${d.dataOrigin}")
    appendLine("providerType=${d.providerType}")
    appendLine("connectionState=${d.connectionState}")
    appendLine("streamState=${d.streamState}")
    appendLine("deviceName=${d.deviceName}")
    appendLine("deviceAddress=${d.deviceAddress}")
    appendLine("protocolConfirmed=${d.protocolConfirmed}")
    appendLine("discoveredServiceUuid=${d.discoveredServiceUuid}")
    appendLine("controlStatusSubscribed=${d.controlStatusSubscribed}")
    appendLine("imuDataSubscribed=${d.imuDataSubscribed}")
    appendLine("requestedMtu=${d.requestedMtu}")
    appendLine("negotiatedMtu=${d.negotiatedMtu}")
    appendLine("calibrationPhase=${d.calibrationPhase}")
    appendLine("calibrationStatus=${d.calibrationStatus}")
    appendLine("lastCommand=${d.lastCommandStatus.command?.label}:${d.lastCommandStatus.state}")
    appendLine("incomingPacketCount=${d.incomingPacketCount}")
    appendLine("decodedSampleCount=${d.decodedSampleCount}")
    appendLine("invalidPacketCount=${d.invalidPacketCount}")
    appendLine("droppedPacketCount=${d.droppedPacketCount}")
    appendLine("duplicatePacketCount=${d.duplicatePacketCount}")
    appendLine("outOfOrderPacketCount=${d.outOfOrderPacketCount}")
    appendLine("firmwareDroppedPackets=${d.firmwareDroppedPackets}")
    appendLine("androidQueueOverflowCount=${d.androidQueueOverflowCount}")
    appendLine("androidObservedSampleRateHz=${"%.2f".format(d.androidObservedSampleRateHz)}")
    appendLine("latestSequenceNumber=${d.latestSequenceNumber}")
    appendLine("latestSensorTimestampUs=${d.latestSensorTimestampUs}")
    appendLine("lastPacketHex=${d.lastPacketHex}")
    appendLine("lastRawSensorSummary=${d.lastRawSensorSummary}")
    appendLine("lastDecodedValuesSummary=${d.lastDecodedValuesSummary}")
    appendLine("lastError=${d.lastError}")
    appendLine("acceptedSampleCount=${d.acceptedSampleCount}")
    appendLine("rejectedPacketCount=${d.rejectedPacketCount}")
    appendLine("meanSampleIntervalMs=${d.meanSampleIntervalMs}")
    appendLine("p99SampleIntervalMs=${d.p99SampleIntervalMs}")
}

private fun exportCaptureDirectory(context: Context, captureDir: File) {
    if (!captureDir.exists() || !captureDir.isDirectory) return
    val exportDir = File(context.cacheDir, "capture_exports").apply { mkdirs() }
    val zipFile = File(exportDir, "${captureDir.name}.zip")
    ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
        captureDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                BufferedInputStream(FileInputStream(file)).use { bis ->
                    zos.putNextEntry(ZipEntry(file.name))
                    bis.copyTo(zos)
                    zos.closeEntry()
                }
            }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", zipFile)
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(shareIntent, "Export PULSE H2 Capture"))
}
