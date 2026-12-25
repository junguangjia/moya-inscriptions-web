package com.artvenn.app.signin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.artvenn.app.R
import com.artvenn.app.settings.SettingsAction
import com.artvenn.app.shell.BrandMark
import com.artvenn.app.shell.Wordmark
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.reading.account.AgreementSource
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.CapabilityState
import com.artvenn.reading.account.SignInCapabilityRules
import com.artvenn.reading.account.Nicknames
import com.artvenn.reading.account.SignInField
import com.artvenn.reading.account.SignInInputs
import com.artvenn.reading.account.SignInMethod
import com.artvenn.reading.account.SignInMode
import com.artvenn.reading.account.SignInRecovery
import com.artvenn.reading.account.SignInStep

// The sign-in layer's phone layout (sign-in spec 2.4; apps/web/features/auth/auth-flow.module.css,
// 1 px = 1 dp): page padding 16 dp at the top and sides and 40 dp at the bottom inside the safe
// area; the navigation row at least 44 dp with the back icon on the content edge (a 48 dp target
// here, the hit-target minimum, as in Settings); the panel at most 384 dp wide (24rem), centred on
// wide windows, 24 dp below the navigation; the brand row (56 dp mark, 12 dp gap, 20 dp below);
// the h1 in the editorial face at 28 sp, weight 500, line height 1.35, 12 dp below; the subtitle
// 15 sp, line height 1.7; the form a column with 16 dp gaps; the footer 32 dp above, centred 14 sp.
// The agreement view is at most 512 dp wide (32rem) with 15 sp paragraphs at line height 1.85,
// 20 dp apart. The avatar step shows the 96 dp preview.
private val PanelMaxWidth = 384.dp
private val AgreementMaxWidth = 512.dp
private val NavigationMinHeight = 44.dp
private val BackTarget = 48.dp
private val BackIcon = 24.dp
private val AvatarSize = 96.dp
private val TitleSize = 28.sp
private const val TITLE_LINE_HEIGHT = 1.35f
private const val SUBTITLE_LINE_HEIGHT = 1.7f
private const val AGREEMENT_LINE_HEIGHT = 1.85f
private val SubtitleSize = 15.sp

/** Focus targets of the steps (`identifierRef`, `codeRef`, `passwordRef`, `nicknameRef`, ...). */
internal class SignInFocus {
    val identifier = FocusRequester()
    val invitation = FocusRequester()
    val passwordField = FocusRequester()
    val passwordConfirm = FocusRequester()
    val code = FocusRequester()
    val nickname = FocusRequester()
    val studio = FocusRequester()

    /** The h1 of the avatar and reset-complete steps and of the 注册说明 view (`headingRef`). */
    val heading = FocusRequester()

    /** The 「注册说明」 button, where focus returns when the agreement view closes. */
    val agreementLink = FocusRequester()

    /** Whether the agreement view was open at the last focus move: its close returns focus. */
    var agreementWasOpen = false

    fun of(field: SignInField): FocusRequester? = when (field) {
        SignInField.IDENTIFIER -> identifier
        SignInField.INVITATION_CODE -> invitation
        SignInField.CODE -> code
        SignInField.PASSWORD -> passwordField
        SignInField.PASSWORD_CONFIRM -> passwordConfirm
        SignInField.DISPLAY_NAME -> nickname
        SignInField.STUDIO_NAME -> studio
        SignInField.AGREEMENT -> null
    }
}

/**
 * The code input's edit (ruling 27): digits only, the first six; a paste replaces the code with
 * its own first six digits, as the Web's onPaste does. A paste is a change that inserts more than
 * one character at once. [edited] is the field's text after the edit and [inserted] the range each
 * of the edit's changes now occupies in it (`TextFieldBuffer.changes`), so the rule sees the range
 * that was really replaced rather than guessing it from an earlier value.
 */
internal fun codeEdit(edited: String, inserted: List<TextRange>): String {
    val paste = inserted.firstOrNull { it.length > 1 }
    if (paste != null) {
        val pasted = codeDigits(edited.substring(paste.min, paste.max))
        // A paste without digits falls through to the typed rule, as the Web's onPaste returns early.
        if (pasted.isNotEmpty()) return pasted
    }
    return codeDigits(edited)
}

