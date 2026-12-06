package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.domain.BenchmarkConsistency
import com.nx.optimizer.domain.usecases.AnalyzeBenchmarksUseCase
import com.nx.optimizer.nativecore.NativeBridge
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Date windows offered by the Analytics screen. [hours] = null means "everything recorded". */
enum class AnalyticsWindow(val label: String, val hours: Long?) {
    LAST_24H("24h", 24L),
    LAST_7D("7d", 24L * 7L),
    ALL("All", null)
}

/**
 * Summary statistics for one recorded metric series: count, mean, min,
 * max, standard deviation and p95. Computed with the native engine's
 * seriesStats ([count, mean, min, max, stddev, p50, p90, p95, p99]) when
 * libnxengine is loaded, and with the identical formulas in Kotlin
 * otherwise — either way the input is the real recorded series.
 */
data class SeriesSummary(
    val count: Int,
    val mean: Double,
    val min: Double,
    val max: Double,
    val stddev: Double,
    val p95: Double
)

/** The five per-metric summaries the averages card renders for a window. */
data class WindowAverages(
    val cpu: SeriesSummary?,
    val ram: SeriesSummary?,
    val batteryTemp: SeriesSummary?,
    val health: SeriesSummary?,
    val batteryLevel: SeriesSummary?
)

/**
 * ViewModel for the Analytics screen
 * ([com.nx.optimizer.presentation.screens.AnalyticsScreen]), the History
 * screen in the same file, and their benchmark / gaming-session summary
 * cards.
 *
 * Extracted from Analytics.kt, mirroring DashboardViewModel /
 * BenchmarkViewModel: an [AndroidViewModel] that owns the date-window
 * filter state the screen held in `remember`, every flow the screen and
 * its cards collected from the repositories, the series-statistics math
 * (native seriesStats with the Kotlin fallback), the benchmark
 * consistency/best state the summary card loaded in a LaunchedEffect, and
 * the CSV/JSON export payload assembly. Behaviour is identical:
 *
 *  - [allMetrics] fetches a deep history (newest 1000) so the window chips
 *    have something real to filter; [filtered] / [ordered] apply the
 *    selected [window] exactly as the screen's inline filter did;
 *  - the benchmark summary's report and best run are recomputed whenever
 *    the recorded-runs flow emits, which is what the card's
 *    LaunchedEffect(benchmarks) did;
 *  - the export builders return exactly the strings the screen's buttons
 *    wrote to their export files; writing the file and firing the share
 *    intent stay in the composable, since they need the composition's
 *    Context and are pure Android UI plumbing.
 */
class AnalyticsViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as NXOptimizerApp).repository

    // ------------------------------------------------------------------
    // Repository flows.
    // ------------------------------------------------------------------

    /** Deep metric history (newest 1000) the window filter cuts down. */
    val allMetrics: Flow<List<DeviceMetricEntity>> = repository.metrics.recent(1000)

    /** Newest 15 snapshots — the History screen's list. */
    val historyMetrics: Flow<List<DeviceMetricEntity>> = repository.metrics.recent(15)

    /** Newest 50 recorded benchmark runs for the summary card. */
    val benchmarks: Flow<List<BenchmarkEntity>> = repository.benchmarks.recent(50)

    /** Newest 50 recorded gaming sessions for the session summary card. */
    val sessions: Flow<List<GamingSessionEntity>> = repository.sessions.recent(50)

    // ------------------------------------------------------------------
    // Window filter state.
    // ------------------------------------------------------------------

    /** Currently selected date window; starts at 24h, as the screen did. */
    var window by mutableStateOf(AnalyticsWindow.LAST_24H)
        private set

    /** Selects a new date window (the filter chips' onClick). */
    fun selectWindow(value: AnalyticsWindow) {
        window = value
    }

    /** Epoch-ms cutoff for the current window, or null for "All". */
    val cutoffMs: Long?
        get() = window.hours?.let { System.currentTimeMillis() - it * 3_600_000L }

    /**
     * [all] (newest-first, as the DAO returns it) cut to the current
     * window — every chart, average and export on the screen is computed
     * from this filtered list, never the unfiltered one.
     */
    fun filtered(all: List<DeviceMetricEntity>): List<DeviceMetricEntity> {
        val cutoff = cutoffMs ?: return all
        return all.filter { it.timestamp >= cutoff }
    }

    /** [filtered] in chronological order, the order charts/exports plot. */
    fun ordered(all: List<DeviceMetricEntity>): List<DeviceMetricEntity> =
        filtered(all).reversed()

    // ------------------------------------------------------------------
    // Series statistics.
    // ------------------------------------------------------------------

    /**
     * [SeriesSummary] for one series, via the native engine when loaded
     * and the identical Kotlin formulas otherwise; null when the series
     * has no finite values. (Moved verbatim from Analytics.kt's
     * file-private summarizeSeries.)
     */
    fun summarizeSeries(values: List<Double>): SeriesSummary? {
        val usable = values.filter { it.isFinite() }
        if (usable.isEmpty()) return null
        if (NativeBridge.available) {
            val s = NativeBridge.seriesStats(usable.toDoubleArray())
            // seriesStats layout: [count, mean, min, max, stddev, p50, p90, p95, p99]
            return SeriesSummary(s[0].toInt(), s[1], s[2], s[3], s[4], s[7])
        }
        val sorted = usable.sorted()
        val mean = usable.sum() / usable.size
        val variance = usable.sumOf { val d = it - mean; d * d } / usable.size
        val p95Index = minOf(sorted.lastIndex, (0.95 * sorted.size).toInt())
        return SeriesSummary(
            count = usable.size, mean = mean, min = sorted.first(), max = sorted.last(),
            stddev = kotlin.math.sqrt(variance), p95 = sorted[p95Index]
        )
    }

    /**
     * Native aggregate over the window's health scores
     * ([mean, min, max, stddev, count]), or null when the window is empty
     * or the engine is unavailable — the health-statistics card renders
     * only when this is non-null, as it did behind its two conditions.
     */
    fun healthAggregate(ordered: List<DeviceMetricEntity>): DoubleArray? {
        if (ordered.isEmpty() || !NativeBridge.available) return null
        return NativeBridge.aggregateStats(ordered.map { it.healthScore.toDouble() }.toDoubleArray())
    }

    /**
     * The five series summaries for the averages card. CPU snapshots
     * recorded as -1 ("/proc/stat not readable") and negative temperatures
     * are excluded from their series instead of dragging averages down —
     * the filters the card applied inline.
     */
    fun windowAverages(ordered: List<DeviceMetricEntity>): WindowAverages = WindowAverages(
        cpu = summarizeSeries(ordered.map { it.cpuPct }.filter { it >= 0.0 }),
        ram = summarizeSeries(ordered.map { it.ramUsedPct }),
        batteryTemp = summarizeSeries(ordered.map { it.batteryTempC }.filter { it >= 0.0 }),
        health = summarizeSeries(ordered.map { it.healthScore.toDouble() }),
        batteryLevel = summarizeSeries(ordered.map { it.batteryPct.toDouble() })
    )

    // ------------------------------------------------------------------
    // Benchmark summary state.
    //
    // The card used to run AnalyzeBenchmarksUseCase in a
    // LaunchedEffect(benchmarks); here the VM collects the same flow from
    // init and recomputes on every emission.
    // ------------------------------------------------------------------

    private val analyzeBenchmarks = AnalyzeBenchmarksUseCase(repository.benchmarks)

    /** Latest consistency report over the newest 50 runs, or null pre-load. */
    var benchmarkReport by mutableStateOf<BenchmarkConsistency.ConsistencyReport?>(null)
        private set

    /** Best recorded run (max int + float ops), or null when none exist. */
    var bestBenchmark by mutableStateOf<BenchmarkEntity?>(null)
        private set

    init {
        viewModelScope.launch {
            benchmarks.collect {
                benchmarkReport = analyzeBenchmarks.consistency(50)
                bestBenchmark = analyzeBenchmarks.best(50)
            }
        }
    }

    /** Mean int ops/s across a recorded-runs list. */
    fun averageIntOps(runs: List<BenchmarkEntity>): Double = runs.map { it.intOpsPerSec }.average()

    /** Mean float ops/s across a recorded-runs list. */
    fun averageFloatOps(runs: List<BenchmarkEntity>): Double = runs.map { it.floatOpsPerSec }.average()

    /** Mean memory throughput (MB/s) across a recorded-runs list. */
    fun averageMemMBps(runs: List<BenchmarkEntity>): Double = runs.map { it.memMBps }.average()

    /** Mean per-run temperature rise (°C) across a recorded-runs list. */
    fun averageTempRise(runs: List<BenchmarkEntity>): Double =
        runs.map { it.tempAfterC - it.tempBeforeC }.average()

    /** CV formatting that keeps the insufficient-data NaN honest ("n/a"). */
    fun formatCv(cvPercent: Double): String =
        if (cvPercent.isNaN()) "n/a" else "${String.format("%.1f", cvPercent)}%"

    // ------------------------------------------------------------------
    // Gaming-session summary helpers.
    // ------------------------------------------------------------------

    /** Whole minutes a recorded session lasted; never negative. */
    fun sessionDurationMin(s: GamingSessionEntity): Long =
        maxOf(0L, (s.endMs - s.startMs) / 60_000L)

    /** Total recorded play time (minutes) across a sessions list. */
    fun totalPlayMin(sessions: List<GamingSessionEntity>): Long =
        sessions.sumOf { sessionDurationMin(it) }

    /** The longest recorded session, or null for an empty list. */
    fun longestSession(sessions: List<GamingSessionEntity>): GamingSessionEntity? =
        sessions.maxByOrNull { sessionDurationMin(it) }

    /**
     * (package, total minutes) for the game with the most recorded play
     * time, or null when there are no sessions.
     */
    fun topGame(sessions: List<GamingSessionEntity>): Map.Entry<String, Long>? =
        sessions.groupBy { it.packageName }
            .mapValues { entry -> entry.value.sumOf { sessionDurationMin(it) } }
            .maxByOrNull { it.value }

    /** How many distinct games appear in a sessions list. */
    fun distinctGames(sessions: List<GamingSessionEntity>): Int =
        sessions.map { it.packageName }.distinct().size

    // ------------------------------------------------------------------
    // Exports: payload assembly for the two export buttons.
    //
    // Both builders take the window-filtered, chronological rows and
    // return the exact file contents the screen used to build inline;
    // the composable still writes the file and launches the share intent.
    // ------------------------------------------------------------------

    /** CSV export of the window's rows (the screen's original header/columns). */
    fun buildCsv(ordered: List<DeviceMetricEntity>): String = buildString {
        append("timestamp,health,ram_used_pct,storage_used_pct,battery_pct,battery_temp_c,thermal_status\n")
        ordered.forEach { m ->
            append("${m.timestamp},${m.healthScore},${m.ramUsedPct},${m.storageUsedPct},${m.batteryPct},${m.batteryTempC},${m.thermalStatus}\n")
        }
    }

    /**
     * JSON export of exactly the rows the CSV export carries — same rows,
     * same window filter — plus the fields the CSV omits (cpuPct and the
     * charging flag) and export metadata. Every value is a JSON number or
     * a fixed literal from this file, so no string escaping is needed;
     * timestamps are emitted both as epoch millis and as an ISO-style
     * local timestamp for readability. (Moved verbatim from Analytics.kt's
     * buildMetricsJson, with the window read from this VM's state.)
     */
    fun buildJson(ordered: List<DeviceMetricEntity>): String {
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
        return buildString {
            append("{\n")
            append("  \"exportedBy\": \"NX Phone Optimizer\",\n")
            append("  \"exportedAtMillis\": ${System.currentTimeMillis()},\n")
            append("  \"exportedAt\": \"${isoFmt.format(Date())}\",\n")
            append("  \"window\": \"${window.label}\",\n")
            append("  \"count\": ${ordered.size},\n")
            append("  \"metrics\": [\n")
            ordered.forEachIndexed { index, m ->
                append("    {")
                append("\"timestamp\": ${m.timestamp}, ")
                append("\"timestampIso\": \"${isoFmt.format(Date(m.timestamp))}\", ")
                append("\"healthScore\": ${m.healthScore}, ")
                append("\"cpuPct\": ${m.cpuPct}, ")
                append("\"ramUsedPct\": ${m.ramUsedPct}, ")
                append("\"storageUsedPct\": ${m.storageUsedPct}, ")
                append("\"batteryPct\": ${m.batteryPct}, ")
                append("\"batteryTempC\": ${m.batteryTempC}, ")
                append("\"thermalStatus\": ${m.thermalStatus}, ")
                append("\"charging\": ${m.charging}")
                append("}")
                if (index < ordered.lastIndex) append(",")
                append("\n")
            }
            append("  ]\n")
            append("}\n")
        }
    }
}
