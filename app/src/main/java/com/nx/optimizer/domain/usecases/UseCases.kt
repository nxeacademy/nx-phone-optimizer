package com.nx.optimizer.domain.usecases

import com.nx.optimizer.data.BenchmarkRepository
import com.nx.optimizer.data.GameRepository
import com.nx.optimizer.data.MetricRepository
import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.data.local.GameEntity
import com.nx.optimizer.domain.BenchmarkConsistency
import com.nx.optimizer.platform.BatteryAnalyzer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Use-case layer: one class per user-facing operation, with the business rules in one place. */

class GetMetricHistoryUseCase(private val repo: MetricRepository) {
    operator fun invoke(limit: Int = 60): Flow<List<DeviceMetricEntity>> = repo.recent(limit)
    fun healthSeries(limit: Int = 60): Flow<List<Float>> =
        repo.recent(limit).map { list -> list.reversed().map { it.healthScore.toFloat() } }
    fun ramSeries(limit: Int = 60): Flow<List<Float>> =
        repo.recent(limit).map { list -> list.reversed().map { it.ramUsedPct.toFloat() } }
    fun batterySeries(limit: Int = 60): Flow<List<Float>> =
        repo.recent(limit).map { list -> list.reversed().map { it.batteryPct.toFloat() } }
    fun thermalSeries(limit: Int = 60): Flow<List<Float>> =
        repo.recent(limit).map { list -> list.reversed().map { it.batteryTempC.toFloat() } }
}

class GetChargingInsightsUseCase(private val repo: MetricRepository) {
    suspend fun sessions(limit: Int = 200): List<BatteryAnalyzer.ChargingSession> =
        BatteryAnalyzer.chargingSessions(repo.recent(limit).first().reversed())
    suspend fun drainRatePerHour(limit: Int = 200): Double? =
        BatteryAnalyzer.drainRatePerHour(repo.recent(limit).first().reversed())
    suspend fun warnings(limit: Int = 200): List<DeviceMetricEntity> =
        BatteryAnalyzer.warningEvents(repo.recent(limit).first().reversed())
}

class AnalyzeBenchmarksUseCase(private val repo: BenchmarkRepository) {
    fun history(limit: Int = 20): Flow<List<BenchmarkEntity>> = repo.recent(limit)
    suspend fun consistency(limit: Int = 20): BenchmarkConsistency.ConsistencyReport {
        val runs = repo.recent(limit).first().map {
            BenchmarkConsistency.BenchmarkRun(it.intOpsPerSec, it.floatOpsPerSec, it.memMBps)
        }
        return BenchmarkConsistency.analyze(runs)
    }
    suspend fun best(limit: Int = 50): BenchmarkEntity? =
        repo.recent(limit).first().maxByOrNull { it.intOpsPerSec + it.floatOpsPerSec }
}

class ManageGamesUseCase(private val repo: GameRepository) {
    fun library(): Flow<List<GameEntity>> = repo.all()
    suspend fun setProfile(game: GameEntity, profile: String) {
        require(profile in PROFILES) { "Unknown profile: $profile" }
        repo.save(game.copy(profile = profile))
    }
    suspend fun toggleFavorite(game: GameEntity) = repo.save(game.copy(favorite = !game.favorite))
    suspend fun setCategory(game: GameEntity, category: String) {
        require(category in CATEGORIES) { "Unknown category: $category" }
        repo.save(game.copy(category = category))
    }
    companion object {
        val PROFILES = listOf("Balanced", "Performance", "Battery Saver")
        val CATEGORIES = listOf("General", "Action", "RPG", "Racing", "Puzzle", "Sports")
    }
}

/** The optimization recommendation rules, shared by the in-app scanner and the floating sidebar. */
class GetOptimizationAdviceUseCase {
    data class Snapshot(val ramUsedPct: Double, val storageUsedPct: Double, val batteryPct: Int,
                        val batteryTempC: Double, val thermalStatus: Int, val charging: Boolean, val healthScore: Int)
    fun advice(s: Snapshot): List<String> = buildList {
        if (s.ramUsedPct > 85) add("RAM pressure is high (${s.ramUsedPct.toInt()}%) — close unused apps yourself; NX never kills other apps' processes.")
        if (s.ramUsedPct > 70 && s.ramUsedPct <= 85) add("RAM usage is elevated (${s.ramUsedPct.toInt()}%) — normal for heavy games, worth watching.")
        if (s.storageUsedPct > 90) add("Storage is ${s.storageUsedPct.toInt()}% full — review large files, duplicates and APKs in the File Cleaner.")
        if (s.storageUsedPct > 80 && s.storageUsedPct <= 90) add("Storage is filling up (${s.storageUsedPct.toInt()}%) — a cleanup review is recommended soon.")
        if (s.batteryTempC > 42) add("Battery is hot (${String.format("%.1f°C", s.batteryTempC)}) — expect thermal throttling; let the device cool.")
        if (s.thermalStatus >= 3) add("Android reports severe thermal status — pause heavy workloads.")
        if (s.batteryPct in 0..20 && !s.charging) add("Battery is low (${s.batteryPct}%) — Battery Saver profile recommended.")
        if (s.healthScore >= 85 && isEmpty()) add("Device looks healthy (score ${s.healthScore}/100) — no action needed.")
    }
}
