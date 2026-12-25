package com.artvenn.app.messages

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.model.CommunityReport
import com.artvenn.model.CommunityReportAppealRequest
import com.artvenn.model.CommunityReportEvidence
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.model.CommunityReportKind
import com.artvenn.app.evidence.canUploadPrivateEvidence
import com.artvenn.network.PrivateReportEvidenceContent
import com.artvenn.model.CommunityReportMaterialRequest
import com.artvenn.model.CommunityReportPage
import com.artvenn.model.CommunityReportReason
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.CommunityReportingDecision
import com.artvenn.model.CommunityReportingDecisionPage
import com.artvenn.model.CommunityReportingInboxItem
import com.artvenn.model.CreateCommunityReportRequest
import com.artvenn.model.RequestIdentity
import com.artvenn.model.SubmitFeedbackRequest
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal val LocalSupportSources = staticCompositionLocalOf<Lazy<SupportSources>?> { null }

internal interface SupportSources : AccountDeletionSources {

    suspend fun reports(actor: MessageActor, page: Long): CommunityReportPage
    suspend fun decisions(actor: MessageActor, page: Long): CommunityReportingDecisionPage
    suspend fun notices(actor: MessageActor): List<CommunityReportingInboxItem>
    suspend fun report(actor: MessageActor, id: String): CommunityReport
    suspend fun markNotice(actor: MessageActor, id: String)
    suspend fun feedback(actor: MessageActor, command: SubmitFeedbackRequest)
    suspend fun uploadEvidence(actor: MessageActor, caseId: String, request: CommunityReportEvidenceUploadRequest): CommunityReportEvidence
    suspend fun readEvidence(actor: MessageActor, caseId: String, evidence: CommunityReportEvidence): PrivateReportEvidenceContent
    suspend fun createReport(actor: MessageActor, command: CreateCommunityReportRequest): CommunityReport
    suspend fun supplement(actor: MessageActor, id: String, command: CommunityReportMaterialRequest): CommunityReport
    suspend fun statement(actor: MessageActor, id: String, command: CommunityReportMaterialRequest): CommunityReportingDecision
    suspend fun appeal(actor: MessageActor, id: String, command: CommunityReportAppealRequest): CommunityReportingDecision
}

internal enum class SupportSection { REPORTS, DECISIONS, NOTICES }
internal enum class CaseForm { SUPPLEMENT, STATEMENT, APPEAL, RIGHTS_NOTICE }

internal class ReportClaim(
    val name: String,
    val contact: String,
    val basis: String,
)

internal data class SupportState(
    val actor: MessageActor? = null,
    val section: SupportSection = SupportSection.REPORTS,
    val reports: List<CommunityReport>? = null,
    val decisions: List<CommunityReportingDecision>? = null,
    val notices: List<CommunityReportingInboxItem>? = null,
    val nextReport: Long? = null,
    val nextDecision: Long? = null,
    val report: CommunityReport? = null,
    val decision: CommunityReportingDecision? = null,
    val reason: CommunityReportReason? = null,
    val reportReceiptId: String? = null,
    val form: CaseForm? = null,
    val input: String = "",
    val revision: Long = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val writing: Boolean = false,
    val uncertain: Boolean = false,
    val sent: Boolean = false,
) {
    override fun toString(): String = "SupportState"
}

private sealed interface PendingSupport {
    data class Feedback(val request: SubmitFeedbackRequest) : PendingSupport
    data class Report(
        val request: CreateCommunityReportRequest,
        val attachment: CommunityReportEvidenceUploadRequest?,
    ) : PendingSupport
    data class Material(val id: String, val form: CaseForm, val request: CommunityReportMaterialRequest) : PendingSupport
    data class Appeal(val id: String, val request: CommunityReportAppealRequest) : PendingSupport
}

internal class CommunitySupportModel(private val source: SupportSources) : ViewModel() {
    private val mutable = MutableStateFlow(SupportState(actor = source.identity.value.messageActor()))
    val state = mutable.asStateFlow()
    val identity get() = source.identity

    private var lastAccount = source.identity.value.accountId
    private var lastRevision = source.identity.value.revision
    private var readJob: Job? = null
    private var writeJob: Job? = null
    private var generation = 0L
    private var pending: PendingSupport? = null

    init {
        viewModelScope.launch {
            source.identity.collect { identity ->
                val accountChanged = identity.accountId != lastAccount || identity.revision != lastRevision
                lastAccount = identity.accountId
                lastRevision = identity.revision
                val actor = identity.messageActor()
                if (accountChanged) {
                    stopReads()
                    writeJob?.cancel()
                    pending = null
                    mutable.value = SupportState(actor = actor)
                } else if (mutable.value.actor != actor) {
                    stopReads()
                    mutable.value = mutable.value.copy(actor = actor, loading = false)
                }
            }
        }
    }

