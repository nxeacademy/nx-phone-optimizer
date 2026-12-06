package com.nx.optimizer.presentation.charts

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nx.optimizer.presentation.theme.NxAmber
import com.nx.optimizer.presentation.theme.NxCyan
import com.nx.optimizer.presentation.theme.NxGreen
import com.nx.optimizer.presentation.theme.NxMuted
import com.nx.optimizer.presentation.theme.NxRed
import com.nx.optimizer.presentation.theme.NxSurfaceAlt
import java.util.Locale
import kotlin.math.abs

/**
 * Real Canvas charts for NX Phone Optimizer.
 *
 * Every chart takes plain `List<Float>` / data-class input and does its
 * scaling through [ChartMath] (pure, unit-tested). Shared edge-case contract:
 *
 *  - **Empty data** — the chart draws nothing but a muted "No data yet" label
 *    (or, for [Sparkline]/[HeatStrip], a flat muted baseline/strip) and never
 *    crashes.
 *  - **Single point** — line/area charts draw one centred dot instead of a
 *    degenerate path; bar/donut charts draw that single datum normally.
 *  - **Flat data** (all values equal) — [ChartMath] expands the scale, so a
 *    flat series renders as a horizontal line through the middle.
 *  - **NaN points** — treated as mid-scale (0.5) by [ChartMath.fraction], so
 *    one bad sample cannot blank the whole chart.
 */

// ---------------------------------------------------------------------------
// Data types
// ---------------------------------------------------------------------------

/** One named series for [LineChart]. Series may have different lengths. */
data class ChartSeries(
    val name: String,
    val values: List<Float>,
    val color: Color = NxCyan,
)

/** One bar for [BarChart]. [color] = null uses the chart-wide bar colour. */
data class BarDatum(
    val label: String,
    val value: Float,
    val color: Color? = null,
)

/** One slice for [DonutChart]. Negative values are treated as 0. */
data class DonutSegment(
    val label: String,
    val value: Float,
    val color: Color,
)

/** Default palette cycled by multi-series / multi-slice charts. */
val NxChartPalette: List<Color> = listOf(NxCyan, NxGreen, NxAmber, NxRed, Color(0xFF9D7BFF), Color(0xFF4DD0E1))

private fun fmt(value: Float): String =
    if (abs(value) >= 100f || value % 1f == 0f) String.format(Locale.US, "%.0f", value)
    else String.format(Locale.US, "%.1f", value)

@Composable
private fun NoDataLabel(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
        Text("No data yet", style = MaterialTheme.typography.bodySmall, color = NxMuted)
    }
}

// ---------------------------------------------------------------------------
// LineChart — multi-series, shared scale, gridlines, latest-value dots
// ---------------------------------------------------------------------------

/**
 * Multi-series line chart. All series share one scale built from the union
 * of their values (5% padded, see [ChartMath.scaleFor]), [gridLines]
 * horizontal gridlines are drawn with min/max labels under the plot, and the
 * latest point of each series gets a filled dot with a halo so the current
 * value reads at a glance. A legend row is shown when any series is named.
 * Series of different lengths are each stretched across the full width.
 */
