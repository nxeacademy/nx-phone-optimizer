package com.nx.optimizer.data

import android.content.Context
import androidx.room.Room
import com.nx.optimizer.data.local.NxDatabase

/** Composition root: owns the Room database and exposes one repository per domain. */
class NxRepository private constructor(context: Context) {
    private val db: NxDatabase = Room.databaseBuilder(context.applicationContext, NxDatabase::class.java, "nx_optimizer.db")
        .fallbackToDestructiveMigration(true).build() // v1->v2 added tables; v4 adds measured session-delta columns; local history is re-recordable (documented in QA_AUDIT.md)

    val metrics = MetricRepository(db.metricDao())
    val benchmarks = BenchmarkRepository(db.benchmarkDao())
    val games = GameRepository(db.gameDao())
    val sessions = SessionRepository(db.sessionDao())
    val audits = AuditRepository(db.auditDao())
    val optimizations = OptimizationRepository(db.optimizationDao())
    val networkTests = NetworkTestRepository(db.networkTestDao())
    val storageScans = StorageScanRepository(db.storageScanDao())

    suspend fun clearAllData() = db.clearAllTables()

    companion object {
        @Volatile private var INSTANCE: NxRepository? = null
        fun get(context: Context): NxRepository = INSTANCE ?: synchronized(this) { INSTANCE ?: NxRepository(context).also { INSTANCE = it } }
    }
}
