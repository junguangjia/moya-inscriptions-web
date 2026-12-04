package com.artvenn.app.qa

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.MainActivity
import com.artvenn.app.StartupTestApplication
import com.artvenn.app.showsDiscoverList
import com.artvenn.model.PublicApiOperation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P5 (acceptance criterion 6): launching the product activity creates no QA source. The fixture
 * reads, [QaSources] and the QA image pipeline belong to the QA entry alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = StartupTestApplication::class)
class QaStartupIsolationTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun `the product launch creates no QA source`() {
        val app = ApplicationProvider.getApplicationContext<StartupTestApplication>()
        val before = QaCreations.total
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.waitUntil(WAIT_MS) { rule.showsDiscoverList() }
            rule.waitUntil(WAIT_MS) { app.records.any { it.operation == PublicApiOperation.SERVE_DISCOVER_QUEUE } }
            rule.waitForIdle()
            assertEquals(before, QaCreations.total)
        }
        // The counter does count: the QA entry's pipeline is one creation.
        QaMedia.pipeline(app)
        assertEquals(before + 1, QaCreations.total)
    }

    private companion object {
        const val WAIT_MS = 30_000L // generous under machine load; only bounds a hang
    }
}
