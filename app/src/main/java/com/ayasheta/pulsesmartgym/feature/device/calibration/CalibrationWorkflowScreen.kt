package com.ayasheta.pulsesmartgym.feature.device.calibration

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.motion.CalibrationWorkflowStage
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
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
        onProceedToHoldStill = viewModel::proceedToHoldStill,
        onRetryHoldStill = viewModel::startHoldStillCalibration,
        onCancelCalibration = viewModel::cancelBaselineCapture,
        onRetryMotionCheck = viewModel::startMotionCheck,
        onRetryFromPlacement = viewModel::retryFromPlacement,
        onBackStage = viewModel::goBackStage,
        onContinueManualWorkout = onContinueManualWorkout,
        onStartWorkoutClick = onStartWorkoutClick,
        onSimulateMotionCheckRep = viewModel::simulateMotionCheckRep,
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
    onProceedToHoldStill: () -> Unit,
    onRetryHoldStill: () -> Unit,
    onCancelCalibration: () -> Unit,
    onRetryMotionCheck: () -> Unit,
    onRetryFromPlacement: () -> Unit,
    onBackStage: () -> Unit,
    onContinueManualWorkout: () -> Unit,
    onStartWorkoutClick: () -> Unit = onBackClick,
    onSimulateMotionCheckRep: () -> Unit = {},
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
                text = "Guided Sensor Setup",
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
                CalibrationWorkflowStage.ATTACH_SENSOR -> {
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
                                        "Connect your PULSE sensor from My Device before starting setup."
                                    } else {
                                        "Waiting for live data from your PULSE sensor..."
                                    },
                                    style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                    color = Color(0xFF78350F),
                                )
                            }
                        }
                    }

                    val entry = state.selectedEntry
                    val profile = entry?.profile

                    SectionCard(title = "1. Attach Sensor") {
                        if (profile != null) {
                            PlacementDiagramCard(
                                placement = profile.placement,
                                orientation = state.selectedMountingOrientation,
                            )
                            InfoBlock(label = "Exercise", value = entry.exerciseName)
                            InfoBlock(label = "Placement", value = profile.placement.displayName)
                            InfoBlock(
                                label = "How to Strap",
                                value = entry.placementInstruction?.mountingOrientationDesc
                                    ?: "Strap snugly on your ${profile.placement.displayName.lowercase()}.",
                            )
                            InfoBlock(
                                label = "Starting Posture",
                                value = entry.placementInstruction?.startingPosture
                                    ?: "Hold your natural starting position.",
                            )
                        } else {
                            Text(
                                text = "${entry?.exerciseName ?: "This exercise"} uses Manual Mode and does not require sensor setup.",
                                style = PulseTheme.typography.contentPrimary,
                                color = CalTextSecondary,
                            )
                        }

                        if (!state.isLockedToWorkoutExercise) {
                            Text(
                                text = "Switch Exercise",
                                style = PulseTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                                color = CalTextSecondary,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                state.supportedExercises.forEach { ex ->
                                    val selected = ex.exerciseId == state.selectedExerciseId
                                    FilterChip(
                                        selected = selected,
                                        onClick = { onSelectExercise(ex.exerciseId) },
                                        label = { Text(ex.exerciseName, fontSize = 12.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = CalPrimary.copy(alpha = 0.14f),
                                            selectedLabelColor = CalPrimary,
                                        ),
                                        modifier = Modifier.testTag("chip_cal_ex_${ex.exerciseId}"),
                                    )
                                }
                            }
                        }
                    }

                    if (profile != null) {
                        SectionCard(title = "Sensor Orientation") {
                            Text(
                                text = "Choose how the pod sits on your ${profile.placement.displayName.lowercase()}.",
                                style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                color = CalTextSecondary,
                            )
                            MountingOrientation.entries.forEach { orientation ->
                                val selected = state.selectedMountingOrientation == orientation
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) CalPrimary.copy(alpha = 0.08f) else Color(0xFFF8F7F6),
                                    border = BorderStroke(1.dp, if (selected) CalPrimary else CalBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectOrientation(orientation) }
                                        .testTag("option_orientation_${orientation.name.lowercase()}"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clip(CircleShape)
                                                .background(if (selected) CalPrimary else Color.Transparent)
                                                .border(2.dp, if (selected) CalPrimary else CalTextSecondary, CircleShape),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = orientation.displayName,
                                                style = PulseTheme.typography.label.copy(fontWeight = FontWeight.Bold),
                                                color = CalTextPrimary,
                                            )
                                            Text(
                                                text = orientation.plainDescription,
                                                style = PulseTheme.typography.contentPrimary.copy(fontSize = 12.sp),
                                                color = CalTextSecondary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    state.readinessError?.let { err ->
                        Text(
                            text = err,
                            style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                            color = CalError,
                            modifier = Modifier.testTag("text_cal_readiness_error"),
                        )
                    }

                    Button(
                        onClick = onProceedToHoldStill,
                        enabled = sensorReady && profile != null,
                        colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("button_cal_proceed_hold_still"),
                    ) {
                        Text("I've Attached It — Next", fontWeight = FontWeight.Bold)
                    }
                }

                CalibrationWorkflowStage.HOLD_STILL -> {
                    SectionCard(title = "2. Hold Still") {
                        Text(
                            text = state.holdStillStatusText,
                            style = PulseTheme.typography.contentPrimary,
                            color = CalTextPrimary,
                        )
                        val progress = (state.capturedSamples.toFloat() / state.targetSamples.coerceAtLeast(1)).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = if (state.holdStillError != null) CalError else CalPrimary,
                            trackColor = Color(0xFFEDE8E3),
                        )
                        StatusRow(
                            label = "Progress",
                            value = "${state.capturedSamples} / ${state.targetSamples}",
                        )
                        state.holdStillError?.let { err ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = CalError.copy(alpha = 0.08f),
                                border = BorderStroke(1.dp, CalError.copy(alpha = 0.3f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = err,
                                    style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                    color = CalError,
                                    modifier = Modifier.padding(12.dp).testTag("text_cal_hold_still_error"),
                                )
                            }
                        }
                        if (state.isCalibratingHoldStill) {
                            OutlinedButton(
                                onClick = onCancelCalibration,
                                modifier = Modifier.fillMaxWidth().testTag("button_cal_cancel"),
                            ) {
                                Text("Cancel")
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = onBackStage,
                                    modifier = Modifier.weight(1f).testTag("button_cal_back"),
                                ) {
                                    Text("Back")
                                }
                                Button(
                                    onClick = onRetryHoldStill,
                                    colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                    modifier = Modifier.weight(1f).testTag("button_cal_retry_hold_still"),
                                ) {
                                    Text("Try Again", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                CalibrationWorkflowStage.MOTION_CHECK -> {
                    SectionCard(title = "3. Motion Check") {
                        val badgeColor = when {
                            state.motionCheckPassed -> CalSuccess
                            state.motionCheckFailureReason != null -> CalError
                            else -> CalPrimary
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = badgeColor.copy(alpha = 0.1f),
                            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = when {
                                        state.motionCheckPassed -> "Tracking Verified"
                                        state.motionCheckFailureReason != null -> "Motion Check Incomplete"
                                        else -> "Practice 1 Controlled Rep"
                                    },
                                    style = PulseTheme.typography.cardTitle.copy(fontWeight = FontWeight.Bold),
                                    color = badgeColor,
                                    modifier = Modifier.testTag("text_cal_motion_status"),
                                )
                                Text(
                                    text = state.motionCheckFailureReason ?: state.motionCheckProgressText,
                                    style = PulseTheme.typography.contentPrimary.copy(fontSize = 13.sp),
                                    color = CalTextPrimary,
                                )
                            }
                        }

                        StatusRow(
                            label = "Peak Excursion",
                            value = String.format("%.1f %s", state.motionCheckPeakExcursion, state.motionCheckUnit),
                            valueColor = if (state.motionCheckPassed) CalSuccess else CalTextPrimary,
                        )
                        if (state.motionCheckInvertedDetected) {
                            StatusRow(
                                label = "Direction Check",
                                value = "Reversed movement detected",
                                valueColor = CalWarning,
                            )
                        }

                        if (state.motionCheckPassed) {
                            Button(
                                onClick = onStartWorkoutClick,
                                colors = ButtonDefaults.buttonColors(containerColor = CalSuccess),
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("button_cal_start_workout"),
                            ) {
                                Text("Start Workout", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onRetryFromPlacement,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Adjust Setup")
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = onRetryFromPlacement,
                                    modifier = Modifier.weight(1f).testTag("button_cal_adjust_orientation"),
                                ) {
                                    Text("Adjust Orientation")
                                }
                                Button(
                                    onClick = onRetryMotionCheck,
                                    enabled = !state.isCheckingMotion,
                                    colors = ButtonDefaults.buttonColors(containerColor = CalPrimary),
                                    modifier = Modifier.weight(1f).testTag("button_cal_retry_motion_check"),
                                ) {
                                    Text(if (state.isCheckingMotion) "Listening..." else "Retry Check", fontWeight = FontWeight.Bold)
                                }
                            }
                            if (state.isSimulatedMode && state.isCheckingMotion) {
                                OutlinedButton(
                                    onClick = onSimulateMotionCheckRep,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("button_sim_motion_check_rep"),
                                ) {
                                    Text("Sim Dev: +1 Practice Rep", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onContinueManualWorkout,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = CalTextPrimary),
                border = BorderStroke(1.dp, CalBorder),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("button_cal_manual_fallback"),
            ) {
                Text("Use Manual Mode Instead", fontWeight = FontWeight.SemiBold)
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

@Composable
private fun PlacementDiagramCard(
    placement: SensorPlacement,
    orientation: MountingOrientation,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFF8F7F6))
            .border(1.dp, CalBorder, RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag("cal_placement_diagram_${placement.wireKey}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Canvas(
            modifier = Modifier
                .width(64.dp)
                .height(76.dp),
        ) {
            val w = size.width
            val h = size.height
            val segmentColor = Color(0xFFD6CFC8)
            val strapColor = Color(0xFF374151)

            when (placement) {
                SensorPlacement.UPPER_BACK -> {
                    // Torso silhouette + shoulder blades + center strap
                    drawRoundRect(
                        color = segmentColor,
                        topLeft = Offset(w * 0.16f, h * 0.12f),
                        size = Size(w * 0.68f, h * 0.76f),
                        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                    )
                    drawLine(
                        color = strapColor,
                        start = Offset(w * 0.16f, h * 0.34f),
                        end = Offset(w * 0.84f, h * 0.34f),
                        strokeWidth = 6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawRoundRect(
                        color = CalPrimary,
                        topLeft = Offset(w * 0.37f, h * 0.24f),
                        size = Size(w * 0.26f, h * 0.20f),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                }
                SensorPlacement.UPPER_ARM,
                SensorPlacement.FOREARM,
                SensorPlacement.THIGH,
                SensorPlacement.SHANK,
                -> {
                    // Upper & lower limb segments with joint divider
                    drawRoundRect(
                        color = segmentColor,
                        topLeft = Offset(w * 0.34f, h * 0.06f),
                        size = Size(w * 0.32f, h * 0.40f),
                        cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                    )
                    drawRoundRect(
                        color = segmentColor,
                        topLeft = Offset(w * 0.35f, h * 0.50f),
                        size = Size(w * 0.30f, h * 0.44f),
                        cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                    )
                    val podY = when (placement) {
                        SensorPlacement.UPPER_ARM, SensorPlacement.THIGH -> h * 0.26f
                        else -> h * 0.68f
                    }
                    drawLine(
                        color = strapColor,
                        start = Offset(w * 0.30f, podY),
                        end = Offset(w * 0.70f, podY),
                        strokeWidth = 6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawRoundRect(
                        color = CalPrimary,
                        topLeft = Offset(w * 0.54f, podY - h * 0.09f),
                        size = Size(w * 0.22f, h * 0.18f),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Target Zone: ${placement.displayName}",
                style = PulseTheme.typography.label.copy(fontWeight = FontWeight.Bold),
                color = CalTextPrimary,
            )
            Text(
                text = "Pod Housing: ${orientation.shortLabel} (${orientation.plainDescription})",
                style = PulseTheme.typography.contentPrimary.copy(fontSize = 12.sp),
                color = CalTextSecondary,
            )
        }
    }
}
