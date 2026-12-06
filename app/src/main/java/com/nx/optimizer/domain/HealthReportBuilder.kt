package com.nx.optimizer.domain

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds the full structured device-health report: health trend, battery,
 * thermal, storage (with fill-up forecast), benchmarks and gaming.
 *
 * [ReportExporter] already renders the security/overview report; this
 * builder covers the sections it does not have, and deliberately reuses
 * [ReportExporter.formatBytes] for byte formatting instead of duplicating
 * it. [toReportSummary] also maps the shared fields into a
 * [ReportExporter.ReportSummary] so a caller can produce both reports from
 * one input bundle without re-entering data.
 *
 * Every input is a plain data class defined here and every measured value
 * is nullable: sections with no data print "n/a" lines rather than
 * fabricated numbers, matching ReportExporter's honesty convention.
 *
 * Pure Kotlin + java.text only — no Android imports, JVM-testable.
 */
object HealthReportBuilder {

    /** One point of the device-health trend (e.g. one DeviceMetricEntity row). */
    data class HealthPoint(
        val timestampMs: Long,
        val healthScore: Int,
        val cpuPct: Double,
        val ramUsedPct: Double,
        val storageUsedPct: Double,
    )

    /** Battery snapshot + trend inputs. */
    data class BatterySection(
        val levelPercent: Int? = null,
        val healthLabel: String? = null,
        val temperatureC: Double? = null,
        val charging: Boolean? = null,
        /** Average drain in percent per hour over the observed window, if computed. */
        val drainPctPerHour: Double? = null,
        /** Estimated remaining time at current level/drain, if computed. */
        val estimatedMinutesRemaining: Int? = null,
    )

    /** Thermal inputs. Status codes follow android.os.health / ThermalStatusListener conventions. */
    data class ThermalSection(
        val currentStatus: Int? = null,
        val currentStatusLabel: String? = null,
        val peakTempC: Double? = null,
        /** Number of samples at status >= SEVERE (3) in the observed window. */
        val throttlingSamples: Int = 0,
        val totalSamples: Int = 0,
    )

    /** Storage inputs; [forecast] comes from [StorageForecaster]. */
    data class StorageSection(
        val totalBytes: Long? = null,
        val freeBytes: Long? = null,
        val largeFileCount: Int = 0,
        val duplicateGroupCount: Int = 0,
        val duplicateWastedBytes: Long = 0,
        val forecast: StorageForecaster.Forecast? = null,
    )

    /** One benchmark run (mirrors BenchmarkEntity's measured fields). */
    data class BenchmarkRun(
        val timestampMs: Long,
        val intOpsPerSec: Double,
        val floatOpsPerSec: Double,
        val memMBps: Double,
        val tempRiseC: Double,
    )

    /** Everything the report can contain. All sections optional. */
    data class HealthReportInput(
        val generatedAtMillis: Long = System.currentTimeMillis(),
        val deviceLabel: String? = null,
        val healthTrend: List<HealthPoint> = emptyList(),
        val battery: BatterySection = BatterySection(),
        val thermal: ThermalSection = ThermalSection(),
        val storage: StorageSection = StorageSection(),
        val benchmarks: List<BenchmarkRun> = emptyList(),
        /** Gaming statistics from [SessionAnalytics.analyze]; null = no data collected. */
        val gaming: SessionAnalytics.SessionStats? = null,
    )

    /** Renders the full multi-section report as plain text. */
    fun build(input: HealthReportInput): String {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("NX Phone Optimizer — Device Health Report")
        sb.appendLine("Generated: ${dateFmt.format(Date(input.generatedAtMillis))}")
        input.deviceLabel?.let { sb.appendLine("Device: $it") }
        sb.appendLine("==================================================")
        sb.appendLine()
        appendHealthTrend(sb, input.healthTrend)
        appendBattery(sb, input.battery)
        appendThermal(sb, input.thermal)
        appendStorage(sb, input.storage)
        appendBenchmarks(sb, input.benchmarks, dateFmt)
        appendGaming(sb, input.gaming)
        sb.appendLine("— End of report —")
        return sb.toString()
    }

