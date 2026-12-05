package com.artvenn.app.messages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.discussion.OwnCommentsLayer
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.feedback.FeedbackPhotoPanel
import com.artvenn.app.feedback.FeedbackPhotos
import com.artvenn.app.publishing.LocalPublishingSources
import com.artvenn.app.publishing.PublishingActor
import com.artvenn.app.evidence.PrivateEvidencePanel
import com.artvenn.app.evidence.canUploadPrivateEvidence
import com.artvenn.app.settings.RowChevron
import com.artvenn.app.settings.RowText
import com.artvenn.app.settings.RowsCard
import com.artvenn.app.settings.SettingsGroup
import com.artvenn.app.settings.SettingsRow
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.SupportDestination
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.CommunityReportKind
import com.artvenn.model.CommunityReportReason
import com.artvenn.model.CommunityReportStatus
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType

internal val SupportDestination.title: Int get() = when (this) {
    SupportDestination.FEEDBACK -> R.string.support_feedback
    SupportDestination.CASES -> R.string.support_cases
    SupportDestination.REPORT -> R.string.support_report
    SupportDestination.DELETE_ACCOUNT -> R.string.deletion_title
    SupportDestination.OWN_COMMENTS -> R.string.own_comments_title
}

@Composable
internal fun CommunitySupportLayer(layer: ShellLayer.Support, top: Boolean, onAction: (ShellAction) -> Unit) {
    val sources = LocalSupportSources.current
    val close = { onAction(ShellAction.CloseLayer(layer.identity)) }
    if (layer.destination == SupportDestination.OWN_COMMENTS) {
        OwnCommentsLayer(top, close, onAction)
        return
    }
    if (layer.destination == SupportDestination.DELETE_ACCOUNT) {
        if (sources != null) AccountDeletionLayer(sources, top, close)
        else Column {
            MessageHeader(stringResource(R.string.deletion_title), close)
            MessageStatus(stringResource(R.string.support_unavailable))
        }
        return
    }
    if (sources == null) {
        Column {
            MessageHeader(stringResource(layer.destination.title), close)
            MessageStatus(stringResource(R.string.support_unavailable))
        }
        return
    }

    val model: CommunitySupportModel = viewModel(factory = remember(sources) {
        viewModelFactory { initializer { CommunitySupportModel(sources.value) } }
    })
    val current by model.state.collectAsStateWithLifecycle()
    val identity by model.identity.collectAsStateWithLifecycle()
    val state = current
    val actor = state.actor?.takeIf { it == identity.messageActor() }
    val back = {
        if (!state.writing) {
            when {
                actor == null -> close()
                state.form != null && !state.uncertain -> model.cancelForm(actor)
                (state.report != null || state.decision != null) && !state.uncertain -> model.leaveDetail(actor)
                else -> close()
            }
        }
    }
    val nested = state.form != null || state.report != null || state.decision != null || state.writing
    BackHandler(enabled = top && nested, onBack = back)
    LaunchedEffect(top, actor, layer.destination) {
        if (top && actor != null && layer.destination == SupportDestination.CASES) {
            val initialized = when (state.section) {
                SupportSection.REPORTS -> state.reports != null
                SupportSection.DECISIONS -> state.decisions != null
                SupportSection.NOTICES -> state.notices != null
            }
            if (!initialized) model.load(actor)
        }
    }

    val padding = ArtVennDesign.spacing.getValue(4)
    Column(Modifier.fillMaxSize().imePadding()) {
        MessageHeader(stringResource(layer.destination.title), back)
        when {
            layer.destination == SupportDestination.REPORT && layer.reportTarget == null ->
                MessageStatus(stringResource(R.string.support_unavailable))
            identity.accountId == null -> FooterButton(
                stringResource(R.string.support_sign_in), enabled = true,
                onClick = { onAction(ShellAction.OpenSignIn()) }, modifier = Modifier.padding(padding),
            )
            actor == null -> MessageStatus(stringResource(R.string.command_unconfirmed))
            else -> key(actor) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
                    verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
                ) {
                    when (layer.destination) {
                        SupportDestination.FEEDBACK -> FeedbackForm(state, actor, model)
                        SupportDestination.REPORT -> ReportForm(checkNotNull(layer.reportTarget), state, actor, model)
                        SupportDestination.CASES -> CasesPane(state, actor, model)
                        SupportDestination.DELETE_ACCOUNT, SupportDestination.OWN_COMMENTS -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedbackForm(state: SupportState, actor: MessageActor, model: CommunitySupportModel) {
    val source = LocalPublishingSources.current?.value?.takeIf { it.temporaryPhotos != null }
    val label = stringResource(R.string.support_feedback_label)
    if (source == null) {
        SupportForm(state, actor, model, label, 5_000, submit = { model.submitFeedback(actor, state.revision) })
        return
    }
    val photos: FeedbackPhotos = viewModel(
        key = "feedback-photo:${actor.accountId}:${actor.revision}",
        factory = remember(source, actor) {
            viewModelFactory { initializer { FeedbackPhotos(source, PublishingActor(actor.accountId, actor.revision)) } }
        },
    )
    val photoState by photos.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.sent) { if (state.sent) photos.confirmedFeedbackReceipt() }
    if (!state.sent) FeedbackPhotoPanel(photoState, photos, !state.writing && !state.uncertain)
    SupportForm(
        state, actor, model, label, 5_000,
        canSubmit = state.uncertain || photoState.readyIds() != null,
        submit = {
            val images = if (state.uncertain) emptyList() else photos.canSubmit()
            if (images != null) model.submitFeedback(actor, state.revision, images)
        },
    )
}

@Composable
private fun ReportForm(target: CommunityReportTarget, state: SupportState, actor: MessageActor, model: CommunitySupportModel) {
    if (target.type == CommunityReportTargetType.COMMENT) {
        MessageStatus(stringResource(R.string.support_quick_report))
        FooterButton(
            stringResource(R.string.support_submit_report), !state.writing && !state.sent,
            { model.submitReport(actor, state.revision, target) },
        )
        SupportStatus(state)
        return
    }
    SettingsGroup(stringResource(R.string.support_report_reason)) {
        RowsCard {
            CommunityReportReason.entries.filterNot { it == CommunityReportReason.UNKNOWN }.forEachIndexed { index, reason ->
                SettingsRow(
                    divided = index != 0, enabled = !state.writing && !state.uncertain && !state.sent,
                    onClick = { model.chooseReason(actor, reason) },
                ) {
                    RowText(stringResource(reason.label), stringResource(R.string.support_selected).takeIf { state.reason == reason })
                }
            }
        }
    }
    SupportForm(
        state, actor, model, stringResource(R.string.support_report_notes), 10_000,
        submit = { model.submitReport(actor, state.revision, target) },
        canSubmit = state.reason != null,
        required = false,
    )
}

@Composable
private fun CasesPane(state: SupportState, actor: MessageActor, model: CommunitySupportModel) {
    val report = state.report
    val decision = state.decision
    if (state.form != null) {
        val label = when (state.form) {
            CaseForm.SUPPLEMENT -> R.string.support_supplement
            CaseForm.STATEMENT -> R.string.support_statement
            CaseForm.APPEAL -> R.string.support_appeal
        }
        SupportForm(state, actor, model, stringResource(label), 10_000,
            submit = { model.submitMaterial(actor, state.revision) })
        return
    }
    if (report != null) {
        SupportDetailText(stringResource(report.status.label))
        SupportDetailText(report.description)
        report.decision?.let { SupportDetailText(it.reason) }
        report.appeal?.let { SupportDetailText(it.text) }
        report.messages.forEach { SupportDetailText(it.text) }
        PrivateEvidencePanel(
            report.id, report.evidence, report.canUploadPrivateEvidence(), !state.writing,
            upload = { model.uploadEvidence(actor, report.id, it) }, read = { model.readEvidence(actor, report.id, it) },
        )
        if (report.status == CommunityReportStatus.OPEN || report.status == CommunityReportStatus.REVIEWING) {
            FooterButton(stringResource(R.string.support_supplement), !state.writing,
                { model.showForm(actor, CaseForm.SUPPLEMENT) })
        }
        SupportStatus(state)
        return
    }
    if (decision != null) {
        SupportDetailText(decision.decision.reason)
        decision.appeal?.let { SupportDetailText(it.text) }
        decision.messages.forEach { SupportDetailText(it.text) }
        PrivateEvidencePanel(
            decision.caseId, decision.evidence, decision.canUploadPrivateEvidence(), !state.writing,
            upload = { model.uploadEvidence(actor, decision.caseId, it) }, read = { model.readEvidence(actor, decision.caseId, it) },
        )
        if (decision.decision.reversedAt == null && decision.appeal == null) {
            FooterButton(stringResource(R.string.support_appeal), !state.writing, { model.showForm(actor, CaseForm.APPEAL) })
        }
        if (decision.kind == CommunityReportKind.RIGHTS_NOTICE && decision.decision.reversedAt == null) {
            FooterButton(stringResource(R.string.support_statement), !state.writing,
                { model.showForm(actor, CaseForm.STATEMENT) })
        }
        SupportStatus(state)
        return
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        for (section in SupportSection.entries) {
            MessageTab(stringResource(section.label), state.section == section,
                { model.chooseSection(actor, section) }, Modifier.weight(1f))
        }
    }
    when (state.section) {
        SupportSection.REPORTS -> {
            if (state.reports?.isEmpty() == true) MessageStatus(stringResource(R.string.support_no_reports))
            RowsCard {
                state.reports.orEmpty().forEachIndexed { index, item ->
                    SettingsRow(divided = index != 0, enabled = !state.loading, onClick = { model.showReport(actor, item.id) }) {
                        RowText(stringResource(item.status.label), item.description.takeIf(String::isNotBlank))
                        RowChevron()
                    }
                }
            }
            if (state.nextReport != null) FooterButton(stringResource(R.string.messages_more), !state.loading, { model.load(actor, next = true) })
        }
        SupportSection.DECISIONS -> {
            if (state.decisions?.isEmpty() == true) MessageStatus(stringResource(R.string.support_no_decisions))
            RowsCard {
                state.decisions.orEmpty().forEachIndexed { index, item ->
                    SettingsRow(divided = index != 0, enabled = !state.loading, onClick = { model.showDecision(actor, item) }) {
                        RowText(item.decision.reason.ifBlank { stringResource(R.string.support_decisions) }, null)
                        RowChevron()
                    }
                }
            }
            if (state.nextDecision != null) FooterButton(stringResource(R.string.messages_more), !state.loading, { model.load(actor, next = true) })
        }
        SupportSection.NOTICES -> {
            if (state.notices?.isEmpty() == true) MessageStatus(stringResource(R.string.messages_empty))
            for (notice in state.notices.orEmpty()) {
                SupportDetailText(notice.text)
                if (notice.readAt == null) {
                    FooterButton(stringResource(R.string.messages_mark_read), !state.writing, { model.markNotice(actor, notice.id) })
                }
            }
        }
    }
    SupportStatus(state)
    if (state.failed && !state.writing) FooterButton(stringResource(R.string.retry), !state.loading, { model.load(actor) })
}

@Composable
private fun SupportForm(
    state: SupportState,
    actor: MessageActor,
    model: CommunitySupportModel,
    label: String,
    limit: Int,
    submit: () -> Unit,
    canSubmit: Boolean = true,
    required: Boolean = true,
) {
    if (!state.sent) {
        val revision = state.revision
        val field = remember(actor, revision) { TextFieldState(initialText = state.input) }
        LaunchedEffect(actor, revision, field) {
            snapshotFlow { field.text.toString() }.collect { model.edit(actor, revision, it, limit) }
        }
        PrivateCommunityTextField(
            field, label, limit, enabled = !state.writing && !state.uncertain,
            modifier = Modifier.fillMaxWidth().testTag("community-support-input"),
        )
        FooterButton(
            stringResource(if (state.uncertain) R.string.retry else R.string.support_submit),
            !state.writing && canSubmit && (!required || field.text.isNotBlank() || state.uncertain),
            {
                model.edit(actor, revision, field.text.toString(), limit)
                submit()
            },
        )
    }
    SupportStatus(state)
}

@Composable
internal fun PrivateCommunityTextField(
    field: TextFieldState,
    label: String,
    maximum: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    codePoints: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    singleLine: Boolean = false,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    BasicTextField(
        state = field,
        inputTransformation = InputTransformation {
            val text = asCharSequence().toString()
            if ((if (codePoints) text.codePointCount(0, text.length) else text.length) > maximum) revertAllChanges()
        },
        enabled = enabled,
        keyboardOptions = keyboardOptions,
        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
        textStyle = ArtVennDesign.type("input").copy(color = colors.getValue("text-primary")),
        cursorBrush = SolidColor(colors.getValue("seal-red")),
        modifier = modifier.heightIn(min = 48.dp).background(
            colors.getValue("background-muted"),
            RoundedCornerShape(ArtVennDesign.radii.getValue("lg")),
        ).padding(spacing.getValue(3)).semantics { contentDescription = label },
        decorator = { inner ->
            Box {
                if (field.text.isEmpty()) Text(label, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
                inner()
            }
        },
    )
}

@Composable
private fun SupportStatus(state: SupportState) {
    val message = when {
        state.writing -> R.string.support_submitting
        state.uncertain -> R.string.support_result_unknown
        state.loading -> R.string.loading
        state.sent -> R.string.support_submitted
        state.failed -> R.string.support_failed
        else -> null
    }
    if (message != null) MessageStatus(stringResource(message))
}

@Composable
private fun SupportDetailText(text: String) {
    if (text.isNotBlank()) Text(text, style = ArtVennDesign.type("body"), color = ArtVennDesign.colors.getValue("text-primary"))
}

private val SupportSection.label: Int get() = when (this) {
    SupportSection.REPORTS -> R.string.support_report_list
    SupportSection.DECISIONS -> R.string.support_decisions
    SupportSection.NOTICES -> R.string.support_notices
}

private val CommunityReportReason.label: Int get() = when (this) {
    CommunityReportReason.ILLEGAL_HARMFUL -> R.string.support_reason_harmful
    CommunityReportReason.SPAM_SCAM -> R.string.support_reason_spam
    CommunityReportReason.HARASSMENT -> R.string.support_reason_harassment
    CommunityReportReason.PRIVACY -> R.string.support_reason_privacy
    CommunityReportReason.IMPERSONATION -> R.string.support_reason_impersonation
    CommunityReportReason.COPYRIGHT -> R.string.support_reason_copyright
    CommunityReportReason.OTHER, CommunityReportReason.UNKNOWN -> R.string.support_reason_other
}

private val CommunityReportStatus.label: Int get() = when (this) {
    CommunityReportStatus.OPEN -> R.string.support_status_open
    CommunityReportStatus.REVIEWING -> R.string.support_status_reviewing
    CommunityReportStatus.RESOLVED -> R.string.support_status_resolved
    CommunityReportStatus.APPEALED -> R.string.support_status_appealed
    CommunityReportStatus.UNKNOWN -> R.string.support_status_unknown
}
