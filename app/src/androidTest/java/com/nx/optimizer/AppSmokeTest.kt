package com.nx.optimizer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** On-device smoke test: app launches, splash advances to onboarding, no crash. */
@RunWith(AndroidJUnit4::class)
class AppSmokeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    @OptIn(ExperimentalTestApi::class)
    @Test fun appLaunchesToOnboarding() {
        // TCG emulators on shared CI runners can be slow to reach first composition;
        // 60s budget with exact-one-exists semantics (was 10s — flaked in run 47707498585).
        rule.waitUntilExactlyOneExists(hasText("Welcome to NX"), timeoutMillis = 60_000)
        rule.onNodeWithText("Welcome to NX").assertIsDisplayed()
    }
}
