package com.nx.optimizer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end navigation: splash -> (onboarding Skip, first run) -> dashboard
 * shell -> Games tab -> back to Home.
 *
 * State note: instrumentation classes share one app install, and
 * HubNavigationTest (alphabetically earlier) completes onboarding, which
 * persists onboarded=true in DataStore. This test is therefore state-agnostic:
 * it accepts either entry (onboarding OR straight to dashboard), performs the
 * Skip only when onboarding is actually shown, and then verifies the tabs.
 * Polling uses awaitConditionWithIdle — never ComposeTestRule.waitUntil (see
 * Polling.kt for the Navigation 2.9 main-thread crash it causes).
 */
@RunWith(AndroidJUnit4::class)
class NavigationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun exists(text: String): Boolean =
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test fun onboardingSkipReachesDashboardAndTabsWork() {
        // Splash resolves to onboarding (first run) or dashboard (returning user).
        awaitConditionWithIdle(rule, "splash resolves", timeoutMillis = 120_000) {
            exists("Welcome to NX") || exists("Home")
        }
        if (exists("Welcome to NX")) {
            rule.onNodeWithText("Skip").performClick()
        }
        // Bottom tab labels are Home/Games/Security/Battery/All (MainActivity TABS).
        awaitConditionWithIdle(rule, "dashboard shell", timeoutMillis = 30_000) { exists("Home") }
        rule.onNodeWithText("Home").assertIsDisplayed()
        // Switch to the Games tab and back — both destinations must compose.
        // The tab is matched by text AND click action: a plain text match could
        // resolve to a non-clickable node and silently no-op (observed in CI:
        // the app sat idle on the dashboard for the full timeout).
        rule.clickNodeWithTouch(hasText("Games") and hasClickAction())
        try {
            awaitConditionWithIdle(rule, "games tab", timeoutMillis = 90_000) { exists("Game Library") }
        } catch (e: AssertionError) {
            // Diagnostic: dump the full tree so the CI logcat shows what was on
            // screen and where the Games tab node actually sits.
            try { rule.onRoot(useUnmergedTree = true).printToLog("NXNAV") } catch (t: Throwable) { android.util.Log.e("NXNAV", "dump failed", t) }
            throw e
        }
        rule.clickNodeWithTouch(hasText("Home") and hasClickAction())
        awaitConditionWithIdle(rule, "back home", timeoutMillis = 30_000) { exists("Home") }
    }
}
