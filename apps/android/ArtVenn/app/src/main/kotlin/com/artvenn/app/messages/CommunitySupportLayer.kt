package com.artvenn.app.messages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import com.artvenn.app.evidence.PrivateEvidencePicker
import com.artvenn.app.evidence.canUploadPrivateEvidence
import com.artvenn.app.evidence.evidenceSelectionOwner
import com.artvenn.app.evidence.rememberPrivateEvidencePicker
import com.artvenn.app.settings.SettingsAction
import com.artvenn.app.settings.SettingsHelp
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
    val evidenceCase = state.report?.takeIf { it.canUploadPrivateEvidence() }?.id
        ?: state.decision?.takeIf { it.canUploadPrivateEvidence() }?.caseId
    val evidencePicker = rememberPrivateEvidencePicker(
        evidenceCase?.takeIf { top && layer.destination == SupportDestination.CASES }?.let(identity::evidenceSelectionOwner),
        ready = actor != null && !state.loading && !state.writing && !state.uncertain,
    )
    val contentScroll = key(identity.accountId, identity.revision) { rememberScrollState() }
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
    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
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
                        Modifier.fillMaxSize().verticalScroll(contentScroll).padding(padding),
                        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
                    ) {
                        when (layer.destination) {
                            SupportDestination.FEEDBACK -> FeedbackForm(state, actor, model)
                            SupportDestination.REPORT -> ReportForm(checkNotNull(layer.reportTarget), state, actor, model)
                            SupportDestination.CASES -> CasesPane(state, actor, model, evidencePicker)
                            SupportDestination.DELETE_ACCOUNT, SupportDestination.OWN_COMMENTS -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedbackForm(state: SupportState, actor: MessageActor, model: CommunitySupportModel) {
    val source = LocalPublishingSources.current?.value?.takeIf { it.temporaryPhotos != null }
    val label = stringResource(R.string.feedback_form_content)
    val help = stringResource(R.string.feedback_form_help)
    if (source == null) {
        SupportForm(state, actor, model, label, 5_000,
            submit = { model.submitFeedback(actor, state.revision) }, feedbackHelp = help)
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
    SupportForm(
        state, actor, model, label, 5_000,
        canSubmit = state.uncertain || photoState.readyIds() != null,
        feedbackHelp = help,
        attachments = { FeedbackPhotoPanel(photoState, photos, !state.writing && !state.uncertain) },
        submit = {
            val images = if (state.uncertain) emptyList() else photos.canSubmit()
            if (images != null) model.submitFeedback(actor, state.revision, images)
        },
    )
}

@Composable
private fun ReportForm(target: CommunityReportTarget, state: SupportState, actor: MessageActor, model: CommunitySupportModel) {
    CommunityFormNote(stringResource(R.string.report_private_form_note))
    if (target.type == CommunityReportTargetType.COMMENT) {
        if (!state.sent) {
            SupportDetailText(stringResource(R.string.support_quick_report))
            CommunityFormButton(
                stringResource(if (state.uncertain) R.string.retry else R.string.support_submit_report),
                !state.writing,
                { model.submitReport(actor, state.revision, target) }, Modifier.fillMaxWidth(),
            )
        }
        SupportStatus(state)
        return
    }
    if (!state.sent) {
        CommunityFormSelect(
            label = stringResource(R.string.support_report_reason),
            placeholder = stringResource(R.string.report_choose_reason), current = state.reason,
            options = CommunityReportReason.entries.filterNot { it == CommunityReportReason.UNKNOWN }
                .map { it to stringResource(it.label) },
            enabled = !state.writing && !state.uncertain,
            onSelect = { model.chooseReason(actor, it) },
        )
    }
    SupportForm(
        state, actor, model, stringResource(R.string.support_report_notes), 10_000,
        submit = { model.submitReport(actor, state.revision, target) },
        canSubmit = state.reason != null,
        required = false,
        submitLabel = R.string.support_submit_report,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CasesPane(state: SupportState, actor: MessageActor, model: CommunitySupportModel, picker: PrivateEvidencePicker?) {
    val enabled = !state.writing && !state.uncertain && !state.loading
    val collapseCurrent = {
        if (state.report != null || state.decision != null) model.leaveDetail(actor)
    }
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
    ) {
        for (section in SupportSection.entries) {
            CommunityFormButton(
                stringResource(section.label), !state.writing && !state.uncertain,
                {
                    if (state.section != section) {
                        collapseCurrent()
                        model.chooseSection(actor, section)
                    }
                }, selected = state.section == section,
            )
        }
    }
    CommunityFormButton(
        stringResource(R.string.support_refresh_cases), enabled, {
            collapseCurrent()
            model.load(actor)
        }, Modifier.fillMaxWidth(),
    )
    when (state.section) {
        SupportSection.REPORTS -> {
            if (state.reports?.isEmpty() == true) CommunityFormNote(stringResource(R.string.support_no_reports))
            for (item in state.reports.orEmpty()) key(item.id) {
                val expanded = state.report?.takeIf { it.id == item.id }
                val report = expanded ?: item
                CommunityCaseCard(stringResource(R.string.support_report_case_title, stringResource(report.status.label))) {
                    CaseFacts(report.id, report.createdAt)
                    val reason = report.reason
                    SupportDetailText(if (reason == null) stringResource(R.string.support_case_no_reason)
                        else stringResource(R.string.support_case_reason, stringResource(reason.label)))
                    SupportDetailText(report.description)
                    report.decision?.let { SupportDetailText(it.reason) }
                    report.appeal?.let { SupportDetailText(it.text) }
                    CommunityFormButton(
                        stringResource(if (expanded != null) R.string.support_collapse_case else R.string.support_expand_case),
                        enabled, {
                            collapseCurrent()
                            if (expanded == null) model.showReport(actor, item.id)
                        },
                        Modifier.fillMaxWidth(),
                    )
                    if (expanded != null) {
                        report.messages.forEach { message ->
                            SupportDetailText(message.text)
                            messageTime(message.createdAt)?.let { CommunityFormNote(it) }
                        }
                        if (state.form == CaseForm.SUPPLEMENT) CaseMaterialForm(state, actor, model)
                        else if (report.status == CommunityReportStatus.OPEN || report.status == CommunityReportStatus.REVIEWING) {
                            CommunityFormButton(stringResource(R.string.support_supplement), enabled,
                                { model.showForm(actor, CaseForm.SUPPLEMENT) }, Modifier.fillMaxWidth())
                        }
                        PrivateEvidencePanel(
                            report.id, report.evidence, report.canUploadPrivateEvidence(), enabled, picker,
                            upload = { model.uploadEvidence(actor, report.id, it) }, read = { model.readEvidence(actor, report.id, it) },
                        )
                    }
                }
            }
            if (state.nextReport != null) CommunityFormButton(stringResource(R.string.messages_more), enabled && state.report == null,
                { model.load(actor, next = true) })
        }
        SupportSection.DECISIONS -> {
            if (state.decisions?.isEmpty() == true) CommunityFormNote(stringResource(R.string.support_no_decisions))
            for (item in state.decisions.orEmpty()) key(item.decision.id) {
                val expanded = state.decision?.takeIf { it.decision.id == item.decision.id }
                val decision = expanded ?: item
                CommunityCaseCard(stringResource(R.string.support_decisions)) {
                    CaseFacts(decision.caseId, decision.decision.createdAt)
                    SupportDetailText(decision.decision.reason)
                    decision.appeal?.let { SupportDetailText(it.text) }
                    CommunityFormButton(
                        stringResource(if (expanded != null) R.string.support_collapse_case else R.string.support_expand_decision),
                        enabled, {
                            collapseCurrent()
                            if (expanded == null) model.showDecision(actor, item)
                        },
                        Modifier.fillMaxWidth(),
                    )
                    if (expanded != null) {
                        decision.messages.forEach { message ->
                            SupportDetailText(message.text)
                            messageTime(message.createdAt)?.let { CommunityFormNote(it) }
                        }
                        if (state.form == CaseForm.APPEAL || state.form == CaseForm.STATEMENT) CaseMaterialForm(state, actor, model)
                        else {
                            if (decision.decision.reversedAt == null && decision.appeal == null) {
                                CommunityFormButton(stringResource(R.string.support_appeal), enabled,
                                    { model.showForm(actor, CaseForm.APPEAL) }, Modifier.fillMaxWidth())
                            }
                            if (decision.kind == CommunityReportKind.RIGHTS_NOTICE && decision.decision.reversedAt == null) {
                                CommunityFormButton(stringResource(R.string.support_statement), enabled,
                                    { model.showForm(actor, CaseForm.STATEMENT) }, Modifier.fillMaxWidth())
                            }
                        }
                        PrivateEvidencePanel(
                            decision.caseId, decision.evidence, decision.canUploadPrivateEvidence(), enabled, picker,
                            upload = { model.uploadEvidence(actor, decision.caseId, it) },
                            read = { model.readEvidence(actor, decision.caseId, it) },
                        )
                    }
                }
            }
            if (state.nextDecision != null) CommunityFormButton(stringResource(R.string.messages_more), enabled && state.decision == null,
                { model.load(actor, next = true) })
        }
        SupportSection.NOTICES -> {
            if (state.notices?.isEmpty() == true) CommunityFormNote(stringResource(R.string.messages_empty))
            for (notice in state.notices.orEmpty()) key(notice.id) {
                CommunityCaseCard {
                    SupportDetailText(notice.text)
                    CaseFacts(notice.caseId, notice.createdAt)
                    if (notice.readAt == null) {
                        CommunityFormButton(stringResource(R.string.messages_mark_read), enabled,
                            { model.markNotice(actor, notice.id) })
                    }
                }
            }
        }
    }
    if (state.form == null) SupportStatus(state)
}

@Composable
private fun CaseMaterialForm(state: SupportState, actor: MessageActor, model: CommunitySupportModel) {
    val label = when (state.form) {
        CaseForm.SUPPLEMENT -> R.string.support_supplement
        CaseForm.STATEMENT -> R.string.support_statement
        CaseForm.APPEAL -> R.string.support_appeal
        null -> return
    }
    SupportForm(state, actor, model, stringResource(label), 10_000,
        submitLabel = label, submit = { model.submitMaterial(actor, state.revision) })
}

@Composable
private fun CaseFacts(id: String, time: String) {
    CommunityFormNote(stringResource(R.string.support_case_number, id))
    messageTime(time)?.let { CommunityFormNote(it) }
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
    submitLabel: Int = R.string.support_submit,
    feedbackHelp: String? = null,
    attachments: (@Composable () -> Unit)? = null,
) {
    if (!state.sent) {
        val revision = state.revision
        val field = remember(actor, revision) { TextFieldState(initialText = state.input) }
        LaunchedEffect(actor, revision, field) {
            snapshotFlow { field.text.toString() }.collect { model.edit(actor, revision, it, limit) }
        }
        Text(label, Modifier.semantics { heading() }, style = ArtVennDesign.type("body")
            .copy(fontWeight = if (feedbackHelp != null) FontWeight.SemiBold else FontWeight.Normal),
            color = ArtVennDesign.colors.getValue("text-primary"))
        feedbackHelp?.let { SettingsHelp(it) }
        PrivateCommunityTextField(
            field, label, limit, enabled = !state.writing && !state.uncertain,
            modifier = Modifier.fillMaxWidth().testTag("community-support-input"),
            webOutline = true,
            lines = if (feedbackHelp != null) 8 else 4,
        )
        if (feedbackHelp != null) CommunityFormNote(stringResource(R.string.feedback_form_count, field.text.length))
        attachments?.invoke()
        val action = {
            model.edit(actor, revision, field.text.toString(), limit)
            submit()
        }
        val enabled = !state.writing && canSubmit && (!required || field.text.isNotBlank() || state.uncertain)
        val submitText = stringResource(when {
            state.writing -> R.string.support_submitting
            state.uncertain -> R.string.retry
            feedbackHelp != null -> R.string.feedback_form_submit
            else -> submitLabel
        })
        if (feedbackHelp != null) SettingsAction(submitText, enabled, action, primary = true)
        else CommunityFormButton(submitText, enabled, action, Modifier.fillMaxWidth())
    }
    if (feedbackHelp != null && state.sent) MessageStatus(stringResource(R.string.feedback_sent_thanks))
    else SupportStatus(state)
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
    webOutline: Boolean = false,
    lines: Int = 6,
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
        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(
            minHeightInLines = if (webOutline) lines else 1,
            maxHeightInLines = if (webOutline) (lines * 2).coerceAtLeast(8) else lines,
        ),
        textStyle = ArtVennDesign.type("input").copy(color = colors.getValue("text-primary")),
        cursorBrush = SolidColor(colors.getValue("seal-red")),
        modifier = modifier.heightIn(min = if (webOutline && lines == 8) 192.dp else 48.dp).background(
            colors.getValue(if (webOutline) "background-page" else "background-muted"),
            RoundedCornerShape(ArtVennDesign.radii.getValue(if (webOutline) "md" else "lg")),
        ).then(if (webOutline) Modifier.border(
            1.dp, colors.getValue("border-subtle"), RoundedCornerShape(ArtVennDesign.radii.getValue("md")),
        ) else Modifier).padding(spacing.getValue(if (webOutline) 4 else 3)).semantics { contentDescription = label },
        decorator = { inner ->
            Box {
                if (!webOutline && field.text.isEmpty()) Text(label, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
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
    SupportSection.NOTICES -> R.string.support_case_notices_tab
}

private val CommunityReportReason.label: Int get() = when (this) {
    CommunityReportReason.ILLEGAL_HARMFUL -> R.string.report_reason_harmful
    CommunityReportReason.SPAM_SCAM -> R.string.report_reason_spam
    CommunityReportReason.HARASSMENT -> R.string.report_reason_harassment
    CommunityReportReason.PRIVACY -> R.string.report_reason_privacy
    CommunityReportReason.IMPERSONATION -> R.string.report_reason_impersonation
    CommunityReportReason.COPYRIGHT -> R.string.report_reason_copyright
    CommunityReportReason.OTHER, CommunityReportReason.UNKNOWN -> R.string.support_reason_other
}

private val CommunityReportStatus.label: Int get() = when (this) {
    CommunityReportStatus.OPEN -> R.string.support_status_open
    CommunityReportStatus.REVIEWING -> R.string.support_status_reviewing
    CommunityReportStatus.RESOLVED -> R.string.support_status_resolved
    CommunityReportStatus.APPEALED -> R.string.support_status_appealed
    CommunityReportStatus.UNKNOWN -> R.string.support_status_unknown
}
