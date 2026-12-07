package com.nx.optimizer

import org.junit.Assert.fail

/**
 * Sleep-based condition polling for instrumentation tests.
 *
 * Why not ComposeTestRule.waitUntil: with this Compose BOM + Navigation 2.9,
 * waitUntil's idle-sync pumps pending main-looper work ON the test thread;
 * Navigation's back-stack pop then executes off the main thread and crashes
 * with "LifecycleRegistry.setCurrentState must be called on the main thread"
 * (CI runs 47710792797 and 47725029445). Plain Thread.sleep polling never
 * touches the main looper — the app navigates on its own main thread, exactly
 * as it does for real users — and fetchSemanticsNodes() reads the current
 * semantics tree without syncing or throwing.
 */
fun awaitCondition(description: String, timeoutMillis: Long = 60_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    while (System.currentTimeMillis() < deadline) {
        if (runCatching { condition() }.getOrDefault(false)) return
        Thread.sleep(250)
    }
    if (!runCatching { condition() }.getOrDefault(false)) {
        fail("Timed out after ${timeoutMillis}ms waiting for: $description")
    }
}

/**
 * Same polling, but each round also calls [waitForIdle] on the compose rule.
 * Needed for flows driven by the composition's frame clock (the splash
 * screen's delay(1200) before it navigates): with sleep-only polling the
 * MainTestClock never advances and the delay never elapses (CI run
 * 47726945635 — activity RESUMED, no crash, onboarding never composed).
 * waitForIdle syncs through Espresso's main-looper queue, so the app's own
 * main thread performs the navigation itself.
 */
fun awaitConditionWithIdle(
    rule: androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>,
    description: String,
    timeoutMillis: Long = 60_000,
    condition: () -> Boolean
) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    while (System.currentTimeMillis() < deadline) {
        if (runCatching { condition() }.getOrDefault(false)) return
        runCatching { rule.waitForIdle() }
        Thread.sleep(200)
    }
    if (!runCatching { condition() }.getOrDefault(false)) {
        fail("Timed out after ${timeoutMillis}ms waiting for: $description")
    }
}

/**
 * Click-and-retry navigation driver: performs [click], polls [condition],
 * and re-clicks every ~2s until the condition holds or the deadline passes.
 *
 * Why: on the CI emulator, a single tap on a bottom-navigation item is
 * intermittently lost (window-focus races between sequentially launched
 * test activities) — the app then sits idle on the previous screen for the
 * whole timeout. This was observed alternately on the Games tab
 * (NavigationTest) and the All tab (HubNavigationTest) across many runs,
 * with both semantics clicks and touch injection. Re-clicking is safe:
 * tab navigation is idempotent (the app's open() guard ignores navigating
 * to the current route).
 */
fun awaitNavigation(
    rule: androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>,
    description: String,
    timeoutMillis: Long = 90_000,
    click: () -> Unit,
    condition: () -> Boolean
) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    var lastClick = 0L
    while (System.currentTimeMillis() < deadline) {
        if (runCatching { condition() }.getOrDefault(false)) return
        if (System.currentTimeMillis() - lastClick > 2_000) {
            runCatching { click() }
            lastClick = System.currentTimeMillis()
        }
        runCatching { rule.waitForIdle() }
        Thread.sleep(250)
    }
    if (!runCatching { condition() }.getOrDefault(false)) {
        fail("Timed out after ${timeoutMillis}ms waiting for: $description")
    }
}
