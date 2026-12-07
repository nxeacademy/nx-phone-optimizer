package com.nx.optimizer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end navigation test on device: after onboarding is visible, tapping
 * through Skip lands on the dashboard, and the bottom tabs switch screens.
 * Runs against the real app (real Room/DataStore), like AppSmokeTest.
 */
@RunWith(AndroidJUnit4::class)
class NavigationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun onboardingSkipReachesDashboardAndTabsWork() {
        awaitConditionWithIdle(rule, "step", timeoutMillis = 60_000) {
            rule.onAllNodesWithText("Welcome to NX").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Skip").performClick()
        // Bottom tab labels are Home/Games/Security/Battery/All (MainActivity TABS).
        awaitConditionWithIdle(rule, "step", timeoutMillis = 30_000) {
            try { rule.onNodeWithText("Home").fetchSemanticsNode() != null } catch (e: Exception) { false }
        }
        rule.onNodeWithText("Home").assertIsDisplayed()
        // Switch to the Games tab and back — both destinations must compose.
        rule.onNodeWithText("Games").performClick()
        awaitConditionWithIdle(rule, "step", timeoutMillis = 30_000) {
            try { rule.onNodeWithText("Game Library").fetchSemanticsNode() != null } catch (e: Exception) { false }
        }
        rule.onNodeWithText("Home").performClick()
    }
}
