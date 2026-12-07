package com.nx.optimizer.domain

import com.nx.optimizer.data.local.GamingSessionEntity
import java.util.Calendar
import java.util.TimeZone

/**
 * Statistics over recorded gaming sessions.
 *
 * The persisted [GamingSessionEntity] carries only package, start/end and
 * profile — it has no battery columns. To keep this file pure Kotlin (no
 * Room annotations needed to compile or test it) the analytics run over
 * [SessionInput], a plain mirror of the entity that additionally allows
 * optional battery readings for sessions recorded by future versions.
 * [fromEntity] / [fromEntities] convert today's entities; their battery
 * fields come out null and every battery statistic then honestly reports
 * null instead of inventing a drain figure.
 *
 * Sessions with endMs <= startMs (still running, or a clock glitch) are
 * excluded from duration statistics but counted in [SessionStats.invalidSessions]
 * so the exclusion is visible rather than silent.
 *
 * Day bucketing uses UTC by default; pass a [TimeZone] to bucket by the
 * device's local days.
 */
object SessionAnalytics {

    /** Plain mirror of GamingSessionEntity plus optional battery readings. */
    data class SessionInput(
        val packageName: String,
        val startMs: Long,
        val endMs: Long,
        val profile: String,
        /** Battery percent when the session started, if recorded. */
        val batteryStartPct: Int? = null,
        /** Battery percent when the session ended, if recorded. */
        val batteryEndPct: Int? = null,
    ) {
        /** Session length in ms; <= 0 marks an invalid/unfinished session. */
        val durationMs: Long get() = endMs - startMs

        val isValid: Boolean get() = endMs > startMs

        /** Battery points consumed (start − end), or null if not recorded. */
        val batteryDrainPct: Int?
            get() {
                val s = batteryStartPct ?: return null
                val e = batteryEndPct ?: return null
                return s - e
            }
    }

    /** Aggregated statistics for one game (package). */
    data class GameTotals(
        val packageName: String,
        val sessionCount: Int,
        val totalPlayMs: Long,
        val longestSessionMs: Long,
        val averageSessionMs: Long,
        /** Mean battery drain across sessions that recorded it, else null. */
        val averageBatteryDrainPct: Double?,
    )

    /** Full statistics bundle returned by [analyze]. */
    data class SessionStats(
        val sessionCount: Int,
        val invalidSessions: Int,
        val totalPlayMs: Long,
        val averageSessionMs: Long,
        val longestSessionMs: Long,
        /** The longest session itself, or null when there are no valid sessions. */
        val longestSession: SessionInput?,
        /** Per-game totals, most-played first. */
        val perGame: List<GameTotals>,
        /** Sessions started per calendar day: key "yyyy-MM-dd" → count, chronological. */
        val sessionsPerDay: Map<String, Int>,
        /** Total play time per calendar day (by session start day), chronological. */
        val playMsPerDay: Map<String, Long>,
        /** Mean battery drain per session over sessions that recorded it, else null. */
        val averageBatteryDrainPct: Double?,
        /** Mean battery drain per hour of play, else null. */
        val averageBatteryDrainPerHourPct: Double?,
        /** Distinct calendar days with at least one session. */
        val activeDays: Int,
    )

    /** Converts one persisted entity, carrying its measured battery deltas when stored. */
    fun fromEntity(entity: GamingSessionEntity): SessionInput = SessionInput(
        packageName = entity.packageName,
        startMs = entity.startMs,
        endMs = entity.endMs,
        profile = entity.profile,
        batteryStartPct = entity.batteryStartPct,
        batteryEndPct = entity.batteryEndPct,
    )

    /**
     * One-line human summary of a finished session from its MEASURED fields:
     * duration always; battery drain and temperature peak only when they were
     * actually recorded (otherwise the summary honestly says "Not recorded").
     */
    fun summarize(entity: GamingSessionEntity): String {
        if (entity.endMs <= entity.startMs) return "Session not finished"
        val mins = (entity.endMs - entity.startMs) / 60_000
        val secs = ((entity.endMs - entity.startMs) / 1_000) % 60
        val duration = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
        val drain = if (entity.batteryStartPct != null && entity.batteryEndPct != null)
            "battery ${entity.batteryStartPct}% → ${entity.batteryEndPct}% (−${entity.batteryStartPct - entity.batteryEndPct}%)"
            else "battery not recorded"
        val peak = entity.peakTempC?.let { String.format("peak %.1f°C", it) } ?: "temp not recorded"
        return "$duration · $drain · $peak"
    }

    fun fromEntities(entities: List<GamingSessionEntity>): List<SessionInput> =
        entities.map(::fromEntity)

