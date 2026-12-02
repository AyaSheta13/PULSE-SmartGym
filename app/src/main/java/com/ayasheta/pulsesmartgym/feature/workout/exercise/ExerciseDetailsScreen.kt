package com.ayasheta.pulsesmartgym.feature.workout.exercise

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.widget.ImageView
import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ayasheta.pulsesmartgym.core.designsystem.component.generic.PulseTopAppBar
import com.ayasheta.pulsesmartgym.core.designsystem.component.generic.PulseTopAppBarStyle
import com.ayasheta.pulsesmartgym.core.designsystem.component.progress.PulseLoadingIndicator
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.feature.session.execution.ExercisePlacementIllustration
import com.ayasheta.pulsesmartgym.feature.workout.components.WorkoutPalette

private enum class ExerciseDetailsTab(val label: String, val tag: String) {
    OVERVIEW("Overview", "tab_exercise_overview"),
    HOW_TO_PERFORM("How to Perform", "tab_exercise_how_to"),
    SENSOR_SETUP("Sensor Setup", "tab_exercise_sensor_setup"),
}

@Composable
fun ExerciseDetailsScreen(
    viewModel: ExerciseDetailsViewModel,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ExerciseDetailsScreenContent(
        uiState = uiState,
        onBackClick = onBackClick,
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExerciseDetailsScreenContent(
    uiState: ExerciseDetailsUiState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(WorkoutPalette.Background)
            .testTag("exercise_details_screen"),
    ) {
        PulseTopAppBar(
            style = PulseTopAppBarStyle.BackWithTitle(
                title = "Exercise Details",
                onBackClick = onBackClick,
            ),
        )

        when (uiState) {
            ExerciseDetailsUiState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    PulseLoadingIndicator(modifier = Modifier.testTag("exercise_details_loading"))
                }
            }

            is ExerciseDetailsUiState.NotFound -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = "Exercise details not found.",
                        style = PulseTheme.typography.contentPrimary.copy(
                            color = WorkoutPalette.TextMuted,
                            textAlign = TextAlign.Center,
                        ),
                        modifier = Modifier.testTag("exercise_details_not_found"),
                    )
                }
            }

            is ExerciseDetailsUiState.Loaded -> {
                var selectedTab by rememberSaveable(uiState.exerciseId) {
                    mutableStateOf(ExerciseDetailsTab.OVERVIEW)
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Hero Card: Unified Exercise Illustration, Badges & Title
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(WorkoutPalette.CardSurface)
                            .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(18.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(236.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF141517)),
                            contentAlignment = Alignment.Center,
                        ) {
                            AnimatedExerciseWebpView(
                                resId = uiState.imageRes,
                                contentDescription = "${uiState.name} demonstration",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("exercise_details_image"),
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ExerciseBadgePill(
                                label = uiState.bodyPartLabel.uppercase(),
                                backgroundColor = WorkoutPalette.PrimaryCoralTint,
                                contentColor = WorkoutPalette.PrimaryCoralDark,
                            )
                            ExerciseBadgePill(
                                label = uiState.equipmentLabel.uppercase(),
                                backgroundColor = Color(0xFFF6F3F2),
                                contentColor = WorkoutPalette.TextPrimary,
                            )
                            ExerciseBadgePill(
                                label = uiState.categoryLabel.uppercase(),
                                backgroundColor = Color(0xFFE7F6EF),
                                contentColor = Color(0xFF1B8A5A),
                            )
                        }

                        BasicText(
                            text = uiState.name,
                            style = PulseTheme.typography.sectionTitle.copy(
                                fontSize = 22.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.TextPrimary,
                            ),
                            modifier = Modifier.testTag("exercise_details_title"),
                        )
                    }

                    // 3-Tab Segmented Bar: Overview | How to Perform | Sensor Setup
                    ExerciseDetailsTabBar(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                    )

                    when (selectedTab) {
                        ExerciseDetailsTab.OVERVIEW -> {
                            ExerciseOverviewTabContent(uiState = uiState)
                        }
                        ExerciseDetailsTab.HOW_TO_PERFORM -> {
                            ExerciseHowToPerformTabContent(uiState = uiState)
                        }
                        ExerciseDetailsTab.SENSOR_SETUP -> {
                            ExerciseSensorSetupTabContent(sensorSetup = uiState.sensorSetup)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun AnimatedExerciseWebpView(
    @DrawableRes resId: Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var activeAnimatedDrawable by remember(resId) {
        mutableStateOf<AnimatedImageDrawable?>(null)
    }

    DisposableEffect(lifecycleOwner, activeAnimatedDrawable) {
        val drawable = activeAnimatedDrawable
        val observer = LifecycleEventObserver { _, event ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable != null) {
                when (event) {
                    Lifecycle.Event.ON_START -> drawable.start()
                    Lifecycle.Event.ON_STOP -> drawable.stop()
                    else -> Unit
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                drawable?.stop()
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = false
            }
        },
        update = { imageView ->
            imageView.contentDescription = contentDescription
            val taggedResId = imageView.tag as? Int
            if (taggedResId != resId) {
                imageView.tag = resId
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = ImageDecoder.createSource(imageView.context.resources, resId)
                    val decoded = ImageDecoder.decodeDrawable(source)
                    imageView.setImageDrawable(decoded)
                    if (decoded is AnimatedImageDrawable) {
                        decoded.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                        decoded.start()
                        activeAnimatedDrawable = decoded
                    } else {
                        activeAnimatedDrawable = null
                    }
                } else {
                    imageView.setImageResource(resId)
                    activeAnimatedDrawable = null
                }
            }
        },
    )
}

@Composable
private fun ExerciseDetailsTabBar(
    selectedTab: ExerciseDetailsTab,
    onSelectTab: (ExerciseDetailsTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFFF2EEEC))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ExerciseDetailsTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) WorkoutPalette.CardSurface else Color.Transparent)
                    .then(
                        if (selected) {
                            Modifier.border(1.dp, WorkoutPalette.CardBorder, RoundedCornerShape(10.dp))
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onSelectTab(tab) }
                    .padding(vertical = 10.dp, horizontal = 6.dp)
                    .testTag(tab.tag),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = tab.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = PulseTheme.typography.label.copy(
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) WorkoutPalette.PrimaryCoralDark else WorkoutPalette.TextMuted,
                        textAlign = TextAlign.Center,
                    ),
                )
            }
        }
    }
}

