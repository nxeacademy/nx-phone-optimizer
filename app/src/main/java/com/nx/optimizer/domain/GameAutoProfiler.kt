package com.nx.optimizer.domain

/**
 * Automatic profile selection rules (pure Kotlin, unit-tested).
 *
 * Priority order — safety first, then the user's own saved choice, then
 * category defaults:
 *  1. Thermal emergency (status ≥ SEVERE or battery ≥ 45°C) → Battery Saver,
 *     whatever was saved: a hot device throttles anyway, and pretending a
 *     "Performance" profile helps would be dishonest.
 *  2. Low battery (≤ 20%, not charging) → Battery Saver.
 *  3. The game's saved profile (Game Library editor) → used verbatim.
 *  4. Category default: Action/Racing/Sports → Performance;
 *     Puzzle → Battery Saver; everything else → Balanced.
 *  5. Charging + cool device + no saved profile → Balanced (never auto-
 *     Performance without a category or saved reason).
 *
 * The result carries the reason so the UI/sidebar can say WHY — an
 * unexplained automatic change would be exactly the kind of fake "boost"
 * behaviour NX refuses to ship.
 */
object GameAutoProfiler {
    data class DeviceState(
        val batteryPct: Int,
        val batteryTempC: Double,
        val thermalStatus: Int,
        val charging: Boolean
    )

    data class Decision(val profile: String, val reason: String, val overridden: Boolean)

    const val PERFORMANCE = "Performance"
    const val BALANCED = "Balanced"
    const val BATTERY_SAVER = "Battery Saver"

    /** Measured history for one game, from its recorded sessions (sidebar-measured peaks). */
    data class HistoryStats(val sessionsWithTemp: Int, val averagePeakTempC: Double?)

    /**
     * History-aware decision: same safety rules as [decide], plus one
     * evidence-based rule — if this game's RECORDED sessions repeatedly ran
     * hot (average peak ≥ 44°C over ≥2 sessions) and the chosen profile is
     * Performance, step down to Balanced and say why, citing the measured
     * peaks. Thermal throttling means the Performance label was not buying
     * real performance anyway; the suggestion comes from the user's own
     * recorded data, not a generic heuristic.
     */
    fun decide(savedProfile: String?, category: String?, state: DeviceState, history: HistoryStats): Decision {
        val base = decide(savedProfile, category, state)
        val avgPeak = history.averagePeakTempC
        if (base.profile == PERFORMANCE && history.sessionsWithTemp >= 2 && avgPeak != null && avgPeak >= 44.0) {
            return Decision(BALANCED,
                String.format("Stepped down from Performance: this game's recorded sessions peaked at %.1f°C on average — it thermally throttles, so Balanced avoids wasted heat.", avgPeak),
                overridden = true)
        }
        return base
    }

    fun decide(savedProfile: String?, category: String?, state: DeviceState): Decision {
        if (state.thermalStatus >= 3 || state.batteryTempC >= 45.0) {
            return Decision(BATTERY_SAVER,
                "Thermal protection: device is hot (${thermalReason(state)}), so Battery Saver overrides any profile.",
                overridden = savedProfile != null && savedProfile != BATTERY_SAVER)
        }
        if (state.batteryPct in 0..20 && !state.charging) {
            return Decision(BATTERY_SAVER,
                "Low battery (${state.batteryPct}%) and not charging — Battery Saver to extend the session.",
                overridden = savedProfile != null && savedProfile != BATTERY_SAVER)
        }
        if (savedProfile != null) {
            return Decision(savedProfile, "Your saved profile for this game.", overridden = false)
        }
        return when (category) {
            "Action", "Racing", "Sports" -> Decision(PERFORMANCE,
                "Category default: $category games usually benefit from the Performance profile.", overridden = false)
            "Puzzle" -> Decision(BATTERY_SAVER,
                "Category default: Puzzle games rarely need full performance — Battery Saver.", overridden = false)
            else -> Decision(BALANCED,
                "Default profile: Balanced (no saved profile for this game).", overridden = false)
        }
    }

    private fun thermalReason(state: DeviceState): String = when {
        state.thermalStatus >= 3 -> "thermal status SEVERE+"
        state.batteryTempC >= 45.0 -> String.format("battery %.1f°C", state.batteryTempC)
        else -> "heat"
    }
}