private fun codeDigits(text: CharSequence): String =
    text.filter { it in '0'..'9' }.take(SignInUiState.CODE_LENGTH).toString()

/**
 * The code field's filter: applies [codeEdit] to each user edit as it happens, with the edit's own
 * change ranges. Programmatic text from the ViewModel does not pass through it.
 */
internal object CodeInputTransformation : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val inserted = List(changes.changeCount) { changes.getRange(it) }
        val edited = asCharSequence().toString()
        val accepted = codeEdit(edited, inserted)
        if (accepted != edited) {
            replace(0, length, accepted)
            placeCursorAtEnd()
        }
    }
}

/** The stateless sign-in layer: the agreement view or the flow. */
@Composable
internal fun SignInScreen(
    state: SignInUiState,
    intents: SignInIntents,
    avatarStep: (@Composable () -> Unit)? = null,
    onOpenAppeal: (() -> Unit)? = null,
) {
    val focus = remember { SignInFocus() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Focus on step change (auth-flow.tsx:325-341): the input steps focus their input and show the
    // IME; the avatar and reset-complete steps focus the h1. The agreement view focuses its title,
    // and closing it returns focus to the 「注册说明」 button (auth-flow.tsx:910-962).
    val agreementShown = state.agreementOpen && state.agreementAvailable
    LaunchedEffect(state.step, state.channel, state.mode, agreementShown, state.method, state.resetting) {
        val returning = focus.agreementWasOpen && !agreementShown
        focus.agreementWasOpen = agreementShown
        when {
            agreementShown -> focus.heading.tryFocus()
            returning -> focus.agreementLink.tryFocus()
            else -> when (state.step) {
                SignInStep.IDENTIFIER -> focus.identifier
                SignInStep.CODE -> focus.code
                SignInStep.PASSWORD -> focus.passwordField
                SignInStep.PROFILE -> focus.nickname
                SignInStep.AVATAR, SignInStep.RESET_COMPLETE -> {
                    keyboard?.hide()
                    focus.heading.tryFocus()
                    null
                }
            }?.let { input -> if (input.tryFocus()) keyboard?.show() }
        }
    }
    LaunchedEffect(state.focus) {
        val request = state.focus ?: return@LaunchedEffect
        focus.of(request.field)?.let { runCatching { it.requestFocus() } }
    }
    if (agreementShown) {
        AgreementView(state, intents, focus.heading)
        return
    }
    Page {
        Navigation(
            label = stringResource(R.string.signin_navigation),
            backLabel = stringResource(R.string.signin_back),
            backEnabled = !state.locked,
            onBack = intents::returnToSource,
        )
        Panel(PanelMaxWidth) {
            Intro(state, focus.heading.takeIf { state.step == SignInStep.AVATAR || state.step == SignInStep.RESET_COMPLETE })
            when (state.step) {
                SignInStep.AVATAR -> if (avatarStep != null) avatarStep() else AvatarStep(state, intents)
                SignInStep.RESET_COMPLETE ->
                    PrimaryAction(stringResource(R.string.signin_back_to_sign_in), true, SIGNIN_PRIMARY_TAG) {
                        intents.changeMethod(SignInMethod.PASSWORD)
                    }
                else -> Form(state, intents, focus)
            }
            if (state.step != SignInStep.AVATAR && state.step != SignInStep.RESET_COMPLETE) {
                Footer(state, intents)
                if (onOpenAppeal != null && state.mode == SignInMode.SIGN_IN) {
                    SettingsAction(
                        stringResource(R.string.appeal_restricted_title), !state.locked, onOpenAppeal,
                        Modifier.padding(top = ArtVennDesign.spacing.getValue(3)),
                    )
                }
            }
        }
    }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
    val spacing = ArtVennDesign.spacing
    Column(
        Modifier
            .fillMaxSize()
            .background(ArtVennDesign.colors.getValue("background-page"))
            .verticalScroll(rememberScrollState())
            .padding(start = spacing.getValue(5), end = spacing.getValue(5), top = spacing.getValue(5), bottom = spacing.getValue(9)),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
private fun Panel(maxWidth: androidx.compose.ui.unit.Dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .widthIn(max = maxWidth)
            .fillMaxWidth()
            .padding(top = ArtVennDesign.spacing.getValue(7)),
        content = content,
    )
}

@Composable
private fun Navigation(label: String, backLabel: String, backEnabled: Boolean, onBack: () -> Unit) {
    val colors = ArtVennDesign.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = NavigationMinHeight)
            .semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .offset(x = (BackIcon - BackTarget) / 2)
                .size(BackTarget)
                .clip(CircleShape)
                .clickable(enabled = backEnabled, role = Role.Button, onClick = onBack)
                .testTag(SIGNIN_BACK_TAG)
                .semantics { contentDescription = backLabel },
        ) {
            Icon(
                ArtVennIcons.Back,
                contentDescription = null,
                tint = colors.getValue(if (backEnabled) "text-primary" else "text-disabled"),
                modifier = Modifier.size(BackIcon),
            )
        }
    }
}

