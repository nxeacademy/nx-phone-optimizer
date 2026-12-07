package com.nx.optimizer

import com.nx.optimizer.domain.GameAutoProfiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameAutoProfilerHistoryTest {
    private fun state() = GameAutoProfiler.DeviceState(80, 32.0, 0, false)

    @Test fun hotHistoryStepsPerformanceDownToBalanced() {
        val d = GameAutoProfiler.decide("Performance", "Action", state(),
            GameAutoProfiler.HistoryStats(sessionsWithTemp = 3, averagePeakTempC = 45.2))
        assertEquals("Balanced", d.profile)
        assertTrue(d.overridden)
        assertTrue(d.reason.contains("45.2"))
    }
    @Test fun singleHotSessionDoesNotOverride() {
        val d = GameAutoProfiler.decide("Performance", "Action", state(),
            GameAutoProfiler.HistoryStats(sessionsWithTemp = 1, averagePeakTempC = 47.0))
        assertEquals("Performance", d.profile)
    }
    @Test fun coolHistoryKeepsPerformance() {
        val d = GameAutoProfiler.decide("Performance", "Action", state(),
            GameAutoProfiler.HistoryStats(sessionsWithTemp = 5, averagePeakTempC = 39.0))
        assertEquals("Performance", d.profile)
    }
    @Test fun noHistoryBehavesLikeBaseDecide() {
        val d = GameAutoProfiler.decide(null, "Racing", state(),
            GameAutoProfiler.HistoryStats(sessionsWithTemp = 0, averagePeakTempC = null))
        assertEquals("Performance", d.profile)
    }
    @Test fun historyNeverOverridesSafetyRules() {
        // Thermal emergency must still win over everything, history included.
        val hot = GameAutoProfiler.DeviceState(80, 32.0, 3, false)
        val d = GameAutoProfiler.decide("Performance", "Action", hot,
            GameAutoProfiler.HistoryStats(sessionsWithTemp = 4, averagePeakTempC = 46.0))
        assertEquals("Battery Saver", d.profile)
    }
}
