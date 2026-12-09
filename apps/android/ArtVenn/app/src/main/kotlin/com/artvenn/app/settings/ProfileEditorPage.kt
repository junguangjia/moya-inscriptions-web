package com.artvenn.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.R
import com.artvenn.app.authors.StudioPlaque
import com.artvenn.app.data.CommandFailure
import com.artvenn.app.data.CommandMessage
import com.artvenn.app.data.ProfileMediaSources
import com.artvenn.app.data.ProfileNotice
import com.artvenn.app.signin.Autofill
import com.artvenn.app.signin.AuthInput
import com.artvenn.app.signin.FieldKind
import com.artvenn.app.signin.StudioNameField
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ProfileUpdate
import com.artvenn.reading.account.Nicknames
import com.artvenn.reading.account.StudioNames
import com.artvenn.reading.social.ProfileEditorDraft
import com.artvenn.reading.social.ProfileStudioFields
import com.artvenn.reading.social.ProfileSubmission
import com.artvenn.reading.social.StudioNameComposer
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 编辑资料 (A2b B30), ported from apps/web/features/authors/profile-editor.tsx: 昵称 (40 UTF-16
// units), the legacy studio notice, 修改斋号 and 清除斋号, the 斋号 field (the sign-in field, its
// limits after IME composition ends), 简介 (500 units), the read-only 账户名 and 身份标识, the note,
// the 尚未保存 / 已保存 status, the error and 保存 / 正在保存…, then 「资料已保存」. The editor stays
// open after saving. The rules (legacy studio, dirty snapshot, the trimmed write) are
// core-reading's ProfileEditorDraft. The form follows `.phase4-form`: fields 12 px apart, labels in
// the label size, inputs 52 px with radius full on background-muted, the textarea radius lg.
private val TextAreaMinHeight = 120.dp

/** The 斋号 pair of the sign-in rules as the editor's composer. */
internal val StudioComposer = StudioNameComposer { name, suffix ->
    StudioNames.input(name, suffix)?.let { ProfileStudioFields(it.studioName, it.studioNameSuffix) }
}

/** The editor's error line. */
@Immutable
sealed interface ProfileEditorError {
    /** 斋号名称最多 5 字，称谓需要 1 到 2 字。 */
    data object StudioInvalid : ProfileEditorError

    /** The transport's message, fallback 保存失败. */
    data class Failed(val failure: CommandFailure) : ProfileEditorError
}

@Immutable
data class ProfileEditorState(
    val profile: AuthorProfile? = null,
    val draft: ProfileEditorDraft? = null,
    val busy: Boolean = false,
    val studioInvalid: Boolean = false,
    val error: ProfileEditorError? = null,
) {
    val dirty: Boolean get() = draft?.dirty == true
    val canSave: Boolean get() = draft != null && !busy && dirty
}

/** What the editor page asks of its ViewModel. */
interface ProfileEditorIntents {
    fun name(value: String) {}

    fun bio(value: String) {}

    fun studio(name: String, suffix: String) {}

    fun openStudio() {}

    fun clearStudio() {}

    fun save() {}
}

/**
 * The editor of the owner's profile. [open] starts a draft for a profile (once per account, so a
 * rotation keeps the draft); [close] drops it when the editor is left. [scope] replaces
 * `viewModelScope` in tests. A save runs on [detached] (the app's scope from the sources, or
 * [scope] in tests): as the Web's submit handler, a save that answers after the reader left the
 * page (or closed Settings) still drops the own profile, bumps the revision, refreshes the owner
 * and says 资料已保存; only the page's own state is no longer touched.
 */
class ProfileEditorViewModel(
    private val sources: ProfileMediaSources,
    scope: CoroutineScope? = null,
    private val onSaved: () -> Unit = {},
    detached: CoroutineScope? = null,
) : ViewModel(), ProfileEditorIntents {
    private val work: CoroutineScope = scope ?: viewModelScope
    private val saves: CoroutineScope = detached ?: scope ?: sources.detached
    private val mutable = MutableStateFlow(ProfileEditorState())
    val state: StateFlow<ProfileEditorState> = mutable.asStateFlow()
    private var run = 0

    fun open(profile: AuthorProfile) {
        val shown = mutable.value.profile
        if (shown != null && shown.id == profile.id && mutable.value.draft != null) return
        run++
        mutable.value = ProfileEditorState(
            profile = profile,
            draft = ProfileEditorDraft.open(profile.displayName, profile.bio, profile.studioName, profile.studioNameSuffix),
        )
    }

    /** The editor was left: the next opening starts from the profile. */
    fun close() {
        run++
        mutable.value = ProfileEditorState()
    }

    override fun name(value: String) = edit { it.withName(value) }

    override fun bio(value: String) = edit { it.withBio(value) }

    override fun studio(name: String, suffix: String) {
        mutable.update { state ->
            val draft = state.draft ?: return@update state
            state.copy(draft = draft.withStudio(name, suffix), studioInvalid = false, error = null)
        }
    }

    override fun openStudio() = edit { it.openStudioEditor() }

    override fun clearStudio() = edit { it.clearStudio() }

    private fun edit(change: (ProfileEditorDraft) -> ProfileEditorDraft) {
        mutable.update { state -> state.draft?.let { state.copy(draft = change(it)) } ?: state }
    }

    override fun save() {
        val state = mutable.value
        val draft = state.draft ?: return
        if (state.busy) return
        when (val submission = draft.submission(StudioComposer)) {
            ProfileSubmission.StudioInvalid -> mutable.update { it.copy(studioInvalid = true, error = ProfileEditorError.StudioInvalid) }
            is ProfileSubmission.Ready -> submit(submission)
        }
    }

    private fun submit(submission: ProfileSubmission.Ready) {
        val ticket = run
        mutable.update { it.copy(busy = true, error = null) }
        saves.launch {
            val failure = try {
                sources.saveProfile(submission.displayName, submission.bio, submission.studio)
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                failed as? CommandFailure ?: CommandFailure(CommandMessage.FALLBACK, null)
            }
            // The page's state only while it still shows this draft.
            val shown = ticket == run
            if (failure != null) {
                if (shown) mutable.update { it.copy(busy = false, error = ProfileEditorError.Failed(failure)) }
                return@launch
            }
            if (shown) mutable.update { state -> state.copy(busy = false, draft = state.draft?.saved(submission)) }
            sources.profileChanged()
            onSaved()
            sources.notify(ProfileNotice.PROFILE_SAVED)
        }
    }
}

/** The 编辑资料 page for the owner. */
@Composable
internal fun ProfileEditorPage(state: ProfileEditorState, intents: ProfileEditorIntents) {
    val draft = state.draft ?: return
    val profile = state.profile ?: return
    val spacing = ArtVennDesign.spacing
    val nameFocus = remember { FocusRequester() }
    val studioFocus = remember { FocusRequester() }
    val studioError = if (state.error == ProfileEditorError.StudioInvalid) stringResource(R.string.signin_error_invalid_studio_name) else null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.getValue(4))) {
        FieldLabel(stringResource(R.string.profile_editor_name))
        AuthInput(
            value = draft.name,
            onValue = intents::name,
            label = stringResource(R.string.profile_editor_name),
            tag = PROFILE_EDITOR_NAME_TAG,
            kind = FieldKind.TEXT,
            autofill = Autofill.PERSON_NAME,
            enabled = true,
            invalid = false,
            errorText = null,
            focus = nameFocus,
            imeAction = ImeAction.Next,
            onIme = null,
            modifier = Modifier.settingsNoSwipe(textField = true),
            inputTransformation = InputTransformation.maxLengthTrim(Nicknames.MAX),
        )
        if (draft.showsLegacyNotice) SettingsHelp(stringResource(R.string.profile_editor_legacy_notice, draft.legacyStudioName.orEmpty()))
        if (draft.editingStudio) {
            Box(Modifier.settingsNoSwipe(textField = true)) {
                StudioNameField(
                    name = draft.studioName,
                    suffix = draft.studioSuffix,
                    enabled = !state.busy,
                    invalid = state.studioInvalid,
                    error = studioError,
                    focus = studioFocus,
                    onChange = intents::studio,
                    onSubmit = {},
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
                Text(stringResource(R.string.profile_editor_studio), color = ArtVennDesign.colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
                StudioPlaque(draft.legacyStudioName, prominent = true)
            }
            SettingsAction(stringResource(R.string.profile_editor_change_studio), enabled = true, onClick = intents::openStudio)
        }
        if (draft.showsClearStudio) {
            SettingsAction(stringResource(R.string.profile_editor_clear_studio), enabled = true, onClick = intents::clearStudio)
        }
        FieldLabel(stringResource(R.string.profile_editor_bio))
        BioField(draft.bio, intents::bio)
        FieldLabel(stringResource(R.string.profile_editor_handle))
        ReadOnlyField(profile.handle, stringResource(R.string.profile_editor_handle))
        FieldLabel(stringResource(R.string.profile_editor_id))
        ReadOnlyField(profile.id, stringResource(R.string.profile_editor_id))
        SettingsHelp(stringResource(R.string.profile_editor_note))
        SettingsStatus(
            stringResource(if (state.dirty) R.string.profile_editor_unsaved else R.string.profile_editor_saved),
            Modifier.testTag(PROFILE_EDITOR_STATUS_TAG),
        )
        when (val error = state.error) {
            null -> Unit
            // The 斋号 field shows its own error line.
            ProfileEditorError.StudioInvalid -> Unit
            is ProfileEditorError.Failed -> SettingsError(commandText(error.failure, R.string.profile_editor_failed))
        }
        SettingsAction(
            label = stringResource(if (state.busy) R.string.profile_editor_saving else R.string.profile_editor_save),
            enabled = state.canSave,
            onClick = intents::save,
            primary = true,
            modifier = Modifier.testTag(PROFILE_EDITOR_SAVE_TAG),
        )
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text = text, color = ArtVennDesign.colors.getValue("text-primary"), style = ArtVennDesign.type("label"))
}

/** 简介: a textarea of at most 500 UTF-16 units. */
@Composable
private fun BioField(value: String, onValue: (String) -> Unit) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val field: TextFieldState = rememberTextFieldState(value)
    val latest by rememberUpdatedState(onValue)
    LaunchedEffect(value) { if (field.text.toString() != value && field.composition == null) field.setTextAndPlaceCursorAtEnd(value) }
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.drop(1).collect { latest(it) } }
    val label = stringResource(R.string.profile_editor_bio)
    BasicTextField(
        state = field,
        inputTransformation = InputTransformation.maxLengthTrim(ProfileUpdate.MAX_BIO),
        lineLimits = TextFieldLineLimits.MultiLine(),
        textStyle = ArtVennDesign.type("input").copy(color = colors.getValue("text-primary")),
        cursorBrush = SolidColor(colors.getValue("seal-red")),
        modifier = Modifier
            .fillMaxWidth()
            .settingsNoSwipe(textField = true)
            .testTag(PROFILE_EDITOR_BIO_TAG)
            .semantics { contentDescription = label },
        decorator = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = TextAreaMinHeight)
                    .background(colors.getValue("background-muted"), shape)
                    .padding(spacing(5), spacing(4)),
            ) { inner() }
        },
    )
}

/** A read-only input (账户名, 身份标识). */
@Composable
private fun ReadOnlyField(value: String, label: String) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .background(colors.getValue("background-muted"), shape)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .padding(horizontal = spacing(5), vertical = spacing(4)),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(value, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("input"))
    }
}

@Composable
private fun spacing(step: Int) = ArtVennDesign.spacing.getValue(step)

internal const val PROFILE_EDITOR_NAME_TAG = "profile-editor-name"
internal const val PROFILE_EDITOR_BIO_TAG = "profile-editor-bio"
internal const val PROFILE_EDITOR_SAVE_TAG = "profile-editor-save"
internal const val PROFILE_EDITOR_STATUS_TAG = "profile-editor-status"
