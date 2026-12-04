package com.artvenn.app.profile

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
import com.artvenn.app.data.CoverRequestException
import com.artvenn.app.data.LocalProfileMediaSources
import com.artvenn.app.data.ProfileMediaSources
import com.artvenn.app.data.ProfileNotice
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ProfilePhoto
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.AuthorProfile
import com.artvenn.reading.ResponsiveMedia
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.media.CoverDevice
import com.artvenn.reading.media.CoverErrorCode
import com.artvenn.reading.media.CoverExportException
import com.artvenn.reading.media.CoverExportResult
import com.artvenn.reading.media.CoverFailureMessage
import com.artvenn.reading.media.CoverGeometry
import com.artvenn.reading.media.CoverRect
import com.artvenn.reading.media.CoverSaveFailure
import com.artvenn.reading.media.CoverSaveFailures
import com.artvenn.reading.media.CoverSavePhase
import com.artvenn.reading.media.CropArea
import com.artvenn.reading.media.CropFrame
import com.artvenn.reading.media.HeaderBox
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// 主页背景 (A2b B32), ported from apps/web/features/authors/profile-background-editor.tsx with
// profile-cover-stage.tsx, profile-cover-preview.tsx and profile-cover.ts: the overview (the 手机 /
// 电脑 replica of the original PNG and the notes), 选择照片 / 更换照片, 调整背景 (the 4:3 frame,
// top-anchored guides, the safe rect, 参考线, the low-resolution and max-zoom notes), 保存 with
// four phases, the 移除背景 flow, the Web failure table and its retry semantics (the same bytes and
// ids; new ids after 409 or 404), and the uncertain-bind check on leave. The editor closes when the
// header shows the new picture, or after 15 s. Geometry and copy rules are core-reading's.
private const val GUIDE_DIM_ALPHA = 0.55f
private const val PANEL_FADE_ALPHA = 0.7f
private const val GHOST_ALPHA = 0.85f
private val GuideStroke = 1.dp
private val GuideDash = 6.dp
private val PreviewMaxHeight = 360.dp
private val PreviewRadius = 12.dp
private val StepBarHeight = 4.dp

enum class BackgroundStep { OVERVIEW, CROP, REMOVE }

/** `Phase`: idle, then export → upload → bind → refresh → done. */
enum class BackgroundPhase { IDLE, EXPORT, UPLOAD, BIND, REFRESH, DONE }

/** An error line of the editor. */
@Immutable
sealed interface BackgroundError {
    data class Failure(val message: CoverFailureMessage) : BackgroundError

    /** 账户已切换，背景尚未更改 */
    data object Switched : BackgroundError

    /** 账户状态已变化，无法确认是否已保存，请确认账户后重试（不会重复保存） */
    data object ChangedDuringBind : BackgroundError
}

@Immutable
data class BackgroundEditorState(
    val identity: IdentityState? = null,
    val profile: AuthorProfile? = null,
    val profileFailed: Boolean = false,
    val step: BackgroundStep = BackgroundStep.OVERVIEW,
    val thisDevice: CoverDevice = CoverDevice.PHONE,
    val device: CoverDevice = thisDevice,
    val photo: ProfilePhoto? = null,
    val photoKey: Int = 0,
    val decoding: Boolean = false,
    val frame: CropFrame = CropFrame(),
    val area: CropArea? = null,
    val guides: Boolean = true,
    val phase: BackgroundPhase = BackgroundPhase.IDLE,
    val failed: Boolean = false,
    val error: BackgroundError? = null,
    /** The notice the editor closed with (phase done). */
    val done: ProfileNotice? = null,
) {
    /** `BUSY`: a save or removal runs, up to the header's refresh. */
    val busy: Boolean get() = phase in BUSY

    /** `allowed`: the confirmed owner, not checking and without a session error. */
    val allowed: Boolean
        get() {
            val owner = profile ?: return false
            val now = identity ?: return false
            return owner.isOwner && now.accountId == owner.id && now.status == IdentityStatus.CONFIRMED
        }

    val sessionError: Boolean get() = identity?.status == IdentityStatus.UNAVAILABLE

    val canSave: Boolean get() = allowed && !busy && !decoding && photo != null && area != null

    /** 低分辨率: the crop is narrower than 1024 source pixels. */
    val lowResolution: Boolean get() = area?.let { a -> photo?.let { CoverGeometry.isLowResolution(a, it.width.toDouble()) } } == true

    private companion object {
        val BUSY = setOf(BackgroundPhase.EXPORT, BackgroundPhase.UPLOAD, BackgroundPhase.BIND, BackgroundPhase.REFRESH)
    }
}

