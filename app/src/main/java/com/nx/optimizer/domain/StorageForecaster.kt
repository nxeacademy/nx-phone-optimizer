package com.nx.optimizer.domain

import kotlin.math.sqrt

/**
 * Forecasts when device storage will fill up, from historical
 * (timestamp, usedBytes) samples such as the storage figures recorded with
 * each DeviceMetricEntity row.
 *
 * Method: ordinary least-squares linear regression of usedBytes against
 * time. The slope is the average growth rate; the predicted full date is
 * where the fitted line crosses total capacity. Confidence is reported as
 * the regression's R² so the UI can show "estimate" honestly instead of
 * presenting a noisy fit as fact.
 *
 * Honesty rules — [forecast] returns null instead of a made-up date when:
 *  - fewer than [MIN_SAMPLES] samples are supplied,
 *  - all samples share (nearly) the same timestamp (no time span to fit),
 *  - the fitted growth rate is zero or negative (storage is not filling),
 *  - the fit is so poor (R² below [MIN_R_SQUARED]) that a date would mislead.
 *
 * Pure Kotlin, no Android imports: fully unit-testable on the JVM.
 */
object StorageForecaster {

    /** Minimum samples needed before any forecast is attempted. */
    const val MIN_SAMPLES = 3

    /** Fits below this R² are reported as "no reliable forecast". */
    const val MIN_R_SQUARED = 0.5

    /** One historical storage observation. */
    data class StorageSample(val timestampMs: Long, val usedBytes: Long)

    /** A successful forecast. All figures come from the fitted line. */
    data class Forecast(
        /** Average growth in bytes per day (fitted slope). Always > 0 here. */
        val growthBytesPerDay: Double,
        /** Epoch millis at which the fitted line reaches [totalBytes]. */
        val predictedFullAtMs: Long,
        /** Whole days from the newest sample until [predictedFullAtMs] (0 if already past). */
        val daysUntilFull: Long,
        /** R² of the fit, 0.0..1.0 — how well a straight line explains the data. */
        val rSquared: Double,
        /** Number of samples the fit used. */
        val sampleCount: Int,
        /** Fitted used-bytes at the newest sample's timestamp. */
        val fittedUsedBytesNow: Double,
    )

    private const val MS_PER_DAY = 86_400_000.0

    /**
     * Fits usedBytes ~ time over [samples] and predicts when usage reaches
     * [totalBytes]. Samples may arrive in any order; duplicates by timestamp
     * are kept (they simply weight that instant more). Returns null per the
     * honesty rules in the class docs, and also when the device is already
     * at/over capacity in the fitted line (caller can show "storage full"
     * from the raw figures instead).
     */
    fun forecast(samples: List<StorageSample>, totalBytes: Long): Forecast? {
        if (totalBytes <= 0) return null
        if (samples.size < MIN_SAMPLES) return null
        val sorted = samples.sortedBy { it.timestampMs }

        // Work in days relative to the first sample to keep numbers small
        // and the regression numerically stable.
        val t0 = sorted.first().timestampMs
        val xs = DoubleArray(sorted.size) { (sorted[it].timestampMs - t0) / MS_PER_DAY }
        val ys = DoubleArray(sorted.size) { sorted[it].usedBytes.toDouble() }

        val spanDays = xs.last() - xs.first()
        if (spanDays <= 0.0) return null // all samples at the same instant

        val fit = linearFit(xs, ys) ?: return null
        if (fit.slopePerDay <= 0.0) return null // flat or shrinking usage
        if (fit.rSquared < MIN_R_SQUARED) return null // too noisy to date

        val daysToFull = (totalBytes - fit.intercept) / fit.slopePerDay
        if (daysToFull <= 0.0) return null // fitted line already past capacity
        val fullAtMs = t0 + (daysToFull * MS_PER_DAY).toLong()
        val lastTs = sorted.last().timestampMs
        val daysFromLast = ((fullAtMs - lastTs) / MS_PER_DAY).toLong().coerceAtLeast(0)
        val fittedNow = fit.intercept + fit.slopePerDay * xs.last()

        return Forecast(
            growthBytesPerDay = fit.slopePerDay,
            predictedFullAtMs = fullAtMs,
            daysUntilFull = daysFromLast,
            rSquared = fit.rSquared,
            sampleCount = sorted.size,
            fittedUsedBytesNow = fittedNow,
        )
    }