    fun chooseSection(actor: MessageActor, section: SupportSection) {
        val current = mutable.value
        if (!owns(actor) || current.writing || current.uncertain || current.section == section) return
        stopReads()
        mutable.value = current.copy(section = section, loading = false, failed = false)
        load(actor)
    }

    fun load(actor: MessageActor, next: Boolean = false) {
        val current = mutable.value
        if (!owns(actor) || current.loading || current.report != null || current.decision != null) return
        val page = if (!next) 1L else when (current.section) {
            SupportSection.REPORTS -> current.nextReport
            SupportSection.DECISIONS -> current.nextDecision
            SupportSection.NOTICES -> null
        } ?: return
        read(actor) {
            when (current.section) {
                SupportSection.REPORTS -> {
                    val response = source.reports(actor, page)
                    mutable.value.copy(
                        reports = (current.reports.orEmpty().takeIf { next }.orEmpty() + response.items).distinctBy(CommunityReport::id),
                        nextReport = (page + 1).takeIf { response.items.isNotEmpty() && page < 100_000 && page * response.pageSize < response.total },
                    )
                }
                SupportSection.DECISIONS -> {
                    val response = source.decisions(actor, page)
                    mutable.value.copy(
                        decisions = (current.decisions.orEmpty().takeIf { next }.orEmpty() + response.items).distinctBy { it.decision.id },
                        nextDecision = (page + 1).takeIf { response.items.isNotEmpty() && page < 100_000 && page * response.pageSize < response.total },
                    )
                }
                SupportSection.NOTICES -> {
                    val notices = source.notices(actor)
                    mutable.value.copy(notices = notices)
                }
            }
        }
    }

    fun showReport(actor: MessageActor, id: String) {
        if (!owns(actor) || mutable.value.loading || mutable.value.writing ||
            mutable.value.reports.orEmpty().none { it.id == id }
        ) return
        read(actor) {
            val result = source.report(actor, id)
            mutable.value.copy(report = result, sent = false)
        }
    }

    fun showDecision(actor: MessageActor, decision: CommunityReportingDecision) {
        val current = mutable.value
        if (!owns(actor) || current.writing || current.decisions.orEmpty().none { it.decision.id == decision.decision.id }) return
        stopReads()
        mutable.value = current.copy(decision = decision, loading = false, failed = false, sent = false)
    }

    suspend fun uploadEvidence(actor: MessageActor, caseId: String, request: CommunityReportEvidenceUploadRequest) {
        val shown = evidenceCase(actor, caseId)
        val allowUpload = shown.report?.canUploadPrivateEvidence() ?: (shown.decision?.canUploadPrivateEvidence() == true)
        check(allowUpload)
        val accepted = source.uploadEvidence(actor, caseId, request)
        val current = evidenceCase(actor, caseId)
        val report = current.report?.let { it.copy(evidence = (it.evidence + accepted).distinctBy(CommunityReportEvidence::id)) }
        val decision = current.decision?.let { it.copy(evidence = (it.evidence + accepted).distinctBy(CommunityReportEvidence::id)) }
        mutable.value = when {
            report != null -> current.copy(report = report, reports = current.reports?.map { if (it.id == caseId) report else it })
            decision != null -> current.replaceDecision(decision)
            else -> current
        }
    }

    suspend fun readEvidence(actor: MessageActor, caseId: String, item: CommunityReportEvidence): PrivateReportEvidenceContent {
        val shown = evidenceCase(actor, caseId)
        require(item in (shown.report?.evidence ?: shown.decision?.evidence.orEmpty()))
        val content = source.readEvidence(actor, caseId, item)
        try {
            evidenceCase(actor, caseId)
            return content
        } catch (cancelled: CancellationException) {
            content.close()
            throw cancelled
        }
    }

    private fun evidenceCase(actor: MessageActor, caseId: String): SupportState {
        val shown = mutable.value
        if (!owns(actor) || (shown.report?.id ?: shown.decision?.caseId) != caseId) {
            throw CancellationException("Reporting case changed")
        }
        return shown
    }

    fun markNotice(actor: MessageActor, id: String) {
        if (!owns(actor) || mutable.value.notices.orEmpty().none { it.id == id && it.readAt == null }) return
        write(actor) {
            source.markNotice(actor, id)
            val rows = source.notices(actor)
            mutable.value.copy(notices = rows)
        }
    }