    /**
     * Maps the fields that [ReportExporter] understands into its summary
     * type, so the security/overview report and this health report can be
     * generated from a single data collection pass.
     */
    fun toReportSummary(
        input: HealthReportInput,
        appsChecked: Int = 0,
        riskyApps: List<String> = emptyList(),
        warnings: List<String> = emptyList(),
    ): ReportExporter.ReportSummary = ReportExporter.ReportSummary(
        generatedAtMillis = input.generatedAtMillis,
        appsChecked = appsChecked,
        riskyApps = riskyApps,
        warnings = warnings,
        batteryLevelPercent = input.battery.levelPercent,
        batteryTempC = input.battery.temperatureC,
        batteryHealth = input.battery.healthLabel,
        storageTotalBytes = input.storage.totalBytes,
        storageFreeBytes = input.storage.freeBytes,
        largeFileCount = input.storage.largeFileCount,
        duplicateGroupCount = input.storage.duplicateGroupCount,
        duplicateWastedBytes = input.storage.duplicateWastedBytes,
        healthScore = input.healthTrend.maxByOrNull { it.timestampMs }?.healthScore,
    )

    // ------------------------------------------------------------------
    // Sections
    // ------------------------------------------------------------------

    private fun appendHealthTrend(sb: StringBuilder, trend: List<HealthPoint>) {
        sb.appendLine("DEVICE HEALTH TREND")
        if (trend.isEmpty()) {
            sb.appendLine("  No health samples recorded.")
            sb.appendLine()
            return
        }
        val sorted = trend.sortedBy { it.timestampMs }
        val latest = sorted.last()
        val scores = sorted.map { it.healthScore }
        sb.appendLine("  Samples: ${sorted.size}")
        sb.appendLine("  Latest score: ${latest.healthScore} / 100")
        sb.appendLine("  Average score: ${fmt1(scores.average())}")
        sb.appendLine("  Best / worst score: ${scores.max()} / ${scores.min()}")
        val delta = latest.healthScore - sorted.first().healthScore
        val direction = when {
            delta > 2 -> "improving"
            delta < -2 -> "declining"
            else -> "stable"
        }
        sb.appendLine("  Trend: $direction (${if (delta >= 0) "+" else ""}$delta over the window)")
        sb.appendLine("  Latest CPU: ${fmt1(latest.cpuPct)}%  RAM used: ${fmt1(latest.ramUsedPct)}%  Storage used: ${fmt1(latest.storageUsedPct)}%")
        sb.appendLine()
    }

    private fun appendBattery(sb: StringBuilder, b: BatterySection) {
        sb.appendLine("BATTERY")
        sb.appendLine("  Level: ${b.levelPercent?.let { "$it%" } ?: "n/a"}")
        sb.appendLine("  Health: ${b.healthLabel ?: "n/a"}")
        sb.appendLine("  Temperature: ${b.temperatureC?.let { "${fmt1(it)}°C" } ?: "n/a"}")
        sb.appendLine("  Charging: ${b.charging?.let { if (it) "yes" else "no" } ?: "n/a"}")
        sb.appendLine("  Drain rate: ${b.drainPctPerHour?.let { "${fmt1(it)}%/h" } ?: "n/a"}")
        sb.appendLine("  Estimated time remaining: ${b.estimatedMinutesRemaining?.let { formatDurationMinutes(it) } ?: "n/a"}")
        sb.appendLine()
    }

    private fun appendThermal(sb: StringBuilder, t: ThermalSection) {
        sb.appendLine("THERMAL")
        sb.appendLine("  Current status: ${t.currentStatusLabel ?: t.currentStatus?.toString() ?: "n/a"}")
        sb.appendLine("  Peak temperature: ${t.peakTempC?.let { "${fmt1(it)}°C" } ?: "n/a"}")
        if (t.totalSamples > 0) {
            val pct = t.throttlingSamples * 100.0 / t.totalSamples
            sb.appendLine("  Throttling samples: ${t.throttlingSamples} of ${t.totalSamples} (${fmt1(pct)}%)")
        } else {
            sb.appendLine("  Throttling samples: n/a")
        }
        sb.appendLine()
    }