@Composable
private fun ExerciseOverviewTabContent(
    uiState: ExerciseDetailsUiState.Loaded,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // About / Summary Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(WorkoutPalette.CardSurface)
                .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(
                text = "About This Exercise",
                style = PulseTheme.typography.cardTitle.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )
            BasicText(
                text = uiState.guide.summary,
                style = PulseTheme.typography.contentPrimary.copy(
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = WorkoutPalette.TextMuted,
                ),
            )
        }

        // Target Muscles Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(WorkoutPalette.CardSurface)
                .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(
                text = "Target Muscles",
                style = PulseTheme.typography.cardTitle.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(
                    text = "PRIMARY",
                    style = PulseTheme.typography.label.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = WorkoutPalette.PrimaryCoralDark,
                    ),
                )
                BasicText(
                    text = uiState.guide.primaryMuscles,
                    style = PulseTheme.typography.contentPrimary.copy(
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = WorkoutPalette.TextPrimary,
                    ),
                    modifier = Modifier.testTag("exercise_details_primary_muscles"),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(
                    text = "SECONDARY & STABILIZERS",
                    style = PulseTheme.typography.label.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = WorkoutPalette.TextMuted,
                    ),
                )
                BasicText(
                    text = uiState.guide.secondaryMuscles,
                    style = PulseTheme.typography.contentPrimary.copy(
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = WorkoutPalette.TextMuted,
                    ),
                )
            }
        }
    }
}

@Composable
private fun ExerciseHowToPerformTabContent(
    uiState: ExerciseDetailsUiState.Loaded,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Step-by-Step Instructions Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(WorkoutPalette.CardSurface)
                .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(18.dp))
                .padding(16.dp)
                .testTag("exercise_details_instructions"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(
                text = "Step-by-Step Instructions",
                style = PulseTheme.typography.cardTitle.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )

            uiState.guide.instructions.forEachIndexed { index, step ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(WorkoutPalette.PrimaryCoralTint),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            text = "${index + 1}",
                            style = PulseTheme.typography.label.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.PrimaryCoral,
                            ),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        BasicText(
                            text = step.title,
                            style = PulseTheme.typography.cardTitle.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.TextPrimary,
                            ),
                        )
                        BasicText(
                            text = step.detail,
                            style = PulseTheme.typography.contentPrimary.copy(
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                color = WorkoutPalette.TextMuted,
                            ),
                        )
                    }
                }
            }
        }

        // Form Cues Card
        if (uiState.guide.formCues.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(WorkoutPalette.CardSurface)
                    .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    text = "Form Cues & Safety",
                    style = PulseTheme.typography.cardTitle.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = WorkoutPalette.TextPrimary,
                    ),
                )
                uiState.guide.formCues.forEach { cue ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        BasicText(
                            text = "•",
                            style = PulseTheme.typography.contentPrimary.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.PrimaryCoral,
                            ),
                        )
                        BasicText(
                            text = cue,
                            style = PulseTheme.typography.contentPrimary.copy(
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                color = WorkoutPalette.TextMuted,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExerciseSensorSetupTabContent(
    sensorSetup: ExerciseSensorSetupUiModel,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("exercise_details_sensor_setup"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (sensorSetup.placement != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(WorkoutPalette.CardSurface)
                    .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText(
                    text = "Sensor Placement Guide",
                    style = PulseTheme.typography.cardTitle.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = WorkoutPalette.TextPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                ExercisePlacementIllustration(
                    placement = sensorSetup.placement,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                )
                BasicText(
                    text = sensorSetup.placementLabel,
                    style = PulseTheme.typography.contentPrimary.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = WorkoutPalette.PrimaryCoralDark,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        SensorSetupDetailCard(
            title = "Orientation & Mounting",
            body = sensorSetup.mountingOrientation,
        )
        SensorSetupDetailCard(
            title = "Starting Posture",
            body = sensorSetup.startingPosture,
        )
        SensorSetupDetailCard(
            title = "Connection Guidance",
            body = sensorSetup.connectionGuidance,
        )
    }
}

@Composable
private fun SensorSetupDetailCard(
    title: String,
    body: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(WorkoutPalette.CardSurface)
            .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(
            text = title,
            style = PulseTheme.typography.cardTitle.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = WorkoutPalette.TextPrimary,
            ),
        )
        BasicText(
            text = body,
            style = PulseTheme.typography.contentPrimary.copy(
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = WorkoutPalette.TextMuted,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ExerciseBadgePill(
    label: String,
    backgroundColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(backgroundColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = PulseTheme.typography.label.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = contentColor,
            ),
        )
    }
}
