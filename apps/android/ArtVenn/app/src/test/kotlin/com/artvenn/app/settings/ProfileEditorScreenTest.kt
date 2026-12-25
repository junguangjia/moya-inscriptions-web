package com.artvenn.app.settings

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.artvenn.app.data.LocalProfileMediaSources
import com.artvenn.app.data.ProfileNotice
import com.artvenn.app.profile.FakeProfileMediaSources
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.SettingsChild
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.social.PrivacyList
import com.artvenn.reading.social.ProfileStudioFields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 编辑信息 and 编辑资料 (A2b B30): the row, the fields and their rules, the save, and the dirty guards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileEditorScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var shell by mutableStateOf(ShellState())
    private val media = FakeProfileMediaSources()

    private fun show(account: FakeAccountSettingsSources, child: SettingsChild? = null) {
        shell = ShellState(destination = Destination.USER, layers = listOf(ShellLayer.Settings(child)))
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalSettingsSources provides lazyOf(FakeSettingsSources()),
                    LocalAccountSettingsSources provides lazyOf(account),
                    LocalProfileMediaSources provides lazyOf(media),
                ) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        settle()
    }

    /** Background work posts to the main thread: run its looper before each check. */
    private fun settle() {
        rule.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            true
        }
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private val child get() = (shell.topLayer as? ShellLayer.Settings)?.child

    private fun openEditor() {
        rule.onNodeWithTag(SETTINGS_EDIT_PROFILE_TAG).performScrollTo().performClick()
        settle()
    }

    @Test
    fun editInfoFollowsTheAccountsRowAndOpensTheEditorWithItsFields() {
        val account = FakeAccountSettingsSources()
        show(account)
        rule.onNodeWithText("编辑信息").performScrollTo()
        val accounts = rule.onNodeWithText("切换账号").getUnclippedBoundsInRoot().top
        val edit = rule.onNodeWithText("编辑信息").getUnclippedBoundsInRoot().top
        assertTrue("编辑信息 follows 切换账号", edit > accounts)
        openEditor()
        assertEquals(SettingsChild.EDIT_PROFILE, child)
        rule.onNodeWithText("编辑资料").assertExists()
        for (label in listOf("昵称", "简介", "账户名", "身份标识", "名称", "称谓")) rule.onNodeWithText(label).assertExists()
        rule.onNodeWithText("owner").performScrollTo()
        rule.onNodeWithText(OWNER_ID).assertExists()
        rule.onNodeWithText("昵称允许重名；身份标识保持不变。").assertExists()
        rule.onNodeWithTag(PROFILE_EDITOR_STATUS_TAG).assert(hasText("已保存"))
        rule.onNodeWithTag(PROFILE_EDITOR_SAVE_TAG).assertIsNotEnabled()
    }

    @Test
    fun aSavedEditStaysOpenWithTheSavedNoticeAndTheTrimmedValues() {
        val account = FakeAccountSettingsSources()
        show(account, SettingsChild.EDIT_PROFILE)
        rule.onNodeWithTag(PROFILE_EDITOR_NAME_TAG).performTextInput("乙 ")
        settle()
        rule.onNodeWithTag(PROFILE_EDITOR_STATUS_TAG).assert(hasText("尚未保存"))
        rule.onNodeWithTag(PROFILE_EDITOR_SAVE_TAG).performScrollTo().assertIsEnabled().performClick()
        settle()
        // Not a legacy name: the (empty) studio fields are written, which clears nothing new.
        assertEquals(listOf(Triple("主人甲乙", "", ProfileStudioFields("", ""))), media.profileSaves.toList())
        assertEquals(listOf(ProfileNotice.PROFILE_SAVED), media.notices.toList())
        assertEquals(1, media.changes.get())
        assertEquals("the editor stays open", SettingsChild.EDIT_PROFILE, child)
        rule.onNodeWithTag(PROFILE_EDITOR_STATUS_TAG).assert(hasText("已保存"))
        rule.onNodeWithTag(PROFILE_EDITOR_SAVE_TAG).assertIsNotEnabled()
        assertEquals("the owner's profile is read again", 2, account.profileReads.get())
    }

    @Test
    fun anUntouchedLegacyStudioNameIsPreservedByOmittingTheFields() {
        val account = FakeAccountSettingsSources()
        account.profiles.clear()
        account.profiles += Result.success(ownProfile().copy(studioName = "听雨", studioNameSuffix = null))
        show(account, SettingsChild.EDIT_PROFILE)
        rule.onNodeWithText("修改斋号").assertExists()
        rule.onNodeWithText("清除斋号").assertExists()
        rule.onNodeWithText("名称").assertDoesNotExist()
        rule.onNodeWithText("修改斋号").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("现有斋号：听雨。填写新名称后替换。").assertExists()
        rule.onNodeWithTag(PROFILE_EDITOR_NAME_TAG).performTextInput("乙")
        settle()
        rule.onNodeWithTag(PROFILE_EDITOR_SAVE_TAG).performScrollTo().performClick()
        settle()
        assertNull("untouched legacy studio: omitted", media.profileSaves.single().third)
    }

    @Test
    fun clearStudioWritesAnEmptyStudioName() {
        val account = FakeAccountSettingsSources()
        account.profiles.clear()
        account.profiles += Result.success(ownProfile().copy(studioName = "听雨", studioNameSuffix = null))
        show(account, SettingsChild.EDIT_PROFILE)
        rule.onNodeWithText("清除斋号").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("清除斋号").assertDoesNotExist()
        rule.onNodeWithTag(PROFILE_EDITOR_SAVE_TAG).performScrollTo().performClick()
        settle()
        assertEquals(ProfileStudioFields("", ""), media.profileSaves.single().third)
    }

    @Test
    fun anInvalidStudioPairSendsNothing() {
        val account = FakeAccountSettingsSources()
        show(account, SettingsChild.EDIT_PROFILE)
        rule.onNodeWithTag(com.artvenn.app.signin.SIGNIN_STUDIO_NAME_TAG).performScrollTo().performTextInput("听雨")
        settle()
        // 其他 with an empty 自定义称谓.
        rule.onNodeWithTag(com.artvenn.app.signin.SIGNIN_STUDIO_SELECT_TAG).performClick()
        settle()
        rule.onNode(hasText("其他").and(hasAnyAncestor(isPopup()))).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        rule.onNodeWithTag(PROFILE_EDITOR_SAVE_TAG).performScrollTo().performClick()
        settle()
        assertEquals(emptyList<Any>(), media.profileSaves.toList())
        rule.onNodeWithText("斋号名称最多 5 字，称谓需要 1 到 2 字。", useUnmergedTree = true).assertExists()
    }

    @Test
    fun leavingADirtyEditorAsksAndConfirmingReturnsToTheRoot() {
        show(FakeAccountSettingsSources(), SettingsChild.EDIT_PROFILE)
        rule.onNodeWithTag(PROFILE_EDITOR_NAME_TAG).performTextInput("乙")
        settle()
        pressBack()
        rule.onNode(hasText("更改尚未保存，放弃这些更改？").and(hasAnyAncestor(isDialog()))).assertExists()
        rule.onNode(hasText("取消").and(hasAnyAncestor(isDialog()))).performClick()
        settle()
        assertEquals(SettingsChild.EDIT_PROFILE, child)
        pressBack()
        rule.onNode(hasText("确定").and(hasAnyAncestor(isDialog()))).performClick()
        settle()
        assertNull(child)
        // The next opening starts from the profile again.
        openEditor()
        rule.onNodeWithTag(PROFILE_EDITOR_STATUS_TAG).assert(hasText("已保存"))
    }

    @Test
    fun editInfoWithUnsavedPrivacyAsksFirstAndDiscardsTheDraft() {
        show(FakeAccountSettingsSources(), SettingsChild.PRIVACY)
        rule.onNodeWithTag(privacySelectTag(PrivacyList.FAVORITES)).performClick()
        settle()
        rule.onNode(hasText("公开").and(hasAnyAncestor(isPopup()))).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        pressBack()
        rule.onNodeWithText("有未保存的更改").assertExists()
        openEditor()
        rule.onNode(hasText("更改尚未保存，放弃这些更改？").and(hasAnyAncestor(isDialog()))).assertExists()
        assertNull("nothing opens before the answer", child)
        rule.onNode(hasText("确定").and(hasAnyAncestor(isDialog()))).performClick()
        settle()
        assertEquals(SettingsChild.EDIT_PROFILE, child)
        pressBack()
        rule.onNodeWithText("有未保存的更改").assertDoesNotExist()
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
