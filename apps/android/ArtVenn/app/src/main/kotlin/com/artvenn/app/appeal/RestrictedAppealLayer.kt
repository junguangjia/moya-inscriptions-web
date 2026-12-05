package com.artvenn.app.appeal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.evidence.PrivateEvidencePanel
import com.artvenn.app.evidence.canUploadPrivateEvidence
import com.artvenn.app.messages.MessageHeader
import com.artvenn.app.messages.MessageStatus
import com.artvenn.app.messages.PrivateCommunityTextField
import com.artvenn.app.settings.RowChevron
import com.artvenn.app.settings.RowText
import com.artvenn.app.settings.RowsCard
import com.artvenn.app.settings.SettingsAction
import com.artvenn.app.settings.SettingsRow
import com.artvenn.app.signin.AuthInput
import com.artvenn.app.signin.Autofill
import com.artvenn.app.signin.CodeInputTransformation
import com.artvenn.app.signin.FieldKind
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.CommunityReportKind
import com.artvenn.model.PasswordIdentifier
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay

@Composable
internal fun RestrictedAppealLayer(source: Lazy<RestrictedAppealSources>, close: () -> Unit) {
    val model: RestrictedAppealModel = viewModel(key = "restricted-appeal", factory = remember(source) {
        viewModelFactory { initializer { RestrictedAppealModel(source.value) } }
    })
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val status by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val onClose by rememberUpdatedState(close)
    LaunchedEffect(model) {
        model.begin()
        model.state.collect { if (it.closed) onClose() }
    }
    LaunchedEffect(state.expiresAt) {
        val expiration = state.expiresAt ?: return@LaunchedEffect
        delay(Duration.between(Instant.now(), expiration).toMillis().coerceAtLeast(0) + 1L)
        model.expire()
    }
    LaunchedEffect(status) {
        if (status == Lifecycle.State.RESUMED && state.name != null) model.reload()
    }
    BackHandler(onBack = model::back)
    val spacing = ArtVennDesign.spacing
    Column(
        Modifier.fillMaxSize().imePadding().background(ArtVennDesign.colors.getValue("background-page")),
    ) {
        MessageHeader(stringResource(R.string.appeal_restricted_title), model::back)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(spacing.getValue(4)),
            verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        ) {
            when {
                state.name != null -> RestrictedDecisions(state, model)
                state.capabilities != null && state.channel != null -> RestrictedAuth(state, model)
                state.capabilities != null -> MessageStatus(stringResource(R.string.appeal_unavailable))
                !state.busy -> FooterButton(stringResource(R.string.retry), true, model::begin)
            }
            state.error?.let { MessageStatus(stringResource(it)) }
            if (state.busy) MessageStatus(stringResource(R.string.loading))
        }
    }
}

