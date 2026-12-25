package com.artvenn.app.profile

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.artvenn.app.actions.ContentNoticeHost
import com.artvenn.app.data.ContentActions
import com.artvenn.app.data.ContentActionsHandle
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.LocalProfileMediaSources
import com.artvenn.app.data.MemoryFavoritesStore
import com.artvenn.app.data.ProfileNotice
import com.artvenn.app.data.SocialFallback
import com.artvenn.app.data.SocialMessage
import com.artvenn.app.data.CommandFailure
import com.artvenn.app.data.CommandMessage
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.app.signin.RegistrationAvatarState
import com.artvenn.app.signin.RegistrationAvatarStep
import com.artvenn.app.signin.SIGNIN_AVATAR_CHOOSE_TAG
import com.artvenn.app.signin.SIGNIN_AVATAR_DONE_TAG
import com.artvenn.app.signin.SIGNIN_SKIP_TAG
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ContentState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.media.AvatarSaveIntent
import com.artvenn.reading.media.AvatarSaveMessage
import com.artvenn.reading.media.AvatarSaveRefusal
import com.artvenn.reading.media.AvatarSaveStart
import com.artvenn.reading.media.AvatarSaveStatus
import com.artvenn.reading.media.AvatarSourceMessage
import com.artvenn.reading.media.CoverDevice
import com.artvenn.reading.media.CoverFailureMessage
import com.artvenn.reading.media.CoverGeometry
import com.artvenn.reading.media.CropArea
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The avatar editor, the background editor, the own avatar entry, the registration avatar step and
 * the avatar status in the feedback bar (A2b B06, B31, B32; rulings 19 and 23): states and copy.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileMediaScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val sources = FakeProfileMediaSources()
    private var shell by mutableStateOf(ShellState())

    private fun content(body: @Composable () -> Unit) {
        rule.setContent { ArtVennTheme(ArtVennAppearance.LIGHT) { body() } }
        settle()
    }

    private fun settle() {
        rule.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            true
        }
        rule.waitForIdle()
    }

    private fun showShell(state: ShellState) {
        shell = state
        content {
            CompositionLocalProvider(LocalProfileMediaSources provides lazyOf(sources)) {
                ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
            }
        }
    }

    // The avatar editor (B31).

    @Test
    fun theAvatarEditorOpensOnThePickedPhotoAndSavingClosesItAtOnce() {
        sources.avatarStart = AvatarSaveStart.Started(
            AvatarSaveIntent(MEDIA_OWNER_ID, "u", "s"),
            AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.PENDING, failed = false),
        )
        showShell(ShellState(destination = Destination.USER, layers = listOf(ShellLayer.AvatarEditor("content://photos/1"))))
        rule.onNodeWithText("更换头像").assertExists()
        rule.onNodeWithContentDescription("待裁剪的头像照片").assertExists()
        rule.onNodeWithText("还原").assertExists()
        rule.onNodeWithText("拖动照片调整位置，双指缩放。").assertExists()
        rule.onNodeWithTag(AVATAR_SAVE_TAG).performScrollTo().assertIsEnabled().performClick()
        settle()
        assertEquals(listOf("content://photos/1"), sources.photos.reads.toList())
        assertEquals(1, sources.photos.avatarExports.size)
        assertEquals(1, sources.avatarStarts.size)
        assertTrue("the editor closed at once", shell.layers.isEmpty())
    }

    @Test
    fun backClosesTheAvatarEditorWithoutAsking() {
        showShell(ShellState(destination = Destination.USER, layers = listOf(ShellLayer.AvatarEditor("content://photos/1"))))
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertTrue(shell.layers.isEmpty())
        assertTrue(sources.avatarStarts.isEmpty())
    }

    @Test
    fun backWaitsWhileTheAvatarExportRunsSoTheSaveIsNotLost() {
        sources.avatarStart = AvatarSaveStart.Started(
            AvatarSaveIntent(MEDIA_OWNER_ID, "u", "s"),
            AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.PENDING, failed = false),
        )
        val gate = CompletableDeferred<Unit>()
        sources.photos.avatarGate = gate
        showShell(ShellState(destination = Destination.USER, layers = listOf(ShellLayer.AvatarEditor("content://photos/1"))))
        rule.onNodeWithTag(AVATAR_SAVE_TAG).performScrollTo().performClick()
        settle()
        assertEquals(1, sources.photos.avatarExports.size)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertEquals("Back is held while exporting", 1, shell.layers.size)
        rule.onNodeWithTag(EDITOR_BACK_TAG).assertIsNotEnabled().performClick()
        settle()
        assertEquals(1, shell.layers.size)
        gate.complete(Unit)
        settle()
        assertEquals(1, sources.avatarStarts.size)
        assertTrue("the editor closes once the intent is recorded", shell.layers.isEmpty())
    }

    @Test
    fun theAvatarEditorStatesAndCopy() {
        var state by mutableStateOf(AvatarEditorState(identity = sources.identity.value))
        content { AvatarEditorScreen(state, object : AvatarEditorIntents {}, onBack = {}, onReselect = {}) }
        rule.onNodeWithText("选择照片，调整你的头像。").assertExists()
        rule.onNodeWithTag(AVATAR_SAVE_TAG).assertIsNotEnabled()
        rule.onNodeWithContentDescription("重新选择头像照片").assertIsEnabled()
        state = state.copy(chosen = true, decoding = true)
        settle()
        rule.onNodeWithText("正在打开照片…").assertExists()
        state = AvatarEditorState(identity = sources.identity.value, chosen = true, error = AvatarEditorError.Source(AvatarSourceMessage.HEIC))
        settle()
        rule.onNodeWithText("当前设备无法打开这张 HEIC 照片，请在相册中导出为 JPG 后再选择").assertExists()
        state = state.copy(error = AvatarEditorError.Refused(AvatarSaveRefusal.ALREADY_SAVING))
        settle()
        rule.onNodeWithText("已有头像正在保存，请等待完成").assertExists()
        state = state.copy(error = AvatarEditorError.Refused(AvatarSaveRefusal.STORAGE_UNAVAILABLE))
        settle()
        rule.onNodeWithText("本机存储不可用，尚未开始保存。请释放设备存储空间后重试。").assertExists()
        state = AvatarEditorState(identity = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CHECKING))
        settle()
        rule.onNodeWithText("正在确认账户…").assertExists()
        state = AvatarEditorState(identity = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.UNAVAILABLE))
        settle()
        rule.onNodeWithText("暂时无法确认账户，裁剪已保留。请检查网络后重试。").assertExists()
        rule.onNodeWithText("重新确认账户").assertExists()
    }

    // The own avatar entry (B31).

    @Test
    fun theOwnAvatarIsTheChangeEntryDisabledWhileASaveIsPending() {
        var enabled by mutableStateOf(true)
        val taps = AtomicInteger()
        content {
            ProfilePanel(
                header = ProfileHeader.Loaded(mediaProfile()),
                photo = false,
                reading = false,
                tabLabel = "作品",
                contentStage = true,
                hidden = false,
                progress = { 1f },
                onEnterCollection = {},
                onOpenPeople = {},
                onRetry = {},
                avatarEntry = AvatarEntry(enabled) { taps.incrementAndGet() },
            )
        }
        rule.onNodeWithTag(PROFILE_AVATAR_ENTRY_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("更换头像")))
            .performClick()
        assertEquals(1, taps.get())
        enabled = false
        settle()
        rule.onNodeWithTag(PROFILE_AVATAR_ENTRY_TAG).assertIsNotEnabled()
    }

    // The own profile layer (B31, B32) is the 用户 page as an overlay: it carries both entries, as on the Web.

    private fun showOwnOverlay(profile: com.artvenn.model.AuthorProfile, media: OwnMediaEntries) {
        content {
            OwnPage(
                owner = UserPageOwner(profile.id, null),
                header = ProfileHeader.Loaded(profile),
                layout = com.artvenn.reading.FeedLayout.DEFAULT,
                lists = emptyMap(),
                active = true,
                intents = NoMediaUserPageIntents,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(),
                onOpenContent = {},
                onOpenPeople = { _, _ -> },
                media = media,
                overlayBack = {},
            )
        }
    }

    @Test
    fun theOwnProfileLayerCarriesTheAvatarEntryAndThePencil() {
        val avatarTaps = AtomicInteger()
        val pencilTaps = AtomicInteger()
        var saving by mutableStateOf(false)
        content {
            OwnPage(
                owner = UserPageOwner(MEDIA_OWNER_ID, null),
                header = ProfileHeader.Loaded(mediaProfile()),
                layout = com.artvenn.reading.FeedLayout.DEFAULT,
                lists = emptyMap(),
                active = true,
                intents = NoMediaUserPageIntents,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(),
                onOpenContent = {},
                onOpenPeople = { _, _ -> },
                media = OwnMediaEntries(saving, { avatarTaps.incrementAndGet() }, { pencilTaps.incrementAndGet() }),
                overlayBack = {},
            )
        }
        rule.onNodeWithTag(PROFILE_AVATAR_ENTRY_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("更换头像")))
            .performClick()
        rule.onNodeWithTag(PROFILE_BACKGROUND_PENCIL_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("编辑主页背景")))
            .performClick()
        assertEquals(1, avatarTaps.get())
        assertEquals(1, pencilTaps.get())
        saving = true
        settle()
        rule.onNodeWithTag(PROFILE_AVATAR_ENTRY_TAG).assertIsNotEnabled()
    }

    @Test
    fun theOwnProfileLayerWithAPhotoKeepsThePencilOnTheCover() {
        val pencilTaps = AtomicInteger()
        showOwnOverlay(mediaProfile(background = background(MEDIA_ONE)), OwnMediaEntries(false, {}, { pencilTaps.incrementAndGet() }))
        rule.onNodeWithContentDescription("编辑主页背景").performClick()
        assertEquals(1, pencilTaps.get())
        rule.onNodeWithTag(PROFILE_AVATAR_ENTRY_TAG).assertExists()
    }

    @Test
    fun anotherAuthorsProfileLayerHasNeitherEntry() {
        content {
            ProfileScreen(
                header = ProfileHeader.Loaded(mediaProfile(id = MEDIA_OTHER_ID, owner = false)),
                layout = com.artvenn.reading.FeedLayout.DEFAULT,
                lists = emptyMap(),
                active = true,
                intents = NoMediaProfileIntents,
                onBack = {},
                onOpenContent = {},
                onOpenPeople = {},
            )
        }
        rule.onNodeWithTag(PROFILE_AVATAR_ENTRY_TAG).assertDoesNotExist()
        rule.onNodeWithTag(PROFILE_BACKGROUND_PENCIL_TAG).assertDoesNotExist()
        rule.onNodeWithContentDescription("编辑主页背景").assertDoesNotExist()
    }

    @Test
    fun bothEditorsOpenOverTheOwnProfileLayerAndBackReturnsToIt() {
        val profile = ShellLayer.Profile(MEDIA_OWNER_ID)
        val state = ShellReducer.reduce(
            ShellState(destination = Destination.USER, layers = listOf(profile)),
            com.artvenn.app.shell.ShellAction.OpenBackgroundEditor,
        )
        assertEquals(listOf(profile, ShellLayer.BackgroundEditor), state.layers)
        showShell(state)
        rule.onNodeWithText("主页背景").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertEquals(listOf<ShellLayer>(profile), shell.layers)
    }

    // The background editor (B32).

    private val headers = mapOf(CoverDevice.PHONE to CoverGeometry.PHONE_HEADER, CoverDevice.DESKTOP to CoverGeometry.DESKTOP_HEADER)

    private fun showBackground(initial: BackgroundEditorState) {
        var state by mutableStateOf(initial)
        backgroundState = { state = it }
        content { BackgroundEditorScreen(state, object : BackgroundEditorIntents {}, headers, onBack = {}, onPick = {}) }
    }

    private var backgroundState: (BackgroundEditorState) -> Unit = {}

    private val confirmed = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CONFIRMED)

    @Test
    fun theOverviewShowsTheReplicaTabsCaptionNoteAndActions() {
        showBackground(BackgroundEditorState(identity = confirmed, profile = mediaProfile(background = background(MEDIA_ONE))))
        rule.onNodeWithText("主页背景").assertExists()
        rule.onNodeWithTag(backgroundDeviceTag(CoverDevice.PHONE)).assertIsSelected()
        rule.onNodeWithTag(BACKGROUND_PREVIEW_TAG).assertExists()
        rule.onNodeWithText("当前背景在手机上的效果").assertExists()
        rule.onNodeWithText("建议选择横向照片，重要内容放在画面中部偏上；不同机型显示范围略有差异。").assertExists()
        rule.onNodeWithText("移除背景").assertExists()
        rule.onNodeWithText("更换照片").assertExists()
        backgroundState(BackgroundEditorState(identity = confirmed, profile = mediaProfile(), device = CoverDevice.DESKTOP))
        settle()
        rule.onNodeWithText("尚未设置主页背景").assertExists()
        rule.onNodeWithText("移除背景").assertDoesNotExist()
        rule.onNodeWithTag(BACKGROUND_PICK_TAG).assert(hasText("选择照片"))
        rule.onNodeWithTag(backgroundDeviceTag(CoverDevice.DESKTOP)).assertIsSelected()
    }

    @Test
    fun theRemovalStepAndItsPhases() {
        val removing = BackgroundEditorState(identity = confirmed, profile = mediaProfile(background = background(MEDIA_ONE)), step = BackgroundStep.REMOVE)
        showBackground(removing)
        rule.onNodeWithText("移除背景").assertExists()
        rule.onNodeWithText("移除后主页将显示空白背景").assertExists()
        rule.onNodeWithText("取消").assertExists()
        rule.onNodeWithTag(BACKGROUND_CONFIRM_REMOVE_TAG).assert(hasText("确认移除")).assertIsEnabled()
        backgroundState(removing.copy(phase = BackgroundPhase.BIND))
        settle()
        rule.onNodeWithTag(BACKGROUND_CONFIRM_REMOVE_TAG).assert(hasText("移除中…")).assertIsNotEnabled()
        rule.onNodeWithText("正在保存…").assertExists()
        backgroundState(removing.copy(failed = true, error = BackgroundError.Failure(CoverFailureMessage.BIND_UNCERTAIN)))
        settle()
        rule.onNodeWithTag(BACKGROUND_CONFIRM_REMOVE_TAG).assert(hasText("重试移除"))
        rule.onNodeWithText("无法确认是否已保存，请重试（不会重复保存）").assertExists()
    }

    @Test
    fun theCropStepShowsTheGuidesTheNotesAndTheSavePhases() {
        val crop = BackgroundEditorState(
            identity = confirmed,
            profile = mediaProfile(),
            step = BackgroundStep.CROP,
            photo = FakePhoto(width = 900, height = 675),
            area = CropArea(0.0, 0.0, 100.0, 100.0),
        )
        showBackground(crop)
        rule.onNodeWithText("调整背景").assertExists()
        rule.onNodeWithContentDescription("待裁剪的主页背景").assertExists()
        rule.onNodeWithText("亮处为手机显示范围，虚线为电脑显示范围；重要内容请放在小框内。").performScrollTo()
        rule.onNodeWithTag(BACKGROUND_GUIDES_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, androidx.compose.ui.state.ToggleableState.On))
        rule.onNodeWithText("照片分辨率较低，在电脑大屏上可能不够清晰").assertExists()
        rule.onNodeWithTag(BACKGROUND_SAVE_TAG).assert(hasText("保存")).assertIsEnabled()
        backgroundState(crop.copy(phase = BackgroundPhase.UPLOAD))
        settle()
        rule.onNodeWithTag(BACKGROUND_SAVE_TAG).assert(hasText("保存中…")).assertIsNotEnabled()
        rule.onNodeWithText("正在上传…").assertExists()
        backgroundState(crop.copy(frame = crop.frame.zoomedTo(3.0), failed = true, error = BackgroundError.Failure(CoverFailureMessage.UPLOAD_TIMEOUT)))
        settle()
        rule.onNodeWithText("已放大到最大").assertExists()
        rule.onNodeWithTag(BACKGROUND_SAVE_TAG).assert(hasText("重试保存"))
        rule.onNodeWithText("上传超时，背景尚未更改，请检查网络后重试").assertExists()
        rule.onNodeWithText("照片和裁剪已保留。").assertExists()
        backgroundState(crop.copy(error = BackgroundError.Switched, failed = true))
        settle()
        rule.onNodeWithText("账户已切换，背景尚未更改").assertExists()
    }

    @Test
    fun theAccountLinesOfTheBackgroundEditor() {
        showBackground(BackgroundEditorState(identity = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CHECKING), profile = mediaProfile()))
        rule.onNodeWithText("正在确认账户，确认后可保存背景。").assertExists()
        backgroundState(BackgroundEditorState(identity = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.UNAVAILABLE), profile = mediaProfile()))
        settle()
        rule.onNodeWithText("暂时无法确认账户，照片和裁剪已保留。请检查网络后重试。").assertExists()
        rule.onNodeWithText("重新确认账户").assertExists()
    }

    @Test
    fun thePencilOpensTheBackgroundEditorOverThe用户Page() {
        val state = ShellReducer.reduce(ShellState(destination = Destination.USER), com.artvenn.app.shell.ShellAction.OpenBackgroundEditor)
        assertEquals(listOf<ShellLayer>(ShellLayer.BackgroundEditor), state.layers)
        showShell(state)
        rule.onNodeWithText("主页背景").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertTrue(shell.layers.isEmpty())
    }

    // The registration avatar step (B06).

    @Test
    fun theRegistrationStepFollowsTheAccountAndOffersTheEditorOnlyOnceOwned() {
        var state by mutableStateOf(RegistrationAvatarState(MEDIA_OWNER_ID, identity = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CHECKING)))
        val chosen = AtomicInteger()
        val completed = AtomicInteger()
        content {
            RegistrationAvatarStep(state, "主人甲", onChoose = { chosen.incrementAndGet() }, onRetry = {}, onReconfirm = {}, onComplete = { completed.incrementAndGet() })
        }
        rule.onNodeWithText("正在确认账户…").assertExists()
        rule.onNodeWithContentDescription("默认头像").assertExists()
        rule.onNodeWithTag(SIGNIN_AVATAR_CHOOSE_TAG).assertDoesNotExist()
        val expected = listOf(
            mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.UNAVAILABLE) to "账户已创建，暂时无法确认登录状态。",
            mediaIdentity(null, IdentityStatus.GUEST) to "账户已创建，请重新登录后设置头像。",
            mediaIdentity(MEDIA_OTHER_ID, IdentityStatus.CONFIRMED) to "登录账户已变化，请返回原页面继续。",
        )
        for ((identity, line) in expected) {
            state = RegistrationAvatarState(MEDIA_OWNER_ID, identity = identity)
            settle()
            rule.onNodeWithText(line).assertExists()
            rule.onNodeWithTag(SIGNIN_AVATAR_CHOOSE_TAG).assertDoesNotExist()
        }
        rule.onNodeWithText("账户已创建，暂时无法确认登录状态。").assertDoesNotExist()
        state = RegistrationAvatarState(MEDIA_OWNER_ID, identity = confirmed, failed = true)
        settle()
        rule.onNodeWithText("暂时无法获取头像设置。").assertExists()
        rule.onNodeWithText("重试").assertExists()
        state = RegistrationAvatarState(MEDIA_OWNER_ID, identity = confirmed)
        settle()
        rule.onNodeWithText("正在获取头像设置…").assertExists()
        // Owned without an avatar: 选择照片 and 跳过.
        state = RegistrationAvatarState(MEDIA_OWNER_ID, identity = confirmed, profile = mediaProfile())
        settle()
        rule.onNodeWithTag(SIGNIN_AVATAR_CHOOSE_TAG).assert(hasText("选择照片")).performClick()
        assertEquals(1, chosen.get())
        rule.onNodeWithTag(SIGNIN_SKIP_TAG).assert(hasText("跳过")).performClick()
        assertEquals(1, completed.get())
        assertTrue("nothing is written on 跳过", sources.avatarStarts.isEmpty() && sources.profileSaves.isEmpty())
        // The save's line, then the avatar: 更换照片 and 完成.
        state = state.copy(saving = AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.PENDING, failed = false))
        settle()
        rule.onNodeWithText("正在保存头像，回到应用后会继续。").assertExists()
        state = RegistrationAvatarState(MEDIA_OWNER_ID, identity = confirmed, profile = mediaProfile(avatar = background(MEDIA_ONE)))
        settle()
        rule.onNodeWithTag(SIGNIN_AVATAR_CHOOSE_TAG).assert(hasText("更换照片"))
        rule.onNodeWithTag(SIGNIN_AVATAR_DONE_TAG).assert(hasText("完成"))
        rule.onNodeWithContentDescription("当前头像").assertExists()
    }

    @Test
    fun theRegistrationEntryWaitsForAPendingSaveAndStaysThroughARecheck() {
        val owned = RegistrationAvatarState(MEDIA_OWNER_ID, identity = confirmed, profile = mediaProfile())
        var state by mutableStateOf(owned.copy(saving = AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.PENDING, failed = false)))
        val chosen = AtomicInteger()
        content {
            RegistrationAvatarStep(state, "主人甲", onChoose = { chosen.incrementAndGet() }, onRetry = {}, onReconfirm = {}, onComplete = {})
        }
        rule.onNodeWithTag(SIGNIN_AVATAR_CHOOSE_TAG).assertIsNotEnabled()
        state = owned.copy(saving = AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.NOT_ACCEPTED, failed = true))
        settle()
        rule.onNodeWithTag(SIGNIN_AVATAR_CHOOSE_TAG).assertIsEnabled()
        // A same-account re-check keeps 选择照片; another account hides it.
        state = owned.copy(identity = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CHECKING, revision = 2))
        settle()
        rule.onNodeWithText("正在确认账户…").assertExists()
        rule.onNodeWithTag(SIGNIN_AVATAR_CHOOSE_TAG).assertIsEnabled().performClick()
        assertEquals(1, chosen.get())
        state = owned.copy(identity = mediaIdentity(MEDIA_OTHER_ID, IdentityStatus.CHECKING, revision = 3))
        settle()
        rule.onNodeWithTag(SIGNIN_AVATAR_CHOOSE_TAG).assertDoesNotExist()
    }

    // The feedback bar (ruling 19).

    @Test
    fun theAvatarStatusReplacesOtherMessagesAndOffersRetrySaveWhenFailed() {
        val retries = AtomicInteger()
        val actions = ContentActions(
            store = { MemoryFavoritesStore() },
            readState = { ContentState(false, false, 0, 0, 0) },
            webOrigin = null,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            clock = { 0L },
            onRetryAvatar = { retries.incrementAndGet() },
        )
        // Built before the host composes, as anything posting a message builds them first.
        val handle = ContentActionsHandle { actions }.also { it.value }
        content {
            CompositionLocalProvider(LocalContentActions provides handle) { ContentNoticeHost() }
        }
        rule.runOnUiThread { actions.showSocial(SocialMessage.Failed(CommandFailure(CommandMessage.FALLBACK, null), SocialFallback.LIKE)) }
        settle()
        rule.onNodeWithText("喜欢未完成").assertExists()
        rule.runOnUiThread { actions.setAvatarStatus(AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.WAITING_FOR_NETWORK, failed = false)) }
        settle()
        rule.onNodeWithText("头像保存等待网络恢复，回到应用后会自动继续。").assertExists()
        rule.onNodeWithText("喜欢未完成").assertDoesNotExist()
        rule.onNodeWithText("重试保存").assertDoesNotExist()
        rule.runOnUiThread { actions.setAvatarStatus(AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.CONFLICT, failed = true)) }
        settle()
        rule.onNodeWithText("头像未更换：保存状态冲突，请重新选择照片。").assertExists()
        rule.onNodeWithText("重试保存").performClick()
        assertEquals(1, retries.get())
        rule.runOnUiThread {
            actions.setAvatarStatus(null)
            actions.showProfile(ProfileNotice.AVATAR_CHANGED)
        }
        settle()
        rule.onNodeWithText("头像已更换").assertExists()
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}

/** No data: the profile layer's lists stay empty. */
private object NoMediaProfileIntents : ProfileIntents {
    override fun activate(tab: ProfileTab) = Unit

    override fun loadMore(tab: ProfileTab) = Unit

    override fun retry(tab: ProfileTab) = Unit

    override fun retryProfile() = Unit
}

/** No data: the own overlay's lists stay as given. */
private object NoMediaUserPageIntents : UserPageIntents {
    override fun activate(tab: UserTab) = Unit

    override fun loadMore(tab: UserTab) = Unit

    override fun retry(tab: UserTab) = Unit
}
