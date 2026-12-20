package com.artvenn.app.article

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class NativeArticleEditorTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val source = WritingSources()

    @Test fun opensOnTheWritingSurfaceAndPreviewsWithoutAnyServerOrBrowserRequest() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                NativeArticleEditor(ArticleEditorEntry.NEW, source, top = true, confirmed = true,
                    openPublic = { error("Unexpected browser") }, onClose = { error("Unexpected close") })
            }
        }
        rule.onNodeWithTag("article-editor-web-view").assertDoesNotExist()
        rule.onNodeWithContentDescription("投稿").assertIsNotEnabled()
        rule.onNodeWithText("投稿").assertDoesNotExist()
        rule.onNodeWithTag("article-title").performTextInput("山间题记")
        rule.onNodeWithTag("article-block-0").performTextInput("山石之间，留有一行小字。")
        rule.onNodeWithContentDescription("加粗").performClick()
        rule.onNodeWithTag("article-block-0").performTextInput("石上清音")
        rule.onNodeWithContentDescription("插入图片").assertIsDisplayed()
        rule.onNodeWithContentDescription("投稿").assertIsEnabled()
        rule.onNodeWithContentDescription("预览").performClick()
        rule.onNodeWithText("山间题记").assertIsDisplayed()
        rule.onNodeWithText("山石之间，留有一行小字。石上清音").assertIsDisplayed()
        rule.onNodeWithContentDescription("投稿").performClick()
        rule.onNodeWithText("确认投稿？通过后将公开显示。").assertIsDisplayed()
        assertTrue(source.remote.isEmpty())
    }

    @Test fun previewBackDuringAccountRecheckReturnsToEditorAndKeepsPhotoExitGuard() {
        val blank = ArticleCopy(title = "临时配图")
        val draft = blank.insert(blank.blocks.first().id, "media-item-" + "f".repeat(32), uploaded = true)
        runBlocking {
            source.store(null, ArticleLocalDraft(articleId(), Json.encodeToString(ArticleCopy.serializer(), draft), 1, 1))
        }
        val verified = mutableStateOf(true)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                NativeArticleEditor(ArticleEditorEntry.DRAFTS, source, top = true, confirmed = verified.value,
                    openPublic = { error("Unexpected browser") }, onClose = { error("Unexpected close") })
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("临时配图").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("临时配图").performClick()
        rule.onNodeWithContentDescription("预览").performClick()
        rule.runOnIdle { verified.value = false; source.active = false }
        rule.onNodeWithContentDescription("返回").performClick()
        rule.onNodeWithTag("article-writing").assertIsDisplayed()
        rule.onNodeWithContentDescription("返回").performClick()
        rule.onNodeWithText("仅存本机").assertIsDisplayed()
        rule.onNodeWithText("保存云端草稿").assertIsNotEnabled()
        assertTrue(source.sent.isEmpty())
    }

    @Test fun emptyLibraryOffersCreationWithoutAnyBrowserDetour() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.DARK) {
                NativeArticleEditor(ArticleEditorEntry.DRAFTS, source, top = true, confirmed = true,
                    openPublic = { error("No public version") }, onClose = {})
            }
        }
        rule.onNodeWithTag("article-legacy").assertDoesNotExist()
        rule.onNodeWithTag("article-editor-web-view").assertDoesNotExist()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("还没有文章草稿").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("新建专题文章").performClick()
        rule.onNodeWithTag("article-title").assertIsDisplayed()
        rule.onNodeWithContentDescription("返回").performClick()
        rule.onNodeWithTag("article-library").assertIsDisplayed()
        assertTrue(source.sent.isEmpty())
    }
}
