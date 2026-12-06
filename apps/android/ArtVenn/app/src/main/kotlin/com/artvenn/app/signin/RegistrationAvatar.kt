package com.artvenn.app.signin

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.actions.avatarStatusMessage
import com.artvenn.app.data.ProfileMediaSources
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.profile.ProfilePipelineImage
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.AuthorProfile
import com.artvenn.reading.ProfileMediaChoice
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.media.AvatarSaveStatus
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// The registration avatar step (A2b B06), ported from apps/web/features/auth/registration-avatar.tsx:
// the 96 px preview (当前头像 / 默认头像, the name's first character or 艺), the account lines in the
// Web's priority order, the avatar saver's status line, 选择照片 / 更换照片 through the avatar
// editor (B31; shown only once the profile is confirmed as owned), and 完成 with an avatar or
// 跳过 without one. Nothing is written on 跳过.
private val PreviewSize = 96.dp

/** Where the step stands (the Web's status lines, in priority order). */
enum class RegistrationAvatarStatus {
    /** 正在确认账户… */
    CHECKING,

    /** 账户已创建，暂时无法确认登录状态。 with 重新确认账户 */
    SESSION_ERROR,

    /** 账户已创建，请重新登录后设置头像。 */
    SIGNED_OUT,

    /** 登录账户已变化，请返回原页面继续。 */
    OTHER_ACCOUNT,

    /** 暂时无法获取头像设置。 with 重试 */
    FAILED,

    /** 正在获取头像设置… */
    LOADING,

    /** The owned profile is shown. */
    READY,
}

@Immutable
data class RegistrationAvatarState(
    val accountId: String,
    val identity: IdentityState? = null,
    val profile: AuthorProfile? = null,
    val failed: Boolean = false,
    val saving: AvatarSaveStatus? = null,
) {
    val status: RegistrationAvatarStatus
        get() {
            val now = identity
            return when {
                now == null || now.checking -> RegistrationAvatarStatus.CHECKING
                now.status == IdentityStatus.UNAVAILABLE -> RegistrationAvatarStatus.SESSION_ERROR
                now.accountId == null -> RegistrationAvatarStatus.SIGNED_OUT
                now.accountId != accountId -> RegistrationAvatarStatus.OTHER_ACCOUNT
                failed -> RegistrationAvatarStatus.FAILED
                profile == null -> RegistrationAvatarStatus.LOADING
                else -> RegistrationAvatarStatus.READY
            }
        }

    /**
     * The profile is the new account's own: 选择照片 / 更换照片 show (registration-avatar.tsx
     * `currentProfile`). A re-check of the same account (正在确认账户…, or an unanswered check)
     * keeps the entry; only another account, or none, hides it.
     */
    val owned: Boolean
        get() {
            val now = identity ?: return false
            val shown = profile ?: return false
            if (!shown.isOwner || shown.id != accountId || now.accountId != accountId) return false
            return now.confirmedAccountId == accountId || now.checking || now.status == IdentityStatus.UNAVAILABLE
        }

    /** 选择照片 / 更换照片 are disabled while the avatar save is pending and has not failed (`AvatarEntry`). */
    val canChoose: Boolean get() = owned && (saving == null || saving.failed)
}

/**
 * The step's account and profile: the profile is read once the new account is confirmed, again
 * after 重试, and again when its avatar save completes. [scope] replaces `viewModelScope` in tests.
 */
