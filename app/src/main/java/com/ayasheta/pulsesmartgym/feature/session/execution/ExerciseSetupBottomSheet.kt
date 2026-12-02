package com.ayasheta.pulsesmartgym.feature.session.execution

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import com.ayasheta.pulsesmartgym.core.designsystem.component.button.Button as PulsePrimaryButton
import com.ayasheta.pulsesmartgym.core.designsystem.component.progress.PulseLoadingIndicator
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.motion.ExerciseMotionFamily
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.feature.workout.components.WorkoutPalette

data class ExerciseSetupGuideInfo(
    val placement: SensorPlacement,
    val motionFamily: ExerciseMotionFamily?,
    val mountingAndOrientation: String,
    val startingPosture: String,
)

object ExerciseSetupGuide {
    fun forExercise(sourceExerciseId: String?): ExerciseSetupGuideInfo {
        val entry = PhysicalImuExerciseCatalog.findEntry(sourceExerciseId)
        val profile = entry?.profile
        val placement = profile?.placement ?: SensorPlacement.FOREARM
        val family = profile?.motionFamily

        val mounting = entry?.placementInstruction?.mountingOrientationDesc?.takeIf { it.isNotBlank() }
            ?: when (placement) {
                SensorPlacement.FOREARM ->
                    "Strap the pod snugly on your outer forearm near the wrist, facing outward and upright."
                SensorPlacement.UPPER_ARM ->
                    "Strap the pod on your outer upper arm midway between shoulder and elbow, facing outward."
                SensorPlacement.THIGH ->
                    "Strap the pod on the front of your mid-thigh with the top edge pointing toward your hip."
                SensorPlacement.UPPER_BACK ->
                    "Secure the pod on your upper back or chest strap, facing outward."
                SensorPlacement.SHANK ->
                    "Strap the pod on your lower leg (shin) above the ankle, facing forward."
            }

        val posture = entry?.placementInstruction?.startingPosture?.takeIf { it.isNotBlank() }
            ?: when (family) {
                ExerciseMotionFamily.ELBOW_FLEXION ->
                    "Stand or sit tall with your arms relaxed at your sides and palms facing forward before curling."
                ExerciseMotionFamily.SQUAT_KNEE_HIP_FLEXION ->
                    "Stand upright with feet shoulder-width apart and hips/knees locked at the top."
                ExerciseMotionFamily.SHOULDER_RAISE ->
                    "Stand upright with arms hanging naturally at your sides and a slight bend in the elbows."
                ExerciseMotionFamily.PRESS ->
                    "Assume a stable pressing position with shoulder blades set and arms extended."
                ExerciseMotionFamily.HIP_HINGE ->
                    "Stand tall with feet hip-width apart and a neutral spine before hinging at the hips."
                ExerciseMotionFamily.ROW_PULL ->
                    "Sit or stand tall with arms extended toward the handle and shoulders relaxed."
                ExerciseMotionFamily.ISOLATION_AND_CALF,
                null,
                -> "Assume a steady, controlled starting position before beginning your first repetition."
            }

        return ExerciseSetupGuideInfo(
            placement = placement,
            motionFamily = family,
            mountingAndOrientation = mounting,
            startingPosture = posture,
        )
    }
}

