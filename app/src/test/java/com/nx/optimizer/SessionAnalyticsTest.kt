package com.nx.optimizer

import com.nx.optimizer.domain.SessionAnalytics
import com.nx.optimizer.domain.SessionAnalytics.SessionInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SessionAnalyticsTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private val minute = 60_000L

    /** Epoch millis for a UTC date/time fixture. */
    private fun utcTime(year: Int, month: Int, day: Int, hour: Int): Long {
        val cal = Calendar.getInstance(utc)
        cal.set(year, month - 1, day, hour, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * Hand-computed fixture:
     *  A: game.a, Jan 1 10:00, 60 min, battery 90 -> 70 (drain 20)
     *  B: game.a, Jan 1 20:00, 30 min, battery 80 -> 70 (drain 10)
     *  C: game.b, Jan 2 10:00, 120 min, no battery recorded
     *  D: game.a, invalid (end before start)
     * Totals: 3 valid sessions, 210 min play, avg 70 min, longest 120 min (C).
     * game.a: 2 sessions, 90 min, avg drain (20+10)/2 = 15.
     * game.b: 1 session, 120 min, drain null.
     * Overall avg drain 15; drain/hour: A = 20/h, B = 10/0.5h = 20/h -> 20.
     * Per day: Jan 1 -> 2 sessions / 90 min; Jan 2 -> 1 session / 120 min.
     */
    private fun fixture(): List<SessionInput> {
        val aStart = utcTime(2024, 1, 1, 10)
        val bStart = utcTime(2024, 1, 1, 20)
        val cStart = utcTime(2024, 1, 2, 10)
        return listOf(
            SessionInput("com.game.a", aStart, aStart + 60 * minute, "Performance", 90, 70),
            SessionInput("com.game.a", bStart, bStart + 30 * minute, "Balanced", 80, 70),
            SessionInput("com.game.b", cStart, cStart + 120 * minute, "Performance"),
            SessionInput("com.game.a", cStart, cStart - minute, "Balanced"), // invalid
        )
    }

    @Test fun totalsMatchHandComputedValues() {
        val stats = SessionAnalytics.analyze(fixture(), utc)
        assertEquals(3, stats.sessionCount)
        assertEquals(1, stats.invalidSessions)
        assertEquals(210 * minute, stats.totalPlayMs)
        assertEquals(70 * minute, stats.averageSessionMs)
        assertEquals(120 * minute, stats.longestSessionMs)
        assertEquals("com.game.b", stats.longestSession?.packageName)
        assertEquals(2, stats.activeDays)
    }

    @Test fun perGameTotalsAreSortedByPlayTime() {
        val stats = SessionAnalytics.analyze(fixture(), utc)
        assertEquals(2, stats.perGame.size)
        val b = stats.perGame[0]
        assertEquals("com.game.b", b.packageName)
        assertEquals(1, b.sessionCount)
        assertEquals(120 * minute, b.totalPlayMs)
        assertNull(b.averageBatteryDrainPct)
        val a = stats.perGame[1]
        assertEquals("com.game.a", a.packageName)
        assertEquals(2, a.sessionCount)
        assertEquals(90 * minute, a.totalPlayMs)
        assertEquals(60 * minute, a.longestSessionMs)
        assertEquals(45 * minute, a.averageSessionMs)
        assertEquals(15.0, a.averageBatteryDrainPct!!, 1e-9)
    }

    @Test fun batteryStatsUseOnlyRecordedSessions() {
        val stats = SessionAnalytics.analyze(fixture(), utc)
        assertEquals(15.0, stats.averageBatteryDrainPct!!, 1e-9)
        assertEquals(20.0, stats.averageBatteryDrainPerHourPct!!, 1e-9)
    }

    @Test fun dayBucketsMatchFixture() {
        val stats = SessionAnalytics.analyze(fixture(), utc)
        assertEquals(mapOf("2024-01-01" to 2, "2024-01-02" to 1), stats.sessionsPerDay)
        assertEquals(90 * minute, stats.playMsPerDay["2024-01-01"])
        assertEquals(120 * minute, stats.playMsPerDay["2024-01-02"])
    }

    @Test fun emptyInputYieldsZeroedStats() {
        val stats = SessionAnalytics.analyze(emptyList(), utc)
        assertEquals(0, stats.sessionCount)
        assertEquals(0L, stats.totalPlayMs)
        assertTrue(stats.perGame.isEmpty())
        assertNull(stats.averageBatteryDrainPct)
        assertNull(stats.longestSession)
    }

    @Test fun allInvalidInputCountsInvalidOnly() {
        val bad = listOf(SessionInput("com.game.x", 1000L, 1000L, "Balanced"))
        val stats = SessionAnalytics.analyze(bad, utc)
        assertEquals(0, stats.sessionCount)
        assertEquals(1, stats.invalidSessions)
    }

    @Test fun noBatteryDataMeansNullBatteryStats() {
        val sessions = listOf(
            SessionInput("com.game.a", utcTime(2024, 3, 1, 9), utcTime(2024, 3, 1, 10), "Balanced"))
        val stats = SessionAnalytics.analyze(sessions, utc)
        assertNull(stats.averageBatteryDrainPct)
        assertNull(stats.averageBatteryDrainPerHourPct)
    }

    @Test fun totalPlayForSingleGame() {
        assertEquals(90 * minute, SessionAnalytics.totalPlayMsFor(fixture(), "com.game.a"))
        assertEquals(0L, SessionAnalytics.totalPlayMsFor(fixture(), "com.game.absent"))
    }

    @Test fun sessionsByProfileCountsValidOnly() {
        val byProfile = SessionAnalytics.sessionsByProfile(fixture())
        assertEquals(2, byProfile["Performance"])
        assertEquals(1, byProfile["Balanced"]) // the invalid Balanced session is excluded
    }

    @Test fun dailyStreakCountsConsecutiveDays() {
        // Jan 1 and Jan 2 have sessions -> streak 2.
        assertEquals(2, SessionAnalytics.longestDailyStreak(fixture(), utc))
        // Add Jan 4 (gap on Jan 3) and Jan 5: streaks are 2 and 2 -> best 2.
        val extra = fixture() + listOf(
            SessionInput("com.game.a", utcTime(2024, 1, 4, 10), utcTime(2024, 1, 4, 11), "Balanced"),
            SessionInput("com.game.a", utcTime(2024, 1, 5, 10), utcTime(2024, 1, 5, 11), "Balanced"),
        )
        assertEquals(2, SessionAnalytics.longestDailyStreak(extra, utc))
        // Fill Jan 3 -> one unbroken run Jan 1..5 -> streak 5.
        val filled = extra + SessionInput(
            "com.game.a", utcTime(2024, 1, 3, 10), utcTime(2024, 1, 3, 11), "Balanced")
        assertEquals(5, SessionAnalytics.longestDailyStreak(filled, utc))
        assertEquals(0, SessionAnalytics.longestDailyStreak(emptyList(), utc))
    }

    @Test fun dayKeyFormatsUtcDate() {
        assertEquals("2024-01-01", SessionAnalytics.dayKey(utcTime(2024, 1, 1, 23), utc))
        assertEquals("2024-12-31", SessionAnalytics.dayKey(utcTime(2024, 12, 31, 1), utc))
    }
}
