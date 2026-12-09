package com.artvenn.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.signin.AuthField
import com.artvenn.app.signin.AuthInput
import com.artvenn.app.signin.Autofill
import com.artvenn.app.signin.CodeInputTransformation
import com.artvenn.app.signin.FieldKind
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.FactorAction
import com.artvenn.reading.account.FactorFlow
import com.artvenn.reading.account.FactorRules
import com.artvenn.reading.account.FactorState
import com.artvenn.reading.account.FactorStep
import com.artvenn.reading.account.FactorSuccess
import com.artvenn.reading.account.SecurityAccount
import com.artvenn.reading.account.SecurityMessage

// 账号与安全 (A2b B16, B33): apps/web/features/auth/account-security.tsx with
// account-security.module.css (1 px = 1 dp). The overview (the 邮箱 and 手机号 rows, the
// explanation, the error and 退出登录) and the factor flow (the 绑定进度 list, the step heading
// and hint, the code or new-contact field, the primary action and the secondary actions). A factor
// row leads with its mail or smartphone icon (`.identity`, gap 8 px, text-secondary), and 退出登录
// (`.signOut`) is seal red with the log-out icon.

internal const val SECURITY_SIGN_OUT_TAG = "settings-security-sign-out"
internal const val FACTOR_SUBMIT_TAG = "settings-factor-submit"
internal const val FACTOR_CODE_TAG = "settings-factor-code"
internal const val FACTOR_IDENTIFIER_TAG = "settings-factor-identifier"

internal fun factorActionTag(action: FactorAction, channel: AuthChannel): String =
    "settings-factor-${action.name.lowercase()}-${channel.wire}"

internal val AuthChannel.label: Int
    get() = if (this == AuthChannel.EMAIL) R.string.security_email else R.string.security_phone

/** The factor page's title (绑定{label} / 换绑{label} / 解除{label}), or 验证登录方式 without a flow. */
@Composable
internal fun factorTitle(flow: FactorFlow?): String {
    flow ?: return stringResource(R.string.security_factor_title)
    val label = stringResource(flow.target.label)
    return when (flow.action) {
        FactorAction.LINK -> stringResource(R.string.security_title_link, label)
        FactorAction.REPLACE -> stringResource(R.string.security_title_replace, label)
        FactorAction.UNLINK -> stringResource(R.string.security_title_unlink, label)
    }
}

/** The overview of 账号与安全. [onSignOut] asks first when Settings has unsaved changes. */
@Composable
internal fun SecurityOverview(
    account: AccountSettingsState,
    intents: AccountSettingsIntents,
    onBegin: (FactorAction, AuthChannel) -> Unit,
    onSignOut: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onArticleConnections: (() -> Unit)? = null,
) {
    val security = account.security
    val label = stringResource(R.string.security_section)
    Column(Modifier.fillMaxWidth().semantics { contentDescription = label }) {
        security.success?.let { SettingsStatus(successText(it), Modifier.padding(bottom = ArtVennDesign.spacing.getValue(5))) }
        val shown = security.account
        if (shown == null) {
            Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
                val note = when {
                    security.loading -> stringResource(R.string.security_loading)
                    security.note == SecurityNote.NOT_OPEN -> stringResource(R.string.security_not_open)
                    security.note == SecurityNote.THROWN -> stringResource(R.string.security_read_failed)
                    security.note == SecurityNote.CHANGE_REREAD -> stringResource(R.string.security_change_reread)
                    else -> ""
                }
                SettingsStatus(note)
                if (!security.loading) SettingsAction(stringResource(R.string.retry), enabled = true, onClick = intents::retrySecurity)
            }
        } else {
            RowsCard {
                FactorRow(shown, AuthChannel.EMAIL, divided = false, busy = security.busy, onBegin = onBegin)
                FactorRow(shown, AuthChannel.PHONE, divided = true, busy = security.busy, onBegin = onBegin)
            }
        }
        SettingsHelp(stringResource(R.string.security_explanation), Modifier.padding(vertical = ArtVennDesign.spacing.getValue(5)))
        security.error?.let { SettingsError(securityErrorText(it)) }
        if (onArticleConnections != null) SettingsAction(
            label = stringResource(R.string.article_agent_connections),
            enabled = !security.busy && !security.loading && shown != null,
            onClick = onArticleConnections,
            modifier = Modifier.fillMaxWidth().testTag("article-agent-connections"),
        )
        SettingsAction(
            label = stringResource(if (security.busy) R.string.security_busy else R.string.security_sign_out),
            enabled = !security.busy && !security.loading && shown != null,
            onClick = onSignOut,
            modifier = Modifier.fillMaxWidth().testTag(SECURITY_SIGN_OUT_TAG),
            color = "seal-red",
            icon = ArtVennSettingsIcons.LogOut,
        )
        if (onDelete != null) {
            SettingsAction(
                label = stringResource(R.string.deletion_title),
                enabled = !security.busy && !security.loading && shown != null,
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth().padding(top = ArtVennDesign.spacing.getValue(3)),
                color = "seal-red",
            )
        }
    }
}