/** What the editor asks of its ViewModel. */
interface BackgroundEditorIntents {
    fun selectDevice(device: CoverDevice) {}

    fun choose(uri: String) {}

    fun frame(frame: CropFrame) {}

    fun area(area: CropArea) {}

    fun reset() {}

    fun toggleGuides() {}

    fun toRemove() {}

    fun toOverview() {}

    fun save() {}

    fun remove() {}

    fun reconfirm() {}

    fun retryProfile() {}
}

/**
 * The background editor of one opening. [thisDevice] is the default tab (手机 below 768 dp). The
 * exported PNG and the save's ids (`Intent`) are kept for 重试保存; [refreshTimeoutMillis] is the
 * Web's 15 s. [scope] replaces `viewModelScope` in tests.
 */
class BackgroundEditorViewModel(
    private val sources: ProfileMediaSources,
    thisDevice: CoverDevice,
    scope: CoroutineScope? = null,
    private val refreshTimeoutMillis: Long = REFRESH_TIMEOUT_MS,
) : ViewModel(), BackgroundEditorIntents {
    private val work: CoroutineScope = scope ?: viewModelScope
    private val mutable = MutableStateFlow(BackgroundEditorState(identity = sources.identity.value, thisDevice = thisDevice))
    val state: StateFlow<BackgroundEditorState> = mutable.asStateFlow()

    private class Exported(val photoKey: Int, val area: CropArea, val result: CoverExportResult)

    /** The ids pinned to one exported image ([result] null: a removal). */
    private data class Intent(
        val result: CoverExportResult?,
        val uploadId: String,
        val saveId: String,
        val mediaId: String?,
        val uploaded: Boolean,
    )

    private var exported: Exported? = null
    private var intent: Intent? = null
    private var uncertain = false
    private var target: String? = null
    private var generation = 0
    private var decodeJob: Job? = null

    /** The running save (export, upload, bind), whose export may still draw from the photo. */
    private var saveJob: Job? = null
    private var profileJob: Job? = null

    private val current: BackgroundEditorState get() = mutable.value

    init {
        work.launch { sources.identity.collect { identity -> mutable.update { it.copy(identity = identity) } } }
        readProfile()
    }

    private fun readProfile() {
        val accountId = sources.identity.value.accountId
        profileJob?.cancel()
        if (accountId == null) {
            mutable.update { it.copy(profileFailed = true) }
            return
        }
        mutable.update { it.copy(profileFailed = false) }
        profileJob = work.launch {
            val profile = try {
                sources.ownProfile(accountId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            mutable.update {
                if (profile == null || profile.id != accountId || !profile.isOwner) it.copy(profileFailed = true) else it.copy(profile = profile)
            }
        }
    }

    override fun retryProfile() {
        if (current.profile == null) readProfile()
    }

    override fun selectDevice(device: CoverDevice) {
        mutable.update { it.copy(device = device) }
    }

    override fun choose(uri: String) {
        if (current.busy) return
        val run = ++generation
        decodeJob?.cancel()
        mutable.update { it.copy(decoding = true, error = null) }
        decodeJob = work.launch {
            val photo = try {
                sources.photos.read(uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // A failed reselect keeps the current photo and crop.
                if (run == generation) {
                    val code = (failure as? CoverExportException)?.code ?: CoverErrorCode.DECODE
                    mutable.update { it.copy(decoding = false, error = BackgroundError.Failure(CoverSaveFailures.message(CoverSaveFailure.Source(code), null, true))) }
                }
                return@launch
            }
            if (run != generation) {
                photo.release()
                return@launch
            }
            releasePhoto()
            mutable.update {
                it.copy(
                    photo = photo,
                    photoKey = it.photoKey + 1,
                    decoding = false,
                    frame = it.frame.restarted(),
                    area = null,
                    failed = false,
                    step = BackgroundStep.CROP,
                )
            }
        }
    }

    override fun frame(frame: CropFrame) {
        mutable.update { if (it.busy) it else it.copy(frame = frame) }
    }

    override fun area(area: CropArea) {
        mutable.update { it.copy(area = area) }
    }

    override fun reset() {
        mutable.update { it.copy(frame = it.frame.reset(blocked = it.busy)) }
    }

    override fun toggleGuides() {
        mutable.update { it.copy(guides = !it.guides) }
    }

    override fun toRemove() {
        if (current.busy || current.decoding) return
        mutable.update { it.copy(error = null, failed = false, step = BackgroundStep.REMOVE) }
    }

    /** Back from 调整背景 or 移除背景: the overview, dropping the chosen photo. */
    override fun toOverview() {
        if (current.busy) return
        generation++
        decodeJob?.cancel()
        checkUncertain()
        releasePhoto()
        mutable.update { it.copy(decoding = false, failed = false, error = null, step = BackgroundStep.OVERVIEW, area = null) }
    }

    /** Back: true when the editor handled it (a step returned, or nothing moves while busy); false closes. */
    fun back(): Boolean {
        val state = current
        if (state.busy) return true
        if (state.step != BackgroundStep.OVERVIEW) {
            toOverview()
            return true
        }
        return false
    }

    override fun reconfirm() {
        work.launch { sources.checkIdentity() }
    }

    override fun save() {
        val state = current
        val photo = state.photo ?: return
        val area = state.area ?: return
        if (!state.canSave) return
        mutable.update { it.copy(error = null, failed = false) }
        val epoch = sources.identity.value.revision
        val chosen = state.photoKey
        saveJob = work.launch {
            var stage: CoverSavePhase? = null
            try {
                var done = exported
                if (done == null || done.photoKey != chosen || !CoverGeometry.sameArea(done.area, area, photo.width.toDouble(), photo.height.toDouble())) {
                    go(BackgroundPhase.EXPORT)
                    done = Exported(chosen, area, sources.photos.exportCover(photo, area))
                    exported = done
                }
                if (intent?.result !== done.result) intent = Intent(done.result, sources.newKey(), sources.newKey(), null, uploaded = false)
                var pending = checkNotNull(intent)
                if (!stillCurrent(epoch)) return@launch interrupted()
                if (!pending.uploaded) {
                    stage = CoverSavePhase.UPLOAD
                    go(BackgroundPhase.UPLOAD)
                    val media = sources.uploadBackground(done.result.png, pending.uploadId)
                    if (!stillCurrent(epoch)) return@launch interrupted()
                    pending = pending.copy(mediaId = media, uploaded = true)
                    intent = pending
                }
                stage = CoverSavePhase.BIND
                go(BackgroundPhase.BIND)
                sources.bindBackground(pending.saveId, pending.mediaId)
                confirm(pending.mediaId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onFailure(failure, stage, epoch)
            }
        }
    }

    override fun remove() {
        val state = current
        if (state.busy || !state.allowed) return
        mutable.update { it.copy(error = null, failed = false) }
        val epoch = sources.identity.value.revision
        work.launch {
            val existing = intent
            val pending = if (existing != null && existing.result == null) existing else Intent(null, "", sources.newKey(), null, uploaded = true)
            intent = pending
            if (!stillCurrent(epoch)) return@launch interrupted()
            go(BackgroundPhase.BIND)
            try {
                sources.bindBackground(pending.saveId, null)
                confirm(null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onFailure(failure, CoverSavePhase.BIND, epoch)
            }
        }
    }

    private fun go(phase: BackgroundPhase) {
        mutable.update { it.copy(phase = phase) }
    }

    /** Epoch and owner only: a session revalidation is not a switch. */
    private fun stillCurrent(epoch: Long): Boolean {
        val identity = sources.identity.value
        return identity.accountId == current.profile?.id && identity.revision == epoch
    }

    private fun interrupted() {
        intent = null
        fail(
            if (sources.identity.value.confirmedAccountId == null) BackgroundError.Failure(CoverFailureMessage.ACCOUNT_UNCONFIRMED)
            else BackgroundError.Switched,
        )
    }

    private fun onFailure(error: Exception, stage: CoverSavePhase?, epoch: Long) {
        // A lost bind answer may hide a committed save: the overview checks it on leave.
        if (stage == CoverSavePhase.BIND) uncertain = true
        if (sources.identity.value.revision != epoch) {
            if (stage != CoverSavePhase.BIND) return interrupted()
            // The same ids are safe to retry: the server replays a committed save.
            return fail(BackgroundError.ChangedDuringBind)
        }
        val failure = when {
            stage == null -> CoverSaveFailure.Source((error as? CoverExportException)?.code ?: CoverErrorCode.EXPORT)
            error is CoverRequestException -> error.failure
            error is CoverExportException -> CoverSaveFailure.Source(error.code)
            else -> CoverSaveFailure.Network
        }
        if (CoverSaveFailures.needsFreshIntent(failure)) intent = null
        val confirmed = sources.identity.value.confirmedAccountId != null
        fail(BackgroundError.Failure(CoverSaveFailures.message(failure, stage, confirmed)))
    }

    private fun fail(error: BackgroundError) {
        mutable.update { it.copy(phase = BackgroundPhase.IDLE, failed = true, error = error) }
    }

    /** Confirmed: the header refreshes; the editor closes once it shows the picture, or after 15 s. */
    private fun confirm(media: String?) {
        uncertain = false
        target = media
        go(BackgroundPhase.REFRESH)
        sources.profileChanged()
        val accountId = current.profile?.id ?: return finish(fallbackNotice(media))
        work.launch {
            val notice = withTimeoutOrNull(refreshTimeoutMillis) {
                val fresh = try {
                    sources.ownProfile(accountId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (fresh != null && fresh.id == accountId) mutable.update { it.copy(profile = fresh) }
                val shown = fresh?.background
                if (fresh == null || shown?.id != media) awaitCancellation()
                if (shown == null) {
                    ProfileNotice.BACKGROUND_REMOVED
                } else {
                    sources.awaitHeaderPicture(accountId, shown)
                    ProfileNotice.BACKGROUND_UPDATED
                }
            } ?: fallbackNotice(media)
            finish(notice)
        }
    }

    private fun fallbackNotice(media: String?): ProfileNotice =
        if (media == null) ProfileNotice.BACKGROUND_REMOVED else ProfileNotice.BACKGROUND_SAVED_LATER

    private fun finish(notice: ProfileNotice) {
        if (current.phase != BackgroundPhase.REFRESH) return
        mutable.update { it.copy(phase = BackgroundPhase.DONE, done = notice) }
        sources.notify(notice)
    }

    /** After a bind without a definite answer: one read when the author leaves the step. */
    private fun checkUncertain() {
        if (!uncertain || current.phase != BackgroundPhase.IDLE) return
        val profile = current.profile ?: return
        uncertain = false
        sources.checkUncertainBackground(profile.id, profile.background?.id)
    }

    private fun releasePhoto() {
        current.photo?.release()
        exported = null
        intent = null
        mutable.update { it.copy(photo = null) }
    }

    override fun onCleared() {
        // Leaving after an unconfirmed save still checks it; a confirmed save says so.
        checkUncertain()
        if (current.phase == BackgroundPhase.REFRESH) {
            sources.notify(if (target == null) ProfileNotice.BACKGROUND_REMOVED else ProfileNotice.BACKGROUND_SAVED)
        }
        val photo = current.photo ?: return
        // Never recycle the pixels under a running export (as AvatarEditor): release them once the
        // save has finished. A cancelled save is still running until its export returns.
        val running = saveJob?.takeIf { !it.isCompleted }
        if (running != null) running.invokeOnCompletion { photo.release() } else photo.release()
    }

    companion object {
        /** REFRESH_TIMEOUT_MS. */
        const val REFRESH_TIMEOUT_MS: Long = 15_000
    }
}

/**
 * The editor layer: its ViewModel lives in the layer's own store. Back returns a step to the
 * overview, closes from the overview, and does nothing while a save runs (`dismissible={!busy}`).
 */
@Composable
internal fun BackgroundEditorLayer(onAction: (ShellAction) -> Unit) {
    val sources = LocalProfileMediaSources.current ?: return
    // The window's width in dp (the Web's viewport width), from the window's container size.
    val density = LocalDensity.current
    val width = with(density) { LocalWindowInfo.current.containerSize.width.toDp().value.toDouble() }
    val model = backgroundEditorViewModel(sources, CoverGeometry.deviceForWidth(width), LocalViewModelStoreOwner.current)
    val state by model.state.collectAsStateWithLifecycle()
    val close = remember(onAction) { { onAction(ShellAction.CloseLayer(ShellLayer.BackgroundEditor.identity)) } }
    LaunchedEffect(state.done) { if (state.done != null) close() }
    val back = { if (!model.back()) close() }
    BackHandler(enabled = state.done == null, onBack = back)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.choose(uri.toString())
    }
    val headers = remember(sources, state.profile?.id) {
        mapOf(
            CoverDevice.PHONE to (sources.value.headerBox(state.profile?.id) ?: CoverGeometry.PHONE_HEADER),
            CoverDevice.DESKTOP to CoverGeometry.DESKTOP_HEADER,
        )
    }
    BackgroundEditorScreen(
        state = state,
        intents = model,
        headers = headers,
        onBack = back,
        onPick = { if (!state.busy) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
    )
}

@Composable
private fun backgroundEditorViewModel(sources: Lazy<ProfileMediaSources>, device: CoverDevice, owner: ViewModelStoreOwner?): BackgroundEditorViewModel {
    val factory = remember(sources) { viewModelFactory { initializer { BackgroundEditorViewModel(sources.value, device) } } }
    return if (owner != null) viewModel(viewModelStoreOwner = owner, factory = factory) else viewModel(factory = factory)
}

/** The stateless editor. [headers] are the header boxes of the two tabs. */
@Composable
internal fun BackgroundEditorScreen(
    state: BackgroundEditorState,
    intents: BackgroundEditorIntents,
    headers: Map<CoverDevice, HeaderBox>,
    onBack: () -> Unit,
    onPick: () -> Unit,
) {
    val title = stringResource(
        when (state.step) {
            BackgroundStep.OVERVIEW -> R.string.background_title
            BackgroundStep.CROP -> R.string.background_crop_title
            BackgroundStep.REMOVE -> R.string.background_remove_title
        },
    )
    EditorFrame(title = title, onBack = onBack, backEnabled = !state.busy) {
        val photo = state.photo
        if (state.step == BackgroundStep.CROP && photo != null) {
            CropStep(state, photo, intents, headers, onPick)
        } else {
            OverviewStep(state, intents, headers, onPick)
        }
    }
}

@Composable
private fun CropStep(
    state: BackgroundEditorState,
    photo: ProfilePhoto,
    intents: BackgroundEditorIntents,
    headers: Map<CoverDevice, HeaderBox>,
    onPick: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val other = if (state.device == CoverDevice.PHONE) CoverDevice.DESKTOP else CoverDevice.PHONE
    val guides = state.guides
    val selected = headers.getValue(state.device)
    val dashed = headers.getValue(other)
    val dim = colors.getValue("ink-black").copy(alpha = GUIDE_DIM_ALPHA)
    val line = colors.getValue("paper-light")
    val shade = colors.getValue("paper-dark")
    key(state.photoKey) {
        CropStage(
            image = photo.display,
            aspect = CoverGeometry.ASPECT.toFloat(),
            frame = state.frame,
            locked = state.busy,
            label = stringResource(R.string.background_stage),
            onFrame = intents::frame,
            onArea = intents::area,
            tag = BACKGROUND_STAGE_TAG,
        ) {
            if (guides) drawGuides(selected, dashed, dim, line, shade)
        }
    }
    CropTools(pristine = state.frame.isPristine, locked = state.busy, onReset = intents::reset)
    GuidesSwitch(state.guides, state.device, other, intents::toggleGuides)
    if (state.frame.showsMaxZoomNote) EditorNote(stringResource(R.string.crop_max_zoom), status = true)
    if (state.lowResolution) EditorNote(stringResource(R.string.background_low_resolution), status = true)
    EditorActions {
        EditorButton(
            label = stringResource(R.string.background_reselect),
            enabled = !state.busy && !state.decoding,
            onClick = onPick,
            primary = false,
            description = stringResource(R.string.background_choose_label),
        )
        EditorButton(
            label = stringResource(
                when {
                    state.busy -> R.string.background_saving
                    state.failed -> R.string.background_retry_save
                    else -> R.string.background_save
                },
            ),
            enabled = state.canSave,
            onClick = intents::save,
            primary = true,
            modifier = Modifier.testTag(BACKGROUND_SAVE_TAG),
        )
    }
    Opening(state)
    SaveProgress(state)
    Problems(state, intents)
}

@Composable
private fun OverviewStep(
    state: BackgroundEditorState,
    intents: BackgroundEditorIntents,
    headers: Map<CoverDevice, HeaderBox>,
    onPick: () -> Unit,
) {
    val profile = state.profile
    if (profile == null) {
        if (state.profileFailed) {
            EditorError(stringResource(R.string.settings_account_profile_error))
            EditorButton(stringResource(R.string.retry), enabled = true, onClick = intents::retryProfile, primary = false)
        } else {
            EditorNote(stringResource(R.string.avatar_editor_checking), status = true)
        }
        return
    }
    val removing = state.step == BackgroundStep.REMOVE
    DeviceTabs(state.device, intents::selectDevice)
    val deviceLabel = stringResource(deviceLabel(state.device))
    CoverPreview(
        background = profile.background.takeUnless { removing },
        header = headers.getValue(state.device),
        name = profile.displayName,
    )
    Text(
        text = when {
            removing -> stringResource(R.string.background_remove_caption)
            profile.background != null -> stringResource(R.string.background_current, deviceLabel)
            else -> stringResource(R.string.background_none)
        },
        color = ArtVennDesign.colors.getValue("text-primary"),
        style = ArtVennDesign.type("body"),
        modifier = Modifier.fillMaxWidth(),
    )
    if (!removing) EditorNote(stringResource(R.string.background_note))
    Opening(state)
    SaveProgress(state)
    Problems(state, intents)
    EditorActions {
        if (removing) {
            EditorButton(stringResource(R.string.background_cancel), enabled = !state.busy, onClick = intents::toOverview, primary = false)
            EditorButton(
                label = stringResource(
                    when {
                        state.busy -> R.string.background_removing
                        state.failed -> R.string.background_retry_remove
                        else -> R.string.background_confirm_remove
                    },
                ),
                enabled = state.allowed && !state.busy,
                onClick = intents::remove,
                primary = true,
                modifier = Modifier.testTag(BACKGROUND_CONFIRM_REMOVE_TAG),
            )
        } else {
            if (profile.background != null) {
                EditorButton(
                    stringResource(R.string.background_remove),
                    enabled = !state.busy && !state.decoding,
                    onClick = intents::toRemove,
                    primary = false,
                )
            }
            EditorButton(
                label = stringResource(if (profile.background != null) R.string.background_change else R.string.background_choose),
                enabled = !state.busy && !state.decoding,
                onClick = onPick,
                primary = true,
                description = stringResource(R.string.background_choose_label),
                modifier = Modifier.testTag(BACKGROUND_PICK_TAG),
            )
        }
    }
}

@Composable
private fun Opening(state: BackgroundEditorState) {
    if (state.decoding) EditorNote(stringResource(R.string.avatar_editor_opening), status = true)
}

/** The step bars (4, or 2 for a removal) and the phase line. */
@Composable
private fun SaveProgress(state: BackgroundEditorState) {
    if (!state.busy) return
    val colors = ArtVennDesign.colors
    val steps = if (state.step == BackgroundStep.REMOVE) {
        listOf(BackgroundPhase.BIND, BackgroundPhase.REFRESH)
    } else {
        listOf(BackgroundPhase.EXPORT, BackgroundPhase.UPLOAD, BackgroundPhase.BIND, BackgroundPhase.REFRESH)
    }
    val active = steps.indexOf(state.phase)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
    ) {
        steps.forEachIndexed { index, _ ->
            Box(
                Modifier
                    .weight(1f)
                    .height(StepBarHeight)
                    .clip(RoundedCornerShape(ArtVennDesign.radii.getValue("full")))
                    .background(colors.getValue(if (index <= active) "seal-red" else "border-subtle")),
            )
        }
    }
    val status = when (state.phase) {
        BackgroundPhase.EXPORT -> R.string.background_phase_export
        BackgroundPhase.UPLOAD -> R.string.background_phase_upload
        BackgroundPhase.BIND -> R.string.background_phase_bind
        else -> R.string.background_phase_refresh
    }
    EditorNote(stringResource(status), status = true)
}

@Composable
private fun Problems(state: BackgroundEditorState, intents: BackgroundEditorIntents) {
    if (state.profile != null && !state.allowed && !state.sessionError) EditorNote(stringResource(R.string.background_unconfirmed), status = true)
    if (state.sessionError) {
        EditorError(stringResource(R.string.background_session))
        EditorButton(
            stringResource(R.string.avatar_editor_reconfirm),
            enabled = state.identity?.checking != true && !state.busy,
            onClick = intents::reconfirm,
            primary = false,
        )
    }
    val error = state.error ?: return
    EditorError(backgroundErrorText(error))
    if (state.failed && state.step == BackgroundStep.CROP) EditorNote(stringResource(R.string.background_kept))
}

@Composable
private fun backgroundErrorText(error: BackgroundError): String = stringResource(
    when (error) {
        BackgroundError.Switched -> R.string.background_fail_switched
        BackgroundError.ChangedDuringBind -> R.string.background_fail_epoch
        is BackgroundError.Failure -> when (error.message) {
            CoverFailureMessage.HEIC -> R.string.photo_heic
            CoverFailureMessage.PIXELS -> R.string.photo_pixels
            CoverFailureMessage.DECODE -> R.string.photo_decode
            CoverFailureMessage.BLANK -> R.string.photo_blank
            CoverFailureMessage.EXPORT -> R.string.background_fail_export
            CoverFailureMessage.ACCOUNT_UNCONFIRMED -> R.string.background_fail_unconfirmed
            CoverFailureMessage.SESSION_EXPIRED -> R.string.background_fail_session
            CoverFailureMessage.STATE_CHANGED -> R.string.background_fail_state
            CoverFailureMessage.NOT_ACCEPTED -> R.string.background_fail_not_accepted
            CoverFailureMessage.SERVICE_UNAVAILABLE -> R.string.background_fail_service
            CoverFailureMessage.BIND_UNCERTAIN -> R.string.background_fail_uncertain
            CoverFailureMessage.UPLOAD_TIMEOUT -> R.string.background_fail_timeout
            CoverFailureMessage.NETWORK -> R.string.background_fail_network
        }
    },
)

private fun deviceLabel(device: CoverDevice): Int = when (device) {
    CoverDevice.PHONE -> R.string.background_phone
    CoverDevice.DESKTOP -> R.string.background_desktop
}

/** The 预览设备 tabs 手机 and 电脑. */
@Composable
private fun DeviceTabs(selected: CoverDevice, onSelect: (CoverDevice) -> Unit) {
    val colors = ArtVennDesign.colors
    val label = stringResource(R.string.background_devices)
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Row(
        Modifier
            .fillMaxWidth()
            .semantics { contentDescription = label }
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3), Alignment.CenterHorizontally),
    ) {
        for (device in CoverDevice.entries) {
            val on = device == selected
            Box(
                Modifier
                    .heightIn(min = TabTarget)
                    .clip(shape)
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(device) })
                    .background(colors.getValue(if (on) "text-primary" else "background-muted"), shape)
                    .padding(horizontal = ArtVennDesign.spacing.getValue(5), vertical = ArtVennDesign.spacing.getValue(3))
                    .testTag(backgroundDeviceTag(device)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(deviceLabel(device)),
                    color = colors.getValue(if (on) "background-page" else "text-primary"),
                    style = ArtVennDesign.type("body-small"),
                )
            }
        }
    }
}

private val TabTarget = 48.dp

/** 参考线 with its description. */
@Composable
private fun GuidesSwitch(on: Boolean, device: CoverDevice, other: CoverDevice, onToggle: () -> Unit) {
    val colors = ArtVennDesign.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TabTarget)
            .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() })
            .testTag(BACKGROUND_GUIDES_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
    ) {
        Text(stringResource(R.string.background_guides), color = colors.getValue("text-primary"), style = ArtVennDesign.type("body"), modifier = Modifier.weight(1f))
        Switch(
            checked = on,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.getValue("background-surface"),
                checkedTrackColor = colors.getValue("seal-red"),
                checkedBorderColor = colors.getValue("seal-red"),
                uncheckedThumbColor = colors.getValue("text-secondary"),
                uncheckedTrackColor = colors.getValue("background-muted"),
                uncheckedBorderColor = colors.getValue("border-default"),
            ),
        )
    }
    EditorNote(stringResource(R.string.background_guides_help, stringResource(deviceLabel(device)), stringResource(deviceLabel(other))))
}

