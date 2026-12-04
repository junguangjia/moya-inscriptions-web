package com.artvenn.app.shell

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.ProductAccessState
import com.artvenn.reading.ProductAccessView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The product access notice in place of the product (N16, r6 ruling 10; product-access-notice.tsx
 * and page.test.tsx "renders only the notice"): closed beta shows 网站施工中 without 登录,
 * unavailable shows 暂时无法访问 with 重试, public mode shows only the product, and a reload
 * rebuilds the product with new state and ViewModels.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProductAccessScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var view by mutableStateOf(ProductAccessView())
    private var retries = 0
    private var builds = 0
    private val models = mutableListOf<ProbeModel>()

    /** A product ViewModel: one per product build. */
    class ProbeModel : ViewModel() {
        var cleared = false

        override fun onCleared() {
            cleared = true
        }
    }

    private fun setFrame(initial: ProductAccessView) {
        view = initial
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ProductAccessFrame(view, onRetry = { retries++ }) {
                    val model: ProbeModel = viewModel()
                    if (models.lastOrNull() !== model) models += model
                    // Composition state: a product build counts itself once.
                    val build = remember { ++builds }
                    Text("产品 $build")
                }
            }
        }
        rule.waitForIdle()
    }

    private fun noticeCount() = rule.onAllNodesWithTag(PRODUCT_ACCESS_NOTICE_TAG).fetchSemanticsNodes().size

    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test
    fun publicModeShowsOnlyTheProduct() {
        setFrame(ProductAccessView())
        rule.onNodeWithText("产品 1").assertIsDisplayed()
        assertEquals(0, noticeCount())
        rule.onAllNodesWithText("网站施工中").assertCountEquals(0)
        rule.onAllNodesWithText("暂时无法访问").assertCountEquals(0)
    }

    @Test
    fun closedBetaShowsTheNoticeWithoutItsSignInAction() {
        setFrame(ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1))
        assertEquals(1, noticeCount())
        rule.onNodeWithText("由于艺").assertIsDisplayed()
        rule.onNodeWithText("网站施工中").assert(isHeading()).assertIsDisplayed()
        rule.onNodeWithText("内测请联系博主本人，小红书、B站、抖音、微信都可以。").assertIsDisplayed()
        rule.onAllNodesWithText("登录").assertCountEquals(0)
        rule.onAllNodesWithText("重试").assertCountEquals(0)
        rule.onAllNodesWithText("产品", substring = true).assertCountEquals(0)
        assertTrue("Nothing of the product is built under the notice", models.isEmpty())
    }

    @Test
    fun unavailableShowsTheNoticeWithRetry() {
        setFrame(ProductAccessView(ProductAccessState.UNAVAILABLE))
        rule.onNodeWithText("暂时无法访问").assert(isHeading()).assertIsDisplayed()
        rule.onNodeWithText("服务暂时不可用，请稍后再试。").assertIsDisplayed()
        rule.onNodeWithText("重试").assert(isButton).performClick()
        rule.waitForIdle()
        assertEquals(1, retries)
        rule.onAllNodesWithText("登录").assertCountEquals(0)
    }

    @Test
    fun aReloadRebuildsTheProductFromNothing() {
        setFrame(ProductAccessView())
        val first = models.single()
        // The same view (a rotation, an unchanged answer) keeps the product.
        view = ProductAccessView()
        rule.waitForIdle()
        assertSame(first, models.single())
        rule.onNodeWithText("产品 1").assertIsDisplayed()

        // A changed answer to a notice drops the product and its ViewModels.
        view = ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1)
        rule.waitForIdle()
        assertEquals(1, noticeCount())
        assertTrue(first.cleared)

        // Back to public: a new product, with new state and a new ViewModel.
        view = ProductAccessView(ProductAccessState.PUBLIC, reloads = 2)
        rule.waitForIdle()
        assertEquals(0, noticeCount())
        rule.onNodeWithText("产品 2").assertIsDisplayed()
        assertEquals(2, models.size)
        assertNotSame(first, models.last())
    }
}
