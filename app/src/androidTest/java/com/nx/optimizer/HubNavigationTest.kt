package com.nx.optimizer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end hub navigation test on device: onboarding Skip -> bottom "All"
 * tab -> module hub -> "Benchmark Center" row -> Benchmark screen -> system
 * back -> hub again. Uses the same manual semantics-polling waitUntil pattern
 * as AppSmokeTest / NavigationTest (never waitUntilExactlyOneExists — see the
 * history note in AppSmokeTest).
 */
@RunWith(AndroidJUnit4::class)
class HubNavigationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun exists(text: String, substring: Boolean = false): Boolean =
        rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    @Test fun hubOpensBenchmarkAndBackReturnsToHub() {
        // 1) Splash resolves to onboarding (first run) or straight to the dashboard
        // shell (shared install: another test may already have completed onboarding —
        // class execution order is not guaranteed). Skip only when onboarding shows.
        // 120s budget: the first activity after install pays dexopt/profile-install
        // costs on the TCG emulator (observed 60s timeouts in CI).
        awaitConditionWithIdle(rule, "splash resolves", timeoutMillis = 120_000) { exists("Welcome to NX") || exists("Home") }
        if (exists("Welcome to NX")) rule.onNodeWithText("Skip").performClick()
        awaitConditionWithIdle(rule, "dashboard", timeoutMillis = 60_000) { exists("Home") }

        // 2) Bottom "All" tab opens the module hub. Matched by text + click action:
        // a plain text match can resolve to a non-clickable node and silently
        // no-op (same failure NavigationTest had on the Games tab, run 47742141485).
        try {
            awaitNavigation(rule, "hub", timeoutMillis = 90_000,
                click = { rule.clickNodeWithTouch(hasText("All") and hasClickAction()) }) { exists("All Modules (26 screens)") }
        } catch (e: AssertionError) {
            try { rule.onRoot(useUnmergedTree = true).printToLog("NXHUB") } catch (t: Throwable) { android.util.Log.e("NXHUB", "dump failed", t) }
            throw e
        }
        rule.onNodeWithText("All Modules (26 screens)").assertIsDisplayed()

        // 3) Scroll the hub list to the Benchmark row (row text is
        // "20.  Benchmark Center") and tap it.
        awaitNavigation(rule, "benchmark screen", timeoutMillis = 90_000,
            click = {
                runCatching { rule.onNode(hasScrollAction()).performScrollToNode(hasText("Benchmark Center", substring = true)) }
                rule.clickNodeWithTouch(hasText("Benchmark Center", substring = true) and hasClickAction())
            }) { exists("Run benchmark", substring = true) || exists("Native engine unavailable") }

        // 4) Benchmark screen reached: its title is composed there.
        rule.onNodeWithText("Benchmark Center", substring = true).assertIsDisplayed()

        // 5) System back returns to the hub. "Benchmark Center" also exists
        // on the hub itself, so prove we left the Benchmark screen by its
        // benchmark-only button labels disappearing; then scroll back to
        // the top so the hub title is composed again and assert it.
        var act: MainActivity? = null
        rule.activityRule.scenario.onActivity { act = it }
        rule.runOnUiThread { act!!.onBackPressedDispatcher.onBackPressed() }
        awaitConditionWithIdle(rule, "back to hub", timeoutMillis = 30_000) {
            !exists("Run benchmark", substring = true) && !exists("Native engine unavailable") &&
                !exists("Run extended suite", substring = true)
        }
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("All Modules (26 screens)"))
        rule.onNodeWithText("All Modules (26 screens)").assertIsDisplayed()
    }
}
