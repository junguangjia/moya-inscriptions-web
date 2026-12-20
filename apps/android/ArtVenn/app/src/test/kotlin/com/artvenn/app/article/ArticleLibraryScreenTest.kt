package com.artvenn.app.article

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ArticleDraft
import com.artvenn.model.ArticleDraftPage
import com.artvenn.model.ArticleDraftSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h690dp-xhdpi")
class ArticleLibraryScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val store = WritingSources()
    private val draft = ArticleDraft(
        store.id, store.actor.id, 3, "山寺题记", null, ArticleCopy().document,
        "draft", 2, "2026-12-01T10:00:00Z", "b".repeat(64),
    )
    private val summary = ArticleDraftSummary(draft.id, draft.ownerId, draft.version, draft.title, draft.coverRefId,
        draft.status, draft.publicVersion, draft.updatedAt, draft.fingerprint)
    private val first = ArticleDraftPage(listOf(summary), null)
    private var visited: String? = null
    private var reads = 0

    private fun show(listPage: suspend (String?) -> ArticleDraftPage) {
        val source = object : ArticleSources by store {
            override suspend fun list(cursor: String?) = listPage(cursor)
            override suspend fun read(id: String): ArticleDraft {
                reads++
                assertEquals(draft.id, id)
                return draft
            }
        }
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.DARK) {
                NativeArticleEditor(ArticleEditorEntry.DRAFTS, source, top = true, confirmed = true,
                    openPublic = { visited = it }, onClose = { error("Unexpected close") })
            }
        }
    }

    private fun stored(copy: ArticleCopy) = runBlocking {
        val file = ArticleLocalDraft(articleId(), Json.encodeToString(ArticleCopy.serializer(), copy), 1, 1)
        assertTrue(store.store(null, file).saved)
    }

    private fun awaitText(text: String) {
        rule.waitUntil(5_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aSlowCloudReadDoesNotBlockOpeningAnUnsyncedLocalRevision() {
        stored(draft.asCopy().copy(title = "离线备忘", modified = true))
        val response = CompletableDeferred<ArticleDraftPage>()
        show { response.await() }
        awaitText("离线备忘")
        rule.onNodeWithText("还没有文章草稿").assertDoesNotExist()
        rule.onNodeWithText("公开版本").assertDoesNotExist()
        rule.onNodeWithText("离线备忘").assertIsEnabled().performClick()
        rule.onNodeWithTag("article-writing").assertIsDisplayed()
        assertFalse(response.isCompleted)
        response.complete(first)
        rule.onNodeWithContentDescription("返回").performClick()
        awaitText("公开版本")
        rule.onNodeWithText("离线备忘").assertIsDisplayed()
        rule.onNodeWithText("山寺题记").assertIsDisplayed()
        assertEquals(0, reads)
    }

    @Test fun retryLoadsSummariesAndThePublicActionNeverOpensTheWritingCopy() {
        var calls = 0
        show {
            calls++
            if (calls == 1) error("Synthetic offline state")
            first
        }
        awaitText("暂时无法读取草稿")
        rule.onNodeWithText("还没有文章草稿").assertDoesNotExist()
        rule.onNodeWithText("重新加载").performClick()
        awaitText("公开版本")
        rule.onNodeWithContentDescription("查看公开版本「山寺题记」").performClick()
        rule.onNodeWithTag("article-library").assertIsDisplayed()
        assertEquals(draft.id, visited)
        assertEquals(0, reads)
        rule.onNodeWithText("山寺题记").performClick()
        rule.onNodeWithTag("article-writing").assertIsDisplayed()
        assertEquals(1, reads)
        assertEquals(2, calls)
    }

    @Test fun removingOnlyTheLocalTwinKeepsTheOnlineDraftAndPublicLink() {
        stored(draft.asCopy())
        show { first }
        awaitText("公开版本")
        rule.onNodeWithText("山寺题记").performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithText("删除云端草稿").assertIsDisplayed()
        rule.onNodeWithText("删除本机草稿").performClick()
        rule.onNodeWithText("删除这份本机草稿？").assertIsDisplayed()
        assertEquals(draft.asCopy().title, store.storedCopy?.title)
        rule.onNodeWithText("确定").performClick()
        rule.onNodeWithText("山寺题记").assertIsDisplayed()
        rule.onNodeWithText("公开版本").assertIsDisplayed()
        assertNull(store.storedCopy)
        assertEquals(0, reads)
    }
}
