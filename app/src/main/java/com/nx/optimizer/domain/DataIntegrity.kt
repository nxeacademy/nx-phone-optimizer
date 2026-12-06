package com.nx.optimizer.domain

import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.data.local.GameEntity
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.data.local.NetworkTestEntity
import com.nx.optimizer.data.local.OptimizationEntity
import com.nx.optimizer.data.local.SecurityAuditEntity
import com.nx.optimizer.data.local.StorageScanEntity
import kotlin.math.abs

/**
 * Pure data-integrity checks over Room entity lists (no Android, no I/O —
 * fully JVM-unit-testable).
 *
 * The checks exist because every other layer trusts the database: charts
 * assume metric timestamps arrive in order, analytics assume percentages are
 * really percentages, and a backup is only worth restoring if the rows in it
 * are sane. [DataIntegrity] answers "is this history trustworthy, and if not,
 * exactly which rows are wrong and why?" without mutating anything.
 *
 * Four families of checks run over every timestamped table:
 *  1. Monotonicity — the list, in the order supplied, must have
 *     non-decreasing timestamps. DAOs return `ORDER BY timestamp DESC`, so
 *     callers normally pass a reversed (ascending) list; a violation means a
 *     row was inserted with a stale/clock-skewed timestamp or the list was
 *     assembled from two sources.
 *  2. Duplicate timestamps — two rows in one table claiming the exact same
 *     millisecond. One sample per instant is the model; duplicates mean a
 *     double-record (e.g. a worker and a foreground sampler racing).
 *  3. Gap detection — intervals between consecutive samples are compared
 *     against the MEDIAN interval of the series. An interval strictly
 *     greater than [GAP_MEDIAN_MULTIPLIER]× the median is a gap: monitoring
 *     was off, the process was killed, or rows were pruned. The median (not
 *     the mean) is used so one huge gap cannot inflate its own threshold.
 *  4. Range validation — per-table physical/domain ranges: percentages in
 *     0..100, battery temperature in a sane physical band, counts and byte
 *     totals non-negative, session end not before its start, benchmark
 *     throughput strictly positive and finite (NaN / Infinity rejected).
 *
 * Results are reported, never thrown: bad data is a finding, not a crash.
 */
object DataIntegrity {

    /** An interval longer than this multiple of the median interval is a gap. */
    const val GAP_MEDIAN_MULTIPLIER = 3.0

    /** Sane physical band for a phone battery, °C. Bench sensors report roughly -20..+60. */
    const val MIN_BATTERY_TEMP_C = -20.0
    const val MAX_BATTERY_TEMP_C = 80.0

    /** Benchmark die temperatures can run hotter than the battery cell; still bounded. */
    const val MAX_BENCH_TEMP_C = 110.0

    /** Android PowerManager thermal statuses are 0 (NONE) .. 6 (SHUTDOWN); -1 is this app's "unsupported" sentinel. */
    const val MIN_THERMAL_STATUS = -1
    const val MAX_THERMAL_STATUS = 6

    /** A gaming session longer than 48 h is a forgotten stop, not a session. */
    const val MAX_SESSION_DURATION_MS = 48L * 60L * 60L * 1000L

    enum class IssueKind {
        /** Timestamps decrease somewhere in the supplied order. */
        OUT_OF_ORDER,
        /** The same timestamp appears on more than one row of a table. */
        DUPLICATE_TIMESTAMP,
        /** An interval between samples exceeds 3× the series' median interval. */
        GAP,
        /** A field holds a value outside its physical/domain range (incl. NaN/Infinity). */
        OUT_OF_RANGE,
        /** A paired range is inverted (session end before its start). */
        INVALID_RANGE
    }

    /** One concrete finding. [rowId] is the entity's primary key when it has one. */
    data class IntegrityIssue(
        val kind: IssueKind,
        val table: String,
        val detail: String,
        val rowId: Long? = null
    )

    /** Findings for one table. [medianIntervalMs] is null when the series has fewer than 2 rows. */
    data class TableReport(
        val table: String,
        val rowCount: Int,
        val issues: List<IntegrityIssue>,
        val medianIntervalMs: Double?
    ) {
        val isClean: Boolean get() = issues.isEmpty()
        fun count(kind: IssueKind): Int = issues.count { it.kind == kind }
    }

    /** Findings for the whole database snapshot. */
    data class IntegrityReport(val tables: List<TableReport>) {
        val totalIssues: Int get() = tables.sumOf { it.issues.size }
        val totalRows: Int get() = tables.sumOf { it.rowCount }
        val isClean: Boolean get() = totalIssues == 0
        fun table(name: String): TableReport? = tables.firstOrNull { it.table == name }
        fun issues(kind: IssueKind): List<IntegrityIssue> = tables.flatMap { it.issues }.filter { it.kind == kind }
    }