/** The h1. With [focus] it takes focus (the Web's `tabIndex={-1}` heading moved to on a step change). */
@Composable
private fun Title(text: String, focus: FocusRequester? = null) {
    val focusTarget = if (focus != null) Modifier.focusRequester(focus).focusable() else Modifier
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-primary"),
        style = ArtVennDesign.type("page-title", editorial = true).copy(
            fontSize = TitleSize,
            fontWeight = FontWeight(500),
            lineHeight = TITLE_LINE_HEIGHT.em,
            letterSpacing = 0.em,
        ),
        modifier = Modifier
            .padding(bottom = ArtVennDesign.spacing.getValue(4))
            .then(focusTarget)
            .testTag(SIGNIN_TITLE_TAG)
            .semantics { heading() },
    )
}

@Composable
private fun Intro(state: SignInUiState, headingFocus: FocusRequester?) {
    val spacing = ArtVennDesign.spacing
    Column(Modifier.padding(bottom = spacing.getValue(7))) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
            modifier = Modifier.padding(bottom = spacing.getValue(6)),
        ) {
            BrandMark()
            Wordmark()
        }
        Title(stringResource(state.title.text()), headingFocus)
        state.subtitle?.let { subtitle ->
            Text(
                text = stringResource(subtitle.text()),
                color = ArtVennDesign.colors.getValue("text-secondary"),
                style = ArtVennDesign.type("body").copy(fontSize = SubtitleSize, lineHeight = SUBTITLE_LINE_HEIGHT.em),
                modifier = Modifier.testTag(SIGNIN_SUBTITLE_TAG),
            )
        }
    }
}

@Composable
private fun Form(state: SignInUiState, intents: SignInIntents, focus: SignInFocus) {
    Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(5))) {
        when (state.step) {
            SignInStep.IDENTIFIER -> IdentifierStep(state, intents, focus)
            SignInStep.CODE -> CodeStep(state, intents, focus)
            SignInStep.PASSWORD -> PasswordStep(state, intents, focus)
            else -> ProfileStep(state, intents, focus)
        }
        state.formFeedback?.let { FormError(stringResource(it.message.text())) }
        val recovery = state.feedback?.recovery
        if (recovery != null) {
            PrimaryAction(
                label = stringResource(if (recovery == SignInRecovery.LOGIN) R.string.signin_recover_login else R.string.signin_recover_restart),
                enabled = state.pending == null,
                tag = SIGNIN_RECOVERY_TAG,
                onClick = intents::recover,
            )
        } else {
            val label = state.primaryLabel
            PrimaryAction(
                label = if (label == PrimaryLabel.COUNTDOWN) stringResource(label.text(), state.remaining) else stringResource(label.text()),
                enabled = state.primaryEnabled,
                tag = SIGNIN_PRIMARY_TAG,
                onClick = intents::submit,
            )
        }
        if (state.step == SignInStep.IDENTIFIER && state.mode == SignInMode.SIGN_IN) {
            val passwordOnly = state.switches.passwordOnly
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val passwordLogin = state.switches.passwordLogin
                QuietAction(
                    label = stringResource(if (passwordLogin) R.string.signin_method_code else R.string.signin_method_password),
                    enabled = !state.locked && !passwordOnly,
                    onClick = { intents.changeMethod(if (passwordLogin) SignInMethod.CODE else SignInMethod.PASSWORD) },
                    modifier = Modifier.testTag(SIGNIN_METHOD_TAG),
                )
                if (!state.resetting) {
                    QuietAction(
                        label = stringResource(R.string.signin_forgot_password),
                        enabled = !state.locked && !passwordOnly,
                        onClick = intents::beginReset,
                        modifier = Modifier.testTag(SIGNIN_FORGOT_TAG),
                    )
                }
            }
        }
        if (state.step == SignInStep.PROFILE) {
            QuietAction(
                label = stringResource(R.string.signin_back_to_verify),
                enabled = !state.locked,
                onClick = intents::restart,
            )
        }
    }
}

