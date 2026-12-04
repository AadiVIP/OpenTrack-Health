package com.opentrack.health.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * Accessible, dependency-free charts. Every series also renders its peak and goal in text so
 * colour is never the only carrier of meaning.
 */
@Composable
fun BarChart(
    values: List<Float>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    goal: Float? = null,
    barColor: Color = MaterialTheme.colorScheme.primary,
    goalColor: Color = MaterialTheme.colorScheme.tertiary,
    height: Int = 150,
    valueSuffix: String = "",
) {
    if (values.isEmpty()) return
    val clean = values.map { if (it.isFinite()) it else 0f }
    val maxValue = max(clean.maxOrNull() ?: 0f, goal ?: 0f).coerceAtLeast(1f)
    Column(modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height.dp),
        ) {
            // A zero-width canvas (first composition, or a collapsed parent) makes barSpace 0
            // and left/width NaN-ish; nothing is drawable yet either way.
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val barSpace = size.width / clean.size
            val barWidth = (barSpace * 0.58f).coerceAtLeast(3f)
            val chartHeight = size.height - 10f
            clean.forEachIndexed { index, value ->
                val fraction = (value / maxValue).coerceIn(0f, 1f)
                val barHeight = (chartHeight * fraction).coerceAtLeast(2f)
                val left = barSpace * index + (barSpace - barWidth) / 2f
                drawRoundRect(
                    color = barColor.copy(alpha = if (fraction >= 0.999f) 0.95f else 0.62f),
                    topLeft = Offset(left, chartHeight - barHeight),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(barWidth / 3f, barWidth / 3f),
                )
            }
            if (goal != null && goal > 0f) {
                val y = chartHeight - chartHeight * (goal / maxValue).coerceIn(0f, 1f)
                drawLine(
                    color = goalColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 3f,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 10f)),
                )
            }
        }
        // A 90-day range has 90 bars but room for maybe seven labels. Rendering all of them
        // collapsed every caption into an unreadable sliver, so the axis is thinned to evenly
        // spaced tick indices and the bars keep their own geometry.
        val tickIndices = axisTicks(clean.size)
        if (tickIndices.isEmpty() || labels.size < clean.size) {
            // No usable labels; the peak/goal summary below still describes the data.
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                tickIndices.forEach { index ->
                    Text(
                        text = labels[index],
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
        val peak = clean.maxOrNull() ?: 0f
        val suffix = valueSuffix.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        Text(
            text = "Peak ${peak.toInt()}$suffix" +
                if (goal != null && goal > 0f) " • goal ${goal.toInt()}$suffix" else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
fun TrendLineChart(
    values: List<Float>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    lineColor: Color = MaterialTheme.colorScheme.primary,
    fill: Boolean = true,
    height: Int = 140,
) {
    if (values.isEmpty()) return
    // NaN or Infinity in the input collapses the min/max to NaN, and every subsequent Offset is
    // NaN too, so the canvas silently draws nothing. Non-finite samples are dropped here.
    val clean = values.filter { it.isFinite() }
    if (clean.isEmpty()) return
    val minValue = clean.minOrNull() ?: 0f
    val maxValue = clean.maxOrNull() ?: 0f
    val span = (maxValue - minValue).coerceAtLeast(0.5f)
    Column(modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height.dp),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            if (clean.size == 1) {
                drawCircle(
                    color = lineColor,
                    radius = 6f,
                    center = Offset(size.width / 2f, size.height / 2f),
                )
                return@Canvas
            }
            val xStep = size.width / (clean.size - 1)
            val padding = 8f
            val usable = size.height - padding * 2
            fun pointAt(index: Int): Offset {
                val x = xStep * index
                val normalized = (clean[index] - minValue) / span
                val y = padding + usable * (1f - normalized)
                return Offset(x, y)
            }
            val line = Path()
            val area = Path()
            val first = pointAt(0)
            line.moveTo(first.x, first.y)
            area.moveTo(first.x, size.height)
            area.lineTo(first.x, first.y)
            for (i in 1 until clean.size) {
                val p = pointAt(i)
                line.lineTo(p.x, p.y)
                area.lineTo(p.x, p.y)
            }
            area.lineTo(size.width, size.height)
            area.close()
            if (fill) {
                drawPath(area, color = lineColor.copy(alpha = 0.16f))
            }
            drawPath(
                path = line,
                color = lineColor,
                style = Stroke(width = 5f, cap = StrokeCap.Round),
            )
            clean.forEachIndexed { index, _ ->
                if (index == clean.lastIndex) {
                    val p = pointAt(index)
                    drawCircle(color = lineColor, radius = 8f, center = p)
                    drawCircle(color = Color.White, radius = 3f, center = p)
                }
            }
        }
        // Callers that plot a dense series (the elevation profile) pass no labels at all; a
        // SpaceBetween row of zero children would still reserve vertical space for nothing.
        if (labels.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                labels.forEachIndexed { index, label ->
                    if (index == 0 || index == labels.lastIndex || labels.size <= 8) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Text(
            text = "Low %.1f • High %.1f".format(minValue, maxValue),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun GoalRing(
    progress: Float,
    centerTop: String,
    centerBottom: String,
    modifier: Modifier = Modifier,
    ringColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    strokeWidth: Float = 18f,
) {
    androidx.compose.foundation.layout.Box(modifier = modifier, contentAlignment = androidx.compose.ui.Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxWidth().height(170.dp)) {
            val diameter = (minOf(size.width, size.height) - strokeWidth).coerceAtLeast(1f)
            val topLeft = Offset(
                (size.width - diameter) / 2f,
                (size.height - diameter) / 2f,
            )
            drawArc(
                color = trackColor,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = Size(diameter, diameter),
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )
            drawArc(
                color = ringColor,
                startAngle = 135f,
                sweepAngle = 270f * progress.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = topLeft,
                size = Size(diameter, diameter),
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            Text(centerTop, style = MaterialTheme.typography.headlineMedium)
            Text(
                centerBottom,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Picks evenly spaced label indices for a bar axis, capped at seven ticks. Returns an empty list
 * for a single bar, where a lone label adds nothing.
 */
internal fun axisTicks(count: Int): List<Int> {
    if (count <= 1) return emptyList()
    if (count <= 7) return (0 until count).toList()
    val ticks = 7
    return (0 until ticks).map { i ->
        // Integer maths so the first and last bars are always labelled.
        (i.toLong() * (count - 1) / (ticks - 1)).toInt()
    }.distinct()
}
