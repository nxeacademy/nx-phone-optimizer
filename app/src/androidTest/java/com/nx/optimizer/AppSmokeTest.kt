package com.nx.optimizer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** On-device smoke test: app launches, splash advances to onboarding, no crash.
 * History: the original 10s waitUntil passed (run 47704387246). A switch to
 * waitUntilExactlyOneExists (run 47710792797) failed in ~2s with
 * "IllegalStateException: Method setCurrentState must be called on the main thread"
 * from LifecycleRegistry — that API syncs lifecycle state off the main thread with
 * this Compose BOM. So: manual semantics polling on the test thread (which never
 * touches the lifecycle), with a generous 60s budget for slow TCG emulators. */
@RunWith(AndroidJUnit4::class)
class AppSmokeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    @Test fun appLaunchesToOnboarding() {
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.onAllNodesWithText("Welcome to NX").fetchSemanticsNodes().isNotEmpty()
        }
        // Diagnostic: dump the semantics tree to logcat so a failure shows what WAS on screen.
        try { rule.onRoot().printToLog("NXSMOKE") } catch (e: Exception) { android.util.Log.e("NXSMOKE", "tree dump failed", e) }
        rule.onNodeWithText("Welcome to NX").assertIsDisplayed()
    }
}
