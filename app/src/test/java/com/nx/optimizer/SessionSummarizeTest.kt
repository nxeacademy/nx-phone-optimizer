package com.nx.optimizer

import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.domain.SessionAnalytics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionSummarizeTest {
    @Test fun fullMeasuredSummary() {
        val e = GamingSessionEntity(packageName = "com.game", startMs = 0, endMs = 65_000, profile = "Balanced",
            batteryStartPct = 80, batteryEndPct = 74, peakTempC = 41.25)
        val s = SessionAnalytics.summarize(e)
        assertTrue(s.startsWith("1m 5s"))
        assertTrue(s.contains("80% → 74%"))
        assertTrue(s.contains("peak 41.2") || s.contains("peak 41.3"))
    }
    @Test fun unmeasuredSummaryIsHonest() {
        val e = GamingSessionEntity(packageName = "com.game", startMs = 0, endMs = 30_000, profile = "Balanced")
        val s = SessionAnalytics.summarize(e)
        assertTrue(s.contains("battery not recorded"))
        assertTrue(s.contains("temp not recorded"))
    }
    @Test fun unfinishedSession() {
        val e = GamingSessionEntity(packageName = "com.game", startMs = 1_000, endMs = 0, profile = "Balanced")
        assertEquals("Session not finished", SessionAnalytics.summarize(e))
    }
    @Test fun fromEntityCarriesStoredBattery() {
        val e = GamingSessionEntity(packageName = "com.game", startMs = 0, endMs = 3_600_000, profile = "Balanced",
            batteryStartPct = 90, batteryEndPct = 70)
        val input = SessionAnalytics.fromEntity(e)
        assertEquals(20, input.batteryDrainPct)
    }
}