@Composable
fun LineChart(
    series: List<ChartSeries>,
    modifier: Modifier = Modifier,
    height: Dp = 180.dp,
    gridLines: Int = 4,
    lineWidth: Dp = 2.5.dp,
) {
    val nonEmpty = series.filter { it.values.isNotEmpty() }
    Column(modifier.fillMaxWidth()) {
        if (nonEmpty.isEmpty()) {
            NoDataLabel()
            return@Column
        }
        val scale = ChartMath.scaleFor(nonEmpty.flatMap { it.values }, includeZero = false)
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val strokePx = lineWidth.toPx()
            // Gridlines across the plot, evenly spaced in value space.
            val grid = ChartMath.gridValues(scale, gridLines + 1)
            grid.forEach { gv ->
                val y = size.height - scale.fractionOf(gv) * size.height
                drawLine(
                    color = NxSurfaceAlt, start = Offset(0f, y), end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            nonEmpty.forEach { s ->
                val pts = s.values.mapIndexed { i, v ->
                    val x = if (s.values.size == 1) size.width / 2f
                    else size.width * i / (s.values.size - 1)
                    Offset(x, size.height - scale.fractionOf(v) * size.height)
                }
                if (pts.size == 1) {
                    drawCircle(color = s.color, radius = 5.dp.toPx(), center = pts[0])
                } else {
                    val path = Path()
                    pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
                    drawPath(path, color = s.color, style = Stroke(width = strokePx, cap = StrokeCap.Round))
                    // Latest-value dot: halo + solid core.
                    val last = pts.last()
                    drawCircle(color = s.color.copy(alpha = 0.25f), radius = 8.dp.toPx(), center = last)
                    drawCircle(color = s.color, radius = 4.dp.toPx(), center = last)
                    drawCircle(color = Color.White, radius = 1.8.dp.toPx(), center = last)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("min ${fmt(scale.min)}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Text("max ${fmt(scale.max)}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        if (nonEmpty.any { it.name.isNotBlank() }) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                nonEmpty.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(10.dp)) { drawCircle(color = s.color, radius = size.minDimension / 2f) }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "${s.name} ${fmt(s.values.last())}", style = MaterialTheme.typography.bodySmall,
                            color = NxMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// AreaChart — single series with gradient fill
// ---------------------------------------------------------------------------

/**
 * Single-series area chart: the line is stroked in [color] and the area
 * under it is filled with a vertical gradient from [color] at 45% alpha at
 * the top fading to transparent at the baseline. Min / latest / max labels
 * are shown under the plot. Single point -> centred dot; empty -> label.
 */
@Composable
fun AreaChart(
    values: List<Float>,
    modifier: Modifier = Modifier,
    color: Color = NxCyan,
    height: Dp = 140.dp,
) {
    Column(modifier.fillMaxWidth()) {
        if (values.isEmpty()) {
            NoDataLabel()
            return@Column
        }
        val finite = values.filter { !it.isNaN() }
        val scale = ChartMath.scaleFor(values, includeZero = false)
        Canvas(Modifier.fillMaxWidth().height(height)) {
            if (values.size == 1) {
                drawCircle(color = color, radius = 5.dp.toPx(), center = Offset(size.width / 2f, size.height / 2f))
                return@Canvas
            }
            val pts = values.mapIndexed { i, v ->
                Offset(size.width * i / (values.size - 1), size.height - scale.fractionOf(v) * size.height)
            }
            val fillPath = Path().apply {
                moveTo(pts.first().x, size.height)
                pts.forEach { lineTo(it.x, it.y) }
                lineTo(pts.last().x, size.height)
                close()
            }
            drawPath(
                fillPath,
                brush = Brush.verticalGradient(listOf(color.copy(alpha = 0.45f), color.copy(alpha = 0f))),
                style = Fill,
            )
            val linePath = Path().apply {
                pts.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
            }
            drawPath(linePath, color = color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
            val last = pts.last()
            drawCircle(color = color.copy(alpha = 0.25f), radius = 8.dp.toPx(), center = last)
            drawCircle(color = color, radius = 4.dp.toPx(), center = last)
        }
        if (finite.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("min ${fmt(finite.min())}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Text("latest ${fmt(values.last())}", style = MaterialTheme.typography.bodySmall, color = color, fontWeight = FontWeight.SemiBold)
                Text("max ${fmt(finite.max())}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// BarChart — labelled bars on a nice-max axis
// ---------------------------------------------------------------------------

/**
 * Vertical bar chart. The axis tops out at [ChartMath.niceMax] of the
 * largest value, so bar heights are honest fractions of a round number.
 * Bars get rounded top corners, the value is printed above each bar inside
 * the canvas area via the label row layout below (value over label), and
 * long labels are ellipsised. All-zero data draws baseline stubs; empty
 * data draws the no-data label.
 */
@Composable
fun BarChart(
    data: List<BarDatum>,
    modifier: Modifier = Modifier,
    barColor: Color = NxCyan,
    height: Dp = 160.dp,
) {
    Column(modifier.fillMaxWidth()) {
        if (data.isEmpty()) {
            NoDataLabel()
            return@Column
        }
        val scale = ChartMath.barScale(data.map { it.value })
        Canvas(Modifier.fillMaxWidth().height(height)) {
            // Baseline + one faint gridline at the axis top.
            drawLine(NxSurfaceAlt, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx())
            drawLine(NxMuted.copy(alpha = 0.5f), Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), strokeWidth = 1.dp.toPx())
            val slot = size.width / data.size
            val barWidth = (slot * 0.55f).coerceAtMost(48.dp.toPx())
            data.forEachIndexed { i, d ->
                val frac = scale.fractionOf(maxOf(0f, d.value))
                val barHeight = (frac * (size.height - 6.dp.toPx())).coerceAtLeast(2.dp.toPx())
                val left = slot * i + (slot - barWidth) / 2f
                val top = size.height - barHeight
                drawRoundRect(
                    color = d.color ?: barColor,
                    topLeft = Offset(left, top),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            data.forEach { d ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(fmt(d.value), style = MaterialTheme.typography.bodySmall, color = d.color ?: barColor, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(d.label, style = MaterialTheme.typography.bodySmall, color = NxMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text(
            "axis max ${fmt(scale.max)}", style = MaterialTheme.typography.bodySmall, color = NxMuted,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

// ---------------------------------------------------------------------------
// DonutChart — proportional ring segments + centre label + legend
// ---------------------------------------------------------------------------

/**
 * Donut chart drawn as stroked arcs. Sweep angles come from
 * [ChartMath.donutSweeps] (they always sum to exactly 360°), segments are
 * separated by a 2° gap when there is more than one, and the centre shows
 * [centerValue] over [centerLabel]. A legend with percentages sits under
 * the ring. Empty data or a zero total draws a full muted track ring with
 * the centre label and no legend percentages.
 */
@Composable
fun DonutChart(
    segments: List<DonutSegment>,
    modifier: Modifier = Modifier,
    centerLabel: String = "Total",
    centerValue: String? = null,
    ringSize: Dp = 168.dp,
    strokeWidth: Dp = 22.dp,
) {
    // Default centre value: the (non-negative) total of all segments.
    val centerText = centerValue ?: fmt(segments.fold(0f) { acc, s -> acc + maxOf(0f, s.value) })
    val sweeps = ChartMath.donutSweeps(segments.map { it.value })
    val pcts = ChartMath.percentages(segments.map { it.value })
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(ringSize), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(ringSize)) {
                val strokePx = strokeWidth.toPx()
                val inset = strokePx / 2f + 2.dp.toPx()
                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                val topLeft = Offset(inset, inset)
                if (sweeps.isEmpty()) {
                    drawArc(
                        color = NxSurfaceAlt, startAngle = -90f, sweepAngle = 360f, useCenter = false,
                        topLeft = topLeft, size = arcSize, style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                } else {
                    val gap = if (sweeps.count { it > 0f } > 1) 2f else 0f
                    var start = -90f
                    segments.forEachIndexed { i, seg ->
                        val sweep = sweeps.getOrElse(i) { 0f }
                        if (sweep > 0f) {
                            drawArc(
                                color = seg.color, startAngle = start + gap / 2f,
                                sweepAngle = maxOf(0f, sweep - gap), useCenter = false,
                                topLeft = topLeft, size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                            )
                        }
                        start += sweep
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(centerText, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(centerLabel, style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
        if (segments.isNotEmpty() && sweeps.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                segments.forEachIndexed { i, seg ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(10.dp)) { drawCircle(color = seg.color, radius = size.minDimension / 2f) }
                        Spacer(Modifier.width(8.dp))
                        Text(seg.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${fmt(pcts.getOrElse(i) { 0f })}%", style = MaterialTheme.typography.bodyMedium, color = NxMuted)
                    }
                }
            }
        } else if (segments.isEmpty()) {
            Text("No data yet", style = MaterialTheme.typography.bodySmall, color = NxMuted, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Sparkline — compact trend line for tiles and list rows
// ---------------------------------------------------------------------------

/**
 * Compact sparkline with no axes or labels. With [fill] = true the area
 * under the line gets a soft 25% fill. Empty data draws a flat muted
 * baseline; a single point draws a centred dot; flat data draws a line
 * through the vertical middle (see the package contract).
 */
@Composable
fun Sparkline(
    values: List<Float>,
    modifier: Modifier = Modifier,
    color: Color = NxCyan,
    height: Dp = 36.dp,
    fill: Boolean = false,
) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (values.isEmpty()) {
            drawLine(
                color = NxMuted.copy(alpha = 0.4f),
                start = Offset(0f, size.height / 2f), end = Offset(size.width, size.height / 2f),
                strokeWidth = 1.5.dp.toPx(),
            )
            return@Canvas
        }
        if (values.size == 1) {
            drawCircle(color = color, radius = 3.5.dp.toPx(), center = Offset(size.width / 2f, size.height / 2f))
            return@Canvas
        }
        val scale = ChartMath.scaleFor(values, includeZero = false)
        val pts = values.mapIndexed { i, v ->
            Offset(size.width * i / (values.size - 1), size.height - scale.fractionOf(v) * size.height)
        }
        if (fill) {
            val fillPath = Path().apply {
                moveTo(pts.first().x, size.height)
                pts.forEach { lineTo(it.x, it.y) }
                lineTo(pts.last().x, size.height)
                close()
            }
            drawPath(fillPath, color = color.copy(alpha = 0.25f), style = Fill)
        }
        val path = Path().apply {
            pts.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
        }
        drawPath(path, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(color = color, radius = 3.dp.toPx(), center = pts.last())
    }
}

// ---------------------------------------------------------------------------
// HeatStrip — one cell per value, cyan -> amber -> red
// ---------------------------------------------------------------------------

/**
 * Horizontal strip of rounded cells, one per value, coloured by mapping the
 * value through [ChartMath.heatRgb]: low = NX cyan, mid = NX amber, high =
 * NX red. Bounds default to the data's own min/max (flat data renders all
 * cyan-green mid-safe: fraction 0.5 -> amber); pass [min]/[max] to pin an
 * absolute scale such as 0..100 °C. Empty data draws one muted placeholder
 * cell row. Min/max captions are shown under the strip.
 */
@Composable
fun HeatStrip(
    values: List<Float>,
    modifier: Modifier = Modifier,
    min: Float? = null,
    max: Float? = null,
    height: Dp = 16.dp,
    unit: String = "",
) {
    Column(modifier.fillMaxWidth()) {
        if (values.isEmpty()) {
            Canvas(Modifier.fillMaxWidth().height(height)) {
                drawRoundRect(
                    color = NxSurfaceAlt, topLeft = Offset.Zero, size = size,
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )
            }
            return@Column
        }
        val lo = min ?: values.filter { !it.isNaN() }.minOrNull() ?: 0f
        val hi = max ?: values.filter { !it.isNaN() }.maxOrNull() ?: 1f
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val gap = 2.dp.toPx()
            val cellWidth = (size.width - gap * (values.size - 1)) / values.size
            values.forEachIndexed { i, v ->
                val rgb = ChartMath.heatRgb(ChartMath.heatFraction(v, lo, hi))
                drawRoundRect(
                    color = Color(rgb[0], rgb[1], rgb[2]),
                    topLeft = Offset(i * (cellWidth + gap), 0f),
                    size = Size(cellWidth, size.height),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${fmt(lo)}$unit", style = MaterialTheme.typography.bodySmall, color = NxCyan)
            Text("${fmt(hi)}$unit", style = MaterialTheme.typography.bodySmall, color = NxRed)
        }
    }
}

// ---------------------------------------------------------------------------
// RingGauge — animated progress ring with sweep gradient
// ---------------------------------------------------------------------------

/**
 * Animated progress ring: [fraction] (clamped to 0..1) is animated with a
 * 700 ms tween whenever it changes, drawn over a muted track with a
 * sweep-gradient brush from [color] to [NxGreen]. The centre shows
 * [valueText] (default: the percentage) over [label]. Distinct from the
 * simpler `MetricRing` in components: this one lives with the charts, uses a
 * gradient stroke and is sized for dashboard hero use.
 */
@Composable
fun RingGauge(
    fraction: Float,
    label: String,
    modifier: Modifier = Modifier,
    valueText: String = "${(fraction.coerceIn(0f, 1f) * 100).toInt()}%",
    color: Color = NxCyan,
    ringSize: Dp = 132.dp,
    strokeWidth: Dp = 12.dp,
) {
    val animated by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f), animationSpec = tween(durationMillis = 700),
        label = "ringGauge",
    )
    Box(modifier.size(ringSize), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(ringSize)) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f + 2.dp.toPx()
            val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
            val topLeft = Offset(inset, inset)
            drawArc(
                color = NxSurfaceAlt, startAngle = -90f, sweepAngle = 360f, useCenter = false,
                topLeft = topLeft, size = arcSize, style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            if (animated > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(color, NxGreen, color), center = Offset(size.width / 2f, size.height / 2f)),
                    startAngle = -90f, sweepAngle = 360f * animated, useCenter = false,
                    topLeft = topLeft, size = arcSize, style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(valueText, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}