@Composable
private fun IdentifierStep(state: SignInUiState, intents: SignInIntents, focus: SignInFocus) {
    val switches = state.switches
    val register = state.mode == SignInMode.REGISTER
    val channelsLabel = stringResource(if (register) R.string.signin_channels_register else R.string.signin_channels_sign_in)
    if (SignInCapabilityRules.showsChannels(switches)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = channelsLabel },
        ) {
            AuthChannel.entries.forEach { option ->
                ChannelPill(
                    label = stringResource(if (option == AuthChannel.EMAIL) R.string.signin_channel_email else R.string.signin_channel_phone),
                    pressed = state.channel == option,
                    enabled = state.channelEnabled(option),
                    tag = channelTag(option),
                    onClick = { intents.changeChannel(option) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    } else {
        HintText(stringResource(R.string.signin_password_only_hint))
    }
    when {
        state.capabilityState == CapabilityState.LOADING -> Notice(stringResource(R.string.signin_capabilities_loading))
        state.capabilityState == CapabilityState.ERROR -> Row(verticalAlignment = Alignment.CenterVertically) {
            Notice(stringResource(R.string.signin_capabilities_error), Modifier.weight(1f, fill = false))
            QuietAction(stringResource(R.string.retry), enabled = true, onClick = intents::retryCapabilities)
        }
        !switches.available -> {
            val other = if (state.channel == AuthChannel.EMAIL) AuthChannel.PHONE else AuthChannel.EMAIL
            Notice(
                stringResource(if (state.channel == AuthChannel.EMAIL) R.string.signin_email_unavailable else R.string.signin_phone_unavailable) +
                    stringResource(if (state.capabilities?.available(other) == true) R.string.signin_choose_other else R.string.signin_try_later),
            )
        }
        !switches.passwordOnly && state.channel == AuthChannel.EMAIL && state.capabilities?.phoneAvailable != true ->
            HintText(stringResource(R.string.signin_phone_unavailable))
    }
    if (state.capabilityState == CapabilityState.READY && switches.registrationUnavailable) {
        Notice(stringResource(R.string.signin_registration_unavailable))
    }
    val phone = !switches.handleLogin && state.channel == AuthChannel.PHONE
    val label = stringResource(
        when {
            switches.handleOnly -> R.string.signin_label_handle
            switches.handleLogin -> R.string.signin_label_email_or_handle
            state.channel == AuthChannel.EMAIL -> R.string.signin_label_email
            else -> R.string.signin_label_phone
        },
    )
    val identifierError = state.feedbackFor(SignInField.IDENTIFIER)?.let { stringResource(it.message.text()) }
    val identifierNext = when {
        switches.invitationRequired -> focus.invitation
        switches.passwordLogin -> focus.passwordField
        else -> null
    }
    AuthField(label, identifierError, hint = if (phone) stringResource(R.string.signin_phone_hint) else null) {
        AuthInput(
            value = state.identifier,
            onValue = intents::updateIdentifier,
            accept = { _, text, _ -> if (phone) SignInInputs.typedPhone(text) else text },
            label = label,
            tag = SIGNIN_IDENTIFIER_TAG,
            kind = when {
                switches.handleLogin -> FieldKind.TEXT
                state.channel == AuthChannel.EMAIL -> FieldKind.EMAIL
                else -> FieldKind.PHONE
            },
            autofill = when {
                switches.passwordLogin -> Autofill.USERNAME
                state.channel == AuthChannel.EMAIL -> Autofill.EMAIL
                else -> Autofill.PHONE
            },
            enabled = state.pending == null,
            invalid = identifierError != null,
            errorText = identifierError,
            focus = focus.identifier,
            // Next moves to the invitation code or the password, whichever follows; Done submits.
            imeAction = if (identifierNext != null) ImeAction.Next else ImeAction.Done,
            onIme = intents::submit.takeIf { identifierNext == null },
            next = identifierNext,
            placeholder = if (phone) stringResource(R.string.signin_placeholder_phone) else label,
            prefix = if (phone) stringResource(R.string.signin_dial_code) else null,
        )
    }
    if (switches.invitationRequired) {
        val invitationLabel = stringResource(R.string.signin_label_invitation)
        val invitationError = state.feedbackFor(SignInField.INVITATION_CODE)?.let { stringResource(it.message.text()) }
        AuthField(invitationLabel, invitationError) {
            AuthInput(
                value = state.invitation,
                onValue = intents::updateInvitation,
                accept = { _, text, _ -> text.take(INVITATION_MAX) },
                label = invitationLabel,
                tag = SIGNIN_INVITATION_TAG,
                kind = FieldKind.TEXT,
                autofill = Autofill.NONE,
                enabled = state.pending == null,
                invalid = invitationError != null,
                errorText = invitationError,
                focus = focus.invitation,
                imeAction = ImeAction.Done,
                onIme = intents::submit,
                placeholder = stringResource(R.string.signin_placeholder_invitation),
            )
        }
    }
    if (switches.passwordLogin) {
        val passwordLabel = stringResource(R.string.signin_label_password)
        val passwordError = state.feedbackFor(SignInField.PASSWORD)?.let { stringResource(it.message.text()) }
        AuthField(passwordLabel, passwordError) {
            AuthInput(
                value = state.passwordText,
                onValue = intents::updatePassword,
                label = passwordLabel,
                tag = SIGNIN_PASSWORD_TAG,
                kind = FieldKind.PASSWORD,
                autofill = Autofill.PASSWORD,
                enabled = state.pending == null,
                invalid = passwordError != null,
                errorText = passwordError,
                focus = focus.passwordField,
                imeAction = ImeAction.Done,
                onIme = intents::submit,
            )
        }
    }
}

@Composable
private fun CodeStep(state: SignInUiState, intents: SignInIntents, focus: SignInFocus) {
    val colors = ArtVennDesign.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = buildAnnotatedString {
                val template = stringResource(R.string.signin_sent_to, MASK_SLOT)
                val start = template.indexOf(MASK_SLOT)
                append(template.substring(0, start))
                withStyle(SpanStyle(color = colors.getValue("text-primary"), fontWeight = FontWeight(500))) { append(state.masked) }
                append(template.substring(start + MASK_SLOT.length))
            },
            color = colors.getValue("text-secondary"),
            style = ArtVennDesign.type("body").copy(fontSize = NoticeSize, lineHeight = 1.65.em),
            modifier = Modifier.weight(1f).testTag(SIGNIN_TARGET_TAG),
        )
        QuietAction(
            label = stringResource(R.string.signin_change_account),
            enabled = !state.locked,
            onClick = intents::restart,
            color = "seal-red",
            textStyle = ArtVennDesign.type("body").copy(fontSize = NoticeSize),
        )
    }
    val label = stringResource(R.string.signin_label_code)
    val error = state.feedbackFor(SignInField.CODE)?.let { stringResource(it.message.text()) }
    AuthField(label, error) {
        AuthInput(
            value = state.code,
            onValue = intents::updateCode,
            inputTransformation = CodeInputTransformation,
            label = label,
            tag = SIGNIN_CODE_TAG,
            kind = FieldKind.NUMBER,
            autofill = Autofill.ONE_TIME_CODE,
            enabled = state.pending == null && state.hasChallenge,
            invalid = error != null,
            errorText = error,
            focus = focus.code,
            imeAction = ImeAction.Done,
            onIme = intents::submit,
            placeholder = stringResource(R.string.signin_placeholder_code),
            code = true,
            selectAll = state.focus?.takeIf { it.select && it.field == SignInField.CODE }?.sequence ?: 0,
        )
    }
    if (state.feedback?.recovery == null) {
        val remaining = state.remaining
        QuietAction(
            label = if (remaining > 0) stringResource(R.string.signin_resend_countdown, remaining) else stringResource(R.string.signin_resend),
            enabled = state.pending == null && remaining == 0 && state.switches.available,
            onClick = intents::resend,
            color = "seal-red",
            textStyle = ArtVennDesign.type("body").copy(fontSize = SmallSize, fontFeatureSettings = "tnum"),
            modifier = Modifier.testTag(SIGNIN_RESEND_TAG),
        )
    }
}