    /**
     * Just the fitted growth rate (bytes/day), or null when the data cannot
     * support one (too few samples, no time span, degenerate fit). Unlike
     * [forecast] this does not require a positive slope or a good R² — a
     * negative result legitimately means "usage is shrinking".
     */
    fun growthRateBytesPerDay(samples: List<StorageSample>): Double? {
        if (samples.size < MIN_SAMPLES) return null
        val sorted = samples.sortedBy { it.timestampMs }
        val t0 = sorted.first().timestampMs
        val xs = DoubleArray(sorted.size) { (sorted[it].timestampMs - t0) / MS_PER_DAY }
        if (xs.last() - xs.first() <= 0.0) return null
        val ys = DoubleArray(sorted.size) { sorted[it].usedBytes.toDouble() }
        return linearFit(xs, ys)?.slopePerDay
    }

    /** Internal regression result. */
    internal data class LinearFit(val slopePerDay: Double, val intercept: Double, val rSquared: Double)

    /**
     * Ordinary least squares for y = intercept + slope·x, plus R².
     * Returns null when the x-variance is zero (vertical/degenerate input).
     */
    internal fun linearFit(xs: DoubleArray, ys: DoubleArray): LinearFit? {
        require(xs.size == ys.size && xs.isNotEmpty()) { "xs/ys must be non-empty and equal length" }
        val n = xs.size
        val meanX = xs.sum() / n
        val meanY = ys.sum() / n
        var sxx = 0.0
        var sxy = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - meanX
            sxx += dx * dx
            sxy += dx * (ys[i] - meanY)
        }
        if (sxx == 0.0) return null
        val slope = sxy / sxx
        val intercept = meanY - slope * meanX

        // R² = 1 − SS_res / SS_tot. A perfectly flat y (SS_tot = 0) has no
        // variance to explain; treat the fit as worthless unless the line
        // also reproduces it exactly.
        var ssRes = 0.0
        var ssTot = 0.0
        for (i in 0 until n) {
            val predicted = intercept + slope * xs[i]
            val res = ys[i] - predicted
            ssRes += res * res
            val dev = ys[i] - meanY
            ssTot += dev * dev
        }
        val rSquared = when {
            ssTot == 0.0 -> if (ssRes == 0.0) 1.0 else 0.0
            else -> (1.0 - ssRes / ssTot).coerceIn(0.0, 1.0)
        }
        return LinearFit(slope, intercept, rSquared)
    }

    /**
     * Standard deviation of the residuals around the fitted line — a simple
     * noise gauge in bytes. Null under the same degenerate conditions as
     * [growthRateBytesPerDay].
     */
    fun residualStdDevBytes(samples: List<StorageSample>): Double? {
        if (samples.size < MIN_SAMPLES) return null
        val sorted = samples.sortedBy { it.timestampMs }
        val t0 = sorted.first().timestampMs
        val xs = DoubleArray(sorted.size) { (sorted[it].timestampMs - t0) / MS_PER_DAY }
        if (xs.last() - xs.first() <= 0.0) return null
        val ys = DoubleArray(sorted.size) { sorted[it].usedBytes.toDouble() }
        val fit = linearFit(xs, ys) ?: return null
        var sumSq = 0.0
        for (i in xs.indices) {
            val res = ys[i] - (fit.intercept + fit.slopePerDay * xs[i])
            sumSq += res * res
        }
        return sqrt(sumSq / xs.size)
    }
}
