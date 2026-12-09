package com.artvenn.app

import android.os.Looper
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.junit.Assert.fail
import org.robolectric.Shadows.shadowOf

// Waits for conditions fed by background threads (A2b slice 10 hardening). On Robolectric the test
// thread is the main thread and nothing else runs its Looper: `waitUntil` alone only advances the
// Compose clock, so work posted to the main thread from another thread (a read answered on the IO
// dispatcher and applied on `Dispatchers.Main`, a ViewModel state update, a refusal reaching the
// product access gate) would wait for the next `waitForIdle` and, when it arrives after the last
// one, forever. These helpers run the main Looper before each check. Conditions that read the UI
// tree keep `waitUntil`, which idles Compose itself.

/** How long a wait may take before it fails: generous under machine load; it only bounds a hang. */
internal const val MAIN_LOOPER_WAIT_MS: Long = 30_000L

/** Waits until [condition] holds, running the main Looper before each check. */
internal fun ComposeTestRule.waitWithMainLooper(timeoutMs: Long = MAIN_LOOPER_WAIT_MS, condition: () -> Boolean) {
    waitUntil(timeoutMs) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }
}

/** [waitWithMainLooper] for a test without a Compose rule: polls every [pollMs]. */
internal fun waitWithMainLooper(timeoutMs: Long = MAIN_LOOPER_WAIT_MS, pollMs: Long = 10L, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        Thread.sleep(pollMs)
    }
    fail("condition not met within $timeoutMs ms")
}
