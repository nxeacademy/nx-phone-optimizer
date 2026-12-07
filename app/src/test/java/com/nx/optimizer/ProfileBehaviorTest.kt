package com.nx.optimizer

import com.nx.optimizer.domain.ProfileBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileBehaviorTest {
    @Test fun refreshIntervalsPerProfile() {
        assertEquals(1_000L, ProfileBehavior.forProfile("Performance").metricsRefreshMs)
        assertEquals(2_000L, ProfileBehavior.forProfile("Balanced").metricsRefreshMs)
        assertEquals(4_000L, ProfileBehavior.forProfile("Battery Saver").metricsRefreshMs)
    }
    @Test fun onlyBatterySaverDimsOnApply() {
        assertEquals(-40, ProfileBehavior.forProfile("Battery Saver").brightnessDeltaOnApply)
        assertEquals(0, ProfileBehavior.forProfile("Performance").brightnessDeltaOnApply)
        assertEquals(0, ProfileBehavior.forProfile("Balanced").brightnessDeltaOnApply)
    }
    @Test fun thermalWarningThresholds() {
        assertTrue(ProfileBehavior.shouldWarnTemp("Performance", 40.0))
        assertFalse(ProfileBehavior.shouldWarnTemp("Performance", 39.9))
        assertTrue(ProfileBehavior.shouldWarnTemp("Balanced", 43.0))
        assertFalse(ProfileBehavior.shouldWarnTemp("Battery Saver", 44.9))
        assertTrue(ProfileBehavior.shouldWarnTemp("Battery Saver", 45.0))
    }
    @Test fun unknownProfileFallsBackToBalanced() {
        assertEquals(ProfileBehavior.forProfile("Balanced"), ProfileBehavior.forProfile("Turbo"))
    }
}
