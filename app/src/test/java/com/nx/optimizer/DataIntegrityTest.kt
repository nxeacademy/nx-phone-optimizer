package com.nx.optimizer

import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.data.local.GameEntity
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.data.local.SecurityAuditEntity
import com.nx.optimizer.domain.DataIntegrity
import com.nx.optimizer.domain.DataIntegrity.IssueKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for [DataIntegrity]. Every expected value below is computed
 * by hand from the fixture, not copied from the implementation:
 *
 *  clean series      t = 0, 60s, 120s, 180s     intervals all 60_000 → median 60_000, no gaps
 *  gap series        t = 0,1s,2s,3s,10s         intervals 1000,1000,1000,7000 → median 1000,
 *                                               threshold 3000 → exactly one gap (7000)
 *  boundary series   t = 0,1s,2s,5s            intervals 1000,1000,3000 → median 1000,
 *                                               3000 is NOT > 3×1000 → no gap (strict >)
 *  even median       t = 0,1s,3s,6s,10s         intervals 1000,2000,3000,4000 → median (2000+3000)/2 = 2500
 */
class DataIntegrityTest {

    private fun metric(
        id: Long = 0, timestamp: Long = 0, cpuPct: Double = 25.0, ramUsedPct: Double = 50.0,
        storageUsedPct: Double = 60.0, batteryPct: Int = 80, batteryTempC: Double = 32.5,
        thermalStatus: Int = 0, healthScore: Int = 90, charging: Int = 0
    ) = DeviceMetricEntity(id, timestamp, cpuPct, ramUsedPct, storageUsedPct, batteryPct, batteryTempC, thermalStatus, healthScore, charging)

    // ------------------------- series: clean -------------------------

    @Test fun cleanSeries_noIssuesAndMedianIsTheInterval() {
        val report = DataIntegrity.checkMetrics(
            listOf(metric(timestamp = 0), metric(timestamp = 60_000), metric(timestamp = 120_000), metric(timestamp = 180_000))
        )
        assertTrue(report.isClean)
        assertEquals(0, report.issues.size)
        assertEquals(4, report.rowCount)
        assertEquals(60_000.0, report.medianIntervalMs!!, 1e-9)
    }

    @Test fun emptyAndSingleRowSeries_haveNoMedianAndNoIssues() {
        assertNull(DataIntegrity.medianInterval(emptyList()))
        assertNull(DataIntegrity.medianInterval(listOf(5_000L)))
        assertEquals(4_000.0, DataIntegrity.medianInterval(listOf(5_000L, 9_000L))!!, 1e-9)
        assertTrue(DataIntegrity.checkMetrics(emptyList()).isClean)
        assertTrue(DataIntegrity.checkMetrics(listOf(metric(timestamp = 1_000))).isClean)
    }

    // ------------------------- series: gaps --------------------------

    @Test fun gapSeries_exactlyOneGap() {
        val issues = DataIntegrity.seriesIssues("t", listOf(0L, 1_000L, 2_000L, 3_000L, 10_000L))
        assertEquals(1, issues.size)
        assertEquals(IssueKind.GAP, issues[0].kind)
        assertTrue(issues[0].detail.contains("7000"))
        assertEquals(1_000.0, DataIntegrity.medianInterval(listOf(0L, 1_000L, 2_000L, 3_000L, 10_000L))!!, 1e-9)
    }

    @Test fun intervalExactlyAtThreshold_isNotAGap() {
        // intervals 1000, 1000, 3000; median 1000; 3000 == 3× median, rule is strictly greater.
        val issues = DataIntegrity.seriesIssues("t", listOf(0L, 1_000L, 2_000L, 5_000L))
        assertTrue(issues.none { it.kind == IssueKind.GAP })
        assertTrue(issues.isEmpty())
    }

    @Test fun evenIntervalCount_medianIsMeanOfMiddleTwo() {
        // intervals 1000, 2000, 3000, 4000 → median 2500 → threshold 7500 → no gaps.
        val ts = listOf(0L, 1_000L, 3_000L, 6_000L, 10_000L)
        assertEquals(2_500.0, DataIntegrity.medianInterval(ts)!!, 1e-9)
        assertTrue(DataIntegrity.seriesIssues("t", ts).isEmpty())
    }

    @Test fun oneHugeIntervalCannotInflateItsOwnThreshold() {
        // intervals: nine of 1000 and one of 1_000_000. Median stays 1000, so
        // the huge interval is flagged; a mean-based threshold would hide it.
        val ts = (0..9).map { it * 1_000L } + listOf(9_000L + 1_000_000L)
        val issues = DataIntegrity.seriesIssues("t", ts)
        assertEquals(1, issues.count { it.kind == IssueKind.GAP })
    }

    // -------------------- series: order & duplicates ------------------

    @Test fun outOfOrder_detectedOncePerDecrease() {
        // 3000 -> 1000 decreases (1 finding); 1000 -> 2000 is fine.
        val issues = DataIntegrity.seriesIssues("t", listOf(3_000L, 1_000L, 2_000L))
        assertEquals(1, issues.size)
        assertEquals(IssueKind.OUT_OF_ORDER, issues[0].kind)
    }

