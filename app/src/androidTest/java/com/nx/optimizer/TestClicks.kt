package com.nx.optimizer

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click

/**
 * Real-touch click for navigation-bar tabs and list rows.
 *
 * Semantics performClick() on NavigationBarItem nodes intermittently no-ops
 * on the CI emulator (the app then sits idle on the previous screen for the
 * full polling timeout — observed alternately on the Games tab in
 * NavigationTest and the All tab in HubNavigationTest across runs
 * 47742141485 / 47746128656 / 47748134196 / 47750154860, while Button clicks
 * via performClick, e.g. onboarding Skip, never failed). A touch injection
 * goes through the real input pipeline, like a user's tap.
 */
fun AndroidComposeTestRule<*, *>.clickNodeWithTouch(matcher: SemanticsMatcher) {
    onNode(matcher).performTouchInput { click(center) }
}