    fun leaveDetail(actor: MessageActor) {
        val current = mutable.value
        if (!owns(actor) || current.writing || current.uncertain) return
        stopReads()
        pending = null
        mutable.value = current.copy(
            report = null, decision = null, form = null, input = "", revision = current.revision + 1,
            failed = false, sent = false, loading = false, reportReceiptId = null,
        )
    }

    fun chooseReason(actor: MessageActor, reason: CommunityReportReason) {
        val current = mutable.value
        if (owns(actor) && !current.writing && !current.uncertain && !current.sent && reason != CommunityReportReason.UNKNOWN) {
            mutable.value = current.copy(reason = reason, failed = false)
        }
    }

    fun showForm(actor: MessageActor, form: CaseForm) {
        val current = mutable.value
        if (!owns(actor) || current.writing || current.uncertain) return
        when (form) {
            CaseForm.SUPPLEMENT -> if (current.report == null) return
            CaseForm.RIGHTS_NOTICE -> {
                val report = current.report ?: return
                if (report.kind == CommunityReportKind.RIGHTS_NOTICE) return
            }
            CaseForm.STATEMENT, CaseForm.APPEAL -> if (current.decision == null) return
        }
        pending = null
        mutable.value = current.copy(
            form = form, input = "", sent = false, failed = false, reportReceiptId = null,
            revision = current.revision + 1,
        )
    }

    fun cancelForm(actor: MessageActor) {
        val current = mutable.value
        if (!owns(actor) || current.writing || current.uncertain) return
        pending = null
        mutable.value = current.copy(
            form = null, input = "", revision = current.revision + 1, failed = false, reportReceiptId = null, sent = false,
        )
    }

    fun edit(actor: MessageActor, revision: Long, text: String, limit: Int) {
        val current = mutable.value
        if (owns(actor) && current.revision == revision && !current.writing && !current.uncertain && !current.sent &&
            text.length <= limit
        ) mutable.value = current.copy(input = text, failed = false)
    }

    fun submitFeedback(actor: MessageActor, revision: Long, imageIds: List<String> = emptyList()) = submit(actor, revision) {
        PendingSupport.Feedback(SubmitFeedbackRequest(RequestIdentity.next(), it.input.trim(), imageIds.takeIf(List<String>::isNotEmpty)))
    }

    fun submitReport(
        actor: MessageActor,
        revision: Long,
        target: CommunityReportTarget,
        claim: ReportClaim? = null,
        attachment: CommunityReportEvidenceUploadRequest? = null,
    ) = submit(actor, revision, attachment) {
        val id = RequestIdentity.next()
        val request = when {
            it.form == CaseForm.RIGHTS_NOTICE -> {
                val sourceCase = requireNotNull(it.report)
                val details = requireNotNull(claim)
                require(sourceCase.target == target)
                CreateCommunityReportRequest.rightsNotice(
                    target, it.input, details.name, details.contact, details.basis, id, sourceCase.id,
                )
            }
            claim != null -> {
                require(it.reason == CommunityReportReason.COPYRIGHT && target.type != CommunityReportTargetType.COMMENT)
                CreateCommunityReportRequest.rightsNotice(target, it.input, claim.name, claim.contact, claim.basis, id)
            }
            target.type == CommunityReportTargetType.COMMENT -> CreateCommunityReportRequest.quickComment(target.id, id)
            else -> CreateCommunityReportRequest.standard(
                target, checkNotNull(it.reason), id, it.input.trim().takeIf(String::isNotEmpty),
            )
        }
        PendingSupport.Report(request, attachment)
    }

    fun submitMaterial(actor: MessageActor, revision: Long) = submit(actor, revision) { current ->
        val requestId = RequestIdentity.next()
        when (val form = requireNotNull(current.form)) {
            CaseForm.SUPPLEMENT -> PendingSupport.Material(
                checkNotNull(current.report).id, form, CommunityReportMaterialRequest.create(current.input, requestId),
            )
            CaseForm.STATEMENT -> PendingSupport.Material(
                checkNotNull(current.decision).caseId, form, CommunityReportMaterialRequest.create(current.input, requestId),
            )
            CaseForm.APPEAL -> PendingSupport.Appeal(
                checkNotNull(current.decision).decision.id, CommunityReportAppealRequest(current.input.trim(), requestId),
            )
            CaseForm.RIGHTS_NOTICE -> error("Rights complaints use the report form")
        }
    }

