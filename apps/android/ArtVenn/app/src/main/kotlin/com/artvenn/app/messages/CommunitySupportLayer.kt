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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import com.artvenn.app.settings.SettingsConfirmDialog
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
    val rightsCase = state.report?.takeIf { state.form == CaseForm.RIGHTS_NOTICE }
    val reportTarget = layer.reportTarget ?: rightsCase?.target
    val reportComposition = reportTarget != null
    val evidenceCase = state.report?.takeIf { it.canUploadPrivateEvidence() }?.id
        ?: state.decision?.takeIf { it.canUploadPrivateEvidence() }?.caseId
    val evidenceOwner = when {
        !top -> null
        rightsCase != null -> "rights:" + rightsCase.id
        reportTarget != null && reportTarget.type != CommunityReportTargetType.COMMENT ->
            "new:" + reportTarget.type + ":" + reportTarget.id
        layer.destination == SupportDestination.CASES -> evidenceCase
        else -> null
    }
    val evidencePicker = rememberPrivateEvidencePicker(
        evidenceOwner?.let(identity::evidenceSelectionOwner),
        ready = actor != null && !state.loading && !state.writing && !state.uncertain,
    )
    val reportFields = remember(identity.accountId, identity.revision, state.revision, reportTarget) {
        ReportFields(state.input)
    }
    val contentScroll = key(identity.accountId, identity.revision) { rememberScrollState() }
    var reportDirty by remember(identity.accountId, identity.revision, state.revision) { mutableStateOf(false) }
    var confirmDiscard by remember(identity.accountId, identity.revision, state.revision) { mutableStateOf(false) }
    val leave = {
        if (!state.writing) {
            when {
                actor == null -> close()
                state.form != null && !state.uncertain -> model.cancelForm(actor)
                (state.report != null || state.decision != null) && !state.uncertain -> model.leaveDetail(actor)
                else -> close()
            }
        }
    }
    val back = {
        if (!state.writing && reportComposition && reportDirty) confirmDiscard = true else leave()
    }
    if (confirmDiscard) SettingsConfirmDialog(
        text = stringResource(R.string.settings_discard_changes),
        onDismiss = { confirmDiscard = false },
        onConfirm = {
            confirmDiscard = false
            leave()
        },
    )
    val nested = reportComposition || state.form != null || state.report != null || state.decision != null || state.writing
    BackHandler(enabled = top && nested, onBack = back)
    LaunchedEffect(top, actor, layer.destination, state.revision) {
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
            MessageHeader(stringResource(if (rightsCase == null) layer.destination.title else R.string.support_rights_title), back)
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
                            SupportDestination.REPORT -> ReportForm(
                                checkNotNull(reportTarget), state, actor, model, reportFields, evidencePicker,
                            ) { reportDirty = it }
                            SupportDestination.CASES -> if (rightsCase != null) {
                                ReportForm(rightsCase.target, state, actor, model, reportFields, evidencePicker, rightsOnly = true) {
                                    reportDirty = it
                                }
                            } else {
                                CasesPane(state, actor, model, evidencePicker)
                            }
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

private class ReportFields(description: String) {
    val description = TextFieldState(initialText = description)
    val name = TextFieldState()
    val contact = TextFieldState()
    val basis = TextFieldState()
    var rights by mutableStateOf(false)
}

@Composable
private fun ReportForm(
    target: CommunityReportTarget,
    state: SupportState,
    actor: MessageActor,
    model: CommunitySupportModel,
    fields: ReportFields,
    picker: PrivateEvidencePicker?,
    rightsOnly: Boolean = false,
    onDirty: (Boolean) -> Unit,
) {
    CommunityFormNote(stringResource(R.string.report_private_form_note))
    if (target.type == CommunityReportTargetType.COMMENT && !rightsOnly) {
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
    if (state.sent) {
        ReportReceipt(state)
        return
    }

    val revision = state.revision
    val description = fields.description
    val name = fields.name
    val contact = fields.contact
    val basis = fields.basis
    val rights = rightsOnly || fields.rights
    val selection = picker?.selection
    val attachment = selection?.draft
    val caseCreated = state.reportReceiptId != null
    val editable = !state.writing && !state.uncertain && !caseCreated
    val selecting = selection?.choosing == true || selection?.loading == true
    val dirty = !caseCreated && (description.text.isNotBlank() || state.reason != null ||
        name.text.isNotBlank() || contact.text.isNotBlank() || basis.text.isNotBlank() || attachment != null)
    LaunchedEffect(dirty) { onDirty(dirty) }

    if (!rightsOnly) {
        CommunityFormSelect(
            label = stringResource(R.string.support_report_reason),
            placeholder = stringResource(R.string.report_choose_reason), current = state.reason,
            options = CommunityReportReason.entries.filterNot { it == CommunityReportReason.UNKNOWN }
                .map { it to stringResource(it.label) },
            enabled = editable,
            onSelect = {
                fields.rights = false
                model.chooseReason(actor, it)
            },
        )
        if (state.reason == CommunityReportReason.COPYRIGHT) {
            val label = stringResource(R.string.support_rights_checkbox)
            Row(
                Modifier.fillMaxWidth().toggleable(fields.rights, enabled = editable, role = Role.Checkbox) { fields.rights = it }
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
            ) {
                Checkbox(checked = fields.rights, enabled = editable, onCheckedChange = null)
                SupportDetailText(label)
            }
        }
    }
    if (rights) {
        ReportTextField(name, R.string.support_rights_name, 200, editable, 1)
        ReportTextField(contact, R.string.support_rights_contact, 500, editable, 1)
        ReportTextField(basis, R.string.support_rights_basis, 10_000, editable, 3)
        CommunityFormNote(stringResource(R.string.support_rights_privacy))
    }
    ReportTextField(
        description, if (rights) R.string.support_rights_description else R.string.support_report_notes,
        10_000, editable, 4,
    )
    CommunityFormNote(stringResource(R.string.support_evidence_optional))
    CommunityFormNote(stringResource(R.string.support_evidence_formats))
    if (attachment != null) {
        CommunityFormNote(attachment.fileName)
        CommunityFormButton(
            stringResource(R.string.support_evidence_remove), !selecting && !state.writing && !state.uncertain,
            { selection.clearDraft() },
        )
    }
    if (selection?.failed == true) MessageStatus(stringResource(R.string.evidence_select_failed))
    if (selection?.loading == true) MessageStatus(stringResource(R.string.loading))
    CommunityFormButton(
        stringResource(R.string.evidence_choose),
        picker != null && attachment == null && !selecting && !state.writing && !state.uncertain,
        { picker?.launch?.invoke() },
    )
    val validClaim = name.text.isNotBlank() && contact.text.isNotBlank() && basis.text.isNotBlank() && description.text.isNotBlank()
    val canSubmit = when {
        state.writing || selecting -> false
        caseCreated -> attachment != null
        state.uncertain -> true
        rights -> validClaim
        else -> state.reason != null
    }
    val submitLabel = when {
        state.writing -> R.string.support_submitting
        caseCreated -> R.string.support_evidence_retry
        state.uncertain -> R.string.retry
        rights -> R.string.support_rights_submit
        else -> R.string.support_submit_report
    }
    CommunityFormButton(stringResource(submitLabel), canSubmit, {
        model.edit(actor, revision, description.text.toString(), 10_000)
        val claim = if (rights) ReportClaim(name.text.toString(), contact.text.toString(), basis.text.toString()) else null
        model.submitReport(actor, revision, target, claim, attachment)
    }, Modifier.fillMaxWidth())
    ReportReceipt(state)
}

@Composable
private fun ReportTextField(field: TextFieldState, label: Int, limit: Int, enabled: Boolean, lines: Int) {
    val name = stringResource(label)
    SupportDetailText(name)
    PrivateCommunityTextField(
        field, name, limit, enabled, Modifier.fillMaxWidth(), singleLine = lines == 1, webOutline = true, lines = lines,
    )
}

@Composable
private fun ReportReceipt(state: SupportState) {
    val caseId = state.reportReceiptId
    if (caseId != null) {
        MessageStatus(stringResource(R.string.support_report_receipt, caseId))
        if (state.failed && !state.sent) MessageStatus(stringResource(R.string.support_evidence_retry_after_receipt))
    } else {
        SupportStatus(state)
    }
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
                CommunityCaseCard(stringResource(R.string.case_report_title,
                    stringResource(report.target.type.label), stringResource(report.status.label))) {
                    CaseFacts(report.id, report.createdAt)
                    val reason = report.reason
                    SupportDetailText(if (reason == null) stringResource(R.string.support_case_no_reason)
                        else stringResource(R.string.support_case_reason, stringResource(reason.label)))
                    SupportDetailText(report.description)
                    report.decision?.let { result ->
                        SupportDetailText(stringResource(R.string.case_result, stringResource(result.action.label), result.reason))
                        if (result.reversedAt != null) {
                            val review = result.reviewReason?.takeIf(String::isNotBlank) ?: stringResource(R.string.case_revoked)
                            SupportDetailText(stringResource(R.string.case_corrected, review))
                        }
                    }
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
                            SupportDetailText(caseMessageText(message.kind, message.text))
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
                        if (report.kind != CommunityReportKind.RIGHTS_NOTICE) {
                            CommunityFormButton(
                                stringResource(R.string.support_rights_submit), enabled,
                                { model.showForm(actor, CaseForm.RIGHTS_NOTICE) }, Modifier.fillMaxWidth(),
                            )
                        }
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
                DecisionCard(decision) {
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
                            SupportDetailText(caseMessageText(message.kind, message.text))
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
                    SupportDetailText(caseMessageText(notice.kind, notice.text))
                    CaseFacts(notice.caseId, notice.createdAt)
                    if (notice.readAt == null) {
                        CommunityFormButton(stringResource(R.string.messages_mark_read), enabled,
                            { model.markNotice(actor, notice.id) })
                    }
                }
            }
        }
    }
    if (state.form == null) ReportReceipt(state)
}

@Composable
private fun CaseMaterialForm(state: SupportState, actor: MessageActor, model: CommunitySupportModel) {
    val label = when (state.form) {
        CaseForm.SUPPLEMENT -> R.string.support_supplement
        CaseForm.STATEMENT -> R.string.support_statement
        CaseForm.APPEAL -> R.string.support_appeal
        CaseForm.RIGHTS_NOTICE, null -> return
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
internal fun SupportDetailText(text: String) {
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
    CommunityReportStatus.OPEN -> R.string.case_open
    CommunityReportStatus.REVIEWING -> R.string.case_reviewing
    CommunityReportStatus.RESOLVED -> R.string.case_resolved
    CommunityReportStatus.APPEALED -> R.string.support_status_appealed
    CommunityReportStatus.UNKNOWN -> R.string.support_status_unknown
}