@Composable
private fun RestrictedAuth(state: RestrictedAppealState, model: RestrictedAppealModel) {
    MessageStatus(stringResource(R.string.appeal_restricted_help))
    val spacing = ArtVennDesign.spacing
    Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
        AppealAuthMethod.entries.forEach { method ->
            if (channels(state.capabilities, method).isNotEmpty()) {
                val title = if (method == AppealAuthMethod.PASSWORD) R.string.appeal_password_mode else R.string.appeal_code_mode
                SettingsAction(stringResource(title), !state.busy, { model.select(method) },
                    color = if (state.method == method) "seal-red" else null)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
        channels(state.capabilities, state.method).forEach { channel ->
            SettingsAction(stringResource(channel.label), !state.busy, { model.select(state.method, channel) },
                color = if (state.channel == channel) "seal-red" else null)
        }
    }
    var identifier by remember(state.method, state.channel) { mutableStateOf("") }
    val identifierFocus = remember { FocusRequester() }
    AuthInput(
        value = identifier,
        onValue = { identifier = it.take(254) },
        label = stringResource(checkNotNull(state.channel).label),
        tag = "appeal-identifier",
        kind = when (state.channel) {
            PasswordIdentifier.EMAIL -> FieldKind.EMAIL
            PasswordIdentifier.PHONE -> FieldKind.PHONE
            else -> FieldKind.TEXT
        },
        autofill = Autofill.NONE,
        enabled = !state.busy && state.masked == null,
        invalid = false,
        errorText = null,
        focus = identifierFocus,
        imeAction = ImeAction.Done,
        onIme = null,
        placeholder = stringResource(checkNotNull(state.channel).label),
    )
    if (state.method == AppealAuthMethod.PASSWORD) {
        val passwordInput = remember(state.channel) { mutableStateOf("") }
        val passwordFocus = remember { FocusRequester() }
        AuthInput(
            value = passwordInput.value,
            onValue = { passwordInput.value = it.take(80) },
            label = stringResource(R.string.appeal_password),
            tag = "appeal-password",
            kind = FieldKind.PASSWORD,
            autofill = Autofill.NONE,
            enabled = !state.busy,
            invalid = false,
            errorText = null,
            focus = passwordFocus,
            imeAction = ImeAction.Done,
            onIme = { model.password(identifier, passwordInput.value) },
            placeholder = stringResource(R.string.appeal_password),
        )
        FooterButton(stringResource(R.string.appeal_verify), !state.busy && identifier.isNotBlank() && passwordInput.value.isNotEmpty(),
            { model.password(identifier, passwordInput.value) })
    } else {
        RestrictedCode(state, identifier, model)
    }
}

@Composable
private fun RestrictedCode(state: RestrictedAppealState, identifier: String, model: RestrictedAppealModel) {
    var seconds by remember(state.resendAt) { mutableStateOf(0L) }
    LaunchedEffect(state.resendAt) {
        val release = state.resendAt ?: return@LaunchedEffect
        while (true) {
            seconds = ((Duration.between(Instant.now(), release).toMillis() + 999).coerceAtLeast(0)) / 1_000
            if (seconds == 0L) break
            delay(1_000)
        }
    }
    val codeLabel = stringResource(R.string.deletion_code)
    if (state.masked != null) {
        MessageStatus(stringResource(R.string.deletion_code_sent, state.masked))
        var code by remember(state.resendAt) { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        AuthInput(
            value = code,
            onValue = { code = it },
            label = codeLabel,
            tag = "appeal-verification-code",
            kind = FieldKind.NUMBER,
            autofill = Autofill.NONE,
            enabled = !state.busy,
            invalid = false,
            errorText = null,
            focus = focus,
            imeAction = ImeAction.Done,
            onIme = { model.verify(code) },
            placeholder = codeLabel,
            code = true,
            inputTransformation = CodeInputTransformation,
        )
        FooterButton(stringResource(R.string.appeal_verify), !state.busy && code.length == 6, { model.verify(code) })
        SettingsAction(stringResource(R.string.signin_change_account), !state.busy, model::editCodeAccount)
    }
    val resend = when {
        seconds > 0 -> stringResource(R.string.deletion_resend_wait, seconds)
        state.masked != null -> stringResource(R.string.deletion_resend)
        else -> stringResource(R.string.appeal_send_code)
    }
    SettingsAction(resend, !state.busy && identifier.isNotBlank() && seconds == 0L, { model.sendCode(identifier) })
}

@Composable
private fun RestrictedDecisions(state: RestrictedAppealState, model: RestrictedAppealModel) {
    MessageStatus(stringResource(R.string.appeal_session_owner, checkNotNull(state.name)))
    SettingsAction(stringResource(R.string.appeal_sign_out), !state.busy, model::stop)
    val selected = state.selected
    val form = state.form
    when {
        selected != null && form != null -> {
            val text = remember(selected.decision.id, form) { TextFieldState() }
            val copy = if (form == AppealForm.APPEAL) R.string.support_appeal else R.string.support_statement
            PrivateCommunityTextField(
                text, stringResource(copy), 10_000, !state.busy && !state.uncertain, Modifier.fillMaxWidth(),
            )
            FooterButton(
                stringResource(if (state.uncertain) R.string.retry else copy),
                !state.busy && (state.uncertain || text.text.isNotBlank()), { model.submit(text.text.toString()) },
            )
        }
        selected != null -> {
            MessageStatus(selected.decision.reason)
            selected.appeal?.let { MessageStatus(it.text) }
            selected.messages.forEach { MessageStatus(it.text) }
            PrivateEvidencePanel(
                selected.caseId, selected.evidence, selected.canUploadPrivateEvidence(), !state.busy,
                upload = { model.uploadEvidence(selected.caseId, it) }, read = { model.readEvidence(selected.caseId, it) },
            )
            if (selected.decision.reversedAt == null && selected.appeal == null) {
                SettingsAction(stringResource(R.string.support_appeal), !state.busy, { model.chooseForm(AppealForm.APPEAL) })
            }
            if (selected.kind == CommunityReportKind.RIGHTS_NOTICE && selected.decision.reversedAt == null) {
                SettingsAction(stringResource(R.string.support_statement), !state.busy, { model.chooseForm(AppealForm.STATEMENT) })
            }
        }
        else -> {
            if (state.decisions?.isEmpty() == true) MessageStatus(stringResource(R.string.support_no_decisions))
            RowsCard {
                state.decisions.orEmpty().forEachIndexed { index, decision ->
                    SettingsRow(divided = index != 0, enabled = !state.busy, onClick = { model.selectDecision(decision) }) {
                        RowText(decision.decision.reason.ifBlank { stringResource(R.string.support_decisions) }, null)
                        RowChevron()
                    }
                }
            }
            if (state.next != null) FooterButton(stringResource(R.string.messages_more), !state.busy, { model.reload(more = true) })
            if (state.error != null && !state.busy) FooterButton(stringResource(R.string.retry), true, { model.reload() })
        }
    }
}

private val PasswordIdentifier.label: Int get() = when (this) {
    PasswordIdentifier.EMAIL -> R.string.appeal_email
    PasswordIdentifier.PHONE -> R.string.appeal_phone
    PasswordIdentifier.HANDLE -> R.string.appeal_handle
    PasswordIdentifier.UNKNOWN -> R.string.appeal_unavailable
}