    // ------------------------------------------------------------------
    // Whole-database entry point
    // ------------------------------------------------------------------

    /** Runs every check over every table and aggregates the findings. */
    fun checkAll(
        metrics: List<DeviceMetricEntity>,
        benchmarks: List<BenchmarkEntity>,
        games: List<GameEntity>,
        sessions: List<GamingSessionEntity>,
        audits: List<SecurityAuditEntity>,
        optimizations: List<OptimizationEntity>,
        networkTests: List<NetworkTestEntity>,
        storageScans: List<StorageScanEntity>
    ): IntegrityReport = IntegrityReport(
        listOf(
            checkMetrics(metrics),
            checkBenchmarks(benchmarks),
            checkGames(games),
            checkSessions(sessions),
            checkAudits(audits),
            checkOptimizations(optimizations),
            checkNetworkTests(networkTests),
            checkStorageScans(storageScans)
        )
    )

    // ------------------------------------------------------------------
    // Per-table checks
    // ------------------------------------------------------------------

    fun checkMetrics(metrics: List<DeviceMetricEntity>): TableReport {
        val issues = mutableListOf<IntegrityIssue>()
        issues += seriesIssues(TABLE_METRICS, metrics.map { it.timestamp })
        for (m in metrics) {
            pct(issues, TABLE_METRICS, m.id, "cpuPct", m.cpuPct)
            pct(issues, TABLE_METRICS, m.id, "ramUsedPct", m.ramUsedPct)
            pct(issues, TABLE_METRICS, m.id, "storageUsedPct", m.storageUsedPct)
            if (m.batteryPct !in 0..100) issues += range(TABLE_METRICS, m.id, "batteryPct=${m.batteryPct} outside 0..100")
            if (!m.batteryTempC.isFinite() || m.batteryTempC < MIN_BATTERY_TEMP_C || m.batteryTempC > MAX_BATTERY_TEMP_C) {
                issues += range(TABLE_METRICS, m.id, "batteryTempC=${m.batteryTempC} outside $MIN_BATTERY_TEMP_C..$MAX_BATTERY_TEMP_C")
            }
            if (m.thermalStatus !in MIN_THERMAL_STATUS..MAX_THERMAL_STATUS) {
                issues += range(TABLE_METRICS, m.id, "thermalStatus=${m.thermalStatus} outside $MIN_THERMAL_STATUS..$MAX_THERMAL_STATUS")
            }
            if (m.healthScore !in 0..100) issues += range(TABLE_METRICS, m.id, "healthScore=${m.healthScore} outside 0..100")
            if (m.charging !in 0..1) issues += range(TABLE_METRICS, m.id, "charging=${m.charging} is not a 0/1 flag")
        }
        return TableReport(TABLE_METRICS, metrics.size, issues, medianInterval(metrics.map { it.timestamp }))
    }

    fun checkBenchmarks(benchmarks: List<BenchmarkEntity>): TableReport {
        val issues = mutableListOf<IntegrityIssue>()
        issues += seriesIssues(TABLE_BENCHMARKS, benchmarks.map { it.timestamp })
        for (b in benchmarks) {
            positiveFinite(issues, TABLE_BENCHMARKS, b.id, "intOpsPerSec", b.intOpsPerSec)
            positiveFinite(issues, TABLE_BENCHMARKS, b.id, "floatOpsPerSec", b.floatOpsPerSec)
            positiveFinite(issues, TABLE_BENCHMARKS, b.id, "memMBps", b.memMBps)
            benchTemp(issues, b.id, "tempBeforeC", b.tempBeforeC)
            benchTemp(issues, b.id, "tempAfterC", b.tempAfterC)
        }
        return TableReport(TABLE_BENCHMARKS, benchmarks.size, issues, medianInterval(benchmarks.map { it.timestamp }))
    }

    fun checkGames(games: List<GameEntity>): TableReport {
        val issues = mutableListOf<IntegrityIssue>()
        val seen = HashSet<String>()
        for (g in games) {
            if (g.packageName.isBlank()) {
                issues += IntegrityIssue(IssueKind.OUT_OF_RANGE, TABLE_GAMES, "game with blank packageName (label='${g.label}')")
            } else if (!seen.add(g.packageName)) {
                issues += IntegrityIssue(IssueKind.DUPLICATE_TIMESTAMP, TABLE_GAMES, "duplicate packageName '${g.packageName}'")
            }
            if (g.label.isBlank()) {
                issues += IntegrityIssue(IssueKind.OUT_OF_RANGE, TABLE_GAMES, "game '${g.packageName}' has a blank label")
            }
        }
        // Games have no timestamps: no series checks, no median interval.
        return TableReport(TABLE_GAMES, games.size, issues, medianIntervalMs = null)
    }

