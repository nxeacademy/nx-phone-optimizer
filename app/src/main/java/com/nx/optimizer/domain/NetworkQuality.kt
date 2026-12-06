package com.nx.optimizer.domain

import com.nx.optimizer.data.local.NetworkTestEntity
import kotlin.math.sqrt

/**
 * Network quality analysis over recorded latency tests (pure Kotlin).
 *
 * Everything is computed from real NetworkTestEntity rows: mean, jitter
 * (stddev of successful latencies), success rate, and a letter grade whose
 * thresholds are stated in the grade itself — a grade is a summary of the
 * recorded measurements, never a live claim about the current connection.
 */
object NetworkQuality {
    data class QualityReport(
        val attempts: Int,
        val successes: Int,
        val successRate: Double,
        val meanMs: Double,
        val jitterMs: Double,
        val bestMs: Long,
        val worstMs: Long,
        val grade: String,
        val summary: String
    )

    fun analyze(tests: List<NetworkTestEntity>): QualityReport? {
        if (tests.isEmpty()) return null
        val ok = tests.filter { it.success }
        val attempts = tests.size
        val successes = ok.size
        val rate = successes.toDouble() / attempts
        if (ok.isEmpty()) {
            return QualityReport(attempts, 0, 0.0, 0.0, 0.0, 0, 0, "F",
                "All $attempts recorded tests failed — the target was unreachable in every recorded attempt.")
        }
        val lat = ok.map { it.latencyMs.toDouble() }
        val mean = lat.average()
        val jitter = sqrt(lat.map { (it - mean) * (it - mean) }.average())
        val best = ok.minOf { it.latencyMs }
        val worst = ok.maxOf { it.latencyMs }
        val grade = gradeFor(mean, jitter, rate)
        val summary = "Grade $grade from $attempts recorded tests: mean ${mean.toInt()} ms, jitter ${jitter.toInt()} ms, " +
            "success ${(rate * 100).toInt()}%, best $best ms, worst $worst ms."
        return QualityReport(attempts, successes, rate, mean, jitter, best, worst, grade, summary)
    }

    /** Thresholds: A ≤50ms & jitter ≤10 & ≥99% success; B ≤100/≤25/≥95%; C ≤200/≤50/≥90%; D ≤400/≤100/≥75%; else F. */
    fun gradeFor(meanMs: Double, jitterMs: Double, successRate: Double): String = when {
        meanMs <= 50 && jitterMs <= 10 && successRate >= 0.99 -> "A"
        meanMs <= 100 && jitterMs <= 25 && successRate >= 0.95 -> "B"
        meanMs <= 200 && jitterMs <= 50 && successRate >= 0.90 -> "C"
        meanMs <= 400 && jitterMs <= 100 && successRate >= 0.75 -> "D"
        else -> "F"
    }

    /** Success-rate trend: recent half vs older half of the recorded tests (by time). */
    fun successTrend(tests: List<NetworkTestEntity>): String {
        if (tests.size < 4) return "Not enough recorded tests for a trend (need at least 4)."
        val sorted = tests.sortedBy { it.timestamp }
        val half = sorted.size / 2
        val older = sorted.take(half)
        val newer = sorted.drop(half)
        val oldRate = older.count { it.success }.toDouble() / older.size
        val newRate = newer.count { it.success }.toDouble() / newer.size
        return when {
            newRate - oldRate >= 0.1 -> "Improving — recent success rate ${(newRate * 100).toInt()}% vs earlier ${(oldRate * 100).toInt()}%."
            oldRate - newRate >= 0.1 -> "Degrading — recent success rate ${(newRate * 100).toInt()}% vs earlier ${(oldRate * 100).toInt()}%."
            else -> "Stable — success rate around ${(newRate * 100).toInt()}% in both halves of the recorded history."
        }
    }
}
