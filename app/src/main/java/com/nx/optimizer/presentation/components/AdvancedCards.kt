package com.nx.optimizer.presentation.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nx.optimizer.presentation.theme.NxAmber
import com.nx.optimizer.presentation.theme.NxCyan
import com.nx.optimizer.presentation.theme.NxGreen
import com.nx.optimizer.presentation.theme.NxMuted
import com.nx.optimizer.presentation.theme.NxRed
import com.nx.optimizer.presentation.theme.NxSurface
import com.nx.optimizer.presentation.theme.NxSurfaceAlt
import java.util.Locale
import kotlin.math.abs

/**
 * Advanced card / state components that sit alongside the basics in
 * `Components.kt` (NxCard, MetricRow, SectionTitle, MetricRing).
 *
 * NOTE on [GlassCard]: `Components.kt` already declares a `GlassCard` with
 * the signature `(Modifier, content)`. This file's variant is an overload
 * with a **required** [GlassCard]'s `accent` parameter, so existing calls
 * like `GlassCard { ... }` keep resolving to the original while
 * `GlassCard(accent = NxAmber) { ... }` selects this gradient-border glass
 * treatment. The two never become ambiguous because this one cannot be
 * called without an accent.
 */

// ---------------------------------------------------------------------------
// GlassCard — gradient border + translucent surface (accent overload)
// ---------------------------------------------------------------------------

/**
 * Glass treatment: a translucent [NxSurface] fill (78% alpha) over a
 * linear-gradient border that runs from [accent] through [NxGreen] to
 * transparent, clipped to a 20 dp rounded shape. Content is laid out in a
 * column with 16 dp padding, matching NxCard's rhythm.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    accent: Color,
    cornerRadius: Dp = 20.dp,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(NxSurface.copy(alpha = 0.78f))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.65f), NxGreen.copy(alpha = 0.30f), Color.Transparent),
                ),
                shape = shape,
            )
            .padding(contentPadding),
        content = content,
    )
}

// ---------------------------------------------------------------------------
// StatTile — label / value / delta-vs-previous
// ---------------------------------------------------------------------------

/**
 * Compact stat tile for grids: a muted [label], a large [value] text, and a
 * delta line computed from [currentValue] vs [previousValue].
 *
 * The delta line shows an up/down/flat arrow (▲ ▼ ▬ — text glyphs, not
 * emoji) plus the absolute change and, when [previousValue] is non-zero,
 * the percentage change. Colour semantics honour [higherIsBetter]: an
 * improvement is [NxGreen], a regression [NxRed], no change [NxMuted].
 * When [previousValue] is null (first sample) the line reads
 * "no previous sample" instead of inventing a delta.
 */
@Composable
fun StatTile(
    label: String,
    value: String,
    currentValue: Float,
    previousValue: Float?,
    modifier: Modifier = Modifier,
    unit: String = "",
    higherIsBetter: Boolean = true,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(NxSurface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = NxMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 2.dp),
        )
        StatDeltaLine(currentValue = currentValue, previousValue = previousValue, unit = unit, higherIsBetter = higherIsBetter)
    }
}

