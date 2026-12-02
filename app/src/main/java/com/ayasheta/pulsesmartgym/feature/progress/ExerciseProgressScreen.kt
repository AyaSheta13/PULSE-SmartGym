package com.ayasheta.pulsesmartgym.feature.progress

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ayasheta.pulsesmartgym.core.designsystem.component.button.Button as PulsePrimaryButton
import com.ayasheta.pulsesmartgym.core.designsystem.component.generic.PulseTopAppBar
import com.ayasheta.pulsesmartgym.core.designsystem.component.generic.PulseTopAppBarStyle
import com.ayasheta.pulsesmartgym.core.designsystem.component.progress.PulseLoadingIndicator
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.common.WeightLoad
import com.ayasheta.pulsesmartgym.core.model.common.WeightUnit
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseNote
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseProgressDetailAnalytics
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseSessionHistoryEntry
import com.ayasheta.pulsesmartgym.core.model.history.ExerciseSessionPoint
import com.ayasheta.pulsesmartgym.feature.session.dashboard.SessionUiMapper
import com.ayasheta.pulsesmartgym.feature.workout.components.WorkoutPalette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun ExerciseProgressScreen(
    viewModel: ExerciseProgressViewModel,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ExerciseProgressScreenContent(
        uiState = uiState,
        onBackClick = onBackClick,
        onAddNote = viewModel::addNote,
        onUpdateNote = viewModel::updateNote,
        onDeleteNote = viewModel::deleteNote,
        modifier = modifier,
    )
}