    @Test fun duplicates_oneFindingPerDuplicatedValue() {
        // 1000 ×2 and 2000 ×3 → two findings; zero intervals make the median 0, so no gap logic fires.
        val issues = DataIntegrity.seriesIssues("t", listOf(1_000L, 1_000L, 2_000L, 2_000L, 2_000L, 3_000L))
        assertEquals(2, issues.size)
        assertTrue(issues.all { it.kind == IssueKind.DUPLICATE_TIMESTAMP })
        assertTrue(issues.any { it.detail.contains("1000") && it.detail.contains("2 times") })
        assertTrue(issues.any { it.detail.contains("2000") && it.detail.contains("3 times") })
    }

    // ------------------------- range validation -----------------------

    @Test fun metricRangeViolations_eachBadFieldIsOneFinding() {
        val bad = metric(
            id = 7, timestamp = 1_000,
            cpuPct = 150.0,          // > 100
            ramUsedPct = -1.0,       // < 0
            storageUsedPct = 100.0,  // boundary: valid
            batteryPct = 101,        // > 100
            batteryTempC = 200.0,    // physically absurd
            thermalStatus = 9,       // Android defines 0..6, sentinel -1
            healthScore = -3,        // < 0
            charging = 2             // not a 0/1 flag
        )
        val report = DataIntegrity.checkMetrics(listOf(bad))
        assertEquals(7, report.issues.size)
        assertTrue(report.issues.all { it.kind == IssueKind.OUT_OF_RANGE })
        assertTrue(report.issues.all { it.rowId == 7L })
        assertFalse(report.isClean)
    }

    @Test fun boundaryValues_areValid() {
        val edge = metric(
            timestamp = 1_000, cpuPct = 0.0, ramUsedPct = 100.0, storageUsedPct = 0.0,
            batteryPct = 0, batteryTempC = -20.0, thermalStatus = -1, healthScore = 100, charging = 1
        )
        val hot = metric(timestamp = 2_000, batteryTempC = 80.0, thermalStatus = 6, batteryPct = 100)
        assertTrue(DataIntegrity.checkMetrics(listOf(edge, hot)).isClean)
    }

    @Test fun nanMetricValue_isOutOfRange() {
        val report = DataIntegrity.checkMetrics(listOf(metric(timestamp = 1_000, cpuPct = Double.NaN)))
        assertEquals(1, report.issues.size)
        assertEquals(IssueKind.OUT_OF_RANGE, report.issues[0].kind)
    }

    @Test fun benchmarkChecks_zeroThroughputAndAbsurdTemp() {
        val bad = BenchmarkEntity(
            id = 3, timestamp = 1_000, intOpsPerSec = 0.0, floatOpsPerSec = 5.0e7,
            memMBps = 4_000.0, tempBeforeC = 30.0, tempAfterC = 500.0
        )
        val report = DataIntegrity.checkBenchmarks(listOf(bad))
        assertEquals(2, report.issues.size) // intOpsPerSec not positive; tempAfterC absurd
        assertTrue(report.issues.all { it.kind == IssueKind.OUT_OF_RANGE && it.rowId == 3L })
    }

    @Test fun sessionEndBeforeStart_isInvalidRange() {
        val s = GamingSessionEntity(id = 5, packageName = "com.game", startMs = 10_000, endMs = 9_999, profile = "Balanced")
        val report = DataIntegrity.checkSessions(listOf(s))
        assertEquals(1, report.issues.size)
        assertEquals(IssueKind.INVALID_RANGE, report.issues[0].kind)
        assertEquals(5L, report.issues[0].rowId)
    }

    @Test fun sessionLongerThan48Hours_isOutOfRange() {
        val s = GamingSessionEntity(id = 6, packageName = "com.game", startMs = 0, endMs = 49L * 3_600_000L, profile = "Balanced")
        val report = DataIntegrity.checkSessions(listOf(s))
        assertEquals(1, report.count(IssueKind.OUT_OF_RANGE))
    }

    @Test fun auditWarningsCannotExceedAppsChecked() {
        val a = SecurityAuditEntity(id = 2, timestamp = 1_000, appsChecked = 10, warnings = 11, summary = "x")
        val report = DataIntegrity.checkAudits(listOf(a))
        assertEquals(1, report.issues.size)
        assertEquals(IssueKind.OUT_OF_RANGE, report.issues[0].kind)
    }

    @Test fun duplicateGamePackage_isFlagged() {
        val games = listOf(
            GameEntity("com.a", "A"), GameEntity("com.b", "B"), GameEntity("com.a", "A again")
        )
        val report = DataIntegrity.checkGames(games)
        assertEquals(1, report.issues.size)
        assertNull(report.medianIntervalMs) // games carry no timestamps
    }

    // --------------------------- aggregation --------------------------

    @Test fun checkAll_aggregatesAcrossTables() {
        val report = DataIntegrity.checkAll(
            metrics = listOf(metric(timestamp = 0), metric(timestamp = 60_000)),
            benchmarks = emptyList(),
            games = listOf(GameEntity("com.a", "A")),
            sessions = listOf(GamingSessionEntity(9, "com.a", startMs = 5_000, endMs = 4_000, profile = "Pro")),
            audits = emptyList(),
            optimizations = emptyList(),
            networkTests = emptyList(),
            storageScans = emptyList()
        )
        assertEquals(8, report.tables.size)
        assertEquals(4, report.totalRows)
        assertEquals(1, report.totalIssues)
        assertFalse(report.isClean)
        assertEquals(1, report.issues(IssueKind.INVALID_RANGE).size)
        assertTrue(report.table(DataIntegrity.TABLE_METRICS)!!.isClean)
        assertFalse(report.table(DataIntegrity.TABLE_SESSIONS)!!.isClean)
    }
}
