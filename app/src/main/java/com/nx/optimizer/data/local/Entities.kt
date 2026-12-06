package com.nx.optimizer.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "device_metrics")
data class DeviceMetricEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val timestamp: Long,
    val cpuPct: Double, val ramUsedPct: Double, val storageUsedPct: Double, val batteryPct: Int,
    val batteryTempC: Double, val thermalStatus: Int, val healthScore: Int, val charging: Int = 0)

@Entity(tableName = "benchmarks")
data class BenchmarkEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val timestamp: Long,
    val intOpsPerSec: Double, val floatOpsPerSec: Double, val memMBps: Double, val tempBeforeC: Double, val tempAfterC: Double)

@Entity(tableName = "games")
data class GameEntity(@PrimaryKey val packageName: String, val label: String, val favorite: Boolean = false,
    val category: String = "General", val profile: String = "Balanced")

@Entity(tableName = "gaming_sessions")
data class GamingSessionEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val packageName: String,
    val startMs: Long, val endMs: Long, val profile: String)

@Entity(tableName = "security_audits")
data class SecurityAuditEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val timestamp: Long,
    val appsChecked: Int, val warnings: Int, val summary: String)

@Entity(tableName = "optimizations")
data class OptimizationEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val timestamp: Long,
    val freedBytes: Long, val actions: String)

@Dao interface MetricDao {
    @Insert suspend fun insertMetric(m: DeviceMetricEntity)
    @Query("SELECT * FROM device_metrics ORDER BY timestamp DESC LIMIT :limit") fun recent(limit: Int): Flow<List<DeviceMetricEntity>>
    @Query("DELETE FROM device_metrics WHERE timestamp < :before") suspend fun prune(before: Long)
}
@Dao interface BenchmarkDao {
    @Insert suspend fun insert(b: BenchmarkEntity)
    @Query("SELECT * FROM benchmarks ORDER BY timestamp DESC LIMIT :limit") fun recent(limit: Int): Flow<List<BenchmarkEntity>>
}
@Dao interface GameDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(g: GameEntity)
    @Query("SELECT * FROM games ORDER BY label") fun all(): Flow<List<GameEntity>>
}
@Dao interface AuditDao {
    @Insert suspend fun insert(a: SecurityAuditEntity)
    @Query("SELECT * FROM security_audits ORDER BY timestamp DESC LIMIT :limit") fun recent(limit: Int): Flow<List<SecurityAuditEntity>>
}
@Dao interface SessionDao {
    @Insert suspend fun insert(s: GamingSessionEntity)
    @Query("SELECT * FROM gaming_sessions ORDER BY startMs DESC LIMIT :limit") fun recent(limit: Int): Flow<List<GamingSessionEntity>>
}
@Entity(tableName = "network_tests")
data class NetworkTestEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val timestamp: Long,
    val target: String, val latencyMs: Long, val success: Boolean)

@Entity(tableName = "storage_scans")
data class StorageScanEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val timestamp: Long,
    val filesScanned: Int, val totalBytes: Long, val largeFiles: Int, val duplicateGroups: Int)

@Dao interface NetworkTestDao {
    @Insert suspend fun insert(n: NetworkTestEntity)
    @Query("SELECT * FROM network_tests ORDER BY timestamp DESC LIMIT :limit") fun recent(limit: Int): Flow<List<NetworkTestEntity>>
}
@Dao interface StorageScanDao {
    @Insert suspend fun insert(s: StorageScanEntity)
    @Query("SELECT * FROM storage_scans ORDER BY timestamp DESC LIMIT :limit") fun recent(limit: Int): Flow<List<StorageScanEntity>>
}
@Dao interface OptimizationDao {
    @Insert suspend fun insert(o: OptimizationEntity)
    @Query("SELECT * FROM optimizations ORDER BY timestamp DESC LIMIT :limit") fun recent(limit: Int): Flow<List<OptimizationEntity>>
}

@Database(entities = [DeviceMetricEntity::class, BenchmarkEntity::class, GameEntity::class,
    GamingSessionEntity::class, SecurityAuditEntity::class, OptimizationEntity::class, NetworkTestEntity::class, StorageScanEntity::class], version = 3, exportSchema = false)
abstract class NxDatabase : RoomDatabase() {
    abstract fun metricDao(): MetricDao
    abstract fun benchmarkDao(): BenchmarkDao
    abstract fun gameDao(): GameDao
    abstract fun auditDao(): AuditDao
    abstract fun sessionDao(): SessionDao
    abstract fun optimizationDao(): OptimizationDao
    abstract fun networkTestDao(): NetworkTestDao
    abstract fun storageScanDao(): StorageScanDao
}