/**
 * The scaled header replica (profile-cover-preview.tsx): the device's header box with the
 * original PNG (`readEligibleOwnedMedia`) covering it top-anchored, and the identity ghost
 * (the panel fade, the avatar circle and the name).
 */
@Composable
private fun CoverPreview(background: com.artvenn.model.ProfileMedia?, header: HeaderBox, name: String) {
    val colors = ArtVennDesign.colors
    val aspect = (header.width / header.height).toFloat()
    val guides = remember(header) { CoverGeometry.guidesFor(header) }
    val shade = colors.getValue("paper-dark")
    val ghost = colors.getValue("paper-light").copy(alpha = GHOST_ALPHA)
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = min(maxWidth.value, PreviewMaxHeight.value * aspect).dp
        val density = LocalDensity.current
        Box(
            Modifier
                .width(width)
                .aspectRatio(aspect)
                .clip(RoundedCornerShape(PreviewRadius))
                .background(shade)
                .testTag(BACKGROUND_PREVIEW_TAG),
        ) {
            if (background != null) {
                val media = remember(background) {
                    ImageMedia(background.id, ResponsiveMedia(background.src, background.width.toLong(), background.height.toLong(), null), null)
                }
                ProfilePipelineImage(media, with(density) { width.toPx().toDouble() }, ContentScale.Crop, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = name }
                    .drawBehind {
                        val panelTop = guides.panelTop.toFloat() * size.height
                        drawRect(
                            Brush.verticalGradient(0f to Color.Transparent, 1f to shade.copy(alpha = PANEL_FADE_ALPHA), startY = panelTop, endY = size.height),
                            topLeft = Offset(0f, panelTop),
                            size = Size(size.width, size.height - panelTop),
                        )
                        drawHeaderGhost(guides.avatar, guides.name, Rect(Offset.Zero, size), ghost)
                    },
            )
        }
    }
}