@Composable
private fun PasswordStep(state: SignInUiState, intents: SignInIntents, focus: SignInFocus) {
    val label = stringResource(if (state.resetting) R.string.signin_label_new_password else R.string.signin_label_password)
    val error = state.feedbackFor(SignInField.PASSWORD)?.let { stringResource(it.message.text()) }
    AuthField(label, error, hint = stringResource(R.string.signin_password_hint)) {
        AuthInput(
            value = state.passwordText,
            onValue = intents::updatePassword,
            label = label,
            tag = SIGNIN_PASSWORD_TAG,
            kind = FieldKind.PASSWORD,
            autofill = Autofill.NEW_PASSWORD,
            enabled = state.pending == null && state.hasHandoff,
            invalid = error != null,
            errorText = error,
            focus = focus.passwordField,
            imeAction = ImeAction.Next,
            onIme = null,
            next = focus.passwordConfirm,
        )
    }
    val confirmLabel = stringResource(if (state.resetting) R.string.signin_label_confirm_new_password else R.string.signin_label_confirm_password)
    val confirmError = state.feedbackFor(SignInField.PASSWORD_CONFIRM)?.let { stringResource(it.message.text()) }
    AuthField(confirmLabel, confirmError) {
        AuthInput(
            value = state.passwordConfirm,
            onValue = intents::updatePasswordConfirm,
            label = confirmLabel,
            tag = SIGNIN_PASSWORD_CONFIRM_TAG,
            kind = FieldKind.PASSWORD,
            autofill = Autofill.NEW_PASSWORD,
            enabled = state.pending == null && state.hasHandoff,
            invalid = confirmError != null,
            errorText = confirmError,
            focus = focus.passwordConfirm,
            imeAction = ImeAction.Done,
            onIme = intents::submit,
        )
    }
}

