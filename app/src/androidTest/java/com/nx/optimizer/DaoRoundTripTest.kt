package com.nx.optimizer

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.data.local.GameEntity
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.data.local.NetworkTestEntity
import com.nx.optimizer.data.local.NxDatabase
import com.nx.optimizer.data.local.OptimizationEntity
import com.nx.optimizer.data.local.SecurityAuditEntity
import com.nx.optimizer.data.local.StorageScanEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Round-trip tests for ALL 8 DAOs in [NxDatabase] against an in-memory
 * Room database (same pattern as [NxDatabaseTest]): insert -> read back
 * -> prune -> clearAll -> count at every step.
 *
 * Per-DAO notes, verified against data/local/Entities.kt:
 *  - Seven DAOs expose prune(before) deleting rows with timestamp (or
 *    startMs, for sessions) strictly before the bound.
 *  - [com.nx.optimizer.data.local.GameDao] has NO prune: games carry no
 *    timestamp. It is covered with upsert(REPLACE) / deleteByPackage /
 *    clearAll / count instead.
 *  - [com.nx.optimizer.data.local.SessionDao.insert] returns the new
 *    row id and SessionDao has an @Update method; the start -> finish
 *    session flow (insert with endMs = 0, then update endMs) is tested
 *    explicitly because the floating game-mode service depends on it.
 *
 * NOTE for whoever runs this: Entities.kt currently uses @Update in
 * SessionDao without importing androidx.room.Update — that import must
 * exist in Entities.kt for the app (and this test) to compile.
 */
@RunWith(AndroidJUnit4::class)
class DaoRoundTripTest {

    private lateinit var db: NxDatabase

