package com.ayasheta.pulsesmartgym.feature.device.calibration

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationWorkflowStage
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation

private val CalBg = Color(0xFFFAF8F7)
private val CalSurface = Color.White
private val CalBorder = Color(0xFFE5DFD9)
private val CalPrimary = Color(0xFFFF5A1F)
private val CalTextPrimary = Color(0xFF1A1C1E)
private val CalTextSecondary = Color(0xFF6B7280)
private val CalError = Color(0xFFDC2626)

@Composable
fun CalibrationWorkflowScreen(
    viewModel: CalibrationWorkflowViewModel,
    onBackClick: () -> Unit,
    onContinueManualWorkout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()

    CalibrationWorkflowContent(
        state = state,
        onBackClick = onBackClick,
        onSelectExercise = viewModel::selectExercise,
        onSelectOrientation = viewModel::selectMountingOrientation,
        onProceedFromReadiness = viewModel::proceedFromReadiness,
        onProceedToFirmwareCal = viewModel::proceedToFirmwareCalibration,
        onTriggerFirmwareCal = viewModel::triggerFirmwareGyroCal,
        onProceedToBaseline = viewModel::proceedToBaselineCapture,
        onStartBaselineCapture = viewModel::startBaselineCapture,
        onCancelBaselineCapture = viewModel::cancelBaselineCapture,
        onRetryFromPlacement = viewModel::retryFromPlacement,
        onBackStage = viewModel::goBackStage,
        onContinueManualWorkout = onContinueManualWorkout,
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibrationWorkflowContent(
    state: CalibrationWorkflowUiState,
    onBackClick: () -> Unit,
    onSelectExercise: (String) -> Unit,
    onSelectOrientation: (MountingOrientation) -> Unit,
    onProceedFromReadiness: () -> Unit,
    onProceedToFirmwareCal: () -> Unit,
    onTriggerFirmwareCal: () -> Unit,
    onProceedToBaseline: () -> Unit,
    onStartBaselineCapture: () -> Unit,
    onCancelBaselineCapture: () -> Unit,
    onRetryFromPlacement: () -> Unit,
    onBackStage: () -> Unit,
    onContinueManualWorkout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CalBg)
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CalSurface)
                .statusBarsPadding()
                .height(60.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBackClick) {
                Text("←", style = PulseTheme.typography.cardTitle, color = CalTextPrimary)
            }
            Text(
                text = "IMU Sensor Calibration",
                style = PulseTheme.typography.cardTitle,
                color = CalTextPrimary,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CalSurface,
                border = BorderStroke(1.dp, CalBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val stepNum = state.stage.ordinal + 1
                    Text(
                        text = "Step $stepNum of 5 · ${state.stage.label}",
                        style = PulseTheme.typography.cardTitle,
                        fontWeight = FontWeight.SemiBold,
                        color = CalTextPrimary,
                        modifier = Modifier.testTag("cal_stage_title"),
                    )
                    LinearProgressIndicator(
                        progress = { stepNum / 5f },
                        modifier = Modifier.fillMaxWidth(),
                        color = CalPrimary,
                        trackColor = Color(0xFFEDE8E3),
                    )
                    Text(
                        text = "Candidate profiles only — physical exercise accuracy pending H6 hardware-team trials.",
                        style = PulseTheme.typography.label,
                        color = CalTextSecondary,
                    )
                }
            }

            when (state.stage) {
                CalibrationWorkflowStage.DEVICE_READINESS -> {
                    SectionCard(title = "1. Select Physical Candidate Exercise") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.supportedExercises.forEach { entry ->
                                FilterChip(
                                    selected = entry.exerciseId == state.selectedExerciseId,
                                    onClick = { onSelectExercise(entry.exerciseId) },
                                    label = { Text(entry.exerciseName) },
                                    modifier = Modifier.testTag("cal_ex_${entry.exerciseId}"),
                                )
                            }
                        }
                        state.selectedEntry?.let { entry ->
                            Text(
                                text = "Placement: ${entry.placementInstruction?.placement?.displayName ?: "N/A"} · Signal: ${entry.profile?.signalType?.name ?: "N/A"}",
                                style = PulseTheme.typography.label,
                                color = CalTextSecondary,
                            )
                        }
                    }

                    SectionCard(title = "2. Physical Hardware Readiness Gates") {
                        StatusRow("Physical BLE Connected", if (state.isPhysicalBleConnected) "PASS" else "WAIT")
                        StatusRow("Initial Status Validated", if (state.isStatusValidated) "PASS" else "WAIT")
                        StatusRow("IMU Hardware Healthy", if (state.isImuHealthy) "PASS" else "WAIT")
                        StatusRow("Fresh Sensor Stream", if (state.isStreamFresh) "STREAMING" else "WAIT")

                        state.readinessError?.let { err ->
                            Text(
                                text = err,
                                style = PulseTheme.typography.label,
                                color = CalError,
                                modifier = Modifier.testTag("cal_readiness_error"),
                            )
                        }

                        Button(
                            onClick = onProceedFromReadiness,
                            colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                            modifier = Modifier.fillMaxWidth().testTag("button_cal_next_placement"),
                        ) {
                            Text("Continue to Placement")
                        }
                    }
                }

                CalibrationWorkflowStage.SENSOR_PLACEMENT -> {
                    val instr = state.selectedEntry?.placementInstruction
                    SectionCard(title = "Sensor Mounting Instructions") {
                        if (instr != null) {
                            StatusRow("Segment", instr.bodySegment)
                            StatusRow("Orientation", instr.mountingOrientationDesc)
                            StatusRow("Starting Posture", instr.startingPosture)
                            StatusRow("Side Note", instr.sideRequirement)
                        }
                        Text(
                            text = "Select Mounted Orientation",
                            style = PulseTheme.typography.label,
                            color = CalTextPrimary,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MountingOrientation.entries.forEach { orient ->
                                FilterChip(
                                    selected = orient == state.selectedMountingOrientation,
                                    onClick = { onSelectOrientation(orient) },
                                    label = { Text(orient.name) },
                                )
                            }
                        }
                        Text(
                            text = state.selectedMountingOrientation.description,
                            style = PulseTheme.typography.label,
                            color = CalTextSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = onBackStage, modifier = Modifier.weight(1f)) {
                                Text("Back")
                            }
                            Button(
                                onClick = onProceedToFirmwareCal,
                                colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                modifier = Modifier.weight(1f).testTag("button_cal_next_firmware"),
                            ) {
                                Text("Confirm Placement")
                            }
                        }
                    }
                }

                CalibrationWorkflowStage.FIRMWARE_GYRO_CAL -> {
                    SectionCard(title = "Firmware Gyroscope Calibration (BLE CAL)") {
                        Text(
                            text = "Keep the PULSE-IMU-01 pod completely stationary, then send the hardware CAL command.",
                            style = PulseTheme.typography.label,
                            color = CalTextSecondary,
                        )
                        StatusRow("Command State", state.commandStatus.state.name)
                        StatusRow(
                            "Firmware Cal Phase",
                            state.firmwareCalibrationPhase.name,
                            valueTag = "cal_firmware_phase",
                        )
                        state.firmwareCalError?.let { err ->
                            Text(
                                text = err,
                                style = PulseTheme.typography.label,
                                color = CalError,
                                modifier = Modifier.testTag("cal_firmware_error"),
                            )
                        }
                        Button(
                            onClick = onTriggerFirmwareCal,
                            colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                            modifier = Modifier.fillMaxWidth().testTag("button_cal_send_ble_cal"),
                        ) {
                            Text("Send Firmware CAL Command")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = onBackStage, modifier = Modifier.weight(1f)) {
                                Text("Back")
                            }
                            Button(
                                onClick = onProceedToBaseline,
                                enabled = state.firmwareCalibrationPhase == CalibrationPhase.CALIBRATED,
                                colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                modifier = Modifier.weight(1f).testTag("button_cal_next_baseline"),
                            ) {
                                Text("Continue to Baseline")
                            }
                        }
                    }
                }

                CalibrationWorkflowStage.BASELINE_CAPTURE -> {
                    SectionCard(title = "Placement & Posture Baseline Capture") {
                        Text(
                            text = "Hold the instructed starting posture still while Android validates noise, gravity magnitude, and reference tilt.",
                            style = PulseTheme.typography.label,
                            color = CalTextSecondary,
                        )
                        StatusRow(
                            "Captured Samples",
                            "${state.capturedSamples} / ${state.targetSamples}",
                            valueTag = "cal_baseline_progress",
                        )
                        LinearProgressIndicator(
                            progress = {
                                if (state.targetSamples > 0) {
                                    (state.capturedSamples.toFloat() / state.targetSamples).coerceIn(0f, 1f)
                                } else 0f
                            },
                            modifier = Modifier.fillMaxWidth(),
                            color = CalPrimary,
                        )
                        if (state.isCapturingBaseline) {
                            OutlinedButton(
                                onClick = onCancelBaselineCapture,
                                modifier = Modifier.fillMaxWidth().testTag("button_cal_cancel_capture"),
                            ) {
                                Text("Cancel Capture")
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(onClick = onBackStage, modifier = Modifier.weight(1f)) {
                                    Text("Back")
                                }
                                Button(
                                    onClick = onStartBaselineCapture,
                                    colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                    modifier = Modifier.weight(1f).testTag("button_cal_start_capture"),
                                ) {
                                    Text("Start Stationary Capture")
                                }
                            }
                        }
                    }
                }

                CalibrationWorkflowStage.CALIBRATION_RESULT -> {
                    val report = state.qualityReport
                    SectionCard(title = "Calibration Quality Result") {
                        StatusRow(
                            "Overall Status",
                            if (state.isReadyForMeasurement) "READY (CANDIDATE)" else "FAILED",
                            valueTag = "cal_result_status",
                        )
                        if (report != null) {
                            StatusRow("Confidence", "${(report.confidence * 100).toInt()}%")
                            StatusRow("Samples Used", "${report.samplesUsed}")
                            StatusRow("Gravity Norm", "${"%.2f".format(report.accelNormMps2)} m/s² (err ${"%.2f".format(report.gravityErrorMps2)})")
                            if (report.issues.isNotEmpty()) {
                                report.issues.forEach { issue ->
                                    Text(
                                        text = "• $issue",
                                        style = PulseTheme.typography.label,
                                        color = CalError,
                                    )
                                }
                            }
                            Text(
                                text = report.recommendedAction,
                                style = PulseTheme.typography.label,
                                color = CalTextSecondary,
                            )
                        }
                        state.baselineResult?.takeIf { it.isValid }?.let { res ->
                            StatusRow(
                                "Reference Tilt",
                                "Pitch ${"%.1f".format(res.coordinateTransform.referencePitchDeg)}° · Roll ${"%.1f".format(res.coordinateTransform.referenceRollDeg)}°",
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = onRetryFromPlacement,
                                modifier = Modifier.weight(1f).testTag("button_cal_retry"),
                            ) {
                                Text("Recalibrate")
                            }
                            Button(
                                onClick = onBackClick,
                                colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Done")
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onContinueManualWorkout,
                modifier = Modifier.fillMaxWidth().testTag("button_cal_manual_fallback"),
            ) {
                Text("Continue in Manual Workout Mode")
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CalSurface,
        border = BorderStroke(1.dp, CalBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = PulseTheme.typography.cardTitle,
                fontWeight = FontWeight.SemiBold,
                color = CalTextPrimary,
            )
            content()
        }
    }
}

@Composable
private fun StatusRow(
    label: String,
    value: String,
    valueTag: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = PulseTheme.typography.label,
            color = CalTextSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = PulseTheme.typography.label,
            fontWeight = FontWeight.Medium,
            color = CalTextPrimary,
            modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier,
        )
    }
}
