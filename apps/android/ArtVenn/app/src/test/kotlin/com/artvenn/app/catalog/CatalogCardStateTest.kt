package com.artvenn.app.catalog

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The 书帖 card and the Search result card read their own state while shown (A2b B21, ruling 15),
 * as every Catalog card of the Web does through apps/web/features/authors/live-catalog-cards.tsx
 * (`useContentActions` per card): signed in, one read on composition and one per revision; a guest
 * card reads nothing.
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

    private fun readsOnceAndAgainOnARevision(content: @Composable () -> Unit) {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_CATALOG), 200, stateJson(likeCount = 1))
        backend.answer(statePath(SOCIAL_CATALOG), 200, stateJson(liked = true, likeCount = 2))
        show(content)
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
        readsOnceAndAgainOnARevision { CalligraphyCard(summary, slotWidthPx = 400f, span = false, onOpen = {}) }
    }

    @Test
    fun aSignedInSearchResultCardReadsItsStateOnceAndAgainOnARevision() {
        readsOnceAndAgainOnARevision { CatalogRowCard(result, onOpen = {}) }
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