    fun checkSessions(sessions: List<GamingSessionEntity>): TableReport {
        val issues = mutableListOf<IntegrityIssue>()
        issues += seriesIssues(TABLE_SESSIONS, sessions.map { it.startMs })
        for (s in sessions) {
            if (s.endMs < s.startMs) {
                issues += IntegrityIssue(
                    IssueKind.INVALID_RANGE, TABLE_SESSIONS,
                    "session ends before it starts (startMs=${s.startMs}, endMs=${s.endMs})", s.id
                )
            } else if (s.endMs - s.startMs > MAX_SESSION_DURATION_MS) {
                issues += range(TABLE_SESSIONS, s.id, "session duration ${s.endMs - s.startMs} ms exceeds 48 h — stop was probably never recorded")
            }
            if (s.packageName.isBlank()) issues += range(TABLE_SESSIONS, s.id, "session with blank packageName")
        }
        return TableReport(TABLE_SESSIONS, sessions.size, issues, medianInterval(sessions.map { it.startMs }))
    }

    fun checkAudits(audits: List<SecurityAuditEntity>): TableReport {
        val issues = mutableListOf<IntegrityIssue>()
        issues += seriesIssues(TABLE_AUDITS, audits.map { it.timestamp })
        for (a in audits) {
            if (a.appsChecked < 0) issues += range(TABLE_AUDITS, a.id, "appsChecked=${a.appsChecked} is negative")
            if (a.warnings < 0) issues += range(TABLE_AUDITS, a.id, "warnings=${a.warnings} is negative")
            if (a.appsChecked >= 0 && a.warnings > a.appsChecked) {
                issues += range(TABLE_AUDITS, a.id, "warnings=${a.warnings} exceeds appsChecked=${a.appsChecked}")
            }
        }
        return TableReport(TABLE_AUDITS, audits.size, issues, medianInterval(audits.map { it.timestamp }))
    }

    fun checkOptimizations(optimizations: List<OptimizationEntity>): TableReport {
        val issues = mutableListOf<IntegrityIssue>()
        issues += seriesIssues(TABLE_OPTIMIZATIONS, optimizations.map { it.timestamp })
        for (o in optimizations) {
            if (o.freedBytes < 0) issues += range(TABLE_OPTIMIZATIONS, o.id, "freedBytes=${o.freedBytes} is negative")
        }
        return TableReport(TABLE_OPTIMIZATIONS, optimizations.size, issues, medianInterval(optimizations.map { it.timestamp }))
    }

    fun checkNetworkTests(tests: List<NetworkTestEntity>): TableReport {
        val issues = mutableListOf<IntegrityIssue>()
        issues += seriesIssues(TABLE_NETWORK_TESTS, tests.map { it.timestamp })
        for (n in tests) {
            if (n.latencyMs < 0) issues += range(TABLE_NETWORK_TESTS, n.id, "latencyMs=${n.latencyMs} is negative")
            if (n.target.isBlank()) issues += range(TABLE_NETWORK_TESTS, n.id, "network test with blank target")
        }
        return TableReport(TABLE_NETWORK_TESTS, tests.size, issues, medianInterval(tests.map { it.timestamp }))
    }

    fun checkStorageScans(scans: List<StorageScanEntity>): TableReport {
        val issues = mutableListOf<IntegrityIssue>()
        issues += seriesIssues(TABLE_STORAGE_SCANS, scans.map { it.timestamp })
        for (s in scans) {
            if (s.filesScanned < 0) issues += range(TABLE_STORAGE_SCANS, s.id, "filesScanned=${s.filesScanned} is negative")
            if (s.totalBytes < 0) issues += range(TABLE_STORAGE_SCANS, s.id, "totalBytes=${s.totalBytes} is negative")
            if (s.largeFiles < 0) issues += range(TABLE_STORAGE_SCANS, s.id, "largeFiles=${s.largeFiles} is negative")
            if (s.duplicateGroups < 0) issues += range(TABLE_STORAGE_SCANS, s.id, "duplicateGroups=${s.duplicateGroups} is negative")
            if (s.filesScanned >= 0 && s.largeFiles > s.filesScanned) {
                issues += range(TABLE_STORAGE_SCANS, s.id, "largeFiles=${s.largeFiles} exceeds filesScanned=${s.filesScanned}")
            }
        }
        return TableReport(TABLE_STORAGE_SCANS, scans.size, issues, medianInterval(scans.map { it.timestamp }))
    }

    // ------------------------------------------------------------------
    // Series analysis (shared by every timestamped table)
    // ------------------------------------------------------------------

