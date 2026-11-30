package com.ayasheta.pulsesmartgym.feature.device.calibration

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.device.CalibrationPhase
import com.ayasheta.pulsesmartgym.core.model.device.CommandExecutionState
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationWorkflowStage
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseSupportLevel
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.feature.workout.components.WorkoutPalette

private val CalBg = Color(0xFFFAF8F7)
private val CalSurface = Color.White
private val CalBorder = Color(0xFFE5DFD9)
private val CalPrimary = WorkoutPalette.PrimaryCoral
private val CalTextPrimary = WorkoutPalette.TextPrimary
private val CalTextSecondary = Color(0xFF6B7280)
private val CalSuccess = Color(0xFF0A8F63)
private val CalWarning = Color(0xFFD97706)
private val CalError = Color(0xFFDC2626)

@Composable
fun CalibrationWorkflowScreen(
    viewModel: CalibrationWorkflowViewModel,
    onBackClick: () -> Unit,
    onContinueManualWorkout: () -> Unit,
    onStartWorkoutClick: () -> Unit = onBackClick,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()

    CalibrationWorkflowContent(
        state = state,
        onBackClick = onBackClick,
        onSelectExercise = viewModel::selectExercise,
        onSelectOrientation = viewModel::selectMountingOrientation,
        onProceedFromReadiness = viewModel::proceedFromReadiness,
        onProceedToOrientation = viewModel::proceedToOrientation,
        onProceedToFirmwareCal = viewModel::proceedToFirmwareCalibration,
        onTriggerFirmwareCal = viewModel::triggerFirmwareGyroCal,
        onProceedToBaseline = viewModel::proceedToBaselineCapture,
        onStartBaselineCapture = viewModel::startBaselineCapture,
        onCancelBaselineCapture = viewModel::cancelBaselineCapture,
        onRetryFromPlacement = viewModel::retryFromPlacement,
        onBackStage = viewModel::goBackStage,
        onContinueManualWorkout = onContinueManualWorkout,
        onStartWorkoutClick = onStartWorkoutClick,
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
    onProceedToOrientation: () -> Unit,
    onProceedToFirmwareCal: () -> Unit,
    onTriggerFirmwareCal: () -> Unit,
    onProceedToBaseline: () -> Unit,
    onStartBaselineCapture: () -> Unit,
    onCancelBaselineCapture: () -> Unit,
    onRetryFromPlacement: () -> Unit,
    onBackStage: () -> Unit,
    onContinueManualWorkout: () -> Unit,
    onStartWorkoutClick: () -> Unit = onBackClick,
    modifier: Modifier = Modifier,
) {
    val totalSteps = CalibrationWorkflowStage.entries.size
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
                Text("‹", style = PulseTheme.typography.sectionTitle.copy(fontSize = 26.sp), color = CalTextPrimary)
            }
            Text(
                text = "Sensor Calibration",
                style = PulseTheme.typography.cardTitle.copy(fontWeight = FontWeight.Bold),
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
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val stepNum = state.stage.ordinal + 1
                    Text(
                        text = "Step $stepNum of $totalSteps · ${state.stage.label}",
                        style = PulseTheme.typography.cardTitle,
                        fontWeight = FontWeight.SemiBold,
                        color = CalTextPrimary,
                        modifier = Modifier.testTag("cal_stage_title"),
                    )
                    LinearProgressIndicator(
                        progress = { stepNum / totalSteps.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                        color = CalPrimary,
                        trackColor = Color(0xFFEDE8E3),
                    )
                }
            }

            when (state.stage) {
                CalibrationWorkflowStage.CHOOSE_EXERCISE -> {
                    val sensorReady = state.isPhysicalBleConnected &&
                        state.isStatusValidated &&
                        state.isImuHealthy &&
                        state.isStreamFresh

                    if (!sensorReady) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFFFFF8EC),
                            border = BorderStroke(1.dp, Color(0xFFFCD34D)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = if (!state.isPhysicalBleConnected) {
                                        "Sensor Not Connected"
                                    } else if (!state.isImuHealthy) {
                                        "Sensor Check Needed"
                                    } else {
                                        "Connecting Sensor Stream..."
                                    },
                                    style = PulseTheme.typography.label.copy(fontWeight = FontWeight.Bold),
                                    color = Color(0xFF92400E),
                                )
                                Text(
                                    text = if (!state.isPhysicalBleConnected) {
                                        "Connect your PULSE sensor from My Device before starting calibration."
                                    } else {
                                        "Waiting for live data from your PULSE sensor..."
                                    },
                                    style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                    color = Color(0xFF78350F),
                                )
                            }
                        }
                    }

                    SectionCard(title = "Auto-Tracked Exercises") {
                        Text(
                            text = "Select an exercise to set up automatic rep counting and form metrics.",
                            style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                            color = CalTextSecondary,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            (state.readyExercises + state.candidateExercises).forEach { entry ->
                                val isBeta = entry.supportLevel == ExerciseSupportLevel.AUTO_TRACKING_CANDIDATE
                                val label = if (isBeta) "${entry.exerciseName} (Beta)" else entry.exerciseName
                                FilterChip(
                                    selected = entry.exerciseId == state.selectedExerciseId,
                                    onClick = { onSelectExercise(entry.exerciseId) },
                                    label = { Text(label, fontSize = 13.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFFFFEFEA),
                                        selectedLabelColor = CalPrimary,
                                    ),
                                    modifier = Modifier.testTag("cal_ex_${entry.exerciseId}"),
                                )
                            }
                        }

                        state.selectedEntry?.takeIf { it.profile != null }?.let { entry ->
                            InfoBlock(
                                label = "Sensor Placement",
                                value = "${entry.placementInstruction?.placement?.displayName ?: "Forearm"} · ${entry.motionFamily.displayName}",
                            )
                        }
                    }

                    if (state.manualExercises.isNotEmpty()) {
                        SectionCard(title = "Manual-Only Exercises") {
                            Text(
                                text = "These exercises are logged manually and do not use automatic sensor tracking yet.",
                                style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                color = CalTextSecondary,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                state.manualExercises.forEach { entry ->
                                    FilterChip(
                                        selected = entry.exerciseId == state.selectedExerciseId,
                                        onClick = { onSelectExercise(entry.exerciseId) },
                                        label = { Text(entry.exerciseName, fontSize = 12.sp) },
                                        modifier = Modifier.testTag("cal_ex_${entry.exerciseId}"),
                                    )
                                }
                            }
                            if (state.selectedEntry?.profile == null) {
                                Text(
                                    text = state.selectedEntry?.limitationNotes
                                        ?: "Use Manual Mode to log sets and reps for this exercise.",
                                    style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                    color = CalWarning,
                                )
                            }
                        }
                    }

                    state.readinessError?.let { err ->
                        Text(
                            text = err,
                            style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                            color = CalError,
                            modifier = Modifier.testTag("cal_readiness_error"),
                        )
                    }

                    if (state.selectedEntry?.profile != null) {
                        Button(
                            onClick = onProceedFromReadiness,
                            colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("button_cal_next_placement"),
                        ) {
                            Text("Next: Mount Sensor", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Button(
                            onClick = onContinueManualWorkout,
                            colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                        ) {
                            Text("Use Manual Workout Mode", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                CalibrationWorkflowStage.MOUNT_SENSOR -> {
                    val instr = state.selectedEntry?.placementInstruction
                    SectionCard(title = "Strap Your Sensor") {
                        Text(
                            text = "Follow these steps for ${state.selectedEntry?.exerciseName ?: "your exercise"}.",
                            style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                            color = CalTextSecondary,
                        )
                        if (instr != null) {
                            InfoBlock(label = "Where to Strap", value = instr.bodySegment)
                            InfoBlock(label = "Position", value = instr.mountingOrientationDesc)
                            InfoBlock(label = "Starting Posture", value = instr.startingPosture)
                            InfoBlock(label = "Tip", value = instr.sideRequirement)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = onBackStage,
                                modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Text("Back")
                            }
                            Button(
                                onClick = onProceedToOrientation,
                                colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("button_cal_next_orientation"),
                            ) {
                                Text("Next")
                            }
                        }
                    }
                }

                CalibrationWorkflowStage.CHOOSE_ORIENTATION -> {
                    SectionCard(title = "How Is the Sensor Facing?") {
                        Text(
                            text = "Pick the option that matches how the sensor sits on your strap so reps count in the right direction.",
                            style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                            color = CalTextSecondary,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MountingOrientation.entries.forEach { orient ->
                                val selected = orient == state.selectedMountingOrientation
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (selected) Color(0xFFFFEFEA) else Color(0xFFF8F7F6))
                                        .border(
                                            BorderStroke(1.dp, if (selected) CalPrimary else CalBorder),
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable { onSelectOrientation(orient) }
                                        .padding(12.dp)
                                        .testTag("cal_orient_${orient.name}"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .border(2.dp, if (selected) CalPrimary else Color(0xFF9CA3AF), CircleShape)
                                            .padding(4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (selected) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape)
                                                    .background(CalPrimary),
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = orient.shortLabel,
                                            style = PulseTheme.typography.label.copy(
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = CalTextPrimary,
                                        )
                                        Text(
                                            text = orient.plainDescription,
                                            style = PulseTheme.typography.contentPrimary.copy(fontSize = 12.sp),
                                            color = CalTextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = onBackStage,
                                modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Text("Back")
                            }
                            Button(
                                onClick = onProceedToFirmwareCal,
                                colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("button_cal_next_firmware"),
                            ) {
                                Text("Next")
                            }
                        }
                    }
                }

                CalibrationWorkflowStage.FIRMWARE_CALIBRATION -> {
                    SectionCard(title = "Zero the Sensor") {
                        Text(
                            text = "Keep the sensor completely still, then tap Calibrate Sensor.",
                            style = PulseTheme.typography.contentPrimary.copy(fontSize = 14.sp),
                            color = CalTextSecondary,
                        )
                        val cmdLabel = when (state.commandStatus.state) {
                            CommandExecutionState.IDLE -> "Ready"
                            CommandExecutionState.QUEUED -> "Sending..."
                            CommandExecutionState.GATT_WRITE_COMPLETED -> "Waiting for sensor..."
                            CommandExecutionState.CONFIRMED -> "Completed"
                            CommandExecutionState.FAILED,
                            CommandExecutionState.TIMED_OUT -> "Failed — Please retry"
                        }
                        val calLabel = when (state.firmwareCalibrationPhase) {
                            CalibrationPhase.CALIBRATED -> "Calibrated"
                            CalibrationPhase.CALIBRATING -> "Calibrating..."
                            CalibrationPhase.MOTION_REJECTED -> "Moved too much — Hold still"
                            CalibrationPhase.FAILED,
                            CalibrationPhase.TIMED_OUT -> "Failed — Retry"
                            CalibrationPhase.UNCALIBRATED,
                            CalibrationPhase.UNKNOWN -> "Not calibrated yet"
                        }
                        val calColor = when (state.firmwareCalibrationPhase) {
                            CalibrationPhase.CALIBRATED -> CalSuccess
                            CalibrationPhase.FAILED -> CalError
                            else -> CalTextPrimary
                        }
                        StatusRow("Command", cmdLabel)
                        StatusRow("Sensor Status", calLabel, valueColor = calColor, valueTag = "cal_firmware_phase")

                        state.firmwareCalError?.let { err ->
                            Text(
                                text = err,
                                style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                color = CalError,
                                modifier = Modifier.testTag("cal_firmware_error"),
                            )
                        }
                        Button(
                            onClick = onTriggerFirmwareCal,
                            colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("button_cal_send_ble_cal"),
                        ) {
                            Text(
                                if (state.firmwareCalibrationPhase == CalibrationPhase.CALIBRATED) {
                                    "Calibrate Again"
                                } else {
                                    "Calibrate Sensor"
                                },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = onBackStage,
                                modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Text("Back")
                            }
                            Button(
                                onClick = onProceedToBaseline,
                                enabled = state.firmwareCalibrationPhase == CalibrationPhase.CALIBRATED,
                                colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("button_cal_next_baseline"),
                            ) {
                                Text("Next")
                            }
                        }
                    }
                }

                CalibrationWorkflowStage.BASELINE_CAPTURE -> {
                    SectionCard(title = "Hold Still in Starting Position") {
                        Text(
                            text = "Hold your starting posture still while we record your baseline position. This takes about 1 second.",
                            style = PulseTheme.typography.contentPrimary.copy(fontSize = 14.sp),
                            color = CalTextSecondary,
                        )
                        StatusRow(
                            "Progress",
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
                            trackColor = Color(0xFFEDE8E3),
                        )
                        if (state.isCapturingBaseline) {
                            OutlinedButton(
                                onClick = onCancelBaselineCapture,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("button_cal_cancel_capture"),
                            ) {
                                Text("Cancel")
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = onBackStage,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                ) {
                                    Text("Back")
                                }
                                Button(
                                    onClick = onStartBaselineCapture,
                                    colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("button_cal_start_capture"),
                                ) {
                                    Text("Record Posture")
                                }
                            }
                        }
                    }
                }

                CalibrationWorkflowStage.CALIBRATION_SUMMARY -> {
                    val report = state.qualityReport
                    SectionCard(title = if (state.isReadyForMeasurement) "Ready for Auto-Tracking" else "Calibration Incomplete") {
                        StatusRow(
                            "Status",
                            if (state.isReadyForMeasurement) "Ready" else "Needs Retry",
                            valueColor = if (state.isReadyForMeasurement) CalSuccess else CalError,
                            valueTag = "cal_result_status",
                        )
                        StatusRow("Exercise", state.selectedEntry?.exerciseName ?: "—")
                        StatusRow("Placement", state.selectedEntry?.placementInstruction?.placement?.displayName ?: "—")
                        StatusRow("Orientation", state.selectedMountingOrientation.shortLabel)
                        if (report != null && !state.isReadyForMeasurement) {
                            report.issues.forEach { issue ->
                                Text(
                                    text = "• $issue",
                                    style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                    color = CalError,
                                )
                            }
                            Text(
                                text = report.recommendedAction,
                                style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                color = CalTextSecondary,
                            )
                        }

                        if (state.isReadyForMeasurement) {
                            Button(
                                onClick = onStartWorkoutClick,
                                colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("button_cal_start_workout"),
                            ) {
                                Text("Start Workout", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = onRetryFromPlacement,
                                modifier = Modifier.weight(1f).height(48.dp).testTag("button_cal_retry"),
                            ) {
                                Text("Recalibrate")
                            }
                            OutlinedButton(
                                onClick = onBackClick,
                                modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Text("Back to Device")
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onContinueManualWorkout,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("button_cal_manual_fallback"),
            ) {
                Text("Use Manual Mode Instead")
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = PulseTheme.typography.cardTitle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = CalTextPrimary,
            )
            content()
        }
    }
}

@Composable
private fun InfoBlock(
    label: String,
    value: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF8F7F6))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = PulseTheme.typography.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = CalTextSecondary,
        )
        Text(
            text = value,
            style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
            color = CalTextPrimary,
        )
    }
}

@Composable
private fun StatusRow(
    label: String,
    value: String,
    valueColor: Color = CalTextPrimary,
    valueTag: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
            color = CalTextSecondary,
            modifier = Modifier.weight(0.42f),
        )
        Text(
            text = value,
            style = PulseTheme.typography.contentPrimary.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
            ),
            color = valueColor,
            modifier = Modifier
                .weight(0.58f)
                .then(if (valueTag != null) Modifier.testTag(valueTag) else Modifier),
        )
    }
}
