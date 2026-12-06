package com.nx.optimizer.presentation.charts

import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Pure scaling / normalisation helpers for the NX charts.
 *
 * This file deliberately has **no** Compose or Android imports: every function
 * is a plain JVM function over [Float]/[List] so the whole object is unit
 * tested directly with JUnit (see `ChartMathTest`).
 *
 * Conventions used by every chart in this package:
 *  - NaN inputs are treated as "no value": they never widen a scale and a NaN
 *    point normalises to the vertical middle (0.5f) instead of poisoning a
 *    whole path.
 *  - A flat series (min == max) normalises to 0.5f everywhere, so a flat line
 *    is drawn through the middle of the plot instead of dividing by zero.
 *  - Empty input produces empty output (or the documented neutral scale),
 *    never an exception.
 */
object ChartMath {

    /** A value range with a guaranteed non-zero span. */
    data class Scale(val min: Float, val max: Float) {
        /** Always > 0 for scales built by [scaleFor]/[minMaxScale]. */
        val range: Float get() = max - min

        /** Fraction of [value] inside this scale, clamped to 0f..1f. */
        fun fractionOf(value: Float): Float = fraction(value, min, max)
    }

    /** Neutral scale used when there is no data at all: 0f..1f. */
    val EMPTY_SCALE = Scale(0f, 1f)

    // ------------------------------------------------------------------
    // Nice axis bounds
    // ------------------------------------------------------------------

    /**
     * Smallest "nice" number >= [value] from the 1 / 2 / 2.5 / 5 / 10 ladder
     * scaled by a power of ten — the classic axis maximum.
     *
     * Examples (hand-verified in the tests):
     * niceMax(0) = 1, niceMax(3) = 5, niceMax(7) = 10, niceMax(23) = 25,
     * niceMax(100) = 100, niceMax(101) = 200, niceMax(0.4) = 0.5.
     *
     * Non-positive and NaN inputs return 1f so an all-zero bar chart still
     * gets a usable axis.
     */
    fun niceMax(value: Float): Float {
        if (value.isNaN() || value <= 0f) return 1f
        val magnitude = 10.0.pow(floor(log10(value.toDouble()))).toFloat()
        val normalised = value / magnitude // in [1, 10)
        val nice = when {
            normalised <= 1f -> 1f
            normalised <= 2f -> 2f
            normalised <= 2.5f -> 2.5f
            normalised <= 5f -> 5f
            else -> 10f
        }
        return nice * magnitude
    }

    /**
     * Largest "nice" number <= [value] on the same ladder (axis minimum for
     * positive data). niceFloor(7) = 5, niceFloor(23) = 20, niceFloor(3) = 2.5.
     * Non-positive and NaN inputs return 0f.
     */
    fun niceFloor(value: Float): Float {
        if (value.isNaN() || value <= 0f) return 0f
        val magnitude = 10.0.pow(floor(log10(value.toDouble()))).toFloat()
        val normalised = value / magnitude // in [1, 10)
        val nice = when {
            normalised >= 5f -> 5f
            normalised >= 2.5f -> 2.5f
            normalised >= 2f -> 2f
            else -> 1f
        }
        return nice * magnitude
    }

    // ------------------------------------------------------------------
    // Scales
    // ------------------------------------------------------------------

    /**
     * Scale covering every finite value in [values].
     *
     * @param includeZero when true the scale always contains 0 (bar charts,
     *   heat strips); when false it hugs the data (line charts) but is padded
     *   by 5% of the span on each side so the extreme points do not sit
     *   exactly on the plot edge.
     *
     * Empty / all-NaN input returns [EMPTY_SCALE]. A single distinct value
     * (flat data) is expanded symmetrically by max(1, 10% of the value) so
     * [Scale.range] is never zero.
     */
    fun scaleFor(values: List<Float>, includeZero: Boolean = false): Scale {
        val finite = values.filter { !it.isNaN() }
        if (finite.isEmpty()) return EMPTY_SCALE
        var lo = finite.min()
        var hi = finite.max()
        if (includeZero) {
            lo = minOf(lo, 0f)
            hi = maxOf(hi, 0f)
        }
        if (lo == hi) {
            val pad = maxOf(1f, kotlin.math.abs(lo) * 0.1f)
            return Scale(lo - pad, hi + pad)
        }
        if (!includeZero) {
            val pad = (hi - lo) * 0.05f
            lo -= pad
            hi += pad
        }
        return Scale(lo, hi)
    }

