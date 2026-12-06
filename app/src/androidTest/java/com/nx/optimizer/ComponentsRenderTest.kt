package com.nx.optimizer

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nx.optimizer.presentation.components.EmptyState
import com.nx.optimizer.presentation.components.ErrorState
import com.nx.optimizer.presentation.components.GlassCard
import com.nx.optimizer.presentation.components.LoadingShimmer
import com.nx.optimizer.presentation.components.StatTile
import com.nx.optimizer.presentation.theme.NXOptimizerTheme
import com.nx.optimizer.presentation.theme.NxAmber
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device render tests for the advanced components in
 * `presentation/components/AdvancedCards.kt`: each composable is hosted in
 * isolation under the real theme (same pattern as ChartsRenderTest) and its
 * user-visible text / click behaviour is asserted through semantics.
 */
@RunWith(AndroidJUnit4::class)
class ComponentsRenderTest {
    @get:Rule val rule = createComposeRule()

    @Test fun statTileHigherShowsUpArrowDelta() {
        rule.setContent {
            NXOptimizerTheme {
                StatTile(label = "Health score", value = "90", currentValue = 90f, previousValue = 80f)
            }
        }
        rule.onNodeWithText("Health score").assertIsDisplayed()
        rule.onNodeWithText("90").assertIsDisplayed()
        // Delta line format is "▲ +10 (+12.5%) vs previous" for 80 -> 90.
        rule.onNodeWithText("▲", substring = true).assertIsDisplayed()
        rule.onNodeWithText("vs previous", substring = true).assertIsDisplayed()
    }

    @Test fun statTileLowerShowsDownArrowDelta() {
        rule.setContent {
            NXOptimizerTheme {
                StatTile(label = "CPU load", value = "40%", currentValue = 40f, previousValue = 50f, unit = "%")
            }
        }
        rule.onNodeWithText("CPU load").assertIsDisplayed()
        rule.onNodeWithText("40%").assertIsDisplayed()
        // Delta line format is "▼ -10% (-20.0%) vs previous" for 50 -> 40.
        rule.onNodeWithText("▼", substring = true).assertIsDisplayed()
    }

    @Test fun statTileNoPreviousShowsPlaceholder() {
        rule.setContent {
            NXOptimizerTheme {
                StatTile(label = "Battery", value = "82%", currentValue = 82f, previousValue = null)
            }
        }
        rule.onNodeWithText("Battery").assertIsDisplayed()
        rule.onNodeWithText("no previous sample").assertIsDisplayed()
    }

    @Test fun emptyStateShowsTitleAndMessage() {
        rule.setContent {
            NXOptimizerTheme {
                EmptyState(title = "No scans yet", message = "Run your first optimization scan to see results here.")
            }
        }
        rule.onNodeWithText("No scans yet").assertIsDisplayed()
        rule.onNodeWithText("Run your first optimization scan to see results here.").assertIsDisplayed()
    }

    @Test fun errorStateShowsMessageAndRetryFiresCallback() {
        var retried = false
        rule.setContent {
            NXOptimizerTheme {
                ErrorState(message = "Native engine failed to start", onRetry = { retried = true })
            }
        }
        rule.onNodeWithText("Something went wrong").assertIsDisplayed()
        rule.onNodeWithText("Native engine failed to start").assertIsDisplayed()
        rule.onNodeWithText("Retry").assertIsDisplayed()
        rule.onNodeWithText("Retry").performClick()
        assertTrue("Retry click must invoke the onRetry callback", retried)
    }

    @Test fun loadingShimmerComposesWithoutCrash() {
        rule.setContent {
            NXOptimizerTheme {
                LoadingShimmer(rows = 3)
            }
        }
        // The shimmer has no text semantics; the root node existing and being
        // displayed proves the animated placeholder composed and laid out.
        rule.onRoot().assertIsDisplayed()
    }

    @Test fun glassCardAccentOverloadRendersContent() {
        rule.setContent {
            NXOptimizerTheme {
                GlassCard(accent = NxAmber) {
                    Text("Glass card content")
                }
            }
        }
        rule.onNodeWithText("Glass card content").assertIsDisplayed()
    }
}