@Composable
fun ExerciseProgressScreenContent(
    uiState: ExerciseProgressUiState,
    onBackClick: () -> Unit,
    onAddNote: (String, ExerciseNoteSessionOption?) -> Unit,
    onUpdateNote: (String, String) -> Unit,
    onDeleteNote: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = (uiState as? ExerciseProgressUiState.Loaded)?.exerciseName ?: "Exercise Progress"

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(WorkoutPalette.Background)
            .testTag("exercise_progress_screen"),
    ) {
        PulseTopAppBar(
            style = PulseTopAppBarStyle.BackWithTitle(
                title = title,
                onBackClick = onBackClick,
            ),
        )

        when (uiState) {
            ExerciseProgressUiState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PulseLoadingIndicator(modifier = Modifier.testTag("ex_progress_loading"))
                }
            }

            ExerciseProgressUiState.NotFound -> {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    BasicText(
                        text = "No completed sessions found for this exercise yet.",
                        style = PulseTheme.typography.contentPrimary.copy(
                            color = WorkoutPalette.TextMuted,
                            textAlign = TextAlign.Center,
                        ),
                    )
                }
            }

            is ExerciseProgressUiState.Loaded -> {
                var selectedTab by rememberSaveable(uiState.exerciseKey) {
                    mutableStateOf(ExerciseProgressTab.PERFORMANCE)
                }
                var editingNote by remember { mutableStateOf<ExerciseNote?>(null) }
                var deletingNote by remember { mutableStateOf<ExerciseNote?>(null) }
                var showAddNoteDialog by remember { mutableStateOf(false) }

                Column(modifier = Modifier.fillMaxSize()) {
                    // Compact Exercise Header + 3 Tabs
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Image(
                                painter = painterResource(id = uiState.thumbnailRes),
                                contentDescription = uiState.exerciseName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF1A1B1E)),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                BasicText(
                                    text = uiState.exerciseName,
                                    style = PulseTheme.typography.cardTitle.copy(
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = WorkoutPalette.TextPrimary,
                                    ),
                                )
                                BasicText(
                                    text = "${uiState.muscleLabel} • ${uiState.trackingLabel} • ${uiState.analytics.totalSessionsCount} ${if (uiState.analytics.totalSessionsCount == 1) "session" else "sessions"}",
                                    style = PulseTheme.typography.label.copy(
                                        fontSize = 12.sp,
                                        color = WorkoutPalette.TextMuted,
                                    ),
                                )
                            }
                        }

                        ExerciseProgressTabBar(
                            selectedTab = selectedTab,
                            onSelectTab = { selectedTab = it },
                        )
                    }

                    when (selectedTab) {
                        ExerciseProgressTab.PERFORMANCE -> {
                            PerformanceTabContent(
                                analytics = uiState.analytics,
                                unit = uiState.unit,
                            )
                        }
                        ExerciseProgressTab.HISTORY -> {
                            HistoryTabContent(
                                entries = uiState.analytics.historyEntries,
                                romSupported = uiState.analytics.romSupported,
                                unit = uiState.unit,
                            )
                        }
                        ExerciseProgressTab.NOTES -> {
                            NotesTabContent(
                                notes = uiState.notes,
                                onAddNoteClick = { showAddNoteDialog = true },
                                onEditNoteClick = { editingNote = it },
                                onDeleteNoteClick = { deletingNote = it },
                            )
                        }
                    }
                }

                if (showAddNoteDialog) {
                    ExerciseNoteEditorDialog(
                        title = "Add Exercise Note",
                        initialContent = "",
                        sessionOptions = uiState.sessionOptions,
                        onDismiss = { showAddNoteDialog = false },
                        onSave = { content, sessionOpt ->
                            onAddNote(content, sessionOpt)
                            showAddNoteDialog = false
                        },
                    )
                }

                editingNote?.let { target ->
                    ExerciseNoteEditorDialog(
                        title = "Edit Note",
                        initialContent = target.content,
                        sessionOptions = emptyList(),
                        onDismiss = { editingNote = null },
                        onSave = { content, _ ->
                            onUpdateNote(target.id, content)
                            editingNote = null
                        },
                    )
                }

                deletingNote?.let { target ->
                    DeleteNoteConfirmationDialog(
                        note = target,
                        onDismiss = { deletingNote = null },
                        onConfirmDelete = {
                            onDeleteNote(target.id)
                            deletingNote = null
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ExerciseProgressTabBar(
    selectedTab: ExerciseProgressTab,
    onSelectTab: (ExerciseProgressTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFFF2EEEC))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ExerciseProgressTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) Color.White else Color.Transparent)
                    .then(
                        if (selected) Modifier.border(1.dp, WorkoutPalette.CardBorder, RoundedCornerShape(10.dp)) else Modifier,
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
private fun PerformanceTabContent(
    analytics: ExerciseProgressDetailAnalytics,
    unit: WeightUnit,
) {
    val dateFmt = remember { DateTimeFormatter.ofPattern("M/d", Locale.US) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .testTag("ex_progress_performance_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Personal Records & Load Summary
        item(key = "pr_summary") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicText(
                    text = "Personal Records & Load",
                    style = PulseTheme.typography.cardTitle.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = WorkoutPalette.TextPrimary,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CompactStatTile(
                        label = "HEAVIEST LOAD",
                        value = analytics.maxWeightKg?.let {
                            val w = SessionUiMapper.formatWeightLoad(WeightLoad.fromKilograms(it), unit) ?: "—"
                            val r = analytics.maxWeightReps?.let { reps -> " × $reps" }.orEmpty()
                            "$w$r"
                        } ?: "Not recorded",
                        modifier = Modifier.weight(1f),
                    )
                    CompactStatTile(
                        label = "BEST SET VOLUME",
                        value = analytics.bestSetVolumeKg?.let {
                            "${SessionUiMapper.formatVolumeNumber(it, unit)} ${unit.name.lowercase()}"
                        } ?: "Not recorded",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Weight Progression Chart
        item(key = "weight_chart") {
            val weightPoints = analytics.sessionPoints.filter { it.maxWeightKg != null }.takeLast(8)
            val unitLabel = unit.name.lowercase()
            ProgressionChartCard(
                title = "Weight Progression",
                subtitle = weightPoints.lastOrNull()?.maxWeightKg?.let {
                    "Latest: ${SessionUiMapper.formatWeightLoad(WeightLoad.fromKilograms(it), unit) ?: "—"}"
                } ?: "No load recorded",
                points = weightPoints.map { pt ->
                    val kg = pt.maxWeightKg ?: 0.0
                    val displayValue = if (unit == WeightUnit.LBS) kg * 2.20462262185 else kg
                    val dateLabel = Instant.ofEpochMilli(pt.timestampEpochMs).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
                    ChartPointUiModel(
                        label = dateLabel,
                        value = displayValue,
                        formattedValue = SessionUiMapper.formatWeightLoad(WeightLoad.fromKilograms(kg), unit) ?: "—",
                        detailLabel = "$dateLabel • ${pt.workoutName}",
                    )
                },
                chartKind = PulseChartKind.LINE,
                accentColor = WorkoutPalette.PrimaryCoral,
                yAxisUnit = unitLabel,
                emptyMessage = "Log weight on your sets to see weight progression.",
                testTag = "ex_progress_weight_chart",
            )
        }

        // Training Volume Progression Chart
        item(key = "volume_chart") {
            val volPoints = analytics.sessionPoints.filter { it.volumeMeasured }.takeLast(8)
            val unitLabel = unit.name.lowercase()
            ProgressionChartCard(
                title = "Training Volume Progression",
                subtitle = "${SessionUiMapper.formatVolumeNumber(analytics.totalVolumeKg, unit)} $unitLabel total",
                points = volPoints.map { pt ->
                    val displayValue = if (unit == WeightUnit.LBS) pt.volumeKg * 2.20462262185 else pt.volumeKg
                    val dateLabel = Instant.ofEpochMilli(pt.timestampEpochMs).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
                    ChartPointUiModel(
                        label = dateLabel,
                        value = displayValue,
                        formattedValue = "${SessionUiMapper.formatVolumeNumber(pt.volumeKg, unit)} $unitLabel",
                        detailLabel = "$dateLabel • ${pt.workoutName}",
                    )
                },
                chartKind = PulseChartKind.BAR,
                accentColor = Color(0xFF1B8A5A),
                yAxisUnit = unitLabel,
                emptyMessage = "No measured training volume recorded yet.",
                testTag = "ex_progress_volume_chart",
            )
        }

        // Sensor-Derived Movement Analytics
        item(key = "sensor_metrics") {
            SensorMovementMetricsCard(analytics = analytics)
        }

        // Sensor ROM or Rep Duration Progression Chart (when sensor session points exist)
        val romSessionPoints = if (analytics.romSupported) {
            analytics.sessionPoints.filter { it.averageRomDeg != null }.takeLast(8)
        } else {
            emptyList()
        }
        if (romSessionPoints.isNotEmpty()) {
            item(key = "sensor_rom_chart") {
                ProgressionChartCard(
                    title = "Range of Motion Progression",
                    subtitle = analytics.averageRomDeg?.let { "Avg: ${it.toInt()}°" } ?: "Sensor ROM",
                    points = romSessionPoints.map { pt ->
                        val rom = pt.averageRomDeg ?: 0.0
                        val dateLabel = Instant.ofEpochMilli(pt.timestampEpochMs).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
                        ChartPointUiModel(
                            label = dateLabel,
                            value = rom,
                            formattedValue = String.format(Locale.US, "%.1f°", rom),
                            detailLabel = "$dateLabel • ${pt.workoutName}",
                        )
                    },
                    chartKind = PulseChartKind.LINE,
                    accentColor = Color(0xFF2563EB),
                    yAxisUnit = "°",
                    emptyMessage = "Connect your PULSE sensor during sets to track ROM progression.",
                    testTag = "ex_progress_rom_chart",
                )
            }
        } else {
            val durSessionPoints = analytics.sessionPoints.filter { it.averageRepDurationMs != null }.takeLast(8)
            if (durSessionPoints.isNotEmpty()) {
                item(key = "sensor_tempo_chart") {
                    ProgressionChartCard(
                        title = "Rep Duration Progression",
                        subtitle = analytics.averageRepDurationMs?.let { "Avg: ${formatDurationSec(it)}" } ?: "Sensor Tempo",
                        points = durSessionPoints.map { pt ->
                            val sec = (pt.averageRepDurationMs ?: 0L) / 1000.0
                            val dateLabel = Instant.ofEpochMilli(pt.timestampEpochMs).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
                            ChartPointUiModel(
                                label = dateLabel,
                                value = sec,
                                formattedValue = formatDurationSec(pt.averageRepDurationMs ?: 0L),
                                detailLabel = "$dateLabel • ${pt.workoutName}",
                            )
                        },
                        chartKind = PulseChartKind.LINE,
                        accentColor = Color(0xFF2563EB),
                        yAxisUnit = "s",
                        emptyMessage = "Connect your PULSE sensor during sets to track rep duration.",
                        testTag = "ex_progress_duration_chart",
                    )
                }
            }
        }

        // Full vs Partial Rep Distribution
        item(key = "rep_distribution") {
            RepDistributionCard(analytics = analytics)
        }
    }
}

@Composable
private fun SensorMovementMetricsCard(analytics: ExerciseProgressDetailAnalytics) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
            .padding(16.dp)
            .testTag("ex_progress_sensor_metrics"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText(
            text = "Sensor Movement Metrics",
            style = PulseTheme.typography.cardTitle.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = WorkoutPalette.TextPrimary,
            ),
        )

        val hasAnyTiming = analytics.averageRepDurationMs != null
        val hasRom = analytics.romSupported && analytics.averageRomDeg != null

        if (!hasAnyTiming && !hasRom) {
            BasicText(
                text = if (analytics.manualReps > 0) {
                    "Only manual repetitions are logged for this exercise. Connect your PULSE sensor during sets to record ROM, rep duration, and tempo."
                } else {
                    "No sensor-derived repetition metrics recorded yet."
                },
                style = PulseTheme.typography.contentSecondary.copy(
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = WorkoutPalette.TextMuted,
                ),
            )
        } else {
            if (analytics.romSupported) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CompactStatTile(
                        label = "AVG RANGE OF MOTION",
                        value = analytics.averageRomDeg?.let { "${it.toInt()}°" } ?: "Not measured",
                        modifier = Modifier.weight(1f),
                    )
                    CompactStatTile(
                        label = "ROM CONSISTENCY",
                        value = analytics.romStdDevDeg?.let {
                            String.format(Locale.US, "±%.1f° spread", it)
                        } ?: "Need 3+ reps",
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                analytics.romCompatibilityNote?.let { note ->
                    BasicText(
                        text = note,
                        style = PulseTheme.typography.label.copy(
                            fontSize = 12.sp,
                            color = WorkoutPalette.TextMuted,
                        ),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompactStatTile(
                    label = "AVG REP DURATION",
                    value = analytics.averageRepDurationMs?.let { formatDurationSec(it) } ?: "Not measured",
                    modifier = Modifier.weight(1f),
                )
                CompactStatTile(
                    label = "TEMPO CONSISTENCY",
                    value = analytics.tempoStdDevMs?.let { "±${formatDurationSec(it)} spread" } ?: "Need 3+ reps",
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompactStatTile(
                    label = "CONCENTRIC AVG",
                    value = analytics.averageConcentricMs?.let { formatDurationSec(it) } ?: "Not measured",
                    modifier = Modifier.weight(1f),
                )
                CompactStatTile(
                    label = "ECCENTRIC AVG",
                    value = analytics.averageEccentricMs?.let { formatDurationSec(it) } ?: "Not measured",
                    modifier = Modifier.weight(1f),
                )
            }

            analytics.tempoRatioLabel?.let { tempo ->
                CompactStatTile(
                    label = "REPETITION TEMPO",
                    value = tempo,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun RepDistributionCard(analytics: ExerciseProgressDetailAnalytics) {
    val classifiedTotal = analytics.sensorFullReps + analytics.sensorPartialReps
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
            .padding(16.dp)
            .testTag("ex_progress_rep_distribution"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText(
            text = "Repetition Classification",
            style = PulseTheme.typography.cardTitle.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = WorkoutPalette.TextPrimary,
            ),
        )

        if (classifiedTotal == 0) {
            BasicText(
                text = "No sensor-classified full/partial repetitions recorded yet.",
                style = PulseTheme.typography.contentSecondary.copy(
                    fontSize = 13.sp,
                    color = WorkoutPalette.TextMuted,
                ),
            )
        } else {
            val fullPct = (analytics.sensorFullReps * 100) / classifiedTotal
            val partialPct = 100 - fullPct
            val fullFraction = analytics.sensorFullReps.toFloat() / classifiedTotal.toFloat()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFFF3E4CE)),
            ) {
                if (fullFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(fullFraction)
                            .background(Color(0xFF1B8A5A)),
                    )
                }
                if (fullFraction < 1f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(1f - fullFraction)
                            .background(Color(0xFFD9822B)),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    text = "Full: ${analytics.sensorFullReps} ($fullPct%)",
                    style = PulseTheme.typography.label.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF1B8A5A),
                    ),
                )
                BasicText(
                    text = "Partial: ${analytics.sensorPartialReps} ($partialPct%)",
                    style = PulseTheme.typography.label.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFD9822B),
                    ),
                )
            }
        }

        if (analytics.unclassifiedReps > 0 || analytics.manualReps > 0) {
            val parts = buildList {
                if (analytics.unclassifiedReps > 0) add("${analytics.unclassifiedReps} unclassified (excluded from %)")
                if (analytics.manualReps > 0) add("${analytics.manualReps} manual")
            }
            BasicText(
                text = "Other logged reps: ${parts.joinToString(" • ")}",
                style = PulseTheme.typography.label.copy(
                    fontSize = 11.sp,
                    color = WorkoutPalette.TextMuted,
                ),
            )
        }
    }
}

@Composable
private fun CompactStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFF8F6F4))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BasicText(
            text = label,
            style = PulseTheme.typography.label.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = WorkoutPalette.TextMuted,
            ),
        )
        BasicText(
            text = value,
            style = PulseTheme.typography.cardTitle.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = WorkoutPalette.TextPrimary,
            ),
        )
    }
}