    /** Scale whose max is rounded up with [niceMax] and whose min is 0. */
    fun barScale(values: List<Float>): Scale {
        val finite = values.filter { !it.isNaN() }
        if (finite.isEmpty()) return EMPTY_SCALE
        return Scale(0f, niceMax(maxOf(0f, finite.max())))
    }

    // ------------------------------------------------------------------
    // Normalisation
    // ------------------------------------------------------------------

    /** Clamp [value] to a 0f..1f fraction of [[min], [max]]. */
    fun fraction(value: Float, min: Float, max: Float): Float {
        if (value.isNaN()) return 0.5f
        val range = max - min
        if (range <= 0f) return 0.5f
        return ((value - min) / range).coerceIn(0f, 1f)
    }

    /**
     * Map every value to 0f..1f against the explicit bounds [min]/[max].
     * Values outside the bounds are clamped; a degenerate range (max <= min)
     * maps everything to 0.5f.
     */
    fun normalize(values: List<Float>, min: Float, max: Float): List<Float> =
        values.map { fraction(it, min, max) }

    /**
     * Map every value to 0f..1f against the data's own min/max.
     * Empty input -> empty output; flat input -> all 0.5f.
     */
    fun normalize(values: List<Float>): List<Float> {
        if (values.isEmpty()) return emptyList()
        val finite = values.filter { !it.isNaN() }
        if (finite.isEmpty()) return values.map { 0.5f }
        val lo = finite.min()
        val hi = finite.max()
        if (lo == hi) return values.map { 0.5f }
        return values.map { fraction(it, lo, hi) }
    }

    /** [count] evenly spaced axis values from [Scale.min] to [Scale.max]. */
    fun gridValues(scale: Scale, count: Int): List<Float> {
        if (count <= 0) return emptyList()
        if (count == 1) return listOf(scale.min)
        return (0 until count).map { i -> scale.min + scale.range * i / (count - 1) }
    }

    // ------------------------------------------------------------------
    // Aggregation
    // ------------------------------------------------------------------

    /**
     * Reduce [values] to at most [buckets] points by averaging consecutive
     * groups. Point `i` belongs to bucket `floor(i * buckets / size)`, so the
     * first bucket may hold one extra point when the division is uneven:
     * bucketAverage([1,2,3,4,5], 2) = [2.0, 4.5] (buckets {1,2,3} and {4,5}).
     *
     * buckets <= 0 or empty input -> empty list; buckets >= size -> a copy of
     * the input (nothing to aggregate).
     */
    fun bucketAverage(values: List<Float>, buckets: Int): List<Float> {
        if (values.isEmpty() || buckets <= 0) return emptyList()
        if (buckets >= values.size) return values.toList()
        val sums = FloatArray(buckets)
        val counts = IntArray(buckets)
        values.forEachIndexed { i, v ->
            val b = (i * buckets) / values.size
            if (!v.isNaN()) {
                sums[b] += v
                counts[b] += 1
            }
        }
        return (0 until buckets).map { b -> if (counts[b] == 0) 0f else sums[b] / counts[b] }
    }

    /**
     * Centred-ish moving average with a trailing window of [window] points:
     * output[i] is the mean of values[max(0, i-window+1)..i], so the output
     * has the same length as the input and the first points average whatever
     * history exists. window <= 1 returns a copy of the input.
     * movingAverage([1,2,3,4], 2) = [1.0, 1.5, 2.5, 3.5].
     */
    fun movingAverage(values: List<Float>, window: Int): List<Float> {
        if (values.isEmpty() || window <= 1) return values.toList()
        val out = ArrayList<Float>(values.size)
        var running = 0f
        for (i in values.indices) {
            running += if (values[i].isNaN()) 0f else values[i]
            if (i >= window) running -= if (values[i - window].isNaN()) 0f else values[i - window]
            val n = minOf(i + 1, window)
            out.add(running / n)
        }
        return out
    }

    /**
     * Percentage change from [previous] to [current]:
     * deltaPercent(50, 75) = +50, deltaPercent(200, 150) = -25.
     * A zero previous value cannot produce a meaningful percentage, so it
     * returns 0 when current is also 0 and +100 / -100 by sign otherwise.
     */
    fun deltaPercent(previous: Float, current: Float): Float {
        if (previous.isNaN() || current.isNaN()) return 0f
        if (previous == 0f) {
            return when {
                current == 0f -> 0f
                current > 0f -> 100f
                else -> -100f
            }
        }
        return (current - previous) / kotlin.math.abs(previous) * 100f
    }

