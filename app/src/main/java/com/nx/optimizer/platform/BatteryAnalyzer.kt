package com.nx.optimizer.platform

import com.nx.optimizer.data.local.DeviceMetricEntity

/** Pure analysis over recorded metric snapshots (unit-testable). */
object BatteryAnalyzer {
    data class ChargingSession(val startMs: Long, val endMs: Long, val startPct: Int, val endPct: Int) {
        val durationMin: Long get() = (endMs - startMs) / 60000
        val gainedPct: Int get() = endPct - startPct
        val pctPerHour: Double get() = if (durationMin > 0) gainedPct * 60.0 / durationMin else 0.0
    }

    /** Splits ordered snapshots into charging sessions (charging flag transitions). */
    fun chargingSessions(ordered: List<DeviceMetricEntity>): List<ChargingSession> {
        val sessions = mutableListOf<ChargingSession>()
        var start: DeviceMetricEntity? = null
        for (m in ordered) {
            if (m.charging == 1 && start == null) start = m
            if (m.charging != 1 && start != null) {
                sessions.add(ChargingSession(start.timestamp, m.timestamp, start.batteryPct, m.batteryPct))
                start = null
            }
        }
        if (start != null) {
            val last = ordered.last()
            sessions.add(ChargingSession(start.timestamp, last.timestamp, start.batteryPct, last.batteryPct))
        }
        return sessions
    }

    /** Snapshots that crossed warning thresholds (temp >= 43C or thermal >= SEVERE). */
    fun warningEvents(ordered: List<DeviceMetricEntity>): List<DeviceMetricEntity> =
        ordered.filter { it.batteryTempC >= 43.0 || it.thermalStatus >= 3 }

    /** Simple drain estimate: %/hour from discharging snapshots; null when data is insufficient. */
    fun drainRatePerHour(ordered: List<DeviceMetricEntity>): Double? {
        val discharging = ordered.filter { it.charging != 1 }
        if (discharging.size < 2) return null
        val first = discharging.first(); val last = discharging.last()
        val hours = (last.timestamp - first.timestamp) / 3_600_000.0
        if (hours <= 0) return null
        val drained = first.batteryPct - last.batteryPct
        if (drained < 0) return null
        return drained / hours
    }

    fun estimatedHoursRemaining(ordered: List<DeviceMetricEntity>, currentPct: Int): Double? {
        val rate = drainRatePerHour(ordered) ?: return null
        if (rate <= 0) return null
        return currentPct / rate
    }
}
