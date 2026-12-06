package com.nx.optimizer.data

import com.nx.optimizer.data.local.*
import kotlinx.coroutines.flow.Flow

/** Repository layer (Clean Architecture): screens and ViewModels talk to these,
 * never to DAOs or the Room database directly. NxRepository is the composition root. */
class MetricRepository(private val dao: MetricDao) {
    fun recent(limit: Int): Flow<List<DeviceMetricEntity>> = dao.recent(limit)
    suspend fun record(e: DeviceMetricEntity) = dao.insertMetric(e)
    suspend fun pruneOlderThan(before: Long) = dao.prune(before)
}
class BenchmarkRepository(private val dao: BenchmarkDao) {
    fun recent(limit: Int): Flow<List<BenchmarkEntity>> = dao.recent(limit)
    suspend fun record(e: BenchmarkEntity) = dao.insert(e)
}
class GameRepository(private val dao: GameDao) {
    fun all(): Flow<List<GameEntity>> = dao.all()
    suspend fun save(g: GameEntity) = dao.upsert(g)
}
class SessionRepository(private val dao: SessionDao) {
    fun recent(limit: Int): Flow<List<GamingSessionEntity>> = dao.recent(limit)
    suspend fun record(e: GamingSessionEntity) = dao.insert(e)
}
class AuditRepository(private val dao: AuditDao) {
    fun recent(limit: Int): Flow<List<SecurityAuditEntity>> = dao.recent(limit)
    suspend fun record(e: SecurityAuditEntity) = dao.insert(e)
}
class OptimizationRepository(private val dao: OptimizationDao) {
    fun recent(limit: Int): Flow<List<OptimizationEntity>> = dao.recent(limit)
    suspend fun record(e: OptimizationEntity) = dao.insert(e)
}
class NetworkTestRepository(private val dao: NetworkTestDao) {
    fun recent(limit: Int): Flow<List<NetworkTestEntity>> = dao.recent(limit)
    suspend fun record(e: NetworkTestEntity) = dao.insert(e)
}
class StorageScanRepository(private val dao: StorageScanDao) {
    fun recent(limit: Int): Flow<List<StorageScanEntity>> = dao.recent(limit)
    suspend fun record(e: StorageScanEntity) = dao.insert(e)
}
