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
