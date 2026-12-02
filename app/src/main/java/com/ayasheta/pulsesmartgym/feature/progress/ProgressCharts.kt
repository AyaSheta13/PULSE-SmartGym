package com.ayasheta.pulsesmartgym.feature.progress

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.feature.workout.components.WorkoutPalette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

enum class PulseChartKind {
    LINE,
    BAR,
}

data class ChartPointUiModel(
    val label: String,
    val value: Double,
    val formattedValue: String,
    val detailLabel: String = label,
)

@Composable
fun ProgressionChartCard(
    title: String,
    subtitle: String,
    points: List<ChartPointUiModel>,
    chartKind: PulseChartKind,
    accentColor: Color,
    yAxisUnit: String,
    emptyMessage: String,
    singleSessionMessage: String = "1 session recorded — log another session to view progression.",
    requireMultipleForProgression: Boolean = true,
    yAxisIntegerTicks: Boolean = false,
    testTag: String? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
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
                text = title,
                style = PulseTheme.typography.cardTitle.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = WorkoutPalette.TextPrimary,
                ),
            )
            BasicText(
                text = subtitle,
                style = PulseTheme.typography.label.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor,
                ),
            )
        }

        when {
            points.isEmpty() -> {
                BasicText(
                    text = emptyMessage,
                    style = PulseTheme.typography.contentSecondary.copy(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = WorkoutPalette.TextMuted,
                    ),
                )
            }

            requireMultipleForProgression && points.size == 1 -> {
                val single = points.first()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF8F6F4))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            text = single.formattedValue,
                            style = PulseTheme.typography.cardTitle.copy(
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = WorkoutPalette.TextPrimary,
                            ),
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(accentColor.copy(alpha = 0.12f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            BasicText(
                                text = single.detailLabel,
                                style = PulseTheme.typography.label.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentColor,
                                ),
                            )
                        }
                    }
                    BasicText(
                        text = singleSessionMessage,
                        style = PulseTheme.typography.contentSecondary.copy(
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = WorkoutPalette.TextMuted,
                        ),
                    )
                }
            }

            else -> {
                InteractiveAxisChart(
                    points = points,
                    chartKind = chartKind,
                    accentColor = accentColor,
                    yAxisUnit = yAxisUnit,
                    yAxisIntegerTicks = yAxisIntegerTicks,
                )
            }
        }
    }
}

