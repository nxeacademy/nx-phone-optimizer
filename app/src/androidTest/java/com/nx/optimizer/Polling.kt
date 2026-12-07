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
