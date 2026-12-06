package com.nx.optimizer.domain

import kotlin.math.sqrt

/**
 * Generic least-squares forecaster for a (timestamp, value) series
 * (pure Kotlin). StorageForecaster is storage-specific; this one serves
 * any metric — e.g. battery temperature trend when the native engine is
 * unavailable, or RAM creep over a session.
 *
 * Honesty contract mirrors StorageForecaster: weak fits (R² below the
 * caller's floor), flat slopes and insufficient data return nulls, never
 * invented predictions.
 */
object SeriesForecaster {
    data class Fit(
        val slopePerHour: Double,
        val intercept: Double,
        val rSquared: Double,
        val residualStdDev: Double,
        val sampleCount: Int
    )

    fun fit(samples: List<Pair<Long, Double>>): Fit? {
        if (samples.size < 3) return null
        val sorted = samples.sortedBy { it.first }
        val t0 = sorted.first().first
        val xs = sorted.map { (it.first - t0) / 3_600_000.0 } // hours since first sample
        val ys = sorted.map { it.second }
        if (xs.last() <= 0.0) return null
        val n = xs.size
        val meanX = xs.average()
        val meanY = ys.average()
        var sxy = 0.0
        var sxx = 0.0
        for (i in 0 until n) {
            sxy += (xs[i] - meanX) * (ys[i] - meanY)
            sxx += (xs[i] - meanX) * (xs[i] - meanX)
        }
        if (sxx <= 0.0) return null
        val slope = sxy / sxx
        val intercept = meanY - slope * meanX
        var ssRes = 0.0
        var ssTot = 0.0
        for (i in 0 until n) {
            val predicted = intercept + slope * xs[i]
            ssRes += (ys[i] - predicted) * (ys[i] - predicted)
            ssTot += (ys[i] - meanY) * (ys[i] - meanY)
        }
        val r2 = if (ssTot > 0) 1.0 - ssRes / ssTot else 0.0
        return Fit(slope, intercept, r2, sqrt(ssRes / n), n)
    }

    /** Hours from the LAST sample until the fitted line crosses [limit]; null when it never rises to it. */
    fun hoursUntilLimit(samples: List<Pair<Long, Double>>, limit: Double, minRSquared: Double = 0.5): Double? {
        val fit = fit(samples) ?: return null
        if (fit.rSquared < minRSquared || fit.slopePerHour <= 0) return null
        val sorted = samples.sortedBy { it.first }
        val last = sorted.last()
        val currentFitted = fit.intercept + fit.slopePerHour * ((last.first - sorted.first().first) / 3_600_000.0)
        val remaining = limit - maxOf(currentFitted, last.second)
        if (remaining <= 0) return 0.0
        return remaining / fit.slopePerHour
    }

    /** Value the fitted line predicts [hoursAhead] after the last sample. */
    fun predict(samples: List<Pair<Long, Double>>, hoursAhead: Double): Double? {
        val fit = fit(samples) ?: return null
        val sorted = samples.sortedBy { it.first }
        val lastX = (sorted.last().first - sorted.first().first) / 3_600_000.0
        return fit.intercept + fit.slopePerHour * (lastX + hoursAhead)
    }
}
