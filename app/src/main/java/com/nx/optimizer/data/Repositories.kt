package com.nx.optimizer.data

import com.nx.optimizer.data.local.*
import kotlinx.coroutines.flow.Flow

/** Repository layer (Clean Architecture): screens and ViewModels talk to these,
 * never to DAOs or the Room database directly. NxRepository is the composition root.
 * Every repository exposes the full lifecycle of its table: read (recent/all),
 * record, prune-by-age, clear-all and a live row count — the Privacy Center,
 * retention worker and backup manager are built on exactly these operations. */
class MetricRepository(private val dao: MetricDao) {
    fun recent(limit: Int): Flow<List<DeviceMetricEntity>> = dao.recent(limit)
    suspend fun record(e: DeviceMetricEntity) = dao.insertMetric(e)
    suspend fun pruneOlderThan(before: Long) = dao.prune(before)
    suspend fun clearAll() = dao.clearAll()
    fun count(): Flow<Int> = dao.count()
}
class BenchmarkRepository(private val dao: BenchmarkDao) {
    fun recent(limit: Int): Flow<List<BenchmarkEntity>> = dao.recent(limit)
    suspend fun record(e: BenchmarkEntity) = dao.insert(e)
    suspend fun pruneOlderThan(before: Long) = dao.prune(before)
    suspend fun clearAll() = dao.clearAll()
    fun count(): Flow<Int> = dao.count()
}
class GameRepository(private val dao: GameDao) {
    fun all(): Flow<List<GameEntity>> = dao.all()
    suspend fun save(g: GameEntity) = dao.upsert(g)
    suspend fun remove(packageName: String) = dao.deleteByPackage(packageName)
    suspend fun clearAll() = dao.clearAll()
    fun count(): Flow<Int> = dao.count()
}
class SessionRepository(private val dao: SessionDao) {
    fun recent(limit: Int): Flow<List<GamingSessionEntity>> = dao.recent(limit)
    suspend fun record(e: GamingSessionEntity): Long = dao.insert(e)
    suspend fun update(e: GamingSessionEntity) = dao.update(e)
    suspend fun delete(id: Long) = dao.deleteById(id)
    suspend fun pruneOlderThan(before: Long) = dao.prune(before)
    suspend fun clearAll() = dao.clearAll()
    fun count(): Flow<Int> = dao.count()
}
class AuditRepository(private val dao: AuditDao) {
    fun recent(limit: Int): Flow<List<SecurityAuditEntity>> = dao.recent(limit)
    suspend fun record(e: SecurityAuditEntity) = dao.insert(e)
    suspend fun pruneOlderThan(before: Long) = dao.prune(before)
    suspend fun clearAll() = dao.clearAll()
    fun count(): Flow<Int> = dao.count()
}
class OptimizationRepository(private val dao: OptimizationDao) {
    fun recent(limit: Int): Flow<List<OptimizationEntity>> = dao.recent(limit)
    suspend fun record(e: OptimizationEntity) = dao.insert(e)
    suspend fun pruneOlderThan(before: Long) = dao.prune(before)
    suspend fun clearAll() = dao.clearAll()
    fun count(): Flow<Int> = dao.count()
}
class NetworkTestRepository(private val dao: NetworkTestDao) {
    fun recent(limit: Int): Flow<List<NetworkTestEntity>> = dao.recent(limit)
    suspend fun record(e: NetworkTestEntity) = dao.insert(e)
    suspend fun pruneOlderThan(before: Long) = dao.prune(before)
    suspend fun clearAll() = dao.clearAll()
    fun count(): Flow<Int> = dao.count()
}
class StorageScanRepository(private val dao: StorageScanDao) {
    fun recent(limit: Int): Flow<List<StorageScanEntity>> = dao.recent(limit)
    suspend fun record(e: StorageScanEntity) = dao.insert(e)
    suspend fun pruneOlderThan(before: Long) = dao.prune(before)
    suspend fun clearAll() = dao.clearAll()
    fun count(): Flow<Int> = dao.count()
}