@Composable
fun ExerciseSetupBottomSheet(
    state: ExerciseSetupSheetState,
    onTestRepClick: () -> Unit,
    onSkipAndStartClick: () -> Unit,
    onSimulateTestRepClick: () -> Unit,
    onRetryTestClick: () -> Unit,
    onStartSetAfterTestClick: () -> Unit,
    onContinueManuallyClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = state.visible,
        enter = fadeIn(tween(240, easing = FastOutSlowInEasing)) +
            slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it },
        exit = fadeOut(tween(200, easing = FastOutLinearInEasing)) +
            slideOutVertically(tween(220, easing = FastOutLinearInEasing)) { it },
        modifier = modifier,
    ) {
        val guide = ExerciseSetupGuide.forExercise(state.sourceExerciseId)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(onClick = onDismiss)
                .testTag("exercise_setup_sheet_overlay"),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(Color.White)
                    .clickable(enabled = false, onClick = {})
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 20.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("exercise_setup_sheet"),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(width = 38.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFDAD5CF)),
                )

                BasicText(
                    text = "${state.exerciseName.ifBlank { "Exercise" }} Setup",
                    style = PulseTheme.typography.sectionTitle.copy(
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = WorkoutPalette.TextPrimary,
                    ),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFFFAF8F7))
                        .border(BorderStroke(1.dp, Color(0xFFEDE8E2)), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ExercisePlacementIllustration(
                        placement = guide.placement,
                        modifier = Modifier.size(72.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BasicText(
                            text = "Placement: ${guide.placement.displayName}",
                            style = PulseTheme.typography.label.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.PrimaryCoral,
                            ),
                        )
                        BasicText(
                            text = guide.mountingAndOrientation,
                            style = PulseTheme.typography.contentPrimary.copy(
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = WorkoutPalette.TextPrimary,
                            ),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFFF6F4F1))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BasicText(
                        text = "Starting Posture",
                        style = PulseTheme.typography.label.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF5A5550),
                        ),
                    )
                    BasicText(
                        text = guide.startingPosture,
                        style = PulseTheme.typography.contentPrimary.copy(
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = WorkoutPalette.TextPrimary,
                        ),
                    )
                }

                when (state.stage) {
                    ExerciseSetupStage.INSTRUCTIONS -> {
                        PulsePrimaryButton(
                            caption = "Skip & Start Set",
                            onClick = onSkipAndStartClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("button_setup_skip_start"),
                        )
                        SetupSecondaryButton(
                            caption = "Test Rep (Optional)",
                            onClick = onTestRepClick,
                            modifier = Modifier.testTag("button_setup_test_rep"),
                        )
                    }

                    ExerciseSetupStage.PREPARING_SENSOR -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFFFF5F2))
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PulseLoadingIndicator(modifier = Modifier.size(22.dp))
                            BasicText(
                                text = state.statusMessage ?: "Preparing sensor...",
                                style = PulseTheme.typography.contentPrimary.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WorkoutPalette.TextPrimary,
                                ),
                            )
                        }
                    }

                    ExerciseSetupStage.TEST_REP_WAITING -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFFFF5F2))
                                .border(BorderStroke(1.dp, Color(0xFFFFCBBF)), RoundedCornerShape(14.dp))
                                .padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BasicText(
                                text = state.statusMessage ?: "Perform 1 repetition now",
                                style = PulseTheme.typography.label.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = WorkoutPalette.TextPrimary,
                                    textAlign = TextAlign.Center,
                                ),
                            )
                            BasicText(
                                text = "This test rep will not count toward your workout stats.",
                                style = PulseTheme.typography.contentPrimary.copy(
                                    fontSize = 12.sp,
                                    color = Color(0xFF7A7570),
                                    textAlign = TextAlign.Center,
                                ),
                            )
                            if (state.isSimulated) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF1F2937))
                                        .clickable(onClick = onSimulateTestRepClick)
                                        .padding(horizontal = 14.dp, vertical = 8.dp)
                                        .testTag("button_sim_test_rep"),
                                ) {
                                    BasicText(
                                        text = "Sim: +1 Test Rep",
                                        style = PulseTheme.typography.label.copy(
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White,
                                        ),
                                    )
                                }
                            }
                        }
                        SetupSecondaryButton(
                            caption = "Skip & Start Set",
                            onClick = onSkipAndStartClick,
                            modifier = Modifier.testTag("button_setup_skip_start"),
                        )
                    }

                    ExerciseSetupStage.TEST_REP_DETECTED -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFE7F8F1))
                                .padding(14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(
                                text = state.statusMessage ?: "Repetition detected! Ready to track.",
                                style = PulseTheme.typography.label.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0A8F63),
                                    textAlign = TextAlign.Center,
                                ),
                            )
                        }
                        PulsePrimaryButton(
                            caption = "Start Set",
                            onClick = onStartSetAfterTestClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("button_setup_start_set"),
                        )
                        SetupSecondaryButton(
                            caption = "Retry Test",
                            onClick = onRetryTestClick,
                            modifier = Modifier.testTag("button_setup_retry_test"),
                        )
                    }

                    ExerciseSetupStage.TEST_REP_FAILED -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFFFF4DC))
                                .padding(14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(
                                text = state.statusMessage ?: "No repetition detected. Try again or continue manually.",
                                style = PulseTheme.typography.contentPrimary.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF92400E),
                                    textAlign = TextAlign.Center,
                                ),
                            )
                        }
                        PulsePrimaryButton(
                            caption = "Retry Test",
                            onClick = onRetryTestClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("button_setup_retry_test"),
                        )
                        SetupSecondaryButton(
                            caption = "Continue Manually",
                            onClick = onContinueManuallyClick,
                            modifier = Modifier.testTag("button_setup_continue_manual"),
                        )
                    }

                    ExerciseSetupStage.AUTO_TRACKING_UNAVAILABLE -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFFFF4DC))
                                .padding(14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(
                                text = state.statusMessage ?: "Automatic tracking is unavailable. You can continue manually.",
                                style = PulseTheme.typography.contentPrimary.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF92400E),
                                    textAlign = TextAlign.Center,
                                ),
                            )
                        }
                        PulsePrimaryButton(
                            caption = "Continue Manually",
                            onClick = onContinueManuallyClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("button_setup_continue_manual"),
                        )
                        SetupSecondaryButton(
                            caption = "Retry",
                            onClick = onSkipAndStartClick,
                            modifier = Modifier.testTag("button_setup_retry_prep"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupSecondaryButton(
    caption: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .border(BorderStroke(1.dp, Color(0xFFE5DFD9)), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = caption,
            style = PulseTheme.typography.ctaPrimary.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = WorkoutPalette.TextPrimary,
            ),
        )
    }
}