@Composable
private fun ProfileStep(state: SignInUiState, intents: SignInIntents, focus: SignInFocus) {
    val enabled = state.pending == null && state.hasHandoff
    val label = stringResource(R.string.signin_label_nickname)
    val error = state.feedbackFor(SignInField.DISPLAY_NAME)?.let { stringResource(it.message.text()) }
    AuthField(label, error) {
        AuthInput(
            value = state.displayName,
            onValue = intents::updateDisplayName,
            accept = { _, text, _ -> text.take(Nicknames.MAX) },
            label = label,
            tag = SIGNIN_NICKNAME_TAG,
            kind = FieldKind.TEXT,
            autofill = Autofill.PERSON_NAME,
            enabled = enabled,
            invalid = error != null,
            errorText = error,
            focus = focus.nickname,
            imeAction = ImeAction.Next,
            onIme = null,
            next = focus.studio,
            placeholder = label,
        )
    }
    val studioError = state.feedbackFor(SignInField.STUDIO_NAME)?.let { stringResource(it.message.text()) }
    StudioNameField(
        name = state.studioName,
        suffix = state.studioSuffix,
        enabled = enabled,
        invalid = studioError != null,
        error = studioError,
        focus = focus.studio,
        onChange = intents::updateStudio,
        onSubmit = intents::submit,
    )
    val agreementError = state.feedbackFor(SignInField.AGREEMENT)?.let { stringResource(it.message.text()) }
    Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        if (state.agreementAvailable) {
            AgreementRow(state, intents, enabled, focus.agreementLink)
        } else {
            Notice(stringResource(R.string.signin_registration_unavailable))
        }
        if (agreementError != null) FieldError(agreementError)
    }
}