/** The avatar circle and the name bar of a header placed in [window] (fractions of the header). */
private fun DrawScope.drawHeaderGhost(avatar: CoverRect, name: com.artvenn.reading.media.HeaderName, window: Rect, color: Color) {
    val avatarSize = avatar.width.toFloat() * window.width
    drawCircle(
        color,
        radius = avatarSize / 2f,
        center = Offset(window.left + (avatar.x.toFloat() + avatar.width.toFloat() / 2f) * window.width, window.top + avatar.y.toFloat() * window.height + avatarSize / 2f),
    )
    val nameHeight = name.size.toFloat() * window.width
    drawRoundRect(
        color,
        topLeft = Offset(window.left + name.x.toFloat() * window.width, window.top + name.y.toFloat() * window.height),
        size = Size(window.width * NAME_GHOST_SHARE, nameHeight),
        cornerRadius = CornerRadius(nameHeight / 2f),
    )
}

private const val NAME_GHOST_SHARE = 0.32f

/**
 * The cover guides over the 4:3 frame (profile-cover-stage.tsx): the selected device's window
 * bright with the ink dimmed outside, its header ghost (the panel fade, the avatar, the name and
 * the round controls), the other device's window dashed, and the safe rect.
 */
private fun DrawScope.drawGuides(selected: HeaderBox, other: HeaderBox, dim: Color, line: Color, shade: Color) {
    val stroke = GuideStroke.toPx()
    val guides = CoverGeometry.guidesFor(selected)
    val window = guides.window.toRect(size)
    val outside = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(Offset.Zero, size))
        addRect(window)
    }
    drawPath(outside, dim)
    val panelTop = window.top + guides.panelTop.toFloat() * window.height
    if (panelTop < window.bottom) {
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 1f to shade.copy(alpha = PANEL_FADE_ALPHA), startY = panelTop, endY = window.bottom),
            topLeft = Offset(window.left, panelTop),
            size = Size(window.width, window.bottom - panelTop),
        )
    }
    drawHeaderGhost(guides.avatar, guides.name, window, line.copy(alpha = GHOST_ALPHA))
    for (control in guides.controls) {
        val radius = control.width.toFloat() * window.width / 2f
        drawCircle(
            line,
            radius = radius,
            center = Offset(window.left + (control.x.toFloat() + control.width.toFloat() / 2f) * window.width, window.top + control.y.toFloat() * window.height + radius),
            style = Stroke(stroke),
        )
    }
    val dashed = CoverGeometry.guidesFor(other).window.toRect(size)
    drawRect(
        line,
        topLeft = dashed.topLeft,
        size = dashed.size,
        style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(GuideDash.toPx(), GuideDash.toPx()))),
    )
    drawRect(line, topLeft = CoverGeometry.SAFE_RECT.toRect(size).topLeft, size = CoverGeometry.SAFE_RECT.toRect(size).size, style = Stroke(stroke))
}

private fun CoverRect.toRect(size: Size): Rect =
    Rect(Offset(x.toFloat() * size.width, y.toFloat() * size.height), Size(width.toFloat() * size.width, height.toFloat() * size.height))

internal fun backgroundDeviceTag(device: CoverDevice): String = "background-device-${device.name.lowercase()}"

internal const val BACKGROUND_STAGE_TAG = "background-stage"
internal const val BACKGROUND_SAVE_TAG = "background-save"
internal const val BACKGROUND_PICK_TAG = "background-pick"
internal const val BACKGROUND_CONFIRM_REMOVE_TAG = "background-confirm-remove"
internal const val BACKGROUND_GUIDES_TAG = "background-guides"
internal const val BACKGROUND_PREVIEW_TAG = "background-preview"