@Composable
private fun ExercisePlacementIllustration(
    placement: SensorPlacement,
    modifier: Modifier = Modifier,
) {
    val coral = WorkoutPalette.PrimaryCoral
    val bodyColor = Color(0xFFD5CFC9)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .border(BorderStroke(1.dp, Color(0xFFEBE6E0)), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
            val w = size.width
            val h = size.height
            // Minimalist human silhouette with highlighted sensor strap
            drawCircle(color = bodyColor, radius = w * 0.10f, center = Offset(w * 0.5f, h * 0.14f))
            drawLine(bodyColor, Offset(w * 0.5f, h * 0.24f), Offset(w * 0.5f, h * 0.58f), strokeWidth = 8f, cap = StrokeCap.Round)
            // Arms
            drawLine(bodyColor, Offset(w * 0.5f, h * 0.30f), Offset(w * 0.24f, h * 0.44f), strokeWidth = 6f, cap = StrokeCap.Round)
            drawLine(bodyColor, Offset(w * 0.24f, h * 0.44f), Offset(w * 0.18f, h * 0.62f), strokeWidth = 5f, cap = StrokeCap.Round)
            drawLine(bodyColor, Offset(w * 0.5f, h * 0.30f), Offset(w * 0.76f, h * 0.44f), strokeWidth = 6f, cap = StrokeCap.Round)
            drawLine(bodyColor, Offset(w * 0.76f, h * 0.44f), Offset(w * 0.82f, h * 0.62f), strokeWidth = 5f, cap = StrokeCap.Round)
            // Legs
            drawLine(bodyColor, Offset(w * 0.5f, h * 0.58f), Offset(w * 0.36f, h * 0.90f), strokeWidth = 7f, cap = StrokeCap.Round)
            drawLine(bodyColor, Offset(w * 0.5f, h * 0.58f), Offset(w * 0.64f, h * 0.90f), strokeWidth = 7f, cap = StrokeCap.Round)

            val podCenter = when (placement) {
                SensorPlacement.FOREARM -> Offset(w * 0.79f, h * 0.53f)
                SensorPlacement.UPPER_ARM -> Offset(w * 0.65f, h * 0.38f)
                SensorPlacement.THIGH -> Offset(w * 0.60f, h * 0.72f)
                SensorPlacement.UPPER_BACK -> Offset(w * 0.50f, h * 0.36f)
                SensorPlacement.SHANK -> Offset(w * 0.63f, h * 0.84f)
            }
            drawCircle(color = coral.copy(alpha = 0.25f), radius = w * 0.11f, center = podCenter)
            drawCircle(color = coral, radius = w * 0.06f, center = podCenter)
            drawCircle(color = Color.White, radius = w * 0.025f, center = podCenter, style = Stroke(width = 2f))
        }
    }
}
