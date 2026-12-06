package com.nx.optimizer

import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.platform.BatteryAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryAnalyzerTest {
    private fun m(ts: Long, pct: Int, charging: Int, temp: Double = 30.0, thermal: Int = 0) =
        DeviceMetricEntity(timestamp = ts, cpuPct = 0.0, ramUsedPct = 0.0, storageUsedPct = 0.0,
            batteryPct = pct, batteryTempC = temp, thermalStatus = thermal, healthScore = 90, charging = charging)

    @Test fun sessionsDetected() {
        val data = listOf(m(0, 20, 0), m(60_000, 21, 1), m(120_000, 40, 1), m(180_000, 41, 0))
        val sessions = BatteryAnalyzer.chargingSessions(data)
        assertEquals(1, sessions.size)
        assertEquals(20, sessions[0].gainedPct)
    }
    @Test fun drainRate() {
        val data = listOf(m(0, 80, 0), m(3_600_000, 70, 0))
        assertEquals(10.0, BatteryAnalyzer.drainRatePerHour(data)!!, 0.001)
        assertEquals(7.0, BatteryAnalyzer.estimatedHoursRemaining(data, 70)!!, 0.001)
    }
    @Test fun drainRateInsufficient() {
        assertNull(BatteryAnalyzer.drainRatePerHour(listOf(m(0, 80, 0))))
    }
    @Test fun warningsFiltered() {
        val data = listOf(m(0, 80, 0), m(1, 79, 0, temp = 44.0), m(2, 78, 0, thermal = 3))
        assertEquals(2, BatteryAnalyzer.warningEvents(data).size)
    }
}