class RegistrationAvatarViewModel(
    private val sources: ProfileMediaSources,
    accountId: String,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope
    private val mutable = MutableStateFlow(RegistrationAvatarState(accountId))
    val state: StateFlow<RegistrationAvatarState> = mutable.asStateFlow()
    private var readJob: Job? = null

    init {
        work.launch {
            sources.identity.collect { identity ->
                // Another account (or none) drops the profile; a same-account re-check keeps it.
                if (identity.accountId != accountId) readJob?.cancel()
                mutable.update { if (identity.accountId != accountId) it.copy(identity = identity, profile = null, failed = false) else it.copy(identity = identity) }
                if (identity.confirmedAccountId == accountId && mutable.value.profile == null && readJob?.isActive != true) read()
            }
        }
        work.launch {
            sources.avatarStatus.collect { status ->
                mutable.update { it.copy(saving = status?.takeIf { s -> s.accountId == accountId }) }
            }
        }
        work.launch { sources.avatarSaved.collect { saved -> if (saved == accountId) read() } }
    }

    fun retry() {
        mutable.update { it.copy(failed = false) }
        read()
    }

    fun reconfirm() {
        work.launch { sources.checkIdentity() }
    }

    private fun read() {
        val accountId = mutable.value.accountId
        readJob?.cancel()
        readJob = work.launch {
            val profile = try {
                sources.ownProfile(accountId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            mutable.update { if (profile == null) it.copy(failed = true) else it.copy(profile = profile, failed = false) }
        }
    }
}

/**
 * The step bound to its ViewModel (in the sign-in layer's store). [onChoosePhoto] opens the avatar
 * editor on a picked photo; [onComplete] is 完成 / 跳过.
 */
@Composable
internal fun RegistrationAvatar(
    sources: Lazy<ProfileMediaSources>,
    accountId: String,
    name: String?,
    owner: ViewModelStoreOwner?,
    onChoosePhoto: (String) -> Unit,
    onComplete: () -> Unit,
) {
    val factory = remember(sources, accountId) { viewModelFactory { initializer { RegistrationAvatarViewModel(sources.value, accountId) } } }
    val store = owner ?: checkNotNull(LocalViewModelStoreOwner.current)
    val model: RegistrationAvatarViewModel = viewModel(store, "registration-avatar:$accountId", factory)
    val state by model.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onChoosePhoto(uri.toString())
    }
    RegistrationAvatarStep(
        state = state,
        name = name,
        onChoose = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onRetry = model::retry,
        onReconfirm = model::reconfirm,
        onComplete = onComplete,
    )
}

/** The stateless step. */
@Composable
internal fun RegistrationAvatarStep(
    state: RegistrationAvatarState,
    name: String?,
    onChoose: () -> Unit,
    onRetry: () -> Unit,
    onReconfirm: () -> Unit,
    onComplete: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val avatar = state.profile?.avatar
    val shownName = state.profile?.displayName ?: name
    val initial = shownName?.let { text -> text.codePoints().findFirst().orElse(-1).takeIf { it >= 0 }?.let { String(Character.toChars(it)) } }
        ?: stringResource(R.string.registration_avatar_fallback)
    val description = stringResource(if (avatar != null) R.string.registration_avatar_current else R.string.registration_avatar_default)
    val density = LocalDensity.current
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(5)),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(PreviewSize)
                .clip(CircleShape)
                .background(colors.getValue("background-muted"))
                .testTag(SIGNIN_AVATAR_TAG)
                .semantics { contentDescription = description },
        ) {
            if (avatar != null) {
                val media = remember(avatar) { ImageMedia(avatar.id, ProfileMediaChoice.header(avatar), null) }
                ProfilePipelineImage(media, with(density) { PreviewSize.toPx().toDouble() }, ContentScale.Crop, Modifier.size(PreviewSize))
            } else {
                Text(text = initial, style = ArtVennDesign.type("section-title", editorial = true), color = colors.getValue("text-secondary"))
            }
        }
        when (state.status) {
            RegistrationAvatarStatus.CHECKING -> StepHint(stringResource(R.string.avatar_editor_checking))
            RegistrationAvatarStatus.SESSION_ERROR -> {
                FormError(stringResource(R.string.registration_avatar_session))
                QuietAction(stringResource(R.string.avatar_editor_reconfirm), enabled = true, onClick = onReconfirm)
            }
            RegistrationAvatarStatus.SIGNED_OUT -> FormError(stringResource(R.string.registration_avatar_signed_out))
            RegistrationAvatarStatus.OTHER_ACCOUNT -> FormError(stringResource(R.string.registration_avatar_changed))
            RegistrationAvatarStatus.FAILED -> {
                FormError(stringResource(R.string.registration_avatar_failed))
                QuietAction(stringResource(R.string.retry), enabled = true, onClick = onRetry)
            }
            RegistrationAvatarStatus.LOADING -> StepHint(stringResource(R.string.registration_avatar_loading))
            RegistrationAvatarStatus.READY -> Unit
        }
        state.saving?.let { saving ->
            val text = stringResource(avatarStatusMessage(saving.message))
            if (saving.failed) FormError(text) else StepHint(text)
        }
        if (state.owned) {
            if (avatar != null) {
                QuietAction(
                    stringResource(R.string.registration_avatar_change),
                    enabled = state.canChoose,
                    onClick = onChoose,
                    modifier = Modifier.testTag(SIGNIN_AVATAR_CHOOSE_TAG),
                )
            } else {
                PrimaryAction(stringResource(R.string.registration_avatar_choose), enabled = state.canChoose, tag = SIGNIN_AVATAR_CHOOSE_TAG, onClick = onChoose)
            }
        }
        if (avatar != null) {
            PrimaryAction(stringResource(R.string.registration_avatar_done), enabled = true, tag = SIGNIN_AVATAR_DONE_TAG, onClick = onComplete)
        } else {
            QuietAction(
                label = stringResource(R.string.registration_avatar_skip),
                enabled = true,
                onClick = onComplete,
                modifier = Modifier.testTag(SIGNIN_SKIP_TAG),
            )
        }
    }
}

/** `.hint` (`role=status`). */
@Composable
private fun StepHint(text: String) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-secondary"),
        style = ArtVennDesign.type("body-small"),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

internal const val SIGNIN_AVATAR_CHOOSE_TAG = "signin-avatar-choose"
internal const val SIGNIN_AVATAR_DONE_TAG = "signin-avatar-done"
