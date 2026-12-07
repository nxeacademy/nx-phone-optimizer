package com.nx.optimizer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device smoke test: the app launches, the splash resolves, and a real
 * screen composes without crashing.
 *
 * State-agnostic entry: instrumentation classes share one app install and
 * class order is not guaranteed — if another test already completed
 * onboarding, the splash goes straight to the dashboard. Both outcomes prove
 * the launch works; the test accepts whichever the app presents.
 *
 * History (why the polling looks like this): the original waitUntil passed in
 * the v1.0 era (run 47704387246). With Compose BOM 2025.10 + Navigation 2.9,
 * ComposeTestRule.waitUntil pumps the splash navigation onto the test thread
 * and crashes LifecycleRegistry's main-thread check (runs 47710792797,
 * 47725029445); sleep-only polling never advances the splash work (frozen
 * splash, run 47726945635). awaitConditionWithIdle (Polling.kt) is the
 * pattern that passes: Espresso-backed idle rounds, app navigates on its own
 * main thread. The splash itself no longer uses a frame-clock delay.
 */
@RunWith(AndroidJUnit4::class)
class AppSmokeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun appLaunchesPastSplash() {
        awaitConditionWithIdle(rule, "splash resolves to onboarding or dashboard", timeoutMillis = 120_000) {
            rule.onAllNodesWithText("Welcome to NX").fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodesWithText("Home").fetchSemanticsNodes().isNotEmpty()
        }
        val onOnboarding = rule.onAllNodesWithText("Welcome to NX").fetchSemanticsNodes().isNotEmpty()
        if (onOnboarding) {
            rule.onNodeWithText("Welcome to NX").assertIsDisplayed()
        } else {
            rule.onNodeWithText("Home").assertIsDisplayed()
        }
    }
}
