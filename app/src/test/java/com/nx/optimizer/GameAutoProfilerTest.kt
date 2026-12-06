package com.nx.optimizer

import com.nx.optimizer.domain.GameAutoProfiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameAutoProfilerTest {
    private fun state(pct: Int = 80, temp: Double = 32.0, thermal: Int = 0, charging: Boolean = false) =
        GameAutoProfiler.DeviceState(pct, temp, thermal, charging)

    @Test fun savedProfileWinsWhenCool() {
        val d = GameAutoProfiler.decide("Performance", "RPG", state())
        assertEquals("Performance", d.profile); assertFalse(d.overridden)
    }
    @Test fun thermalEmergencyOverridesSaved() {
        val d = GameAutoProfiler.decide("Performance", "Action", state(thermal = 3))
        assertEquals("Battery Saver", d.profile); assertTrue(d.overridden)
        assertTrue(d.reason.contains("Thermal"))
    }
    @Test fun extremeHeatOverridesSaved() {
        val d = GameAutoProfiler.decide("Performance", null, state(temp = 46.0))
        assertEquals("Battery Saver", d.profile); assertTrue(d.overridden)
    }
    @Test fun lowBatteryOverrides() {
        val d = GameAutoProfiler.decide("Balanced", null, state(pct = 15))
        assertEquals("Battery Saver", d.profile)
    }
    @Test fun lowBatteryWhileChargingKeepsSaved() {
        val d = GameAutoProfiler.decide("Performance", null, state(pct = 15, charging = true))
        assertEquals("Performance", d.profile)
    }
    @Test fun categoryDefaults() {
        assertEquals("Performance", GameAutoProfiler.decide(null, "Racing", state()).profile)
        assertEquals("Battery Saver", GameAutoProfiler.decide(null, "Puzzle", state()).profile)
        assertEquals("Balanced", GameAutoProfiler.decide(null, "RPG", state()).profile)
        assertEquals("Balanced", GameAutoProfiler.decide(null, null, state()).profile)
    }
}