    /** Absolute change, NaN-safe (any NaN operand -> 0). */
    fun delta(previous: Float, current: Float): Float =
        if (previous.isNaN() || current.isNaN()) 0f else current - previous

    // ------------------------------------------------------------------
    // Donut geometry
    // ------------------------------------------------------------------

    /**
     * Sweep angles (degrees) for donut segments, proportional to each value.
     * Negative values count as 0. The result always sums to exactly 360 when
     * the total is positive (the last non-zero segment absorbs the rounding
     * remainder). Empty input or a zero total returns an empty list — the
     * chart then draws a full muted track ring instead.
     *
     * donutSweeps([1, 1, 2]) = [90, 90, 180]; donutSweeps([50, 50]) = [180, 180].
     */
    fun donutSweeps(values: List<Float>): List<Float> {
        if (values.isEmpty()) return emptyList()
        val cleaned = values.map { if (it.isNaN() || it < 0f) 0f else it }
        val total = cleaned.sum()
        if (total <= 0f) return emptyList()
        val sweeps = cleaned.map { it / total * 360f }.toMutableList()
        // Absorb float rounding into the last non-zero segment so arcs tile
        // the full circle with no gap or overlap.
        val drift = 360f - sweeps.sum()
        val lastNonZero = sweeps.indexOfLast { it > 0f }
        if (lastNonZero >= 0 && drift != 0f) sweeps[lastNonZero] += drift
        return sweeps
    }

    /** Percentage (0..100) of each value in the total; zero total -> all 0. */
    fun percentages(values: List<Float>): List<Float> {
        if (values.isEmpty()) return emptyList()
        val cleaned = values.map { if (it.isNaN() || it < 0f) 0f else it }
        val total = cleaned.sum()
        if (total <= 0f) return cleaned.map { 0f }
        return cleaned.map { it / total * 100f }
    }

    // ------------------------------------------------------------------
    // Heat colour mapping (cyan -> amber -> red)
    // ------------------------------------------------------------------

    /**
     * RGB triple (each channel 0f..1f) for heat fraction [t] (clamped):
     * t = 0 -> NX cyan (0x32, 0xD8, 0xFF), t = 0.5 -> NX amber
     * (0xFF, 0xB8, 0x4D), t = 1 -> NX red (0xFF, 0x55, 0x70).
     * Kept as plain floats so the interpolation is JVM-testable; the Compose
     * layer converts the triple to a Color.
     * heatRgb(0.25) = (0.598, 0.784, 0.651) — halfway cyan->amber.
     */
    fun heatRgb(t: Float): FloatArray {
        val x = if (t.isNaN()) 0f else t.coerceIn(0f, 1f)
        val cyan = floatArrayOf(0x32 / 255f, 0xD8 / 255f, 0xFF / 255f)
        val amber = floatArrayOf(0xFF / 255f, 0xB8 / 255f, 0x4D / 255f)
        val red = floatArrayOf(0xFF / 255f, 0x55 / 255f, 0x70 / 255f)
        val (from, to, local) = if (x <= 0.5f) Triple(cyan, amber, x * 2f) else Triple(amber, red, (x - 0.5f) * 2f)
        return FloatArray(3) { i -> from[i] + (to[i] - from[i]) * local }
    }

    /** Heat fraction of [value] inside [[min], [max]] — see [fraction]. */
    fun heatFraction(value: Float, min: Float, max: Float): Float = fraction(value, min, max)

    // ------------------------------------------------------------------
    // Downsampling for dense series
    // ------------------------------------------------------------------

    /**
     * Reduce a long series to at most [maxPoints] points for drawing: returns
     * the input unchanged when it already fits, otherwise [bucketAverage].
     * Keeps the very last point exact (charts highlight the latest value, and
     * an averaged last bucket would misreport it).
     */
    fun downsample(values: List<Float>, maxPoints: Int): List<Float> {
        if (maxPoints <= 0) return emptyList()
        if (values.size <= maxPoints) return values.toList()
        val averaged = bucketAverage(values, maxPoints).toMutableList()
        if (averaged.isNotEmpty()) averaged[averaged.lastIndex] = values.last()
        return averaged
    }
}
