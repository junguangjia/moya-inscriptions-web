package com.artvenn.app.profile

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.data.LocalProfileMediaSources
import com.artvenn.app.data.ProfileMediaSources
import com.artvenn.app.media.AvatarExportException
import com.artvenn.app.media.AvatarExportFailure
import com.artvenn.app.media.ProfilePhoto
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.media.AvatarSaveRefusal
import com.artvenn.reading.media.AvatarSaveStart
import com.artvenn.reading.media.AvatarSourceMessage
import com.artvenn.reading.media.CoverExportException
import com.artvenn.reading.media.CoverSaveFailures
import com.artvenn.reading.media.CropArea
import com.artvenn.reading.media.CropFrame
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 更换头像 (A2b B31), ported from apps/web/features/authors/avatar-editor.tsx with
// avatar-editor.module.css: a square frame (at most 480 px wide, radius 12 px, paper-dark) with a
// round mask (a 1 px paper-light edge, 55 % ink outside), drag and pinch, zoom 1 to 3 with no
// slider, 还原 and the hint; 重新选择 and 保存头像. 保存头像 exports the 512 × 512 PNG and records the
// durable intent before the editor closes, at once (ruling 23). Back never prompts.
private val StageMaxWidth = 480.dp
private const val MASK_DIM_ALPHA = 0.55f
private val MaskEdge = 1.dp

/** Why the editor shows an error line. */
@Immutable
sealed interface AvatarEditorError {
    /** A refused photo (avatar-image.ts SOURCE_MESSAGES). */
    data class Source(val message: AvatarSourceMessage) : AvatarEditorError

    /** 图像无法打开，请重新选择 */
    data object Unreadable : AvatarEditorError

    data class Export(val failure: AvatarExportFailure) : AvatarEditorError

    data class Refused(val refusal: AvatarSaveRefusal) : AvatarEditorError

    /** 头像尚未开始保存，请重试 */
    data object NotStarted : AvatarEditorError
}

@Immutable
data class AvatarEditorState(
    val identity: IdentityState? = null,
    val photo: ProfilePhoto? = null,
    val photoKey: Int = 0,
    /** A photo was chosen (the editor says 正在打开照片… until it is decoded). */
    val chosen: Boolean = false,
    val decoding: Boolean = false,
    val frame: CropFrame = CropFrame(),
    val area: CropArea? = null,
    val error: AvatarEditorError? = null,
    val busy: Boolean = false,
    val closed: Boolean = false,
) {
    val checking: Boolean get() = identity?.checking == true

    /** `author.sessionError`: the last check went unanswered. */
    val sessionError: Boolean get() = identity?.status == IdentityStatus.UNAVAILABLE

    val canSave: Boolean get() = photo != null && area != null && !decoding && !busy && !checking && !sessionError
}

/** What the editor asks of its ViewModel. */
interface AvatarEditorIntents {
    fun choose(uri: String) {}

    fun frame(frame: CropFrame) {}

    fun area(area: CropArea) {}

    fun reset() {}

    fun reconfirm() {}

    fun save() {}
}

/**
 * The avatar editor of one opening. The decoded photo stays in memory (it survives rotation, not
 * process death). While 保存头像 exports and records the intent ([AvatarEditorState.busy]) Back
 * is held (the Web's export is synchronous, so its Back can never discard a save); should the
 * editor be cleared anyway (a session reset), the photo is released only once the export no
 * longer draws from it. [scope] replaces `viewModelScope` in tests.
 */
