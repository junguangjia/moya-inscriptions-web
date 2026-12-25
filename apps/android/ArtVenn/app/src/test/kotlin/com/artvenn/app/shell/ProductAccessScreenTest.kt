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
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityAnswer
import com.artvenn.reading.account.IdentityChecks
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.SignOutCurrentResult
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.lifecycle.SavedStateHandle
import com.artvenn.app.data.ProductAccessGate
import com.artvenn.model.ProductAccess
import com.artvenn.model.ProductAccessMode
import com.artvenn.model.ProductAccessStanding
import com.artvenn.reading.ProductAccessApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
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
    private var signIns = 0
    private var signOuts = 0
    private var notice by mutableStateOf(AccessNoticeSession())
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
                ProductAccessFrame(view, onRetry = { retries++ }, notice = notice, onSignIn = { signIns++ }, onSignOut = { signOuts++ }) {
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
    fun closedBetaShowsTheNoticeWithItsSignInAction() {
        setFrame(ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1))
        assertEquals(1, noticeCount())
        rule.onNodeWithText("由于艺").assertIsDisplayed()
        rule.onNodeWithText("网站施工中").assert(isHeading()).assertIsDisplayed()
        rule.onNodeWithText("内测请联系博主本人，小红书、B站、抖音、微信都可以。").assertIsDisplayed()
        // A2b B17: sign_in_required offers 登录, which opens the sign-in layer.
        rule.onNodeWithText("登录").assert(isButton).performClick()
        rule.waitForIdle()
        assertEquals(1, signIns)
        rule.onAllNodesWithText("退出登录").assertCountEquals(0)
        rule.onAllNodesWithText("当前账号：", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("重试").assertCountEquals(0)
        rule.onAllNodesWithText("产品", substring = true).assertCountEquals(0)
        assertTrue("Nothing of the product is built under the notice", models.isEmpty())
    }

    @Test
    fun restrictedShowsTheAccountLineAndSignOutOnly() {
        notice = AccessNoticeSession(restricted = true, account = AccountProfile("user-" + "a".repeat(32), "reader", "读者甲"))
        setFrame(ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1))
        rule.onNodeWithText("网站施工中").assert(isHeading()).assertIsDisplayed()
        // 当前账号：<strong>读者甲</strong>（@reader）
        rule.onNodeWithText("当前账号：读者甲（@reader）").assertIsDisplayed()
        rule.onAllNodesWithText("登录").assertCountEquals(0)
        rule.onNodeWithText("退出登录").assert(isButton).performClick()
        rule.waitForIdle()
        assertEquals(1, signOuts)

        // Busy: the button is disabled; failures show the Web copy, a mismatch ruling 28's.
        notice = notice.copy(signOut = AccessSignOut.BUSY)
        rule.waitForIdle()
        rule.onNodeWithText("退出登录").assertIsNotEnabled()
        notice = notice.copy(signOut = AccessSignOut.FAILED)
        rule.waitForIdle()
        rule.onNodeWithText("退出未能确认，请重试。").assertIsDisplayed()
        rule.onNodeWithText("退出登录").assertIsEnabled()
        notice = notice.copy(signOut = AccessSignOut.MISMATCH)
        rule.waitForIdle()
        rule.onNodeWithText("当前账户已变化，请返回后再退出。").assertIsDisplayed()
    }

    @Test
    fun theNoticeSignInOpensTheSignInLayerOverTheNoticeAndBackReturnsToIt() {
        val shell = ShellViewModel(SavedStateHandle())
        val answer = ProductAccess(ProductAccessMode.CLOSED_BETA, ProductAccessStanding.SIGN_IN_REQUIRED)
        val gate = ProductAccessGate(
            CoroutineScope(Dispatchers.Main.immediate),
            ProductAccessApi { answer },
            { true },
            {},
            ProductAccessState.CLOSED_BETA,
        )
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ProductAccessRoute(MutableStateFlow(gate), shell = shell) { Text("产品") }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("登录").assert(isButton).performClick()
        rule.waitForIdle()
        assertEquals(ShellLayer.SignIn(), shell.state.value.topLayer)
        rule.onNodeWithContentDescription("返回原页面").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(emptyList<ShellLayer>(), shell.state.value.layers)
        rule.onNodeWithText("网站施工中").assertIsDisplayed()
        rule.onAllNodesWithText("产品").assertCountEquals(0)
    }

    /** The notices' session: records each sign-out's assertion and answers [result]. */
    private class RecordingSession(initial: IdentityState) : AccessSession {
        override val identity = MutableStateFlow(initial)
        val asserted = mutableListOf<String?>()
        var result = SignOutCurrentResult.FAILED

        override suspend fun signOut(assertedAccountId: String?): SignOutCurrentResult {
            asserted += assertedAccountId
            if (result == SignOutCurrentResult.SIGNED_OUT) identity.value = IdentityChecks.current(identity.value, null, null)
            return result
        }
    }

    private val held = AccountProfile("user-" + "a".repeat(32), "reader", "读者甲")

    private fun confirmed(): IdentityState {
        val (checking, ticket) = IdentityChecks.begin(IdentityChecks.initial(held.id, null))
        return IdentityChecks.answer(checking, ticket!!, IdentityAnswer.Accepted(held)).state
    }

    /** [ProductAccessRoute] on the `restricted` answer with [session]. */
    private fun restrictedRoute(session: AccessSession) {
        val answer = ProductAccess(ProductAccessMode.CLOSED_BETA, ProductAccessStanding.RESTRICTED)
        val gate = ProductAccessGate(
            CoroutineScope(Dispatchers.Main.immediate),
            ProductAccessApi { answer },
            { true },
            {},
            ProductAccessState.CLOSED_BETA,
        )
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ProductAccessRoute(MutableStateFlow(gate), session = session) { Text("产品") }
            }
        }
        // The session question that learns `restricted` (ruling 10).
        gate.onSessionChange()
        rule.waitForIdle()
    }

    private fun tapSignOut() {
        rule.onNodeWithText("退出登录").assert(isButton).performClick()
        rule.waitForIdle()
    }

    @Test
    fun theRouteAssertsTheConfirmedAccountAndShowsAFailure() {
        val session = RecordingSession(confirmed())
        restrictedRoute(session)
        rule.onNodeWithText("当前账号：读者甲（@reader）").assertIsDisplayed()
        tapSignOut()
        assertEquals(listOf<String?>(held.id), session.asserted)
        rule.onNodeWithText("退出未能确认，请重试。").assertIsDisplayed()
        rule.onNodeWithText("退出登录").assertIsEnabled()
    }

    @Test
    fun aReCheckKeepsTheAccountLineAndTheAssertion() {
        val session = RecordingSession(confirmed())
        restrictedRoute(session)
        // A return to the foreground starts a new check (CHECKING): nothing is confirmed now.
        session.identity.value = IdentityChecks.begin(session.identity.value).first
        rule.waitForIdle()
        assertEquals(null, session.identity.value.confirmedAccountId)
        rule.onNodeWithText("当前账号：读者甲（@reader）").assertIsDisplayed()
        session.result = SignOutCurrentResult.MISMATCH
        tapSignOut()
        assertEquals(listOf<String?>(held.id), session.asserted)
        rule.onNodeWithText("当前账户已变化，请返回后再退出。").assertIsDisplayed()

        // An unanswered check keeps the profile too (ruling 2).
        val (checking, ticket) = IdentityChecks.begin(session.identity.value)
        session.identity.value = IdentityChecks.answer(checking, ticket!!, IdentityAnswer.Unanswered).state
        rule.waitForIdle()
        rule.onNodeWithText("当前账号：读者甲（@reader）").assertIsDisplayed()
        tapSignOut()
        assertEquals(listOf<String?>(held.id, held.id), session.asserted)
    }

    @Test
    fun anAccountThatWasNeverNamedSignsOutWithoutAnAssertion() {
        val session = RecordingSession(IdentityChecks.initial(held.id, null))
        restrictedRoute(session)
        rule.onAllNodesWithText("当前账号：", substring = true).assertCountEquals(0)
        tapSignOut()
        assertEquals(listOf<String?>(null), session.asserted)
    }

    @Test
    fun aSignedOutRestrictedAccountLeadsToSignIn() {
        val session = RecordingSession(confirmed()).apply { result = SignOutCurrentResult.SIGNED_OUT }
        restrictedRoute(session)
        tapSignOut()
        assertEquals(listOf<String?>(held.id), session.asserted)
        rule.onAllNodesWithText("退出登录").assertCountEquals(0)
        rule.onAllNodesWithText("当前账号：", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("退出未能确认，请重试。").assertCountEquals(0)
        rule.onNodeWithText("登录").assert(isButton).assertIsDisplayed()
    }

    @Test
    fun aRestrictedAccountThatCouldNotBeNamedHasNoAccountLine() {
        notice = AccessNoticeSession(restricted = true, account = null)
        setFrame(ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1))
        rule.onAllNodesWithText("当前账号：", substring = true).assertCountEquals(0)
        rule.onNodeWithText("退出登录").assertIsDisplayed()
    }

    @Test
    fun aSessionResetRebuildsTheProduct() {
        var resets by mutableStateOf(0)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ProductAccessFrame(ProductAccessView(), onRetry = {}, resets = resets) {
                    val model: ProbeModel = viewModel()
                    if (models.lastOrNull() !== model) models += model
                    val build = remember { ++builds }
                    Text("产品 $build")
                }
            }
        }
        rule.onNodeWithText("产品 1").assertIsDisplayed()
        resets = 1
        rule.waitForIdle()
        rule.onNodeWithText("产品 2").assertIsDisplayed()
        assertEquals(2, models.size)
        assertTrue("The previous product's ViewModels are cleared", models.first().cleared)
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