@Composable
private fun HistoryTabContent(
    entries: List<ExerciseSessionHistoryEntry>,
    romSupported: Boolean,
    unit: WeightUnit,
) {
    val dateFmt = remember { DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .testTag("ex_progress_history_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(entries, key = { it.sessionId }) { entry ->
            var expanded by remember(entry.sessionId) { mutableStateOf(false) }
            val dateStr = Instant.ofEpochMilli(entry.timestampEpochMs)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
                .format(dateFmt)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
                    .clickable { expanded = !expanded }
                    .padding(14.dp)
                    .testTag("ex_history_session_${entry.sessionId}"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText(
                            text = entry.workoutName,
                            style = PulseTheme.typography.cardTitle.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.TextPrimary,
                            ),
                        )
                        BasicText(
                            text = "$dateStr • ${entry.completedSetsCount} ${if (entry.completedSetsCount == 1) "set" else "sets"}",
                            style = PulseTheme.typography.label.copy(
                                fontSize = 12.sp,
                                color = WorkoutPalette.TextMuted,
                            ),
                        )
                    }
                    BasicText(
                        text = if (expanded) "Hide Sets ⌃" else "Inspect Sets ⌄",
                        style = PulseTheme.typography.label.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = WorkoutPalette.PrimaryCoralDark,
                        ),
                    )
                }

                val summaryParts = buildList {
                    if (entry.volumeMeasured) {
                        add("Volume: ${SessionUiMapper.formatVolumeNumber(entry.totalVolumeKg, unit)} ${unit.name.lowercase()}")
                    }
                    if (romSupported) {
                        entry.averageRomDeg?.let { rom -> add("Avg ROM: ${rom.toInt()}°") }
                    }
                    entry.averageRepDurationMs?.let { add("Avg Rep: ${formatDurationSec(it)}") }
                }
                if (summaryParts.isNotEmpty()) {
                    BasicText(
                        text = summaryParts.joinToString(" • "),
                        style = PulseTheme.typography.label.copy(
                            fontSize = 12.sp,
                            color = WorkoutPalette.TextMuted,
                        ),
                    )
                }

                AnimatedVisibility(visible = expanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        entry.sets.forEach { set ->
                            val wLabel = set.weightKg?.let {
                                SessionUiMapper.formatWeightLoad(WeightLoad.fromKilograms(it), unit)
                            } ?: "—"
                            val originLabel = when (set.origin) {
                                MeasurementOrigin.SENSOR_TELEMETRY -> "Sensor"
                                MeasurementOrigin.INCOMPLETE_SENSOR_TELEMETRY -> "Incomplete Sensor"
                                MeasurementOrigin.SIMULATED_TELEMETRY -> "Simulated"
                                MeasurementOrigin.MANUAL_INPUT -> "Manual"
                                MeasurementOrigin.MANUAL_CORRECTION -> "Manual Correction"
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFFF8F6F4))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                BasicText(
                                    text = "Set ${set.setIndex}: $wLabel × ${set.fullReps} full" +
                                        (if (set.partialReps > 0) ", ${set.partialReps} partial" else "") +
                                        " • $originLabel",
                                    style = PulseTheme.typography.label.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = WorkoutPalette.TextPrimary,
                                    ),
                                )
                                if (set.repMeasurements.isNotEmpty()) {
                                    set.repMeasurements.forEach { rep ->
                                        val cls = when (rep.classification) {
                                            RepClassification.FULL -> "Full"
                                            RepClassification.PARTIAL -> "Partial"
                                            RepClassification.COMPLETED_UNCLASSIFIED -> "Unclassified"
                                        }
                                        val metrics = buildList {
                                            rep.totalDurationMs?.takeIf { it > 0 }?.let { add(formatDurationSec(it)) }
                                            if (romSupported) {
                                                rep.angularRomDegrees?.takeIf { it > 0.0 }?.let { add("${it.toInt()}°") }
                                            }
                                        }
                                        val metricText = if (metrics.isNotEmpty()) " (${metrics.joinToString(", ")})" else ""
                                        BasicText(
                                            text = "Rep ${rep.repIndex}: $cls$metricText",
                                            style = PulseTheme.typography.label.copy(
                                                fontSize = 11.sp,
                                                color = WorkoutPalette.TextMuted,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotesTabContent(
    notes: List<ExerciseNote>,
    onAddNoteClick: () -> Unit,
    onEditNoteClick: (ExerciseNote) -> Unit,
    onDeleteNoteClick: (ExerciseNote) -> Unit,
) {
    val dateFmt = remember { DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .testTag("ex_progress_notes_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "add_note_button") {
            PulsePrimaryButton(
                caption = "+ Add Exercise Note",
                onClick = onAddNoteClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("button_add_exercise_note"),
            )
        }

        if (notes.isEmpty()) {
            item(key = "notes_empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
                        .padding(18.dp),
                ) {
                    BasicText(
                        text = "No notes yet. Keep track of cues like \"Increase weight next session\" or \"Focus on slower eccentric movement\".",
                        style = PulseTheme.typography.contentSecondary.copy(
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = WorkoutPalette.TextMuted,
                        ),
                    )
                }
            }
        } else {
            items(notes, key = { it.id }) { note ->
                val dateStr = Instant.ofEpochMilli(note.updatedAtEpochMs)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
                    .format(dateFmt)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(16.dp))
                        .padding(14.dp)
                        .testTag("exercise_note_card_${note.id}"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            text = dateStr,
                            style = PulseTheme.typography.label.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = WorkoutPalette.TextMuted,
                            ),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            BasicText(
                                text = "Edit",
                                style = PulseTheme.typography.label.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WorkoutPalette.PrimaryCoralDark,
                                ),
                                modifier = Modifier
                                    .clickable { onEditNoteClick(note) }
                                    .testTag("button_edit_note_${note.id}"),
                            )
                            BasicText(
                                text = "Delete",
                                style = PulseTheme.typography.label.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WorkoutPalette.ErrorText,
                                ),
                                modifier = Modifier
                                    .clickable { onDeleteNoteClick(note) }
                                    .testTag("button_delete_note_${note.id}"),
                            )
                        }
                    }

                    note.sessionTitleSnapshot?.let { sessionLabel ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFFF6F3F2))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            BasicText(
                                text = "Session: $sessionLabel",
                                style = PulseTheme.typography.label.copy(
                                    fontSize = 11.sp,
                                    color = WorkoutPalette.TextMuted,
                                ),
                            )
                        }
                    }

                    BasicText(
                        text = note.content,
                        style = PulseTheme.typography.contentPrimary.copy(
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = WorkoutPalette.TextPrimary,
                        ),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExerciseNoteEditorDialog(
    title: String,
    initialContent: String,
    sessionOptions: List<ExerciseNoteSessionOption>,
    onDismiss: () -> Unit,
    onSave: (String, ExerciseNoteSessionOption?) -> Unit,
) {
    var content by remember(initialContent) { mutableStateOf(initialContent) }
    var selectedSession by remember { mutableStateOf<ExerciseNoteSessionOption?>(null) }
    val suggestions = listOf(
        "Increase weight next session.",
        "Focus on slower eccentric movement.",
        "Maintain consistent range of motion.",
        "Reduce weight to improve control.",
    )

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .padding(18.dp)
                .testTag("dialog_exercise_note_editor"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(
                text = title,
                style = PulseTheme.typography.cardTitle.copy(
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFF8F6F4))
                    .border(BorderStroke(1.dp, WorkoutPalette.CardBorder), RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                if (content.isEmpty()) {
                    BasicText(
                        text = "Write a training note...",
                        style = PulseTheme.typography.contentSecondary.copy(
                            fontSize = 14.sp,
                            color = WorkoutPalette.TextMuted,
                        ),
                    )
                }
                BasicTextField(
                    value = content,
                    onValueChange = { content = it },
                    textStyle = PulseTheme.typography.contentPrimary.copy(
                        fontSize = 14.sp,
                        color = WorkoutPalette.TextPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("input_exercise_note_content"),
                )
            }

            if (initialContent.isEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    suggestions.forEach { suggestion ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFFF6F3F2))
                                .clickable { content = suggestion }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            BasicText(
                                text = suggestion,
                                style = PulseTheme.typography.label.copy(
                                    fontSize = 11.sp,
                                    color = WorkoutPalette.TextPrimary,
                                ),
                            )
                        }
                    }
                }
            }

            if (sessionOptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(
                        text = "Link to session (optional)",
                        style = PulseTheme.typography.label.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = WorkoutPalette.TextMuted,
                        ),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        sessionOptions.take(5).forEach { opt ->
                            val picked = selectedSession?.sessionId == opt.sessionId
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (picked) WorkoutPalette.PrimaryCoralTint else Color(0xFFF6F3F2))
                                    .clickable {
                                        selectedSession = if (picked) null else opt
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                BasicText(
                                    text = opt.label,
                                    style = PulseTheme.typography.label.copy(
                                        fontSize = 11.sp,
                                        color = if (picked) WorkoutPalette.PrimaryCoralDark else WorkoutPalette.TextMuted,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF6F3F2))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = "Cancel",
                        style = PulseTheme.typography.label.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = WorkoutPalette.TextPrimary,
                        ),
                    )
                }
                val canSave = content.trim().isNotEmpty()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (canSave) WorkoutPalette.PrimaryCoral else Color(0xFFE5D2CE))
                        .clickable(enabled = canSave) { onSave(content.trim(), selectedSession) }
                        .testTag("button_save_exercise_note"),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = "Save Note",
                        style = PulseTheme.typography.label.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun DeleteNoteConfirmationDialog(
    note: ExerciseNote,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .padding(18.dp)
                .testTag("dialog_delete_note_confirm"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(
                text = "Delete Note?",
                style = PulseTheme.typography.cardTitle.copy(
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )
            BasicText(
                text = "Remove \"${note.content.take(60)}\" from your exercise journal?",
                style = PulseTheme.typography.contentSecondary.copy(
                    fontSize = 13.sp,
                    color = WorkoutPalette.TextMuted,
                ),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF6F3F2))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = "Cancel",
                        style = PulseTheme.typography.label.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = WorkoutPalette.TextPrimary,
                        ),
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(WorkoutPalette.ErrorText)
                        .clickable(onClick = onConfirmDelete)
                        .testTag("button_confirm_delete_note"),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = "Delete",
                        style = PulseTheme.typography.label.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        ),
                    )
                }
            }
        }
    }
}

private fun formatDurationSec(ms: Long): String =
    String.format(Locale.US, "%.1fs", ms / 1000.0)