    /**
     * Monotonicity, duplicate and gap findings for one timestamp series, in
     * the order the timestamps were supplied. Interval analysis (duplicates,
     * gaps) runs on a sorted copy so an out-of-order list still gets correct
     * gap results alongside its OUT_OF_ORDER findings.
     */
    fun seriesIssues(table: String, timestamps: List<Long>): List<IntegrityIssue> {
        val issues = mutableListOf<IntegrityIssue>()

        // 1) Monotonicity in supplied order.
        for (i in 1 until timestamps.size) {
            if (timestamps[i] < timestamps[i - 1]) {
                issues += IntegrityIssue(
                    IssueKind.OUT_OF_ORDER, table,
                    "timestamp decreases at index $i: ${timestamps[i - 1]} -> ${timestamps[i]}"
                )
            }
        }

        val sorted = timestamps.sorted()

        // 2) Duplicate timestamps: one finding per duplicated value, with its multiplicity.
        var i = 0
        while (i < sorted.size) {
            var j = i + 1
            while (j < sorted.size && sorted[j] == sorted[i]) j++
            if (j - i > 1) {
                issues += IntegrityIssue(
                    IssueKind.DUPLICATE_TIMESTAMP, table,
                    "timestamp ${sorted[i]} appears ${j - i} times"
                )
            }
            i = j
        }

        // 3) Gaps: interval strictly greater than GAP_MEDIAN_MULTIPLIER × median interval.
        val median = medianInterval(sorted) ?: return issues
        if (median > 0.0) {
            val threshold = GAP_MEDIAN_MULTIPLIER * median
            for (k in 1 until sorted.size) {
                val interval = sorted[k] - sorted[k - 1]
                if (interval > threshold) {
                    issues += IntegrityIssue(
                        IssueKind.GAP, table,
                        "gap of $interval ms between ${sorted[k - 1]} and ${sorted[k]} (median interval $median ms, threshold $threshold ms)"
                    )
                }
            }
        }
        return issues
    }

    /**
     * Median of the intervals between consecutive timestamps (the input is
     * sorted internally, so callers may pass any order). Returns null when
     * there are fewer than two timestamps, i.e. no interval exists. For an
     * even number of intervals the median is the mean of the two middle ones.
     */
    fun medianInterval(timestamps: List<Long>): Double? {
        if (timestamps.size < 2) return null
        val sorted = timestamps.sorted()
        val intervals = ArrayList<Long>(sorted.size - 1)
        for (k in 1 until sorted.size) intervals += sorted[k] - sorted[k - 1]
        intervals.sort()
        val mid = intervals.size / 2
        return if (intervals.size % 2 == 1) {
            intervals[mid].toDouble()
        } else {
            (intervals[mid - 1] + intervals[mid]) / 2.0
        }
    }

    // ------------------------------------------------------------------
    // Small field validators
    // ------------------------------------------------------------------

    private fun pct(issues: MutableList<IntegrityIssue>, table: String, id: Long, field: String, value: Double) {
        if (!value.isFinite() || value < 0.0 || value > 100.0) {
            issues += range(table, id, "$field=$value outside 0..100")
        }
    }

    private fun positiveFinite(issues: MutableList<IntegrityIssue>, table: String, id: Long, field: String, value: Double) {
        if (!value.isFinite() || value <= 0.0) {
            issues += range(table, id, "$field=$value is not a positive finite throughput")
        }
    }

    private fun benchTemp(issues: MutableList<IntegrityIssue>, id: Long, field: String, value: Double) {
        if (!value.isFinite() || value < MIN_BATTERY_TEMP_C || value > MAX_BENCH_TEMP_C) {
            issues += range(TABLE_BENCHMARKS, id, "$field=$value outside $MIN_BATTERY_TEMP_C..$MAX_BENCH_TEMP_C")
        }
    }

    private fun range(table: String, id: Long?, detail: String): IntegrityIssue =
        IntegrityIssue(IssueKind.OUT_OF_RANGE, table, detail, id)

    /** Absolute-tolerance float comparison exposed for reuse by callers/tests. */
    fun nearlyEqual(a: Double, b: Double, tolerance: Double = 1e-9): Boolean = abs(a - b) <= tolerance

    const val TABLE_METRICS = "device_metrics"
    const val TABLE_BENCHMARKS = "benchmarks"
    const val TABLE_GAMES = "games"
    const val TABLE_SESSIONS = "gaming_sessions"
    const val TABLE_AUDITS = "security_audits"
    const val TABLE_OPTIMIZATIONS = "optimizations"
    const val TABLE_NETWORK_TESTS = "network_tests"
    const val TABLE_STORAGE_SCANS = "storage_scans"
}
