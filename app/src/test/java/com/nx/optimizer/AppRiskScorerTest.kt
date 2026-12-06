package com.nx.optimizer

import com.nx.optimizer.domain.AppRiskScorer
import com.nx.optimizer.platform.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRiskScorerTest {
    private fun app(perms: List<String> = emptyList(), installer: String? = "com.android.vending",
                    targetSdk: Int = 35, system: Boolean = false, pkg: String = "com.example.x") =
        AppEntry(packageName = pkg, label = "X", isSystem = system, versionName = "1.0",
            targetSdk = targetSdk, requestedPermissions = perms, installerPackage = installer)

    @Test fun cleanAppScoresZero() {
        val r = AppRiskScorer.assess(app())
        assertEquals(0, r.score); assertEquals("Low", r.band); assertTrue(r.reasons.isEmpty())
    }
    @Test fun sensitivePermissionsAddUp() {
        val r = AppRiskScorer.assess(app(perms = listOf("android.permission.CAMERA", "android.permission.RECORD_AUDIO", "android.permission.ACCESS_FINE_LOCATION")))
        assertEquals(24, r.score); assertEquals("Moderate", r.band)
    }
    @Test fun sideloadedLegacyAppIsHigh() {
        val r = AppRiskScorer.assess(app(
            perms = listOf("android.permission.CAMERA", "android.permission.READ_SMS", "android.permission.READ_CONTACTS", "android.permission.RECORD_AUDIO"),
            installer = "com.unknown.store", targetSdk = 23))
        assertEquals(32 + 20 + 15, r.score); assertEquals("High", r.band)
    }
    @Test fun systemAppDiscountFlooredAtZero() {
        val r = AppRiskScorer.assess(app(perms = listOf("android.permission.CAMERA"), system = true))
        assertEquals(0, r.score)
    }
    @Test fun rankWorstFirst() {
        val ranked = AppRiskScorer.rank(listOf(app(pkg = "a"), app(pkg = "b", installer = "x.y")))
        assertEquals("b", ranked.first().first.packageName)
    }
    @Test fun bandBoundaries() {
        assertEquals("Low", AppRiskScorer.bandFor(19)); assertEquals("Moderate", AppRiskScorer.bandFor(20))
        assertEquals("Elevated", AppRiskScorer.bandFor(40)); assertEquals("High", AppRiskScorer.bandFor(60))
    }
}