@Composable
private fun InteractiveAxisChart(
    points: List<ChartPointUiModel>,
    chartKind: PulseChartKind,
    accentColor: Color,
    yAxisUnit: String,
    yAxisIntegerTicks: Boolean,
) {
    var selectedIndex by remember(points) { mutableStateOf<Int?>(null) }
    val selectedPoint = selectedIndex?.let { points.getOrNull(it) }

    val rawMin = points.minOf { it.value }
    val rawMax = points.maxOf { it.value }

    val (axisMin, axisMax) = remember(points, chartKind, yAxisIntegerTicks) {
        computeAxisBounds(
            rawMin = rawMin,
            rawMax = rawMax,
            startAtZero = chartKind == PulseChartKind.BAR,
            integerTicks = yAxisIntegerTicks,
        )
    }

    val yTicks = remember(axisMin, axisMax, yAxisUnit, yAxisIntegerTicks) {
        val mid = (axisMin + axisMax) / 2.0
        listOf(axisMax, mid, axisMin).map { v ->
            formatAxisTick(v, yAxisUnit, yAxisIntegerTicks)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Inspection bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (selectedPoint != null) accentColor.copy(alpha = 0.09f) else Color(0xFFF8F6F4))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectedPoint != null) {
                BasicText(
                    text = selectedPoint.detailLabel,
                    style = PulseTheme.typography.label.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = WorkoutPalette.TextPrimary,
                    ),
                )
                BasicText(
                    text = selectedPoint.formattedValue,
                    style = PulseTheme.typography.label.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                    ),
                )
            } else {
                BasicText(
                    text = if (chartKind == PulseChartKind.LINE) {
                        "Tap any point to inspect value & date"
                    } else {
                        "Tap any bar to inspect value & date"
                    },
                    style = PulseTheme.typography.label.copy(
                        fontSize = 11.sp,
                        color = WorkoutPalette.TextMuted,
                    ),
                )
            }
        }

        val chartHeight = 148.dp
        val yAxisWidth = 52.dp

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Y-axis tick labels
            Column(
                modifier = Modifier
                    .width(yAxisWidth)
                    .fillMaxHeight()
                    .padding(end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                yTicks.forEach { tick ->
                    BasicText(
                        text = tick,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = PulseTheme.typography.label.copy(
                            fontSize = 10.sp,
                            color = WorkoutPalette.TextMuted,
                            textAlign = TextAlign.End,
                        ),
                    )
                }
            }

            // Plot Canvas
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(points, chartKind) {
                            detectTapGestures { offset ->
                                if (points.isEmpty() || size.width <= 0) return@detectTapGestures
                                val tapped = if (chartKind == PulseChartKind.BAR || points.size == 1) {
                                    val slotWidth = size.width.toFloat() / points.size.toFloat()
                                    (offset.x / slotWidth).toInt().coerceIn(0, points.lastIndex)
                                } else {
                                    val horizontalPad = 12.dp.toPx()
                                    val usableWidth = (size.width - horizontalPad * 2).coerceAtLeast(1f)
                                    val stepX = usableWidth / (points.size - 1).coerceAtLeast(1)
                                    ((offset.x - horizontalPad) / stepX).roundToInt().coerceIn(0, points.lastIndex)
                                }
                                selectedIndex = if (selectedIndex == tapped) null else tapped
                            }
                        },
                ) {
                    val topPad = 8.dp.toPx()
                    val bottomPad = 8.dp.toPx()
                    val plotHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                    val span = (axisMax - axisMin).coerceAtLeast(0.001)

                    // Grid lines (top, mid, bottom)
                    val gridColor = Color(0xFFEDE9E6)
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f)
                    for (i in 0..2) {
                        val y = topPad + plotHeight * (i / 2f)
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = if (i < 2) dashEffect else null,
                        )
                    }

                    if (chartKind == PulseChartKind.LINE) {
                        val horizontalPad = 12.dp.toPx()
                        val usableWidth = (size.width - horizontalPad * 2).coerceAtLeast(1f)
                        val coords = points.mapIndexed { idx, pt ->
                            val x = if (points.size == 1) {
                                size.width / 2f
                            } else {
                                horizontalPad + usableWidth * (idx.toFloat() / (points.size - 1).toFloat())
                            }
                            val norm = ((pt.value - axisMin) / span).toFloat().coerceIn(0f, 1f)
                            val y = topPad + plotHeight * (1f - norm)
                            Offset(x, y)
                        }

                        if (coords.size >= 2) {
                            val linePath = Path().apply {
                                moveTo(coords.first().x, coords.first().y)
                                for (i in 1 until coords.size) {
                                    lineTo(coords[i].x, coords[i].y)
                                }
                            }
                            val fillPath = Path().apply {
                                addPath(linePath)
                                lineTo(coords.last().x, topPad + plotHeight)
                                lineTo(coords.first().x, topPad + plotHeight)
                                close()
                            }
                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        accentColor.copy(alpha = 0.18f),
                                        accentColor.copy(alpha = 0.0f),
                                    ),
                                    startY = topPad,
                                    endY = topPad + plotHeight,
                                ),
                            )
                            drawPath(
                                path = linePath,
                                color = accentColor,
                                style = Stroke(
                                    width = 2.5.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        }

                        // Vertical guide for selected point
                        selectedIndex?.let { sel ->
                            coords.getOrNull(sel)?.let { c ->
                                drawLine(
                                    color = accentColor.copy(alpha = 0.35f),
                                    start = Offset(c.x, topPad),
                                    end = Offset(c.x, topPad + plotHeight),
                                    strokeWidth = 1.dp.toPx(),
                                    pathEffect = dashEffect,
                                )
                            }
                        }

                        coords.forEachIndexed { idx, c ->
                            val isSelected = selectedIndex == idx
                            if (isSelected) {
                                drawCircle(
                                    color = accentColor.copy(alpha = 0.22f),
                                    radius = 9.dp.toPx(),
                                    center = c,
                                )
                            }
                            drawCircle(
                                color = accentColor,
                                radius = if (isSelected) 5.5.dp.toPx() else 4.dp.toPx(),
                                center = c,
                            )
                            drawCircle(
                                color = Color.White,
                                radius = if (isSelected) 2.5.dp.toPx() else 1.8.dp.toPx(),
                                center = c,
                            )
                        }
                    } else {
                        val slotWidth = size.width / points.size.toFloat()
                        val maxBarWidth = 24.dp.toPx()
                        val barWidth = minOf(slotWidth * 0.56f, maxBarWidth).coerceAtLeast(6.dp.toPx())
                        val corner = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                        val baselineY = topPad + plotHeight

                        points.forEachIndexed { idx, pt ->
                            val centerX = slotWidth * idx + slotWidth / 2f
                            val left = centerX - barWidth / 2f
                            val isSelected = selectedIndex == idx
                            val barColor = when {
                                pt.value <= 0.0 -> Color(0xFFE6E1DC)
                                selectedIndex == null || isSelected -> accentColor
                                else -> accentColor.copy(alpha = 0.45f)
                            }
                            if (pt.value <= 0.0) {
                                val stubH = 3.dp.toPx()
                                drawRoundRect(
                                    color = barColor,
                                    topLeft = Offset(left, baselineY - stubH),
                                    size = Size(barWidth, stubH),
                                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                                )
                            } else {
                                val norm = ((pt.value - axisMin) / span).toFloat().coerceIn(0.04f, 1f)
                                val barHeight = (plotHeight * norm).coerceAtLeast(4.dp.toPx())
                                drawRoundRect(
                                    color = barColor,
                                    topLeft = Offset(left, baselineY - barHeight),
                                    size = Size(barWidth, barHeight),
                                    cornerRadius = corner,
                                )
                            }
                        }
                    }
                }
            }
        }

        // X-axis date/bucket labels
        val visibleIndices = remember(points.size) { visibleXAxisIndices(points.size) }
        if (chartKind == PulseChartKind.LINE) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = yAxisWidth, end = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                points.forEachIndexed { idx, pt ->
                    if (idx in visibleIndices) {
                        val isSelected = selectedIndex == idx
                        BasicText(
                            text = pt.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = PulseTheme.typography.label.copy(
                                fontSize = 10.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) accentColor else WorkoutPalette.TextMuted,
                            ),
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = yAxisWidth),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                points.forEachIndexed { idx, pt ->
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (idx in visibleIndices) {
                            val isSelected = selectedIndex == idx
                            BasicText(
                                text = pt.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = PulseTheme.typography.label.copy(
                                    fontSize = 10.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) accentColor else WorkoutPalette.TextMuted,
                                    textAlign = TextAlign.Center,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun visibleXAxisIndices(count: Int): Set<Int> {
    if (count <= 6) return (0 until count).toSet()
    val result = linkedSetOf(0, count - 1)
    val step = ceil(count / 4.0).toInt().coerceAtLeast(2)
    var i = step
    while (i < count - 1) {
        result.add(i)
        i += step
    }
    return result
}

private fun computeAxisBounds(
    rawMin: Double,
    rawMax: Double,
    startAtZero: Boolean,
    integerTicks: Boolean,
): Pair<Double, Double> {
    if (startAtZero) {
        val top = if (rawMax <= 0.0) {
            1.0
        } else if (integerTicks) {
            ceil(rawMax).coerceAtLeast(2.0)
        } else {
            rawMax * 1.15
        }
        return 0.0 to top
    }

    val span = abs(rawMax - rawMin)
    return if (span < 0.001) {
        val pad = (abs(rawMax) * 0.15).coerceAtLeast(5.0)
        val minVal = (rawMin - pad).coerceAtLeast(0.0)
        val maxVal = rawMax + pad
        minVal to maxVal
    } else {
        val pad = span * 0.15
        val minVal = floor((rawMin - pad).coerceAtLeast(0.0))
        val maxVal = ceil(rawMax + pad)
        minVal to maxVal
    }
}

private fun formatAxisTick(value: Double, unit: String, integerTicks: Boolean): String {
    val numText = if (integerTicks) {
        value.roundToInt().toString()
    } else if (value >= 1000.0) {
        String.format(Locale.US, "%.1fk", value / 1000.0)
    } else if (abs(value - value.roundToInt()) < 0.05) {
        value.roundToInt().toString()
    } else {
        String.format(Locale.US, "%.1f", value)
    }
    return if (unit.isBlank()) numText else "$numText $unit"
}