@Composable
private fun StatDeltaLine(currentValue: Float, previousValue: Float?, unit: String, higherIsBetter: Boolean) {
    if (previousValue == null) {
        Text("no previous sample", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        return
    }
    val delta = currentValue - previousValue
    val epsilon = 0.0001f
    val arrow = when {
        delta > epsilon -> "▲"
        delta < -epsilon -> "▼"
        else -> "▬"
    }
    val improved = when {
        delta > epsilon -> higherIsBetter
        delta < -epsilon -> !higherIsBetter
        else -> null
    }
    val color = when (improved) {
        true -> NxGreen
        false -> NxRed
        null -> NxMuted
    }
    val deltaText = String.format(Locale.US, "%s%s", if (delta > 0f) "+" else "", trimNumber(delta))
    val pctText = if (previousValue != 0f) {
        val pct = delta / abs(previousValue) * 100f
        " (${String.format(Locale.US, "%+.1f", pct)}%)"
    } else ""
    Text(
        "$arrow $deltaText$unit$pctText vs previous",
        style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** 42.0 -> "42", 42.50 -> "42.5", 0.25 -> "0.25" (max 2 decimals). */
private fun trimNumber(v: Float): String {
    val s = String.format(Locale.US, "%.2f", v)
    return s.trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

// ---------------------------------------------------------------------------
// SectionHeader — title + optional subtitle + optional action
// ---------------------------------------------------------------------------

/**
 * Section header with an optional right-aligned text action. Use instead of
 * the plain `SectionTitle` when a section offers a "See all" / "Manage"
 * affordance; with [onAction] null it renders exactly like a title block
 * with an optional muted [subtitle] under the title.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = NxMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel, color = NxCyan, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// EmptyState / ErrorState — honest placeholders in the app's own style
// ---------------------------------------------------------------------------

/**
 * Icon-less empty state, consistent with the app's text-driven style: a
 * muted dashed-feel marker glyph ("○" ring drawn as text), a semibold
 * [title], a muted explanatory [message], and an optional action button.
 * Use it wherever a list/chart has genuinely no data yet — never fill the
 * space with fabricated numbers.
 */
@Composable
fun EmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(NxSurface)
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("○", style = MaterialTheme.typography.headlineMedium, color = NxMuted, textAlign = TextAlign.Center)
        Text(
            title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            message, style = MaterialTheme.typography.bodySmall, color = NxMuted,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
        )
        if (actionLabel != null && onAction != null) {
            OutlinedButton(onClick = onAction, modifier = Modifier.padding(top = 12.dp)) {
                Text(actionLabel, color = NxCyan)
            }
        }
    }
}

/**
 * Error state with a retry affordance: red-accented glass-style card with
 * the failure [message] and a filled Retry button wired to [onRetry].
 * [title] defaults to a plain "Something went wrong".
 */
@Composable
fun ErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Something went wrong",
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(NxSurface)
            .border(1.dp, NxRed.copy(alpha = 0.45f), shape)
            .padding(horizontal = 20.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("!", style = MaterialTheme.typography.headlineMedium, color = NxRed, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            message, style = MaterialTheme.typography.bodySmall, color = NxMuted,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
        )
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(containerColor = NxRed, contentColor = Color.White),
            modifier = Modifier.padding(top = 14.dp),
        ) {
            Text("Retry")
        }
    }
}

// ---------------------------------------------------------------------------
// LoadingShimmer — animated placeholder blocks
// ---------------------------------------------------------------------------

/**
 * Loading placeholder: a title bar plus [rows] content bars whose alpha is
 * animated between 0.35 and 0.8 with a real [rememberInfiniteTransition]
 * (900 ms, reversing), so the shimmer genuinely pulses instead of being a
 * static grey box. Bars alternate full / 70% width like real text lines.
 * Honours [modifier]; remove it from composition as soon as data arrives.
 */
@Composable
fun LoadingShimmer(
    modifier: Modifier = Modifier,
    rows: Int = 3,
) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(animation = tween(durationMillis = 900), repeatMode = RepeatMode.Reverse),
        label = "shimmerAlpha",
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(NxSurface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ShimmerBar(alpha = alpha, widthFraction = 0.45f, height = 16.dp)
        repeat(rows.coerceAtLeast(0)) { i ->
            ShimmerBar(alpha = alpha, widthFraction = if (i % 2 == 0) 1f else 0.7f, height = 12.dp)
        }
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShimmerBar(alpha = alpha, widthFraction = 0.3f, height = 28.dp)
            ShimmerBar(alpha = alpha, widthFraction = 0.3f, height = 28.dp)
        }
    }
}

@Composable
private fun ShimmerBar(alpha: Float, widthFraction: Float, height: Dp) {
    Box(
        Modifier
            .fillMaxWidth(widthFraction)
            .height(height)
            .clip(RoundedCornerShape(6.dp))
            .background(NxSurfaceAlt.copy(alpha = alpha)),
    )
}

/** Amber-tinted inline warning strip for soft failures (data may be stale). */
@Composable
fun WarningStrip(
    message: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(NxAmber.copy(alpha = 0.12f))
            .border(1.dp, NxAmber.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("!", color = NxAmber, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text(message, style = MaterialTheme.typography.bodySmall, color = NxAmber)
    }
}
