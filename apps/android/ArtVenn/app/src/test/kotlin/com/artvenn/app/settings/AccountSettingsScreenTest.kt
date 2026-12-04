package com.artvenn.app.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.SettingsChild
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ListPrivacy
import com.artvenn.reading.account.AccountRow
import com.artvenn.reading.account.AccountsListing
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.FactorAction
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.SignOutCurrentResult
import com.artvenn.reading.social.PrivacyList
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The signed-in and guest Settings pages: their states, copy and navigation (A2b B11 to B16, B27 to B29, B33). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountSettingsScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var shell by mutableStateOf(ShellState())

    private fun settingsAt(child: SettingsChild? = null) =
        ShellState(destination = Destination.USER, layers = listOf(ShellLayer.Settings(child)))

    private fun show(account: FakeAccountSettingsSources, initial: ShellState = settingsAt(), settings: FakeSettingsSources = FakeSettingsSources()) {
        shell = initial
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalSettingsSources provides lazyOf(settings),
                    LocalAccountSettingsSources provides lazyOf(account),
                ) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    /** A choice of the open select's menu (a popup). */
    private fun menuItem(text: String) {
        rule.onNode(hasText(text).and(hasAnyAncestor(isPopup()))).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun top(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot().top

    private fun guest() = FakeAccountSettingsSources(identity(null, IdentityStatus.GUEST))

    private val settingsTop get() = shell.topLayer as? ShellLayer.Settings

    // The root (B28).

    @Test
    fun theGuestRootGainsThePrivacyAndAccountRowsAndTheSignInRow() {
        show(guest())
        val order = listOf(
            "偏好", "外观", "推荐", "个性化推荐", "兴趣方向",
            "隐私", "列表隐私", "已屏蔽账户",
            "账户", "账号与安全", "手机号、邮箱换绑", "切换账号", "添加、切换或退出账户",
            "登录后管理账户设置",
            "帮助与规则", "服务条款与社区规则", "举报与申诉说明",
        )
        val tops = order.map(::top)
        assertEquals("rows follow the Web's order", tops.sorted(), tops)
        for (absent in listOf("我的举报与申诉", "编辑信息", "反馈与建议", "注销账号")) rule.onNodeWithText(absent).assertDoesNotExist()
        rule.onNodeWithText("隐私").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("登录后管理账户设置").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(ShellLayer.SignIn(addAccount = false), shell.topLayer)
    }

    @Test
    fun aGuestPrivatePageShowsTheGuestBlock() {
        show(guest(), settingsAt(SettingsChild.SECURITY))
        rule.onNodeWithText("账号与安全").assertIsDisplayed()
        rule.onNodeWithText("登录后管理账户设置").assertIsDisplayed()
        rule.onNodeWithText("退出登录").assertDoesNotExist()
    }

    @Test
    fun aPendingAccountDisablesEveryRowButDisplayAndAnUnansweredOneOffersRetry() {
        val account = FakeAccountSettingsSources(identity(OWNER_ID, IdentityStatus.CHECKING))
        show(account)
        rule.onNodeWithText("正在读取账户设置…").assertExists()
        rule.onNodeWithText("外观").assertIsEnabled()
        for (row in listOf("列表隐私", "已屏蔽账户", "账号与安全", "切换账号")) rule.onNodeWithText(row).assertIsNotEnabled()
        rule.runOnUiThread { account.identity.value = identity(OWNER_ID, IdentityStatus.UNAVAILABLE) }
        rule.waitForIdle()
        rule.onNodeWithText("账户状态暂时无法确认，请重试。").assertExists()
        rule.onNodeWithText("列表隐私").assertIsEnabled()
        rule.onNodeWithText("重试").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, account.checks.get())
    }

    @Test
    fun aFailedProfileReadShowsItsCopyWithRetry() {
        val account = FakeAccountSettingsSources()
        account.profiles.clear()
        account.profiles += Result.failure(IllegalStateException("synthetic"))
        account.profiles += Result.success(ownProfile())
        show(account, settingsAt(SettingsChild.PRIVACY))
        rule.onNodeWithText("账户资料暂时无法读取，请重试。").assertExists()
        rule.onNodeWithText("重试").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("关注列表").assertExists()
    }

    // 列表隐私 (B29).

    @Test
    fun privacyShowsFourSelectsTheHelpAndSavesAllFour() {
        val account = FakeAccountSettingsSources()
        show(account, settingsAt(SettingsChild.PRIVACY))
        for (label in listOf("关注列表", "粉丝列表", "收藏列表", "喜欢列表")) rule.onNodeWithText(label).assertExists()
        rule.onNodeWithText("只隐藏自己的列表，另一方的公开列表仍可能显示关系。浏览历史、我的评论与草稿始终私密。").assertExists()
        rule.onNodeWithTag(PRIVACY_SAVE_TAG).assertIsNotEnabled()
        rule.onNodeWithTag(privacySelectTag(PrivacyList.FAVORITES)).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "仅自己可见"))
        rule.onNodeWithTag(privacySelectTag(PrivacyList.FAVORITES)).performClick()
        rule.waitForIdle()
        menuItem("公开")
        rule.waitForIdle()
        rule.onNodeWithTag(privacySelectTag(PrivacyList.FAVORITES)).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "公开"))
        rule.onNodeWithText("更改尚未保存").assertExists()
        rule.onNodeWithTag(PRIVACY_SAVE_TAG).assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(ListPrivacy.PUBLIC, account.privacyWrites.single().favorites)
        rule.onNodeWithText("隐私设置已保存").assertExists()
        rule.onNodeWithText("保存隐私设置").assertExists()
    }

    @Test
    fun aPrivacyDraftSurvivesChildBackAndClosingFromTheRootAsksFirst() {
        val account = FakeAccountSettingsSources()
        show(account, settingsAt(SettingsChild.PRIVACY))
        rule.onNodeWithTag(privacySelectTag(PrivacyList.LIKES)).performClick()
        rule.waitForIdle()
        menuItem("仅自己可见")
        rule.waitForIdle()
        pressBack()
        assertEquals(ShellLayer.Settings(), shell.topLayer)
        rule.onNodeWithText("有未保存的更改").assertExists()

        pressBack()
        rule.onNodeWithText("更改尚未保存，放弃这些更改？").assertExists()
        rule.onNodeWithText("取消").performClick()
        rule.waitForIdle()
        assertEquals("取消 keeps Settings open", ShellLayer.Settings(), shell.topLayer)
        rule.onNodeWithContentDescription("返回").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("确定").performClick()
        rule.waitForIdle()
        assertTrue(shell.layers.isEmpty())
    }

    @Test
    fun whileAWriteRunsBackAndTheSwipeAreRefused() {
        val account = FakeAccountSettingsSources()
        account.privacyGate = CompletableDeferred()
        show(account, settingsAt(SettingsChild.PRIVACY))
        rule.onNodeWithTag(privacySelectTag(PrivacyList.LIKES)).performClick()
        rule.waitForIdle()
        menuItem("仅自己可见")
        rule.waitForIdle()
        rule.onNodeWithTag(PRIVACY_SAVE_TAG).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("正在保存").assertExists()
        pressBack()
        assertEquals(ShellLayer.Settings(SettingsChild.PRIVACY), shell.topLayer)
        rule.onNodeWithContentDescription("返回").assertIsNotEnabled()
        account.privacyGate!!.complete(Unit)
        rule.waitForIdle()
        pressBack()
        assertEquals(ShellLayer.Settings(), shell.topLayer)
    }

    // The right swipe.

    /** A slow 150 dp rightward drag on [node] from [start] (in the node's own coordinates). */
    private fun drag(node: SemanticsNodeInteraction, start: TouchInjectionScope.() -> Offset) {
        node.performTouchInput {
            val from = start()
            down(from)
            for (step in 1..10) moveTo(from + Offset((step * 15).dp.toPx(), 0f))
            up()
        }
        rule.waitForIdle()
    }

    // The scroller's 24 dp top padding: page area without a control.
    private val emptyArea: TouchInjectionScope.() -> Offset = { Offset(60.dp.toPx(), 8.dp.toPx()) }

    @Test
    fun aRightSwipeGoesBackButNotFromTheLeftEdge() {
        show(guest(), settingsAt(SettingsChild.DISPLAY))
        rule.onNodeWithTag(SETTINGS_PAGE_TAG).performTouchInput {
            val start = Offset(10.dp.toPx(), 8.dp.toPx())
            down(start)
            moveTo(start + Offset(200.dp.toPx(), 0f))
            up()
        }
        rule.waitForIdle()
        assertEquals("a touch in the 24 dp edge belongs to the system", SettingsChild.DISPLAY, settingsTop?.child)
        rule.onNodeWithTag(SETTINGS_PAGE_TAG).performTouchInput {
            val start = Offset(60.dp.toPx(), 8.dp.toPx())
            down(start)
            moveTo(start + Offset(4.dp.toPx(), 0f))
            moveTo(start + Offset(60.dp.toPx(), 60.dp.toPx()))
            up()
        }
        rule.waitForIdle()
        assertEquals("a mostly vertical move cancels", SettingsChild.DISPLAY, settingsTop?.child)
        drag(rule.onNodeWithTag(SETTINGS_PAGE_TAG), emptyArea)
        assertEquals(ShellLayer.Settings(), shell.topLayer)
    }

    @Test
    fun theSwipeNeverStartsOnAControlOrAField() {
        val account = FakeAccountSettingsSources()
        show(account, settingsAt(SettingsChild.SECURITY))
        // From the full-width button's right end, so the release lands outside it and taps nothing.
        drag(rule.onNodeWithTag(SECURITY_SIGN_OUT_TAG)) { Offset(width - 20.dp.toPx(), centerY) }
        drag(rule.onNodeWithTag(factorActionTag(FactorAction.LINK, AuthChannel.PHONE))) { center }
        assertEquals("a drag from a button stays", SettingsChild.SECURITY, settingsTop?.child)
        assertTrue("the button was not pressed either", account.signOuts.isEmpty())

        rule.onNodeWithContentDescription("换绑邮箱").performClick()
        rule.waitForIdle()
        assertEquals(SettingsChild.FACTOR, settingsTop?.child)
        drag(rule.onNodeWithTag(FACTOR_CODE_TAG)) { Offset(40.dp.toPx(), centerY) }
        assertEquals("a drag from the code field stays", SettingsChild.FACTOR, settingsTop?.child)
        drag(rule.onNodeWithTag(SETTINGS_PAGE_TAG), emptyArea)
        assertEquals("the focused code field keeps the page", SettingsChild.FACTOR, settingsTop?.child)

        rule.onNodeWithText("取消").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(SettingsChild.SECURITY, settingsTop?.child)
        drag(rule.onNodeWithTag(SETTINGS_PAGE_TAG), emptyArea)
        assertEquals("a drag on the page area goes back", ShellLayer.Settings(), shell.topLayer)
    }

    @Test
    fun aSecondTouchEndsTheSwipe() {
        show(guest(), settingsAt(SettingsChild.DISPLAY))
        rule.onNodeWithTag(SETTINGS_PAGE_TAG).performTouchInput {
            val start = Offset(60.dp.toPx(), 8.dp.toPx())
            down(0, start)
            moveTo(0, start + Offset(30.dp.toPx(), 0f))
            down(1, start + Offset(100.dp.toPx(), 4.dp.toPx()))
            for (step in 3..10) {
                updatePointerTo(0, start + Offset((step * 15).dp.toPx(), 0f))
                updatePointerTo(1, start + Offset((100 + step * 15).dp.toPx(), 4.dp.toPx()))
                move()
            }
            up(1)
            up(0)
        }
        rule.waitForIdle()
        assertEquals(SettingsChild.DISPLAY, settingsTop?.child)
    }

    // 已屏蔽账户 (B27).

    @Test
    fun blocksListTheirRowsAndOffersLoadMoreAndThe409Copy() {
        val account = FakeAccountSettingsSources()
        account.blockPages += Result.success(blocksPage(21, 1, blocked(1)))
        show(account, settingsAt(SettingsChild.BLOCKS))
        rule.onNodeWithText("解除后不恢复关注；屏蔽不限制匿名访问公开内容。").assertExists()
        rule.onNodeWithText("屏蔽1").assertExists()
        rule.onNodeWithText("@blocked1").assertExists()
        rule.onNodeWithText("加载更多").assertExists()
        account.unblockFailure = com.artvenn.app.data.CommandFailure(com.artvenn.app.data.CommandMessage.CONFLICT, 409)
        rule.onNodeWithTag(unblockTag(blocked(1).id)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("该账号已注销，屏蔽将继续有效").assertExists()
    }

    @Test
    fun anEmptyBlockList() {
        val account = FakeAccountSettingsSources()
        account.blockPages += Result.success(blocksPage(0, 1))
        show(account, settingsAt(SettingsChild.BLOCKS))
        rule.onNodeWithText("暂无已屏蔽账户").assertExists()
        rule.onNodeWithText("加载更多").assertDoesNotExist()
    }

    // 切换账号 (B11 to B15).

    private val ready = AccountRow.ready(otherAccount)
    private val stale = AccountRow.reauthRequired(THIRD_ID, "third")

    @Test
    fun theAccountsPageShowsTheCurrentAccountTheOthersAndTheAndroidHelp() {
        val account = FakeAccountSettingsSources()
        account.listings += AccountsListing.Listed(view(ownerAccount, ready, stale), false)
        show(account, settingsAt(SettingsChild.ACCOUNTS))
        for (text in listOf(
            "当前账户", "主人甲", "当前", "其他账户", "乙", "@other", " · 需重新登录",
            "登录已过期或失效的账户需要重新登录后才能切换，不再使用时可以移除。",
            "添加账号", "登录另一个账户，之后可在这里切换。",
            "最多同时登录 3 个账户（含当前账户）。账户只保存在这台设备上，其他设备不受影响。",
            "退出所有账号",
        )) rule.onNode(hasText(text), useUnmergedTree = true).assertExists()
        assertEquals("a 需重新登录 row is named by its handle", 2, rule.onAllNodes(hasText("@third"), useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithContentDescription("切换到「乙」").assertIsEnabled()
        rule.onNodeWithContentDescription("重新登录「@third」").assertIsEnabled()
        rule.onNodeWithContentDescription("移除「@third」").assertIsEnabled()
        rule.onNodeWithTag(ACCOUNTS_ADD_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(ShellLayer.SignIn(addAccount = true), shell.topLayer)
    }

    @Test
    fun aSignedOutDeviceShowsNotSignedInAndAFullDeviceDisablesAdding() {
        val account = FakeAccountSettingsSources(identity(null, IdentityStatus.GUEST))
        val third = AccountRow.ready(otherAccount.copy(id = THIRD_ID, handle = "third", displayName = "丙"))
        val fourth = AccountRow.ready(otherAccount.copy(id = BLOCKED_ID, handle = "fourth", displayName = "丁"))
        account.listings += AccountsListing.Listed(view(null, ready, third, fourth), false)
        show(account, settingsAt(SettingsChild.ACCOUNTS))
        rule.onNodeWithText("未登录").assertExists()
        rule.onNodeWithText("选择下面的账户切换，或添加账号。").assertExists()
        rule.onNodeWithText("这台设备最多同时登录 3 个账户，请先移除一个账户。").assertExists()
        rule.onNodeWithTag(ACCOUNTS_ADD_TAG).assertIsNotEnabled()
    }

    @Test
    fun theReadingAndFailureStatesOfTheAccountsPage() {
        val account = FakeAccountSettingsSources()
        account.listings += AccountsListing.Unavailable(currentRefused = false)
        show(account, settingsAt(SettingsChild.ACCOUNTS))
        rule.onNodeWithText("暂时无法读取这台设备上的账户。").assertExists()
        account.listings.clear()
        account.listings += AccountsListing.Listed(view(ownerAccount), false)
        rule.onNodeWithText("重试").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("还没有添加其他账户。").assertExists()
    }

    @Test
    fun theConfirmationPanelsCarryTheWebAndAndroidCopy() {
        val account = FakeAccountSettingsSources()
        account.listings += AccountsListing.Listed(view(ownerAccount, ready, stale), false)
        account.avatarSaving.value = true
        show(account, settingsAt(SettingsChild.ACCOUNTS))
        rule.onNodeWithTag(switchTag(OTHER_ID)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("还有未完成的内容").assertExists()
        rule.onNodeWithText("头像仍在保存。切换后会回到首页：未保存的更改会丢失，上传会暂停，回到这个账户后可继续。").assertExists()
        rule.onNodeWithText("仍然切换").assertExists()
        rule.onNodeWithTag(removeTag(THIRD_ID)).assertIsNotEnabled()
        rule.onNodeWithText("取消").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag(removeTag(THIRD_ID)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("移除「@third」？").assertExists()
        rule.onNodeWithText("这个账户会在这台设备上退出登录，其他设备不受影响。").assertExists()
        rule.onNode(hasText("移除").and(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("已移除「@third」").assertExists()

        rule.onNodeWithTag(ACCOUNTS_SIGN_OUT_ALL_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("退出所有账号？").assertExists()
        rule.onNodeWithText("头像仍在保存，未保存的更改会丢失。这台设备上的所有账户都会退出登录，其他设备不受影响。").assertExists()

        rule.onNodeWithText("取消").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(ACCOUNTS_ADD_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("头像仍在保存。添加账号会先离开这个页面：未保存的更改会丢失，上传会暂停，回到这个账户后可继续。").assertExists()
        rule.onNodeWithText("仍然添加").performClick()
        rule.waitForIdle()
        assertEquals(ShellLayer.SignIn(addAccount = true), shell.topLayer)
    }

    // 账号与安全 (B16, B33).

    @Test
    fun securityShowsTheFactorRowsTheExplanationAndSignOut() {
        val account = FakeAccountSettingsSources()
        show(account, settingsAt(SettingsChild.SECURITY))
        for (text in listOf("邮箱", "m***@example.test", "已验证", "手机号", "未绑定", "可用于登录当前账户")) {
            rule.onNodeWithText(text).assertExists()
        }
        rule.onNodeWithTag(factorActionTag(FactorAction.LINK, AuthChannel.PHONE)).assertExists()
        rule.onNodeWithContentDescription("换绑邮箱").assertExists()
        rule.onNodeWithTag(factorActionTag(FactorAction.UNLINK, AuthChannel.EMAIL)).assertExists()
        rule.onNodeWithText("换绑时需先验证原联系方式，再验证新的手机号或邮箱。完成前，原绑定保持不变。").assertExists()
        rule.onNodeWithTag(SECURITY_SIGN_OUT_TAG).assertIsEnabled()
        account.signOutResult = SignOutCurrentResult.MISMATCH
        rule.onNodeWithTag(SECURITY_SIGN_OUT_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("当前账户已变化，请返回后再退出。").assertExists()
        assertEquals(listOf(OWNER_ID), account.signOuts.toList())
    }

    @Test
    fun aReplaceFlowShowsItsStepsAndCancelReturnsToTheOverview() {
        val account = FakeAccountSettingsSources()
        show(account, settingsAt(SettingsChild.SECURITY))
        rule.onNodeWithContentDescription("换绑邮箱").performClick()
        rule.waitForIdle()
        assertEquals(SettingsChild.FACTOR, settingsTop?.child)
        for (text in listOf(
            "换绑邮箱", "验证身份", "填写新账号", "确认绑定", "验证原邮箱",
            "验证码已发往当前的邮箱 m***@example.test。",
            "原邮箱无法接收验证码时，暂时无法换绑。请先确认原联系方式可以正常使用。",
            "验证并继续",
        )) rule.onNode(hasText(text), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("60 秒后重新获取").assertIsNotEnabled()
        rule.onNodeWithTag(FACTOR_SUBMIT_TAG).assertIsNotEnabled()
        rule.onNodeWithTag(FACTOR_CODE_TAG).performTextInput("123456")
        rule.waitForIdle()
        rule.onNodeWithTag(FACTOR_SUBMIT_TAG).assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("输入新邮箱").assertExists()
        rule.onNodeWithText("输入要更换的邮箱。这会留在当前账户。").assertExists()
        rule.onNodeWithText("取消").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(SettingsChild.SECURITY, settingsTop?.child)
        rule.onNodeWithText("退出登录").assertExists()
    }

    @Test
    fun backFromAFactorFlowCancelsItAndARestoredFactorPageShowsTheOverview() {
        val account = FakeAccountSettingsSources()
        show(account, settingsAt(SettingsChild.FACTOR))
        rule.waitForIdle()
        assertEquals("no flow survives process death", SettingsChild.SECURITY, settingsTop?.child)
        rule.onNodeWithContentDescription("换绑邮箱").performClick()
        rule.waitForIdle()
        assertEquals(SettingsChild.FACTOR, settingsTop?.child)
        pressBack()
        assertEquals(SettingsChild.SECURITY, settingsTop?.child)
        pressBack()
        assertEquals(ShellLayer.Settings(), shell.topLayer)
    }

    @Test
    fun signingOutWithUnsavedPrivacyAsksFirst() {
        val account = FakeAccountSettingsSources()
        show(account, settingsAt(SettingsChild.PRIVACY))
        rule.onNodeWithTag(privacySelectTag(PrivacyList.LIKES)).performClick()
        rule.waitForIdle()
        menuItem("仅自己可见")
        rule.waitForIdle()
        pressBack()
        rule.onNodeWithText("账号与安全").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SECURITY_SIGN_OUT_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("更改尚未保存，放弃这些更改并退出登录？").assertExists()
        assertTrue(account.signOuts.isEmpty())
        rule.onNodeWithText("确定").performClick()
        rule.waitForIdle()
        assertEquals(listOf(OWNER_ID), account.signOuts.toList())
    }
}