@Composable
private fun AgreementRow(state: SignInUiState, intents: SignInIntents, enabled: Boolean, agreementLinkFocus: FocusRequester) {
    val colors = ArtVennDesign.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
            modifier = Modifier
                .heightIn(min = QuietMinHeight)
                .toggleable(value = state.agreed, enabled = enabled, role = Role.Checkbox, onValueChange = intents::setAgreed)
                .testTag(SIGNIN_AGREE_TAG),
        ) {
            Checkbox(
                checked = state.agreed,
                onCheckedChange = null,
                enabled = enabled,
                colors = CheckboxDefaults.colors(
                    checkedColor = colors.getValue("seal-red"),
                    uncheckedColor = colors.getValue("border-strong"),
                    checkmarkColor = colors.getValue("text-inverse"),
                ),
            )
            Text(
                text = stringResource(R.string.signin_agree),
                color = colors.getValue("text-secondary"),
                style = ArtVennDesign.type("body").copy(fontSize = NoticeSize, lineHeight = 1.65.em),
            )
        }
        QuietAction(
            label = stringResource(R.string.signin_agreement),
            enabled = !state.locked,
            onClick = intents::openAgreement,
            color = "seal-red",
            textStyle = ArtVennDesign.type("body").copy(fontSize = NoticeSize),
            horizontalPadding = 0.dp,
            modifier = Modifier.testTag(SIGNIN_AGREEMENT_LINK_TAG),
            focus = agreementLinkFocus,
        )
    }
}

/**
 * The registration avatar step without the profile sources (B06): the default preview and 跳过
 * only. With them, the layer shows [RegistrationAvatar].
 */
@Composable
private fun AvatarStep(state: SignInUiState, intents: SignInIntents) {
    val colors = ArtVennDesign.colors
    val initial = state.createdName?.let { name -> name.codePoints().findFirst().orElse(-1).takeIf { it >= 0 }?.let { String(Character.toChars(it)) } }
        ?: stringResource(R.string.registration_avatar_fallback)
    val description = stringResource(R.string.registration_avatar_default)
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(5)),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(AvatarSize)
                .clip(CircleShape)
                .background(colors.getValue("background-muted"))
                .testTag(SIGNIN_AVATAR_TAG)
                .semantics { contentDescription = description },
        ) {
            Text(text = initial, style = ArtVennDesign.type("section-title", editorial = true), color = colors.getValue("text-secondary"))
        }
        QuietAction(
            label = stringResource(R.string.registration_avatar_skip),
            enabled = true,
            onClick = intents::completeAvatar,
            modifier = Modifier.testTag(SIGNIN_SKIP_TAG),
        )
    }
}

@Composable
private fun Footer(state: SignInUiState, intents: SignInIntents) {
    val colors = ArtVennDesign.colors
    val register = state.mode == SignInMode.REGISTER
    val disabled = state.locked || (state.switches.passwordOnly && !register)
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = ArtVennDesign.spacing.getValue(8)),
    ) {
        Text(
            text = stringResource(if (register) R.string.signin_footer_has_account else R.string.signin_footer_no_account),
            color = colors.getValue("text-secondary"),
            style = ArtVennDesign.type("body").copy(fontSize = NoticeSize, lineHeight = 1.65.em),
        )
        QuietAction(
            label = stringResource(if (register) R.string.signin_recover_login else R.string.signin_footer_register),
            enabled = !disabled,
            onClick = { intents.changeMode(if (register) SignInMode.SIGN_IN else SignInMode.REGISTER) },
            color = "seal-red",
            textStyle = ArtVennDesign.type("body").copy(fontSize = NoticeSize, fontWeight = FontWeight(500)),
            modifier = Modifier.testTag(SIGNIN_MODE_TAG),
        )
    }
}