class AvatarEditorViewModel(
    private val sources: ProfileMediaSources,
    initialPhoto: String?,
    scope: CoroutineScope? = null,
) : ViewModel(), AvatarEditorIntents {
    private val work: CoroutineScope = scope ?: viewModelScope
    private val mutable = MutableStateFlow(AvatarEditorState(identity = sources.identity.value))
    val state: StateFlow<AvatarEditorState> = mutable.asStateFlow()
    private var decodeJob: Job? = null
    private var saveJob: Job? = null

    init {
        work.launch { sources.identity.collect { identity -> mutable.update { it.copy(identity = identity) } } }
        initialPhoto?.let(::choose)
    }

    override fun choose(uri: String) {
        if (mutable.value.busy) return
        decodeJob?.cancel()
        mutable.update { it.copy(chosen = true, decoding = true, error = null) }
        decodeJob = work.launch {
            val photo = try {
                sources.photos.read(uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: CoverExportException) {
                mutable.update { it.copy(decoding = false, error = AvatarEditorError.Source(CoverSaveFailures.avatarSourceMessage(refused.code))) }
                return@launch
            } catch (_: Exception) {
                mutable.update { it.copy(decoding = false, error = AvatarEditorError.Unreadable) }
                return@launch
            }
            mutable.update { state ->
                state.photo?.release()
                state.copy(photo = photo, photoKey = state.photoKey + 1, decoding = false, frame = state.frame.restarted(), area = null)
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

    override fun reconfirm() {
        work.launch { sources.checkIdentity() }
    }

    override fun save() {
        val state = mutable.value
        val photo = state.photo ?: return
        val area = state.area ?: return
        if (!state.canSave) return
        mutable.update { it.copy(busy = true, error = null) }
        saveJob = work.launch {
            val failure: AvatarEditorError = try {
                val png = sources.photos.exportAvatar(photo, area)
                when (val start = sources.beginAvatar(png)) {
                    is AvatarSaveStart.Started -> {
                        // The intent is durable: the editor closes at once (busy stays on).
                        mutable.update { it.copy(closed = true) }
                        return@launch
                    }
                    is AvatarSaveStart.Refused -> AvatarEditorError.Refused(start.refusal)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: AvatarExportException) {
                AvatarEditorError.Export(failed.failure)
            } catch (_: Exception) {
                AvatarEditorError.NotStarted
            }
            mutable.update { it.copy(busy = false, error = failure) }
        }
    }

    /** Back: false (held) while the save exports and records its intent. */
    fun canLeave(): Boolean = !mutable.value.busy || mutable.value.closed

    override fun onCleared() {
        val photo = mutable.value.photo ?: return
        // A cancelled save (the cleared ViewModel's scope) is still running until its export returns.
        val running = saveJob?.takeIf { !it.isCompleted }
        // Never recycle the pixels under a running export: release them once it has finished.
        if (running != null) running.invokeOnCompletion { photo.release() } else photo.release()
    }
}

/** The editor layer: its ViewModel lives in the layer's own store; Back closes it, never asking (held while saving). */
@Composable
internal fun AvatarEditorLayer(layer: ShellLayer.AvatarEditor, onAction: (ShellAction) -> Unit) {
    val sources = LocalProfileMediaSources.current ?: return
    val model = avatarEditorViewModel(sources, layer.photo, LocalViewModelStoreOwner.current)
    val state by model.state.collectAsStateWithLifecycle()
    val close = remember(onAction) { { onAction(ShellAction.CloseLayer(layer.identity)) } }
    LaunchedEffect(state.closed) { if (state.closed) close() }
    // Back never prompts, but it waits while 保存头像 exports and records the intent.
    val back = remember(model, close) { { if (model.canLeave()) close() } }
    BackHandler(enabled = !state.closed, onBack = back)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.choose(uri.toString())
    }
    AvatarEditorScreen(
        state = state,
        intents = model,
        onBack = back,
        onReselect = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
    )
}

@Composable
private fun avatarEditorViewModel(sources: Lazy<ProfileMediaSources>, photo: String?, owner: ViewModelStoreOwner?): AvatarEditorViewModel {
    val factory = remember(sources) { viewModelFactory { initializer { AvatarEditorViewModel(sources.value, photo) } } }
    return if (owner != null) viewModel(viewModelStoreOwner = owner, factory = factory) else viewModel(factory = factory)
}

/** The stateless editor. */
@Composable
internal fun AvatarEditorScreen(
    state: AvatarEditorState,
    intents: AvatarEditorIntents,
    onBack: () -> Unit,
    onReselect: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    EditorFrame(title = stringResource(R.string.avatar_change), onBack = onBack, backEnabled = !state.busy) {
        val photo = state.photo
        if (photo != null) {
            val dim = colors.getValue("ink-black").copy(alpha = MASK_DIM_ALPHA)
            val edge = colors.getValue("paper-light")
            key(state.photoKey) {
                CropStage(
                    image = photo.display,
                    aspect = 1f,
                    frame = state.frame,
                    locked = state.busy,
                    label = stringResource(R.string.avatar_editor_stage),
                    onFrame = intents::frame,
                    onArea = intents::area,
                    tag = AVATAR_STAGE_TAG,
                    modifier = Modifier.widthIn(max = StageMaxWidth),
                ) {
                    // The round mask: the circle fills the square; outside it the ink dims.
                    val radius = size.minDimension / 2f
                    val centre = Offset(size.width / 2f, size.height / 2f)
                    val outside = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(Rect(Offset.Zero, size))
                        addOval(Rect(centre, radius))
                    }
                    drawPath(outside, dim)
                    drawCircle(edge, radius - MaskEdge.toPx() / 2f, centre, style = Stroke(MaskEdge.toPx()))
                }
            }
            CropTools(pristine = state.frame.isPristine, locked = state.busy, onReset = intents::reset)
        } else {
            EditorNote(
                stringResource(if (state.chosen && state.error == null) R.string.avatar_editor_opening else R.string.avatar_editor_prompt),
            )
        }
        if (state.checking && !state.busy) EditorNote(stringResource(R.string.avatar_editor_checking), status = true)
        if (state.sessionError) {
            EditorError(stringResource(R.string.avatar_editor_session))
            EditorButton(
                label = stringResource(R.string.avatar_editor_reconfirm),
                enabled = !state.checking && !state.busy,
                onClick = intents::reconfirm,
                primary = false,
            )
        }
        val error = state.error
        if (error != null && !state.sessionError) EditorError(avatarEditorErrorText(error))
        EditorActions {
            EditorButton(
                label = stringResource(R.string.avatar_editor_reselect),
                enabled = !state.busy,
                onClick = onReselect,
                primary = false,
                description = stringResource(R.string.avatar_editor_reselect_label),
            )
            EditorButton(
                label = stringResource(if (state.busy) R.string.profile_editor_saving else R.string.avatar_editor_save),
                enabled = state.canSave,
                onClick = intents::save,
                primary = true,
                modifier = Modifier.testTag(AVATAR_SAVE_TAG),
            )
        }
    }
}

@Composable
private fun avatarEditorErrorText(error: AvatarEditorError): String = stringResource(
    when (error) {
        is AvatarEditorError.Source -> avatarSourceText(error.message)
        AvatarEditorError.Unreadable -> R.string.photo_unreadable
        is AvatarEditorError.Export -> when (error.failure) {
            AvatarExportFailure.CROP_NOT_READY -> R.string.avatar_crop_not_ready
            AvatarExportFailure.NO_CANVAS -> R.string.avatar_export_context
            AvatarExportFailure.EXPORT_FAILED -> R.string.avatar_export_failed
            AvatarExportFailure.UNSUPPORTED -> R.string.avatar_export_unsupported
        }
        is AvatarEditorError.Refused -> when (error.refusal) {
            AvatarSaveRefusal.ACCOUNT_UNCONFIRMED -> R.string.avatar_refused_unconfirmed
            AvatarSaveRefusal.ALREADY_SAVING -> R.string.avatar_refused_saving
            AvatarSaveRefusal.STORAGE_UNAVAILABLE -> R.string.avatar_refused_storage
        }
        AvatarEditorError.NotStarted -> R.string.avatar_not_started
    },
)

/** The photo source copy (r7 ruling 28 for the device wording). */
internal fun avatarSourceText(message: AvatarSourceMessage): Int = when (message) {
    AvatarSourceMessage.HEIC -> R.string.photo_heic
    AvatarSourceMessage.PIXELS -> R.string.photo_pixels
    AvatarSourceMessage.DECODE -> R.string.photo_decode
    AvatarSourceMessage.BLANK -> R.string.photo_blank
}

internal const val AVATAR_STAGE_TAG = "avatar-stage"
internal const val AVATAR_SAVE_TAG = "avatar-save"
