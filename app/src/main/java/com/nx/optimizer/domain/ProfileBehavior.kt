package com.nx.optimizer.domain

/**
 * What a game profile ACTUALLY does in NX (pure mapping, unit-tested).
 *
 * NX cannot overclock, change a game's render resolution, or raise FPS —
 * a non-root app has no such power, and the profiles never claim otherwise.
 * What a profile legitimately controls is the ASSISTANT's own behaviour
 * during the session:
 *
 *  - Performance: fastest sidebar metric refresh (1s), no brightness change,
 *    thermal warnings surface earliest (40°C) so throttling risk is seen
 *    before it bites.
 *  - Balanced: 2s refresh, no brightness change, warnings at 43°C.
 *  - Battery Saver: 4s refresh (the assistant itself sips less), an immediate
 *    one-step brightness reduction on apply, warnings at 45°C (the profile
 *    already traded performance away; warnings stay for genuinely hot states).
 *
 * The sidebar ticker, the profile cycler and the settings UI all read this
 * single mapping, so what the UI promises is what the service does.
 */
object ProfileBehavior {
    data class Behavior(
        val metricsRefreshMs: Long,
        val brightnessDeltaOnApply: Int,
        val thermalWarnAtC: Double,
        val description: String
    )

    fun forProfile(profile: String): Behavior = when (profile) {
        "Performance" -> Behavior(
            metricsRefreshMs = 1_000,
            brightnessDeltaOnApply = 0,
            thermalWarnAtC = 40.0,
            description = "Performance: 1s live metrics, earliest thermal warnings (40°C). No overclock — Android decides clocks; NX keeps you informed sooner."
        )
        "Battery Saver" -> Behavior(
            metricsRefreshMs = 4_000,
            brightnessDeltaOnApply = -40,
            thermalWarnAtC = 45.0,
            description = "Battery Saver: 4s metric refresh (assistant sips less), one-step dim on apply, thermal warnings at 45°C."
        )
        else -> Behavior(
            metricsRefreshMs = 2_000,
            brightnessDeltaOnApply = 0,
            thermalWarnAtC = 43.0,
            description = "Balanced: 2s live metrics, thermal warnings at 43°C."
        )
    }

    /** True when a sampled battery temperature should raise a thermal warning under [profile]. */
    fun shouldWarnTemp(profile: String, tempC: Double): Boolean = tempC >= forProfile(profile).thermalWarnAtC
}