/** The 注册说明 view (ruling 26): the Development draft, or the approved material with its version. */
@Composable
private fun AgreementView(state: SignInUiState, intents: SignInIntents, headingFocus: FocusRequester) {
    val colors = ArtVennDesign.colors
    val approved = (state.switches.agreement as? AgreementSource.Registration)?.agreement
    val paragraph = ArtVennDesign.type("body").copy(fontSize = SubtitleSize, lineHeight = AGREEMENT_LINE_HEIGHT.em)
    Page {
        Navigation(
            label = stringResource(R.string.signin_agreement),
            backLabel = stringResource(R.string.agreement_back),
            backEnabled = true,
            onBack = intents::closeAgreement,
        )
        Panel(AgreementMaxWidth) {
            Title(approved?.title ?: stringResource(R.string.agreement_development_title), headingFocus)
            val paragraphs = if (approved == null) {
                listOf(
                    stringResource(R.string.agreement_development_1),
                    stringResource(R.string.agreement_development_2),
                    stringResource(R.string.agreement_development_3),
                )
            } else {
                // Plain text with its line breaks kept (white-space: pre-wrap); nothing is parsed.
                listOf(stringResource(R.string.agreement_version, approved.version), approved.body)
            }
            paragraphs.forEach { text ->
                Text(
                    text = text,
                    color = colors.getValue("text-secondary"),
                    style = paragraph,
                    modifier = Modifier.padding(bottom = ArtVennDesign.spacing.getValue(6)),
                )
            }
            PrimaryAction(stringResource(R.string.agreement_back), true, SIGNIN_AGREEMENT_BACK_TAG, intents::closeAgreement)
        }
    }
}

@Composable
private fun Notice(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-secondary"),
        style = ArtVennDesign.type("body").copy(fontSize = NoticeSize, lineHeight = 1.65.em),
        modifier = modifier
            .padding(vertical = ArtVennDesign.spacing.getValue(4))
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** A channel pill (`aria-pressed`): seal red on seal-red-muted when chosen. */
@Composable
private fun ChannelPill(label: String, pressed: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minHeight = QuietMinHeight)
            .clip(shape)
            .background(if (pressed) colors.getValue("seal-red-muted") else androidx.compose.ui.graphics.Color.Transparent, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag)
            .semantics { selected = pressed }
            .padding(horizontal = ArtVennDesign.spacing.getValue(4), vertical = ArtVennDesign.spacing.getValue(3)),
    ) {
        Text(
            text = label,
            textAlign = TextAlign.Center,
            style = ArtVennDesign.type("body"),
            color = colors.getValue(
                when {
                    !enabled -> "text-disabled"
                    pressed -> "seal-red"
                    else -> "text-secondary"
                },
            ),
        )
    }
}

internal fun channelTag(channel: AuthChannel): String = "signin-channel-${channel.wire}"

private const val MASK_SLOT = "\u0000"
private const val INVITATION_MAX = 22

internal const val SIGNIN_BACK_TAG = "signin-back"
internal const val SIGNIN_TITLE_TAG = "signin-title"
internal const val SIGNIN_SUBTITLE_TAG = "signin-subtitle"
internal const val SIGNIN_IDENTIFIER_TAG = "signin-identifier"
internal const val SIGNIN_INVITATION_TAG = "signin-invitation"
internal const val SIGNIN_PASSWORD_TAG = "signin-password"
internal const val SIGNIN_PASSWORD_CONFIRM_TAG = "signin-password-confirm"
internal const val SIGNIN_CODE_TAG = "signin-code"
internal const val SIGNIN_NICKNAME_TAG = "signin-nickname"
internal const val SIGNIN_PRIMARY_TAG = "signin-primary"
internal const val SIGNIN_RECOVERY_TAG = "signin-recovery"
internal const val SIGNIN_METHOD_TAG = "signin-method"
internal const val SIGNIN_FORGOT_TAG = "signin-forgot"
internal const val SIGNIN_MODE_TAG = "signin-mode"
internal const val SIGNIN_TARGET_TAG = "signin-target"
internal const val SIGNIN_RESEND_TAG = "signin-resend"
internal const val SIGNIN_AGREE_TAG = "signin-agree"
internal const val SIGNIN_AGREEMENT_LINK_TAG = "signin-agreement-link"
internal const val SIGNIN_AGREEMENT_BACK_TAG = "signin-agreement-back"
internal const val SIGNIN_AVATAR_TAG = "signin-avatar"
internal const val SIGNIN_SKIP_TAG = "signin-skip"
