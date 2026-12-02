package com.ayasheta.pulsesmartgym.feature.progress

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ayasheta.pulsesmartgym.core.designsystem.component.button.Button as PulsePrimaryButton
import com.ayasheta.pulsesmartgym.core.designsystem.component.progress.PulseLoadingIndicator
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.history.ProgressPeriod
import com.ayasheta.pulsesmartgym.feature.workout.components.WorkoutPalette

@Composable
fun TrainingProgressScreen(
    viewModel: TrainingProgressViewModel,
    onStartWorkoutClick: () -> Unit,
    onExerciseProgressClick: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    TrainingProgressScreenContent(
        uiState = uiState,
        onStartWorkoutClick = onStartWorkoutClick,
        onSelectPeriod = viewModel::selectPeriod,
        onExerciseProgressClick = onExerciseProgressClick,
        onRetryClick = viewModel::retry,
        modifier = modifier,
    )
}

@Composable
fun TrainingProgressScreenContent(
    uiState: TrainingProgressUiState,
    onStartWorkoutClick: () -> Unit,
    onSelectPeriod: (ProgressPeriod) -> Unit,
    onExerciseProgressClick: (String) -> Unit,
    onRetryClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(WorkoutPalette.Background)
            .testTag("training_progress_screen"),
    ) {
        ProgressHeaderBar(
            isDemo = (uiState as? TrainingProgressUiState.Populated)?.isDemoEnvironment == true,
        )

        when (uiState) {
            TrainingProgressUiState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PulseLoadingIndicator(modifier = Modifier.testTag("progress_loading"))
                }
            }

            TrainingProgressUiState.SignedOut -> {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    BasicText(
                        text = "Sign in to view your training progress.",
                        style = PulseTheme.typography.contentPrimary.copy(fontSize = 15.sp, color = WorkoutPalette.TextMuted),
                        modifier = Modifier.testTag("progress_signed_out"),
                    )
                }
            }

            is TrainingProgressUiState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                        .testTag("progress_error"),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    BasicText(
                        text = uiState.message,
                        style = PulseTheme.typography.contentPrimary.copy(fontSize = 15.sp, color = WorkoutPalette.ErrorText),
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    PulsePrimaryButton(
                        caption = "Retry",
                        onClick = onRetryClick,
                        modifier = Modifier.fillMaxWidth(0.6f).height(46.dp),
                    )
                }
            }

            TrainingProgressUiState.Empty -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White)
                            .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(20.dp))
                            .padding(horizontal = 24.dp, vertical = 32.dp)
                            .testTag("progress_empty_card"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BasicText(
                            text = "Your progress starts here",
                            style = PulseTheme.typography.sectionTitle.copy(
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.TextPrimary,
                            ),
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        BasicText(
                            text = "Complete a workout to track volume, consistency, and sensor-measured exercise progress.",
                            style = PulseTheme.typography.contentSecondary.copy(
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = WorkoutPalette.TextMuted,
                                textAlign = TextAlign.Center,
                            ),
                        )
                        Spacer(modifier = Modifier.height(22.dp))
                        PulsePrimaryButton(
                            caption = "Start a Workout",
                            onClick = onStartWorkoutClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("button_progress_start_workout"),
                        )
                    }
                }
            }

            is TrainingProgressUiState.Populated -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("progress_list"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "period_filters") {
                        PeriodFilterRow(
                            selectedPeriod = uiState.selectedPeriod,
                            onSelectPeriod = onSelectPeriod,
                        )
                    }

                    item(key = "summary_row_1") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ProgressSummaryCard(
                                model = uiState.workoutsCard,
                                modifier = Modifier.weight(1f).testTag("metric_card_workouts"),
                            )
                            ProgressSummaryCard(
                                model = uiState.volumeCard,
                                modifier = Modifier.weight(1f).testTag("metric_card_volume"),
                            )
                        }
                    }

                    item(key = "summary_row_2") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ProgressSummaryCard(
                                model = uiState.totalRepsCard,
                                modifier = Modifier.weight(1f).testTag("metric_card_total_reps"),
                            )
                            ProgressSummaryCard(
                                model = uiState.sensorRepsCard,
                                modifier = Modifier.weight(1f).testTag("metric_card_sensor_reps"),
                            )
                        }
                    }

                    item(key = "chart_volume") {
                        VolumeOverTimeCard(
                            headerText = uiState.volumeChartHeader,
                            bars = uiState.volumeBars,
                        )
                    }

                    item(key = "chart_consistency") {
                        ConsistencyChartCard(
                            headerText = uiState.consistencyChartHeader,
                            bars = uiState.consistencyBars,
                        )
                    }

                    item(key = "exercise_section_header") {
                        BasicText(
                            text = "Exercise Progress",
                            style = PulseTheme.typography.sectionTitle.copy(
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.TextPrimary,
                            ),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }

                    if (uiState.exerciseProgressCards.isEmpty()) {
                        item(key = "exercise_section_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.White)
                                    .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
                                    .padding(16.dp),
                            ) {
                                BasicText(
                                    text = "No completed exercises in ${uiState.selectedPeriod.label.lowercase()}. Try a wider period.",
                                    style = PulseTheme.typography.contentSecondary.copy(
                                        fontSize = 13.sp,
                                        color = WorkoutPalette.TextMuted,
                                    ),
                                )
                            }
                        }
                    } else {
                        items(
                            items = uiState.exerciseProgressCards,
                            key = { "ex_${it.exerciseKey}" },
                        ) { card ->
                            ExerciseProgressRowCard(
                                card = card,
                                onClick = { onExerciseProgressClick(card.exerciseKey) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProgressHeaderBar(isDemo: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(WorkoutPalette.Background)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = "Progress",
            style = PulseTheme.typography.sectionTitle.copy(
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = WorkoutPalette.TextPrimary,
            ),
        )
        if (isDemo) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(WorkoutPalette.PrimaryCoralTint)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                BasicText(
                    text = "SIMULATION",
                    style = PulseTheme.typography.label.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = WorkoutPalette.PrimaryCoralDark,
                    ),
                )
            }
        }
    }
}

