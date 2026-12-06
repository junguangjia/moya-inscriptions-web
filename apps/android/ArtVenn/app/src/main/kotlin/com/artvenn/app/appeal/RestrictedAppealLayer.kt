package com.artvenn.app.appeal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
import com.artvenn.app.evidence.EvidenceSelectionOwner
import com.artvenn.app.evidence.PrivateEvidencePanel
import com.artvenn.app.evidence.PrivateEvidencePicker
import com.artvenn.app.evidence.canUploadPrivateEvidence
import com.artvenn.app.evidence.rememberPrivateEvidencePicker
import com.artvenn.app.messages.CommunityCaseCard
import com.artvenn.app.messages.CommunityFormButton
import com.artvenn.app.messages.CommunityFormNote
import com.artvenn.app.messages.CommunityFormSelect
import com.artvenn.app.messages.MessageHeader
import com.artvenn.app.messages.messageTime
import com.artvenn.app.messages.MessageStatus
import com.artvenn.app.messages.PrivateCommunityTextField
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
    val case = state.selected?.takeIf { it.canUploadPrivateEvidence() }
    val picker = rememberPrivateEvidencePicker(
        state.sessionAccountId?.let { account -> case?.let { EvidenceSelectionOwner(it.caseId, account, state.sessionRevision) } },
        ready = !state.busy && !state.uncertain,
    )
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
        MessageHeader(
            stringResource(if (state.name == null) R.string.appeal_signin_page_title else R.string.support_decisions),
            model::back,
        )
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 384.dp).fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.getValue(5), vertical = spacing.getValue(7)),
                verticalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
            ) {
                when {
                    state.name != null -> RestrictedDecisions(state, model, picker)
                    state.capabilities != null && state.channel != null -> RestrictedAuth(state, model)
                    state.capabilities != null -> MessageStatus(stringResource(R.string.appeal_unavailable))
                    !state.busy -> CommunityFormButton(stringResource(R.string.retry), true, model::begin)
                }
                state.error?.let { MessageStatus(stringResource(it)) }
                if (state.busy) MessageStatus(stringResource(R.string.loading))
            }
        }
    }
}

@Composable
private fun RestrictedAuth(state: RestrictedAppealState, model: RestrictedAppealModel) {
    CommunityFormNote(stringResource(R.string.appeal_restricted_help))
    val methods = AppealAuthMethod.entries.filter { channels(state.capabilities, it).isNotEmpty() }.map {
        it to stringResource(if (it == AppealAuthMethod.PASSWORD) R.string.appeal_password_mode else R.string.appeal_code_mode)
    }
    CommunityFormSelect(
        stringResource(R.string.appeal_select_method), "", state.method, methods,
        enabled = !state.busy, onSelect = { model.select(it) },
    )
    CommunityFormSelect(
        stringResource(R.string.appeal_select_account_type), "", state.channel,
        channels(state.capabilities, state.method).map { it to stringResource(it.label) },
        enabled = !state.busy && state.masked == null, onSelect = { model.select(state.method, it) },
    )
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
        CommunityFormButton(stringResource(R.string.appeal_verify), !state.busy && identifier.isNotBlank() && passwordInput.value.isNotEmpty(),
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
        CommunityFormButton(stringResource(R.string.appeal_verify), !state.busy && code.length == 6, { model.verify(code) })
        CommunityFormButton(stringResource(R.string.signin_change_account), !state.busy, model::editCodeAccount)
    }
    val resend = when {
        seconds > 0 -> stringResource(R.string.deletion_resend_wait, seconds)
        state.masked != null -> stringResource(R.string.deletion_resend)
        else -> stringResource(R.string.appeal_send_code)
    }
    CommunityFormButton(resend, !state.busy && identifier.isNotBlank() && seconds == 0L, { model.sendCode(identifier) })
}

@Composable
private fun RestrictedDecisions(state: RestrictedAppealState, model: RestrictedAppealModel, picker: PrivateEvidencePicker?) {
    CommunityFormNote(stringResource(R.string.appeal_session_owner, checkNotNull(state.name)))
    CommunityFormButton(stringResource(R.string.appeal_sign_out), !state.busy && !state.uncertain, model::stop)
    CommunityFormButton(stringResource(R.string.support_refresh_cases), !state.busy && !state.uncertain, { model.reload() },
        Modifier.fillMaxWidth())
    if (state.decisions?.isEmpty() == true) CommunityFormNote(stringResource(R.string.support_no_decisions))
    for (item in state.decisions.orEmpty()) key(item.decision.id) {
        val selected = state.selected?.takeIf { it.decision.id == item.decision.id }
        val shown = selected ?: item
        CommunityCaseCard(stringResource(R.string.support_decisions)) {
            MessageStatus(shown.decision.reason)
            CommunityFormNote(stringResource(R.string.support_case_number, shown.caseId))
            messageTime(shown.decision.createdAt)?.let { CommunityFormNote(it) }
            shown.appeal?.let { MessageStatus(it.text) }
            val ready = !state.busy && !state.uncertain
            CommunityFormButton(
                stringResource(if (selected == null) R.string.support_expand_decision else R.string.support_collapse_case),
                ready && state.form == null,
                { if (selected == null) model.selectDecision(item) else model.back() }, Modifier.fillMaxWidth(),
            )
            if (selected != null) {
                selected.messages.forEach { message ->
                    MessageStatus(message.text)
                    messageTime(message.createdAt)?.let { CommunityFormNote(it) }
                }
                val form = state.form
                if (form != null) {
                    val text = remember(selected.decision.id, form) { TextFieldState() }
                    val copy = if (form == AppealForm.APPEAL) R.string.support_appeal else R.string.support_statement
                    val label = stringResource(copy)
                    CommunityFormNote(label)
                    PrivateCommunityTextField(
                        text, label, 10_000, ready, Modifier.fillMaxWidth(), webOutline = true, lines = 4,
                    )
                    CommunityFormButton(
                        stringResource(if (state.uncertain) R.string.retry else copy),
                        !state.busy && (state.uncertain || text.text.isNotBlank()), { model.submit(text.text.toString()) },
                        Modifier.fillMaxWidth(),
                    )
                } else {
                    if (selected.decision.reversedAt == null && selected.appeal == null) {
                        CommunityFormButton(stringResource(R.string.support_appeal), ready,
                            { model.chooseForm(AppealForm.APPEAL) }, Modifier.fillMaxWidth())
                    }
                    if (selected.kind == CommunityReportKind.RIGHTS_NOTICE && selected.decision.reversedAt == null) {
                        CommunityFormButton(stringResource(R.string.support_statement), ready,
                            { model.chooseForm(AppealForm.STATEMENT) }, Modifier.fillMaxWidth())
                    }
                }
                PrivateEvidencePanel(
                    selected.caseId, selected.evidence, selected.canUploadPrivateEvidence(), ready, picker,
                    upload = { model.uploadEvidence(selected.caseId, it) }, read = { model.readEvidence(selected.caseId, it) },
                )
            }
        }
    }
    if (state.next != null) CommunityFormButton(stringResource(R.string.messages_more), !state.busy && !state.uncertain,
        { model.reload(more = true) })
}

private val PasswordIdentifier.label: Int get() = when (this) {
    PasswordIdentifier.EMAIL -> R.string.appeal_email
    PasswordIdentifier.PHONE -> R.string.appeal_phone
    PasswordIdentifier.HANDLE -> R.string.appeal_handle
    PasswordIdentifier.UNKNOWN -> R.string.appeal_unavailable
}