    private fun submit(
        actor: MessageActor,
        revision: Long,
        attachment: CommunityReportEvidenceUploadRequest? = null,
        command: (SupportState) -> PendingSupport,
    ) {
        val current = mutable.value
        if (!owns(actor) || current.revision != revision || current.writing || current.sent) return
        val next = pending ?: runCatching { command(current) }.getOrElse {
            mutable.value = current.copy(failed = true)
            return
        }
        pending = next
        write(actor, ownsCommand = true) {
            val updated = when (next) {
                is PendingSupport.Feedback -> {
                    source.feedback(actor, next.request)
                    mutable.value
                }
                is PendingSupport.Report -> {
                    val evidence = if (current.reportReceiptId == null) next.attachment else attachment
                    val caseId = mutable.value.reportReceiptId ?: run {
                        val receipt = source.createReport(actor, next.request)
                        if (!sameOwner(actor)) return@write mutable.value
                        val currentState = mutable.value
                        val reports = currentState.reports?.let { rows ->
                            if (rows.any { it.id == receipt.id }) rows.map { if (it.id == receipt.id) receipt else it }
                            else listOf(receipt) + rows
                        }
                        mutable.value = currentState.copy(
                            reportReceiptId = receipt.id, uncertain = false,
                            report = currentState.report?.let { if (it.id == receipt.id) receipt else it },
                            reports = reports,
                        )
                        receipt.id
                    }
                    if (!sameOwner(actor)) return@write mutable.value
                    if (evidence != null) source.uploadEvidence(actor, caseId, evidence)
                    mutable.value
                }
                is PendingSupport.Material -> {
                    if (next.form == CaseForm.SUPPLEMENT) {
                        val updated = source.supplement(actor, next.id, next.request)
                        mutable.value.copy(
                            report = updated,
                            reports = mutable.value.reports?.map { if (it.id == updated.id) updated else it },
                        )
                    } else {
                        val updated = source.statement(actor, next.id, next.request)
                        mutable.value.replaceDecision(updated)
                    }
                }
                is PendingSupport.Appeal -> {
                    val updated = source.appeal(actor, next.id, next.request)
                    mutable.value.replaceDecision(updated)
                }
            }
            if (!sameOwner(actor)) return@write mutable.value
            pending = null
            val createdFromExistingCase = current.form == CaseForm.RIGHTS_NOTICE
            updated.copy(
                input = "", form = null, revision = revision + 1, uncertain = false, sent = true,
                report = if (createdFromExistingCase) null else updated.report,
                reports = if (createdFromExistingCase) null else updated.reports,
                nextReport = if (createdFromExistingCase) null else updated.nextReport,
            )
        }
    }

    private fun read(actor: MessageActor, body: suspend () -> SupportState) {
        val ticket = generation
        mutable.value = mutable.value.copy(loading = true, failed = false)
        readJob = viewModelScope.launch {
            try {
                val snapshot = body()
                if (generation == ticket && owns(actor)) mutable.value = snapshot.copy(loading = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == ticket && owns(actor)) mutable.value = mutable.value.copy(loading = false, failed = true)
            }
        }
    }

    private fun write(actor: MessageActor, ownsCommand: Boolean = false, body: suspend () -> SupportState) {
        val current = mutable.value
        if (!owns(actor) || current.writing || (!ownsCommand && current.uncertain)) return
        stopReads()
        mutable.value = current.copy(writing = true, failed = false, loading = false)
        writeJob = viewModelScope.launch {
            try {
                val result = body()
                if (sameOwner(actor)) mutable.value = result.copy(writing = false)
            } catch (cancelled: CancellationException) {
                if (sameOwner(actor)) {
                    val reportCreated = pending is PendingSupport.Report && mutable.value.reportReceiptId != null
                    mutable.value = mutable.value.copy(writing = false, uncertain = ownsCommand && !reportCreated)
                }
                throw cancelled
            } catch (error: Exception) {
                if (sameOwner(actor)) {
                    val definite = (error as? PublicApiFailure)?.status in setOf(400, 401, 403, 404, 409, 422, 429)
                    val reportCreated = pending is PendingSupport.Report && mutable.value.reportReceiptId != null
                    if (definite && !reportCreated) pending = null
                    mutable.value = mutable.value.copy(
                        writing = false, uncertain = ownsCommand && !definite && !reportCreated, failed = true,
                    )
                }
            }
        }
    }

    private fun owns(actor: MessageActor) = mutable.value.actor == actor && identity.value.messageActor() == actor

    private fun sameOwner(actor: MessageActor) =
        identity.value.let { it.accountId == actor.accountId && it.revision == actor.revision }

    private fun stopReads() {
        generation++
        readJob?.cancel()
        readJob = null
    }
}

private fun SupportState.replaceDecision(updated: CommunityReportingDecision) = copy(
    decision = updated,
    decisions = decisions?.map { if (it.decision.id == updated.decision.id) updated else it },
)