private val FactorState.label: Int
    get() = when (this) {
        FactorState.UNBOUND -> R.string.security_state_unbound
        FactorState.VERIFIED -> R.string.security_state_verified
        FactorState.PENDING -> R.string.security_state_pending
        // An unfamiliar state reads as unavailable and offers no action (D24).
        FactorState.UNAVAILABLE, FactorState.UNKNOWN -> R.string.security_state_unavailable
    }

/** A factor row: the label, the masked value (or the state), the state or availability line, and the actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactorRow(account: SecurityAccount, channel: AuthChannel, divided: Boolean, busy: Boolean, onBegin: (FactorAction, AuthChannel) -> Unit) {
    val colors = ArtVennDesign.colors
    val factor = account.factor(channel)
    val available = account.capability(channel)
    val label = stringResource(channel.label)
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .rowRule(divided, colors.getValue("border-subtle"))
            .padding(ArtVennDesign.spacing.getValue(5)),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowIcon(if (channel == AuthChannel.EMAIL) ArtVennSettingsIcons.Mail else ArtVennSettingsIcons.Smartphone)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
                Text(label, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.SemiBold))
                val masked = factor.masked?.takeIf { it.isNotEmpty() }
                Text(masked ?: stringResource(factor.state.label), color = colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
                val small = when {
                    masked != null -> stringResource(factor.state.label)
                    available -> stringResource(R.string.security_usable)
                    else -> stringResource(R.string.security_unusable)
                }
                Text(small, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("body-small"))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
            for (action in FactorRules.actions(factor, available)) {
                val text = when (action) {
                    FactorAction.LINK -> stringResource(R.string.security_link)
                    FactorAction.REPLACE -> stringResource(R.string.security_replace)
                    FactorAction.UNLINK -> stringResource(R.string.security_unlink)
                }
                SettingsAction(
                    label = text,
                    enabled = !busy,
                    onClick = { onBegin(action, channel) },
                    description = if (action == FactorAction.REPLACE) stringResource(R.string.security_replace_label, label) else null,
                    modifier = Modifier.testTag(factorActionTag(action, channel)),
                )
            }
        }
    }
}

@Composable
private fun successText(success: SecuritySuccess): String {
    val label = stringResource(success.target.label)
    return when (success.success) {
        FactorSuccess.REPLACED -> stringResource(R.string.security_replaced, label)
        FactorSuccess.LINKED -> stringResource(R.string.security_linked, label)
        FactorSuccess.UNLINKED -> stringResource(R.string.security_unlinked, label)
    }
}

@Composable
internal fun securityErrorText(error: SecurityError): String = when (error) {
    SecurityError.SignOutMismatch -> stringResource(R.string.access_sign_out_mismatch)
    SecurityError.SignOutFailed -> stringResource(R.string.access_sign_out_failed)
    is SecurityError.Flow -> securityMessageText(error.message, error.target)
}

@Composable
private fun securityMessageText(message: SecurityMessage, target: AuthChannel?): String = when (message) {
    SecurityMessage.CHANNEL_UNAVAILABLE -> stringResource(R.string.security_reason_channel_unavailable)
    SecurityMessage.INVALID_IDENTIFIER -> stringResource(R.string.security_reason_invalid_identifier)
    SecurityMessage.CODE_EXHAUSTED -> stringResource(R.string.security_reason_code_exhausted)
    SecurityMessage.CODE_INVALID -> stringResource(R.string.security_reason_code_invalid)
    SecurityMessage.CODE_EXPIRED -> stringResource(R.string.security_reason_code_expired)
    SecurityMessage.CODE_SUPERSEDED -> stringResource(R.string.security_reason_code_superseded)
    SecurityMessage.RATE_LIMITED -> stringResource(R.string.security_reason_rate_limited)
    SecurityMessage.PROOF_REJECTED -> stringResource(R.string.security_reason_proof_rejected)
    SecurityMessage.IDENTIFIER_CONFLICT -> stringResource(R.string.security_reason_identifier_conflict)
    SecurityMessage.LAST_FACTOR -> stringResource(R.string.security_reason_last_factor)
    SecurityMessage.STALE_VERSION -> stringResource(R.string.security_reason_stale_version)
    SecurityMessage.UNAUTHENTICATED -> stringResource(R.string.security_reason_unauthenticated)
    SecurityMessage.DELIVERY_FAILED -> stringResource(R.string.security_reason_delivery_failed)
    SecurityMessage.DELIVERY_UNKNOWN -> stringResource(R.string.security_reason_delivery_unknown)
    SecurityMessage.PROVENANCE_REJECTED -> stringResource(R.string.security_reason_provenance_rejected)
    SecurityMessage.ACCOUNT_SUSPENDED -> stringResource(R.string.security_reason_account_suspended)
    SecurityMessage.FALLBACK -> stringResource(R.string.security_reason_fallback)
    SecurityMessage.NETWORK -> stringResource(R.string.security_network)
    SecurityMessage.CHALLENGE_CANNOT_CONTINUE -> stringResource(R.string.security_challenge_cannot_continue)
    SecurityMessage.PROOF_CANNOT_CONTINUE -> stringResource(R.string.security_proof_cannot_continue)
    SecurityMessage.KEEP_ONE_FACTOR -> stringResource(R.string.security_keep_one_factor)
    SecurityMessage.REPLACE_PROOF_UNAVAILABLE ->
        stringResource(R.string.security_replace_proof_unavailable, stringResource((target ?: AuthChannel.EMAIL).label))
    SecurityMessage.CHANGE_CONFIRMED_REREAD -> stringResource(R.string.security_change_reread)
}

/** The factor flow (B33). */
@Composable
internal fun FactorPage(account: AccountSettingsState, intents: AccountSettingsIntents) {
    val security = account.security
    val flow = security.flow ?: return
    val busy = security.busy
    val remaining = security.remainingSeconds
    val target = stringResource(flow.target.label)
    val proof = stringResource(flow.proof.label)
    val challenge = flow.challenge
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(5))) {
        if (FactorRules.showsProgress(flow)) FactorProgress(flow.step)
        val heading = when (flow.step) {
            FactorStep.PROOF ->
                stringResource(if (flow.action == FactorAction.REPLACE) R.string.security_heading_proof_original else R.string.security_heading_proof_current, proof)
            FactorStep.IDENTIFIER -> stringResource(R.string.security_heading_identifier, target)
            FactorStep.FACTOR -> stringResource(R.string.security_heading_factor, target)
        }
        Text(heading, color = ArtVennDesign.colors.getValue("text-primary"), style = ArtVennDesign.type("card-title"), modifier = Modifier.semantics { heading() })
        val masked = if (flow.masked.isEmpty()) "" else " ${flow.masked}"
        val hint = when {
            flow.step == FactorStep.IDENTIFIER ->
                stringResource(if (flow.action == FactorAction.REPLACE) R.string.security_hint_identifier_replace else R.string.security_hint_identifier_link, target)
            challenge == null -> stringResource(R.string.security_hint_before_code, proof)
            flow.step == FactorStep.FACTOR -> stringResource(R.string.security_hint_factor_sent, flow.masked)
            flow.action == FactorAction.UNLINK -> stringResource(R.string.security_hint_unlink, target, proof, masked)
            else -> stringResource(R.string.security_hint_proof_sent, proof, masked)
        }
        SettingsHelp(hint)
        if (flow.action == FactorAction.REPLACE && flow.step == FactorStep.PROOF) {
            SettingsHelp(stringResource(R.string.security_replace_help, target))
        }
        val focus = remember { FocusRequester() }
        val error = security.error?.let { securityErrorText(it) }
        if (flow.step == FactorStep.IDENTIFIER) {
            val email = flow.target == AuthChannel.EMAIL
            AuthField(target, error = null) {
                AuthInput(
                    value = security.identifier,
                    onValue = intents::updateIdentifier,
                    label = target,
                    tag = FACTOR_IDENTIFIER_TAG,
                    modifier = Modifier.settingsNoSwipe(textField = true),
                    kind = if (email) FieldKind.EMAIL else FieldKind.PHONE,
                    autofill = if (email) Autofill.EMAIL else Autofill.PHONE,
                    enabled = !busy,
                    invalid = false,
                    errorText = null,
                    focus = focus,
                    imeAction = ImeAction.Send,
                    onIme = intents::submitFactor,
                    placeholder = stringResource(if (email) R.string.security_placeholder_email else R.string.security_placeholder_phone),
                )
            }
        } else {
            val codeLabel = stringResource(R.string.signin_label_code)
            AuthField(codeLabel, error = null) {
                AuthInput(
                    value = security.code,
                    onValue = intents::updateCode,
                    inputTransformation = CodeInputTransformation,
                    label = codeLabel,
                    tag = FACTOR_CODE_TAG,
                    modifier = Modifier.settingsNoSwipe(textField = true),
                    kind = FieldKind.NUMBER,
                    autofill = Autofill.ONE_TIME_CODE,
                    enabled = !busy,
                    invalid = false,
                    errorText = null,
                    focus = focus,
                    imeAction = ImeAction.Done,
                    onIme = intents::submitFactor,
                    code = true,
                )
            }
        }
        LaunchedEffect(flow.step, flow.target) { runCatching { focus.requestFocus() } }
        if (error != null) SettingsError(error)
        val primary = when {
            busy -> stringResource(R.string.security_busy)
            flow.step == FactorStep.IDENTIFIER ->
                if (remaining > 0) stringResource(R.string.security_send_countdown, remaining) else stringResource(R.string.security_send)
            flow.action == FactorAction.REPLACE ->
                stringResource(if (flow.step == FactorStep.FACTOR) R.string.security_confirm_replace else R.string.security_verify_continue)
            else -> stringResource(R.string.security_continue)
        }
        SettingsAction(primary, enabled = security.canSubmit, onClick = intents::submitFactor, primary = true, modifier = Modifier.testTag(FACTOR_SUBMIT_TAG))
        FactorSecondary(flow, security, target, intents)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactorSecondary(flow: FactorFlow, security: SecurityPageState, target: String, intents: AccountSettingsIntents) {
    val busy = security.busy
    val remaining = security.remainingSeconds
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        if (flow.step != FactorStep.IDENTIFIER) {
            SettingsAction(
                if (remaining > 0) stringResource(R.string.security_resend_countdown, remaining) else stringResource(R.string.security_resend),
                enabled = !busy && remaining == 0 && !security.restartRequired,
                onClick = intents::resendCode,
            )
        }
        if (flow.step == FactorStep.FACTOR && !security.restartRequired) {
            SettingsAction(stringResource(R.string.security_edit_identifier, target), enabled = !busy, onClick = intents::editIdentifier)
        }
        if (security.restartRequired) {
            SettingsAction(stringResource(R.string.security_restart), enabled = !busy, onClick = intents::restartFlow)
        }
        SettingsAction(stringResource(R.string.settings_confirm_cancel), enabled = !busy, onClick = { intents.cancelFlow() })
    }
}

/** 绑定进度: 1 验证身份, 2 填写新账号, 3 确认绑定; the current step is marked. */
@Composable
private fun FactorProgress(step: FactorStep) {
    val colors = ArtVennDesign.colors
    val label = stringResource(R.string.security_progress)
    val names = listOf(R.string.security_step_proof, R.string.security_step_identifier, R.string.security_step_factor)
    Row(
        Modifier.fillMaxWidth().semantics { paneTitle = label },
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
    ) {
        FactorStep.entries.forEachIndexed { index, each ->
            val current = each == step
            Row(
                Modifier.weight(1f).semantics(mergeDescendants = true) { selected = current },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
            ) {
                val tone = colors.getValue(if (current) "seal-red" else "text-secondary")
                Box(
                    Modifier
                        .size(20.dp)
                        .border(1.dp, tone, CircleShape)
                        .background(if (current) tone else colors.getValue("background-surface"), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${index + 1}",
                        color = colors.getValue(if (current) "text-inverse" else "text-secondary"),
                        style = ArtVennDesign.type("caption"),
                    )
                }
                Text(stringResource(names[index]), color = tone, style = ArtVennDesign.type("body-small"))
            }
        }
    }
}