    @Before fun create() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, NxDatabase::class.java).build()
    }

    @After fun close() = db.close()

    // ------------------------------------------------------------------
    // MetricDao
    // ------------------------------------------------------------------

    private fun metric(ts: Long, score: Int) = DeviceMetricEntity(
        timestamp = ts, cpuPct = 10.0, ramUsedPct = 50.0, storageUsedPct = 40.0,
        batteryPct = 80, batteryTempC = 30.0, thermalStatus = 0, healthScore = score, charging = 1,
    )

    @Test fun metricDaoRoundTrip() = runBlocking {
        val dao = db.metricDao()
        assertEquals(0, dao.count().first())
        dao.insertMetric(metric(100L, 91))
        dao.insertMetric(metric(200L, 92))
        dao.insertMetric(metric(300L, 93))
        assertEquals(3, dao.count().first())

        val rows = dao.recent(10).first()
        assertEquals(3, rows.size)
        assertEquals(300L, rows[0].timestamp) // newest first
        assertEquals(93, rows[0].healthScore)
        assertEquals(100L, rows[2].timestamp)

        dao.prune(200L) // deletes timestamp < 200 -> only ts=100 goes
        assertEquals(2, dao.count().first())
        assertEquals(listOf(300L, 200L), dao.recent(10).first().map { it.timestamp })

        dao.clearAll()
        assertEquals(0, dao.count().first())
        assertTrue(dao.recent(10).first().isEmpty())
    }

    @Test fun metricRecentRespectsLimit() = runBlocking {
        val dao = db.metricDao()
        dao.insertMetric(metric(100L, 91))
        dao.insertMetric(metric(200L, 92))
        dao.insertMetric(metric(300L, 93))
        val rows = dao.recent(2).first()
        assertEquals(2, rows.size)
        assertEquals(300L, rows[0].timestamp)
    }

    // ------------------------------------------------------------------
    // BenchmarkDao
    // ------------------------------------------------------------------

    @Test fun benchmarkDaoRoundTrip() = runBlocking {
        val dao = db.benchmarkDao()
        fun bench(ts: Long, intOps: Double) = BenchmarkEntity(
            timestamp = ts, intOpsPerSec = intOps, floatOpsPerSec = 500_000.0,
            memMBps = 800.0, tempBeforeC = 30.0, tempAfterC = 32.0,
        )
        dao.insert(bench(100L, 1_000_000.0))
        dao.insert(bench(200L, 1_100_000.0))
        dao.insert(bench(300L, 1_200_000.0))
        assertEquals(3, dao.count().first())

        val rows = dao.recent(10).first()
        assertEquals(300L, rows[0].timestamp)
        assertEquals(1_200_000.0, rows[0].intOpsPerSec, 1e-9)
        assertEquals(2.0, rows[0].tempAfterC - rows[0].tempBeforeC, 1e-9)

        dao.prune(250L) // removes ts 100 and 200
        assertEquals(1, dao.count().first())
        assertEquals(300L, dao.recent(10).first()[0].timestamp)

        dao.clearAll()
        assertEquals(0, dao.count().first())
        assertTrue(dao.recent(10).first().isEmpty())
    }

    // ------------------------------------------------------------------
    // AuditDao
    // ------------------------------------------------------------------

    @Test fun auditDaoRoundTrip() = runBlocking {
        val dao = db.auditDao()
        fun audit(ts: Long, warnings: Int) = SecurityAuditEntity(
            timestamp = ts, appsChecked = 50, warnings = warnings, summary = "audit@$ts",
        )
        dao.insert(audit(100L, 1))
        dao.insert(audit(200L, 2))
        dao.insert(audit(300L, 3))
        assertEquals(3, dao.count().first())

        val rows = dao.recent(10).first()
        assertEquals(300L, rows[0].timestamp)
        assertEquals(3, rows[0].warnings)
        assertEquals("audit@300", rows[0].summary)
        assertEquals(50, rows[0].appsChecked)

        dao.prune(200L)
        assertEquals(2, dao.count().first())

        dao.clearAll()
        assertEquals(0, dao.count().first())
        assertTrue(dao.recent(10).first().isEmpty())
    }

    // ------------------------------------------------------------------
    // OptimizationDao
    // ------------------------------------------------------------------

    @Test fun optimizationDaoRoundTrip() = runBlocking {
        val dao = db.optimizationDao()
        fun opt(ts: Long, freed: Long) = OptimizationEntity(
            timestamp = ts, freedBytes = freed, actions = "clean@$ts",
        )
        dao.insert(opt(100L, 1_000L))
        dao.insert(opt(200L, 2_000L))
        dao.insert(opt(300L, 3_000L))
        assertEquals(3, dao.count().first())

        val rows = dao.recent(10).first()
        assertEquals(300L, rows[0].timestamp)
        assertEquals(3_000L, rows[0].freedBytes)
        assertEquals("clean@300", rows[0].actions)

        dao.prune(300L) // removes ts 100 and 200, keeps 300 (strict <)
        assertEquals(1, dao.count().first())

        dao.clearAll()
        assertEquals(0, dao.count().first())
        assertTrue(dao.recent(10).first().isEmpty())
    }

    // ------------------------------------------------------------------
    // NetworkTestDao
    // ------------------------------------------------------------------

    @Test fun networkTestDaoRoundTrip() = runBlocking {
        val dao = db.networkTestDao()
        fun net(ts: Long, ok: Boolean) = NetworkTestEntity(
            timestamp = ts, target = "8.8.8.8", latencyMs = 42L, success = ok,
        )
        dao.insert(net(100L, true))
        dao.insert(net(200L, false))
        dao.insert(net(300L, true))
        assertEquals(3, dao.count().first())

        val rows = dao.recent(10).first()
        assertEquals(300L, rows[0].timestamp)
        assertTrue(rows[0].success)
        assertEquals(42L, rows[0].latencyMs)
        assertEquals("8.8.8.8", rows[0].target)
        assertEquals(false, rows[1].success) // failure flag round-trips too

        dao.prune(200L)
        assertEquals(2, dao.count().first())

        dao.clearAll()
        assertEquals(0, dao.count().first())
        assertTrue(dao.recent(10).first().isEmpty())
    }

    // ------------------------------------------------------------------
    // StorageScanDao
    // ------------------------------------------------------------------

    @Test fun storageScanDaoRoundTrip() = runBlocking {
        val dao = db.storageScanDao()
        fun scan(ts: Long, files: Int) = StorageScanEntity(
            timestamp = ts, filesScanned = files, totalBytes = 1_000_000L,
            largeFiles = 4, duplicateGroups = 2,
        )
        dao.insert(scan(100L, 10))
        dao.insert(scan(200L, 20))
        dao.insert(scan(300L, 30))
        assertEquals(3, dao.count().first())

        val rows = dao.recent(10).first()
        assertEquals(300L, rows[0].timestamp)
        assertEquals(30, rows[0].filesScanned)
        assertEquals(1_000_000L, rows[0].totalBytes)
        assertEquals(4, rows[0].largeFiles)
        assertEquals(2, rows[0].duplicateGroups)

        dao.prune(101L) // removes only ts=100
        assertEquals(2, dao.count().first())

        dao.clearAll()
        assertEquals(0, dao.count().first())
        assertTrue(dao.recent(10).first().isEmpty())
    }

    // ------------------------------------------------------------------
    // GameDao — no prune (no timestamp column); upsert is REPLACE.
    // ------------------------------------------------------------------

    @Test fun gameDaoUpsertReplaceDeleteAndClear() = runBlocking {
        val dao = db.gameDao()
        assertEquals(0, dao.count().first())

        dao.upsert(GameEntity(packageName = "com.game.b", label = "Beta"))
        dao.upsert(GameEntity(packageName = "com.game.a", label = "Alpha"))
        assertEquals(2, dao.count().first())
        // all() is ordered by label, not insertion order.
        assertEquals(listOf("Alpha", "Beta"), dao.all().first().map { it.label })

        // REPLACE: same packageName updates in place, no second row.
        dao.upsert(GameEntity(packageName = "com.game.a", label = "Alpha Prime", favorite = true, profile = "Performance"))
        assertEquals(2, dao.count().first())
        val updated = dao.all().first().single { it.packageName == "com.game.a" }
        assertEquals("Alpha Prime", updated.label)
        assertTrue(updated.favorite)
        assertEquals("Performance", updated.profile)
        assertEquals("General", updated.category) // untouched fields keep the new row's values

        dao.deleteByPackage("com.game.a")
        assertEquals(1, dao.count().first())
        assertEquals(listOf("com.game.b"), dao.all().first().map { it.packageName })

        dao.deleteByPackage("com.game.absent") // deleting a missing game is a no-op
        assertEquals(1, dao.count().first())

        dao.clearAll()
        assertEquals(0, dao.count().first())
        assertTrue(dao.all().first().isEmpty())
    }

    // ------------------------------------------------------------------
    // SessionDao — insert returns id; start -> update endMs flow.
    // ------------------------------------------------------------------

    @Test fun sessionInsertReturnsIdAndUpdateCompletesRow() = runBlocking {
        val dao = db.sessionDao()

        // Session starts: row is inserted with endMs = 0 (still running).
        val id = dao.insert(
            GamingSessionEntity(packageName = "com.game.a", startMs = 1_000L, endMs = 0L, profile = "Balanced")
        )
        assertTrue("insert must return a real row id", id > 0)

        var rows = dao.recent(10).first()
        assertEquals(1, rows.size)
        assertEquals(id, rows[0].id)
        assertEquals(0L, rows[0].endMs)

        // Session ends: update the SAME row with the final endMs.
        dao.update(rows[0].copy(endMs = 9_000L))

        rows = dao.recent(10).first()
        assertEquals("update must not create a second row", 1, rows.size)
        assertEquals(id, rows[0].id)
        assertEquals(9_000L, rows[0].endMs)
        assertEquals(8_000L, rows[0].endMs - rows[0].startMs)
        assertEquals(1, dao.count().first())

        // A second session gets a different id.
        val id2 = dao.insert(
            GamingSessionEntity(packageName = "com.game.a", startMs = 20_000L, endMs = 25_000L, profile = "Balanced")
        )
        assertTrue(id2 > 0 && id2 != id)
        assertEquals(2, dao.count().first())
    }

    @Test fun sessionDaoPruneDeleteByIdAndClear() = runBlocking {
        val dao = db.sessionDao()
        fun session(start: Long) = GamingSessionEntity(
            packageName = "com.game.a", startMs = start, endMs = start + 500L, profile = "Balanced",
        )
        dao.insert(session(100L))
        dao.insert(session(200L))
        dao.insert(session(300L))
        assertEquals(3, dao.count().first())

        var rows = dao.recent(10).first()
        assertEquals(300L, rows[0].startMs) // newest first by startMs

        dao.prune(200L) // deletes startMs < 200 -> only the 100 row goes
        assertEquals(2, dao.count().first())
        rows = dao.recent(10).first()
        assertEquals(listOf(300L, 200L), rows.map { it.startMs })

        dao.deleteById(rows[0].id) // delete the 300 row by its id
        assertEquals(1, dao.count().first())
        assertEquals(200L, dao.recent(10).first()[0].startMs)

        dao.clearAll()
        assertEquals(0, dao.count().first())
        assertTrue(dao.recent(10).first().isEmpty())
    }

    // ------------------------------------------------------------------
    // Whole database
    // ------------------------------------------------------------------

    @Test fun databaseStartsEmptyAcrossAllDaos() = runBlocking {
        assertEquals(0, db.metricDao().count().first())
        assertEquals(0, db.benchmarkDao().count().first())
        assertEquals(0, db.gameDao().count().first())
        assertEquals(0, db.auditDao().count().first())
        assertEquals(0, db.sessionDao().count().first())
        assertEquals(0, db.optimizationDao().count().first())
        assertEquals(0, db.networkTestDao().count().first())
        assertEquals(0, db.storageScanDao().count().first())
    }
}