@Composable
private fun PeriodFilterRow(
    selectedPeriod: ProgressPeriod,
    onSelectPeriod: (ProgressPeriod) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ProgressPeriod.entries.forEach { period ->
            val selected = period == selectedPeriod
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) WorkoutPalette.PrimaryCoral else Color.White)
                    .border(
                        BorderStroke(1.dp, if (selected) WorkoutPalette.PrimaryCoral else WorkoutPalette.CardBorder),
                        RoundedCornerShape(999.dp),
                    )
                    .clickable { onSelectPeriod(period) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .testTag("period_chip_${period.name}"),
            ) {
                BasicText(
                    text = period.label,
                    style = PulseTheme.typography.label.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) Color.White else WorkoutPalette.TextPrimary,
                    ),
                )
            }
        }
    }
}

@Composable
private fun ProgressSummaryCard(
    model: ProgressMetricCardUiModel,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BasicText(
            text = model.title,
            style = PulseTheme.typography.label.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = WorkoutPalette.TextMuted,
            ),
        )
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicText(
                text = model.primaryValue,
                style = PulseTheme.typography.sectionTitle.copy(
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )
            BasicText(
                text = model.primaryUnit,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = PulseTheme.typography.contentSecondary.copy(
                    fontSize = 12.sp,
                    color = WorkoutPalette.TextMuted,
                ),
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        BasicText(
            text = model.subtitleText,
            style = PulseTheme.typography.label.copy(
                fontSize = 11.sp,
                color = WorkoutPalette.TextMuted,
            ),
        )
    }
}

@Composable
private fun VolumeOverTimeCard(
    headerText: String,
    bars: List<VolumeChartBarUiModel>,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text = "Training Volume",
                style = PulseTheme.typography.cardTitle.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )
            BasicText(
                text = headerText,
                style = PulseTheme.typography.label.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WorkoutPalette.PrimaryCoralDark,
                ),
            )
        }

        if (bars.none { it.volumeKg > 0.0 }) {
            BasicText(
                text = "No measured training volume in this period.",
                style = PulseTheme.typography.contentSecondary.copy(fontSize = 13.sp, color = WorkoutPalette.TextMuted),
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                bars.forEach { bar ->
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.Bottom,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.62f)
                                .fillMaxHeight(bar.heightFraction)
                                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                .background(
                                    if (bar.volumeKg > 0.0) WorkoutPalette.PrimaryCoral else Color(0xFFEDE9E6),
                                ),
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        BasicText(
                            text = bar.label,
                            maxLines = 1,
                            style = PulseTheme.typography.label.copy(
                                fontSize = 10.sp,
                                color = WorkoutPalette.TextMuted,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsistencyChartCard(
    headerText: String,
    bars: List<ConsistencyBarUiModel>,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text = "Workout Consistency",
                style = PulseTheme.typography.cardTitle.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )
            BasicText(
                text = headerText,
                style = PulseTheme.typography.label.copy(
                    fontSize = 12.sp,
                    color = WorkoutPalette.TextMuted,
                ),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            bars.forEach { bar ->
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.62f)
                            .fillMaxHeight(bar.heightFraction)
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .background(
                                if (bar.workoutCount > 0) Color(0xFF1B8A5A) else Color(0xFFEDE9E6),
                            ),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    BasicText(
                        text = bar.label,
                        maxLines = 1,
                        style = PulseTheme.typography.label.copy(
                            fontSize = 10.sp,
                            color = WorkoutPalette.TextMuted,
                        ),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExerciseProgressRowCard(
    card: ExerciseProgressRowUiModel,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp)
            .testTag("exercise_progress_card_${card.exerciseKey}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(id = card.thumbnailRes),
            contentDescription = card.exerciseName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF1A1B1E)),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicText(
                text = card.exerciseName,
                style = PulseTheme.typography.cardTitle.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )
            BasicText(
                text = card.weightSummaryLabel,
                style = PulseTheme.typography.contentPrimary.copy(
                    fontSize = 13.sp,
                    color = WorkoutPalette.TextMuted,
                ),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                card.sensorMetricLabel?.let { sensorText ->
                    SmallProgressPill(
                        text = sensorText,
                        bg = WorkoutPalette.PrimaryCoralTint,
                        fg = WorkoutPalette.PrimaryCoralDark,
                    )
                }
                card.progressionLabel?.let { progText ->
                    SmallProgressPill(
                        text = progText,
                        bg = Color(0xFFE7F6EF),
                        fg = Color(0xFF1B8A5A),
                    )
                }
                SmallProgressPill(
                    text = card.sessionsCountLabel,
                    bg = Color(0xFFF6F3F2),
                    fg = WorkoutPalette.TextMuted,
                )
            }
        }

        BasicText(
            text = "›",
            style = PulseTheme.typography.sectionTitle.copy(
                fontSize = 20.sp,
                color = WorkoutPalette.TextMuted,
            ),
        )
    }
}

@Composable
private fun SmallProgressPill(
    text: String,
    bg: Color,
    fg: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        BasicText(
            text = text,
            style = PulseTheme.typography.label.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = fg,
            ),
        )
    }
}
