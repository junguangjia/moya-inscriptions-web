package com.artvenn.app.catalog

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.artvenn.app.actions.CONTENT_ACTIONS_TAG
import com.artvenn.app.actions.DetailContentActions
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.LocalSocialState
import com.artvenn.app.data.SOCIAL_CATALOG
import com.artvenn.app.data.ScriptedBackend
import com.artvenn.app.data.idleUntil
import com.artvenn.app.data.settle
import com.artvenn.app.data.signInAndConfirm
import com.artvenn.app.data.socialGraph
import com.artvenn.app.data.stateJson
import com.artvenn.app.data.statePath
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogMatchKind
import com.artvenn.model.CatalogSearchItem
import com.artvenn.model.CatalogSummary
import com.artvenn.reading.FeedLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Hidden controls do not read state while the reader browses. Both entry points
 * must still read once when Detail exposes counts, and once per revision there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogCardStateTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val backend = ScriptedBackend()
    private val graph = socialGraph(backend)

    private val summary = CatalogSummary(SOCIAL_CATALOG.id, CatalogKind.CALLIGRAPHY, "合成书帖", emptyList())
    private val result = CatalogSearchItem(SOCIAL_CATALOG.id, CatalogKind.CALLIGRAPHY, "合成书帖", emptyList(), CatalogMatchKind.entries.first())

    private fun show(content: @Composable () -> Unit) {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalContentActions provides graph.contentActionsHandle,
                    LocalSocialState provides graph.socialStateHandle,
                ) { content() }
            }
        }
        rule.waitForIdle()
    }

    private fun waitFor(condition: () -> Boolean) {
        idleUntil(WAIT_MS, condition)
        rule.waitForIdle()
    }

    private fun readsOnceAndAgainOnARevision(card: @Composable (() -> Unit) -> Unit) {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_CATALOG), 200, stateJson(likeCount = 1))
        backend.answer(statePath(SOCIAL_CATALOG), 200, stateJson(liked = true, likeCount = 2))
        val opened = mutableStateOf(false)
        show {
            if (opened.value) DetailContentActions(SOCIAL_CATALOG, "合成书帖", FeedLayout.SINGLE)
            else card { opened.value = true }
        }
        rule.runOnIdle { graph.revisions.bump() }
        settle(timeoutMillis = WAIT_MS) { backend.seen.size }
        rule.waitForIdle()
        assertTrue(backend.calls(statePath(SOCIAL_CATALOG)).isEmpty())
        rule.onNodeWithContentDescription("打开合成书帖").performClick()
        // Commit the destination's composition before waiting on its asynchronous read.
        rule.waitForIdle()
        rule.onNodeWithTag(CONTENT_ACTIONS_TAG).assertExists()
        waitFor { backend.calls(statePath(SOCIAL_CATALOG)).isNotEmpty() }
        rule.waitForIdle()
        assertEquals(1, backend.calls(statePath(SOCIAL_CATALOG)).size)
        rule.runOnIdle { graph.revisions.bump() }
        waitFor { backend.calls(statePath(SOCIAL_CATALOG)).size == 2 }
        rule.waitForIdle()
        assertEquals(2, backend.calls(statePath(SOCIAL_CATALOG)).size)
    }

    @Test
    fun aSignedInCalligraphyCardReadsItsStateOnceAndAgainOnARevision() {
        readsOnceAndAgainOnARevision { open -> CalligraphyCard(summary, slotWidthPx = 400f, span = false, onOpen = open) }
    }

    @Test
    fun aSignedInSearchResultCardReadsItsStateOnceAndAgainOnARevision() {
        readsOnceAndAgainOnARevision { open -> CatalogRowCard(result, onOpen = open) }
    }

    @Test
    fun aGuestCalligraphyCardReadsNoState() {
        show { CalligraphyCard(summary, slotWidthPx = 400f, span = false, onOpen = {}) }
        rule.runOnIdle { graph.revisions.bump() }
        settle(timeoutMillis = WAIT_MS) { backend.seen.size }
        rule.waitForIdle()
        assertTrue(backend.calls(statePath(SOCIAL_CATALOG)).isEmpty())
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