    /**
     * Computes the full statistics bundle over [sessions]. Empty input (or
     * input with no valid sessions) yields zeroed stats with null battery
     * figures — never an exception.
     */
    fun analyze(sessions: List<SessionInput>, timeZone: TimeZone = TimeZone.getTimeZone("UTC")): SessionStats {
        val valid = sessions.filter { it.isValid }
        val invalid = sessions.size - valid.size
        if (valid.isEmpty()) {
            return SessionStats(
                sessionCount = 0, invalidSessions = invalid, totalPlayMs = 0,
                averageSessionMs = 0, longestSessionMs = 0, longestSession = null,
                perGame = emptyList(), sessionsPerDay = emptyMap(), playMsPerDay = emptyMap(),
                averageBatteryDrainPct = null, averageBatteryDrainPerHourPct = null,
                activeDays = 0,
            )
        }

        val totalPlay = valid.sumOf { it.durationMs }
        val longest = valid.maxByOrNull { it.durationMs }

        val perGame = valid.groupBy { it.packageName }
            .map { (pkg, list) ->
                val drains = list.mapNotNull { it.batteryDrainPct }
                GameTotals(
                    packageName = pkg,
                    sessionCount = list.size,
                    totalPlayMs = list.sumOf { it.durationMs },
                    longestSessionMs = list.maxOf { it.durationMs },
                    averageSessionMs = list.sumOf { it.durationMs } / list.size,
                    averageBatteryDrainPct = if (drains.isEmpty()) null else drains.average(),
                )
            }
            .sortedWith(compareByDescending<GameTotals> { it.totalPlayMs }.thenBy { it.packageName })

        val perDayCount = sortedMapOf<String, Int>()
        val perDayPlay = sortedMapOf<String, Long>()
        for (s in valid) {
            val day = dayKey(s.startMs, timeZone)
            perDayCount[day] = (perDayCount[day] ?: 0) + 1
            perDayPlay[day] = (perDayPlay[day] ?: 0L) + s.durationMs
        }

        val drains = valid.mapNotNull { it.batteryDrainPct }
        val avgDrain = if (drains.isEmpty()) null else drains.average()
        val drainPerHour = computeDrainPerHour(valid)

        return SessionStats(
            sessionCount = valid.size,
            invalidSessions = invalid,
            totalPlayMs = totalPlay,
            averageSessionMs = totalPlay / valid.size,
            longestSessionMs = longest?.durationMs ?: 0,
            longestSession = longest,
            perGame = perGame,
            sessionsPerDay = perDayCount,
            playMsPerDay = perDayPlay,
            averageBatteryDrainPct = avgDrain,
            averageBatteryDrainPerHourPct = drainPerHour,
            activeDays = perDayCount.size,
        )
    }

    /** Total play time for a single [packageName]; 0 when it never appears. */
    fun totalPlayMsFor(sessions: List<SessionInput>, packageName: String): Long =
        sessions.filter { it.isValid && it.packageName == packageName }.sumOf { it.durationMs }

    /** Session count grouped by the profile the session ran under. */
    fun sessionsByProfile(sessions: List<SessionInput>): Map<String, Int> =
        sessions.filter { it.isValid }
            .groupingBy { it.profile }
            .eachCount()
            .toSortedMap()

    /**
     * Longest run of consecutive calendar days (in [timeZone]) each having
     * at least one valid session — the "play streak". 0 for no sessions.
     */
    fun longestDailyStreak(sessions: List<SessionInput>, timeZone: TimeZone = TimeZone.getTimeZone("UTC")): Int {
        val days = sessions.filter { it.isValid }
            .map { dayStartMs(it.startMs, timeZone) }
            .toSortedSet()
        if (days.isEmpty()) return 0
        var best = 1
        var current = 1
        var previous: Long? = null
        for (day in days) {
            val prev = previous
            if (prev != null) {
                current = if (day - prev == DAY_MS) current + 1 else 1
                if (current > best) best = current
            }
            previous = day
        }
        return best
    }

    /**
     * Drain-per-hour pairs each session's drain with its own duration, so a
     * long session does not distort the rate the way a global
     * total-drain/total-time ratio weighted by outliers would. Sessions with
     * zero/negative drain (plugged in while playing) are kept — charging
     * during play is real information, reported as a negative rate.
     */
    private fun computeDrainPerHour(valid: List<SessionInput>): Double? {
        val rates = valid.mapNotNull { s ->
            val drain = s.batteryDrainPct ?: return@mapNotNull null
            val hours = s.durationMs / 3_600_000.0
            if (hours <= 0.0) null else drain / hours
        }
        return if (rates.isEmpty()) null else rates.average()
    }

    private const val DAY_MS = 86_400_000L

    /** "yyyy-MM-dd" for [timestampMs] in [timeZone], built without formatters. */
    internal fun dayKey(timestampMs: Long, timeZone: TimeZone): String {
        val cal = Calendar.getInstance(timeZone)
        cal.timeInMillis = timestampMs
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        return "%04d-%02d-%02d".format(y, m, d)
    }

    /** Epoch millis of the start of the calendar day containing [timestampMs]. */
    internal fun dayStartMs(timestampMs: Long, timeZone: TimeZone): Long {
        val cal = Calendar.getInstance(timeZone)
        cal.timeInMillis = timestampMs
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }
}
