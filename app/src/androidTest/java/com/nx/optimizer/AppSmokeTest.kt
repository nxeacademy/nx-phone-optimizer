package com.nx.optimizer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** On-device smoke test: app launches, splash advances to onboarding, no crash. */
@RunWith(AndroidJUnit4::class)
class AppSmokeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    @Test fun appLaunchesToOnboarding() {
        rule.waitUntil(timeoutMillis = 10_000) {
            try { rule.onNodeWithText("Welcome to NX").fetchSemanticsNode() != null } catch (e: Exception) { false }
        }
        rule.onNodeWithText("Welcome to NX").assertIsDisplayed()
    }
}
