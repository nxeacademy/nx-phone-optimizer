package com.nx.optimizer.domain

import kotlin.math.sqrt

/**
 * Benchmark consistency analysis — pure Kotlin, no Android dependencies.
 *
 * NX benchmarks are custom native measurements (integer ops/sec, float ops/sec,
 * memory throughput MB/s), so a single run says little on its own: what matters
 * for honesty is whether repeated runs AGREE. This computes, per metric series,
 * the mean, the (population) standard deviation and the coefficient of
 * variation (CV = stddev / mean, expressed as a percentage), then turns the CV
 * into a plain-language verdict. A high CV across identical runs is the classic
 * fingerprint of thermal throttling — scores falling as the device heats up.
 *
 * Population (not sample) stddev is used deliberately: the historical runs are
 * the complete set being described, not a sample drawn from a larger one.
 * Non-finite values (NaN / infinities) are ignored — they are failed runs, not
 * measurements. Fewer than 2 usable values cannot show variation, so their
 * verdict is [VERDICT_INSUFFICIENT_DATA] rather than a fake "Consistent".
 */
object BenchmarkConsistency {

    const val VERDICT_CONSISTENT = "Consistent"
    const val VERDICT_VARIABLE = "Variable"
    const val VERDICT_UNSTABLE = "Unstable — device may be thermally throttling"
    const val VERDICT_INSUFFICIENT_DATA = "Insufficient data"

    /** CV (percent) strictly below this is [VERDICT_CONSISTENT]. */
    const val CONSISTENT_BELOW_CV_PERCENT = 10.0

    /** CV (percent) strictly below this is [VERDICT_VARIABLE]; at or above it, [VERDICT_UNSTABLE]. */
    const val VARIABLE_BELOW_CV_PERCENT = 20.0

    /** One historical benchmark run — mirrors the measured fields of a stored benchmark result. */
    data class BenchmarkRun(val intOps: Double, val floatOps: Double, val memMBps: Double)

    /** Statistics for one metric series. [coefficientOfVariationPercent] is stddev/mean × 100. */
    data class SeriesStats(
        val count: Int,
        val mean: Double,
        val stddev: Double,
        val coefficientOfVariationPercent: Double,
        val verdict: String
    )

    /** Per-metric statistics plus the overall verdict (the worst series decides). */
    data class ConsistencyReport(
        val intOps: SeriesStats,
        val floatOps: SeriesStats,
        val memMBps: SeriesStats,
        val overallVerdict: String
    ) {
        /** Highest CV across the three series — the number the overall verdict is based on. */
        val worstCoefficientOfVariationPercent: Double
            get() = maxOf(
                intOps.coefficientOfVariationPercent,
                floatOps.coefficientOfVariationPercent,
                memMBps.coefficientOfVariationPercent
            )
    }

    /** Verdict for a coefficient of variation expressed as a percentage. */
    fun verdictFor(cvPercent: Double): String = when {
        cvPercent.isNaN() -> VERDICT_INSUFFICIENT_DATA
        cvPercent < CONSISTENT_BELOW_CV_PERCENT -> VERDICT_CONSISTENT
        cvPercent < VARIABLE_BELOW_CV_PERCENT -> VERDICT_VARIABLE
        else -> VERDICT_UNSTABLE
    }

    /** Mean / population stddev / CV% / verdict for one series of measurements. */
    fun stats(values: List<Double>): SeriesStats {
        val usable = values.filter { it.isFinite() }
        if (usable.isEmpty()) return SeriesStats(0, 0.0, 0.0, Double.NaN, VERDICT_INSUFFICIENT_DATA)

        val mean = usable.sum() / usable.size
        val variance = usable.sumOf { val d = it - mean; d * d } / usable.size
        val stddev = sqrt(variance)
        if (usable.size < 2) return SeriesStats(usable.size, mean, stddev, Double.NaN, VERDICT_INSUFFICIENT_DATA)

        val cvPercent = when {
            mean == 0.0 -> if (stddev == 0.0) 0.0 else Double.POSITIVE_INFINITY
            else -> stddev / kotlin.math.abs(mean) * 100.0
        }
        return SeriesStats(usable.size, mean, stddev, cvPercent, verdictFor(cvPercent))
    }

    /** Consistency across a history of benchmark runs. */
    fun analyze(runs: List<BenchmarkRun>): ConsistencyReport = analyze(
        intOps = runs.map { it.intOps },
        floatOps = runs.map { it.floatOps },
        memMBps = runs.map { it.memMBps }
    )

    /** Consistency across three parallel historical series (int ops, float ops, memory MB/s). */
    fun analyze(intOps: List<Double>, floatOps: List<Double>, memMBps: List<Double>): ConsistencyReport {
        val intStats = stats(intOps)
        val floatStats = stats(floatOps)
        val memStats = stats(memMBps)
        val overall = when {
            intStats.count < 2 && floatStats.count < 2 && memStats.count < 2 -> VERDICT_INSUFFICIENT_DATA
            else -> verdictFor(
                maxOf(
                    intStats.coefficientOfVariationPercent.takeUnless { it.isNaN() } ?: 0.0,
                    floatStats.coefficientOfVariationPercent.takeUnless { it.isNaN() } ?: 0.0,
                    memStats.coefficientOfVariationPercent.takeUnless { it.isNaN() } ?: 0.0
                )
            )
        }
        return ConsistencyReport(intStats, floatStats, memStats, overall)
    }
}
