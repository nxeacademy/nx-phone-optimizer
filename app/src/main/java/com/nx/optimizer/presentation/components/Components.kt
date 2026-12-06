package com.nx.optimizer.presentation.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nx.optimizer.presentation.theme.NxCyan
import com.nx.optimizer.presentation.theme.NxGreen
import com.nx.optimizer.presentation.theme.NxMuted

@Composable
fun NxCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        content = { Column(Modifier.padding(16.dp), content = content) })
}

@Composable
fun MetricRing(label: String, valueText: String, fraction: Float, color: Color = NxCyan, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(targetValue = fraction.coerceIn(0f, 1f), label = "ring")
    Box(modifier = modifier.size(120.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 10.dp.toPx()
            drawArc(color = color.copy(alpha = 0.15f), startAngle = -90f, sweepAngle = 360f, useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round), size = Size(size.width, size.height))
            drawArc(color = color, startAngle = -90f, sweepAngle = 360f * animated, useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(valueText, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

@Composable
fun MetricRow(label: String, value: String, color: Color = NxGreen) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = NxMuted, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = color, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
fun PhaseNote(phase: String, text: String) {
    NxCard { Text("Status — $phase", color = NxCyan, fontWeight = FontWeight.SemiBold); Text(text, style = MaterialTheme.typography.bodySmall, color = NxMuted) }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // Glass/neon treatment beyond the reference screenshots: gradient border + layered glow.
    Card(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
        border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.ui.graphics.Brush.linearGradient(listOf(NxCyan.copy(alpha = 0.55f), NxGreen.copy(alpha = 0.25f), Color.Transparent))),
        content = { Column(Modifier.padding(16.dp), content = content) })
}

/** Real-data line chart: plots the supplied series (e.g. recorded health/RAM history from Room). No data -> honest empty state. */
@Composable
fun NxLineChart(title: String, series: List<Float>, color: Color = NxCyan, modifier: Modifier = Modifier) {
    NxCard(modifier) {
        Text(title, fontWeight = FontWeight.SemiBold)
        if (series.size < 2) {
            Text("Not enough recorded data yet — charts fill in as the dashboard records real snapshots.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } else {
            val min = series.min(); val max = series.max(); val range = maxOf(1f, max - min)
            Canvas(Modifier.fillMaxWidth().height(90.dp).padding(top = 8.dp)) {
                val stepX = size.width / (series.size - 1)
                val path = androidx.compose.ui.graphics.Path()
                series.forEachIndexed { i, v ->
                    val x = stepX * i; val y = size.height - ((v - min) / range) * size.height
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color = color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
                drawPath(path, color = color.copy(alpha = 0.18f), style = androidx.compose.ui.graphics.drawscope.Fill)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("min ${min.toInt()}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Text("latest ${series.last().toInt()}", style = MaterialTheme.typography.bodySmall, color = color)
                Text("max ${max.toInt()}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
    }
}