    private fun appendStorage(sb: StringBuilder, s: StorageSection) {
        sb.appendLine("STORAGE")
        val total = s.totalBytes
        val free = s.freeBytes
        if (total != null && free != null && total > 0) {
            val used = total - free
            sb.appendLine("  Total: ${ReportExporter.formatBytes(total)}")
            sb.appendLine("  Used: ${ReportExporter.formatBytes(used)} (${fmt1(used * 100.0 / total)}%)")
            sb.appendLine("  Free: ${ReportExporter.formatBytes(free)}")
        } else {
            sb.appendLine("  Total: ${total?.let { ReportExporter.formatBytes(it) } ?: "n/a"}")
            sb.appendLine("  Free: ${free?.let { ReportExporter.formatBytes(it) } ?: "n/a"}")
        }
        sb.appendLine("  Large files found: ${s.largeFileCount}")
        sb.appendLine("  Duplicate groups: ${s.duplicateGroupCount}")
        sb.appendLine("  Space wasted by duplicates: ${ReportExporter.formatBytes(s.duplicateWastedBytes)}")
        val f = s.forecast
        if (f != null) {
            val fullDate = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(f.predictedFullAtMs))
            sb.appendLine("  Growth rate: ${ReportExporter.formatBytes(f.growthBytesPerDay.toLong())}/day (fit R² ${fmt2(f.rSquared)}, ${f.sampleCount} samples)")
            sb.appendLine("  Forecast full: $fullDate (in ~${f.daysUntilFull} days)")
        } else {
            sb.appendLine("  Forecast full: n/a (insufficient or flat history)")
        }
        sb.appendLine()
    }

    private fun appendBenchmarks(sb: StringBuilder, runs: List<BenchmarkRun>, dateFmt: SimpleDateFormat) {
        sb.appendLine("BENCHMARKS")
        if (runs.isEmpty()) {
            sb.appendLine("  No benchmark runs recorded.")
            sb.appendLine()
            return
        }
        val sorted = runs.sortedBy { it.timestampMs }
        val latest = sorted.last()
        sb.appendLine("  Runs: ${sorted.size}")
        sb.appendLine("  Latest (${dateFmt.format(Date(latest.timestampMs))}):")
        sb.appendLine("    Integer: ${fmt0(latest.intOpsPerSec)} ops/s")
        sb.appendLine("    Float: ${fmt0(latest.floatOpsPerSec)} ops/s")
        sb.appendLine("    Memory: ${fmt1(latest.memMBps)} MB/s")
        sb.appendLine("    Temp rise during run: ${fmt1(latest.tempRiseC)}°C")
        if (sorted.size > 1) {
            val first = sorted.first()
            val changePct = if (first.intOpsPerSec > 0)
                (latest.intOpsPerSec - first.intOpsPerSec) * 100.0 / first.intOpsPerSec else 0.0
            sb.appendLine("  Integer performance vs first run: ${if (changePct >= 0) "+" else ""}${fmt1(changePct)}%")
            sb.appendLine("  Average memory bandwidth: ${fmt1(sorted.map { it.memMBps }.average())} MB/s")
        }
        sb.appendLine()
    }

    private fun appendGaming(sb: StringBuilder, gaming: SessionAnalytics.SessionStats?) {
        sb.appendLine("GAMING")
        if (gaming == null || gaming.sessionCount == 0) {
            sb.appendLine("  No gaming sessions recorded.")
            sb.appendLine()
            return
        }
        sb.appendLine("  Sessions: ${gaming.sessionCount} over ${gaming.activeDays} active day(s)")
        sb.appendLine("  Total play time: ${formatDurationMs(gaming.totalPlayMs)}")
        sb.appendLine("  Average session: ${formatDurationMs(gaming.averageSessionMs)}")
        sb.appendLine("  Longest session: ${formatDurationMs(gaming.longestSessionMs)}")
        sb.appendLine("  Avg battery drain/session: ${gaming.averageBatteryDrainPct?.let { "${fmt1(it)}%" } ?: "n/a"}")
        sb.appendLine("  Top games by play time:")
        gaming.perGame.take(5).forEach { g ->
            sb.appendLine("    - ${g.packageName}: ${formatDurationMs(g.totalPlayMs)} in ${g.sessionCount} session(s)")
        }
        sb.appendLine()
    }

    // ------------------------------------------------------------------
    // Formatting helpers (byte formatting intentionally NOT re-implemented:
    // it lives in ReportExporter.formatBytes and is reused above).
    // ------------------------------------------------------------------

    private fun fmt0(v: Double): String = String.format(Locale.US, "%,.0f", v)
    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)

    /** "2h 15m" / "45m" / "30s" style duration for report lines. */
    internal fun formatDurationMs(ms: Long): String {
        if (ms < 0) return "n/a"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }

    private fun formatDurationMinutes(minutes: Int): String =
        if (minutes < 0) "n/a" else formatDurationMs(minutes * 60_000L)
}
