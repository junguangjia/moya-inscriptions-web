package com.artvenn.app.appeal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.R
import com.artvenn.app.evidence.canUploadPrivateEvidence
import com.artvenn.model.AppealSessionGrant
import com.artvenn.model.AuthCapabilities
import com.artvenn.model.AuthChallengeAccepted
import com.artvenn.model.AuthPasswordLoginRequest
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.model.CommunityReportAppealRequest
import com.artvenn.model.CommunityReportEvidence
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.network.PrivateReportEvidenceContent
import com.artvenn.model.CommunityReportKind
import com.artvenn.model.CommunityReportMaterialRequest
import com.artvenn.model.CommunityReportingDecision
import com.artvenn.model.PasswordIdentifier
import com.artvenn.model.RequestIdentity
import com.artvenn.network.PublicApiFailure
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class AppealAuthMethod { PASSWORD, CODE }
internal enum class AppealForm { APPEAL, STATEMENT }

internal data class RestrictedAppealState(
    val capabilities: AuthCapabilities? = null,
    val method: AppealAuthMethod = AppealAuthMethod.PASSWORD,
    val channel: PasswordIdentifier? = null,
    val masked: String? = null,
    val resendAt: Instant? = null,
    val name: String? = null,
    val expiresAt: Instant? = null,
    val sessionAccountId: String? = null,
    val sessionRevision: Long = 0,
    val decisions: List<CommunityReportingDecision>? = null,
    val next: Long? = null,
    val selected: CommunityReportingDecision? = null,
    val form: AppealForm? = null,
    val busy: Boolean = false,
    val uncertain: Boolean = false,
    val error: Int? = null,
    val closed: Boolean = false,
) {
    override fun toString() = "RestrictedAppealState"
}

private sealed interface AppealCommand {
    suspend fun send(
        source: RestrictedAppealSources,
        grant: AppealSessionGrant,
        decision: CommunityReportingDecision,
    ): CommunityReportingDecision

    class Submit(private val request: CommunityReportAppealRequest) : AppealCommand {
        override suspend fun send(source: RestrictedAppealSources, grant: AppealSessionGrant, decision: CommunityReportingDecision) =
            source.appeal(grant, decision, request)
    }

    class Statement(private val request: CommunityReportMaterialRequest) : AppealCommand {
        override suspend fun send(source: RestrictedAppealSources, grant: AppealSessionGrant, decision: CommunityReportingDecision) =
            source.statement(grant, decision, request)
    }
}

/** The grant and its private decisions never enter the ordinary session, route state, or disk. */
internal class RestrictedAppealModel(private val source: RestrictedAppealSources) : ViewModel() {
    private val mutable = MutableStateFlow(RestrictedAppealState())
    val state = mutable.asStateFlow()
    private var grant: AppealSessionGrant? = null
    private var sessionRevision = 0L
    private var challenge: AuthChallengeAccepted? = null
    private var pendingPassword: AuthPasswordLoginRequest? = null
    private var pendingVerify: AuthVerifyRequest? = null
    private var pendingChallenge: ChallengeAttempt? = null
    private var pendingCase: AppealCommand? = null

    private class ChallengeAttempt(val channel: PasswordIdentifier, val identifier: String, val key: String)

    fun begin() {
        if (mutable.value.closed) mutable.value = RestrictedAppealState()
        if (mutable.value.capabilities != null || grant != null) return
        run {
            val capabilities = source.capabilities()
            val method = AppealAuthMethod.PASSWORD.takeIf { channels(capabilities, it).isNotEmpty() } ?: AppealAuthMethod.CODE
            mutable.value = mutable.value.copy(capabilities = capabilities, method = method, channel = channels(capabilities, method).firstOrNull())
        }
    }

    fun select(method: AppealAuthMethod, channel: PasswordIdentifier? = null) {
        val current = mutable.value
        val options = channels(current.capabilities, method)
        val selected = (channel ?: options.firstOrNull())?.takeIf { it in options } ?: return
        if (current.busy || grant != null || (current.method == method && current.channel == selected)) return
        clearAuth()
        mutable.value = current.copy(method = method, channel = selected, masked = null, resendAt = null, error = null)
    }

    fun password(identifier: String, password: String) {
        val selection = mutable.value
        val channel = selection.channel ?: return
        if (grant != null || selection.method != AppealAuthMethod.PASSWORD || identifier.isBlank() || password.isEmpty()) return
        run {
            val name = identifier.trim()
            val request = pendingPassword?.takeIf { it.channel == channel && it.identifier == name && it.passwordText == password }
                ?: AuthPasswordLoginRequest(channel, name, password, RequestIdentity.next()).also { pendingPassword = it }
            accept(source.password(request))
        }
    }

    fun sendCode(identifier: String) {
        val selection = mutable.value
        val name = identifier.trim()
        val channel = selection.channel ?: return
        if (grant != null || selection.method != AppealAuthMethod.CODE || name.isEmpty() ||
            selection.resendAt?.isAfter(Instant.now()) == true
        ) return
        run {
            if (pendingChallenge?.identifier != name || pendingChallenge?.channel != channel) {
                pendingChallenge = ChallengeAttempt(channel, name, RequestIdentity.next())
            }
            val accepted = source.challenge(channel, name, checkNotNull(pendingChallenge).key)
            val continuation = accepted.continuation ?: challenge?.takeIf { it.challengeId == accepted.challengeId }?.continuation
                ?: error("No continuation")
            challenge = accepted.copy(continuation = continuation)
            pendingChallenge = null
            pendingVerify = null
            val resendAt = accepted.resendAvailableAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
                ?: Instant.now().plusSeconds(60)
            mutable.value = mutable.value.copy(masked = accepted.maskedTarget, resendAt = resendAt)
        }
    }

    fun editCodeAccount() {
        val current = mutable.value
        if (current.busy || grant != null || current.method != AppealAuthMethod.CODE) return
        clearAuth()
        mutable.value = current.copy(masked = null, resendAt = null, error = null)
    }

    fun verify(code: String) {
        val accepted = challenge ?: return
        if (grant != null || mutable.value.method != AppealAuthMethod.CODE || code.length != 6 || code.any { it !in '0'..'9' }) return
        run {
            val request = pendingVerify?.takeIf { it.code == code }
                ?: AuthVerifyRequest(accepted.challengeId, code, checkNotNull(accepted.continuation), RequestIdentity.next())
                    .also { pendingVerify = it }
            accept(source.verify(request))
        }
    }

    private suspend fun accept(candidate: AppealSessionGrant) {
        // Retain the exact issued grant while the caller verifies its metadata as a restricted actor.
        require(Instant.parse(candidate.expiresAt).isAfter(Instant.now()))
        grant = candidate
        clearAuth()
        sessionRevision += 1
        mutable.value = mutable.value.copy(
            name = candidate.profile.displayName, expiresAt = Instant.parse(candidate.expiresAt), masked = null, resendAt = null,
            sessionAccountId = candidate.profile.id, sessionRevision = sessionRevision,
        )
        readCases(candidate, 1)
    }

    fun reload(more: Boolean = false) {
        val session = grant ?: return
        val page = if (more) mutable.value.next ?: return else 1L
        run { readCases(session, page) }
    }

    private suspend fun readCases(session: AppealSessionGrant, page: Long) {
        check(Instant.parse(session.expiresAt).isAfter(Instant.now()))
        source.checkSession(session)
        val response = source.decisions(session, page)
        val earlier = mutable.value.decisions.orEmpty().takeIf { page > 1 }.orEmpty()
        mutable.value = mutable.value.copy(
            decisions = (earlier + response.items).distinctBy { it.decision.id },
            next = (page + 1).takeIf { page < 100_000 && response.items.isNotEmpty() && page * response.pageSize < response.total },
        )
    }

    fun selectDecision(decision: CommunityReportingDecision) {
        val current = mutable.value
        if (current.busy || current.decisions?.none { it.decision.id == decision.decision.id } != false) return
        mutable.value = current.copy(selected = decision, error = null)
    }

    suspend fun uploadEvidence(caseId: String, request: CommunityReportEvidenceUploadRequest) {
        val session = grant ?: throw CancellationException("Appeal session ended")
        val selected = evidenceDecision(session, caseId)
        check(selected.canUploadPrivateEvidence())
        val accepted = evidenceCall(session) { source.uploadEvidence(session, caseId, request) }
        val current = evidenceDecision(session, caseId)
        val updated = current.copy(evidence = (current.evidence + accepted).distinctBy(CommunityReportEvidence::id))
        mutable.value = mutable.value.copy(
            selected = updated,
            decisions = mutable.value.decisions?.map { if (it.decision.id == updated.decision.id) updated else it },
        )
    }

    suspend fun readEvidence(caseId: String, item: CommunityReportEvidence): PrivateReportEvidenceContent {
        val session = grant ?: throw CancellationException("Appeal session ended")
        require(item in evidenceDecision(session, caseId).evidence)
        val content = evidenceCall(session) { source.readEvidence(session, caseId, item) }
        try {
            evidenceDecision(session, caseId)
            return content
        } catch (cancelled: CancellationException) {
            content.close()
            throw cancelled
        }
    }

    private fun evidenceDecision(session: AppealSessionGrant, caseId: String): CommunityReportingDecision {
        return mutable.value.selected?.takeIf {
            grant === session && Instant.parse(session.expiresAt).isAfter(Instant.now()) && it.caseId == caseId
        } ?: throw CancellationException("Appeal case changed")
    }

    private suspend fun <T> evidenceCall(session: AppealSessionGrant, request: suspend () -> T): T =
        try {
            request()
        } catch (failure: PublicApiFailure) {
            if (failure.status == 401 && grant === session) requireNewSignIn()
            throw failure
        }

    fun chooseForm(form: AppealForm) {
        val current = mutable.value
        val decision = current.selected ?: return
        if (current.busy || current.uncertain || decision.decision.reversedAt != null) return
        if (form == AppealForm.APPEAL && decision.appeal != null) return
        if (form == AppealForm.STATEMENT && decision.kind != CommunityReportKind.RIGHTS_NOTICE) return
        mutable.value = current.copy(form = form, error = null)
    }

    fun submit(text: String) {
        val session = grant ?: return
        val current = mutable.value
        val decision = current.selected ?: return
        val form = current.form ?: return
        if (text.isBlank() && pendingCase == null) return
        run {
            val command = pendingCase ?: when (form) {
                AppealForm.APPEAL -> AppealCommand.Submit(CommunityReportAppealRequest(text.trim(), RequestIdentity.next()))
                AppealForm.STATEMENT -> AppealCommand.Statement(CommunityReportMaterialRequest.create(text, RequestIdentity.next()))
            }.also { pendingCase = it }
            val updated = command.send(source, session, decision)
            pendingCase = null
            mutable.value = mutable.value.copy(
                form = null, selected = updated, uncertain = false,
                decisions = mutable.value.decisions?.map { if (it.decision.id == updated.decision.id) updated else it },
            )
        }
    }

    fun back() {
        val current = mutable.value
        if (current.busy || current.uncertain) return
        when {
            current.form != null -> mutable.value = current.copy(form = null, error = null)
            current.selected != null -> mutable.value = current.copy(selected = null, error = null)
            else -> stop()
        }
    }

    fun stop() {
        if (mutable.value.busy) return
        val session = grant
        if (session == null) {
            clearAndClose()
        } else {
            run {
                try {
                    source.stop(session)
                } catch (failure: PublicApiFailure) {
                    if (failure.status != 401) throw failure
                }
                clearAndClose()
            }
        }
    }

    fun expire() {
        if (grant?.let { Instant.parse(it.expiresAt).isAfter(Instant.now()) } == false) {
            if (!mutable.value.busy) requireNewSignIn()
        }
    }

    private fun requireNewSignIn() {
        grant = null
        pendingCase = null
        clearAuth()
        val old = mutable.value
        mutable.value = RestrictedAppealState(
            capabilities = old.capabilities, method = old.method, channel = old.channel,
            error = R.string.appeal_session_expired,
        )
    }

    private fun clearAndClose() {
        grant = null
        pendingCase = null
        clearAuth()
        mutable.value = RestrictedAppealState(closed = true)
    }

    private fun clearAuth() {
        challenge = null
        pendingChallenge = null
        pendingPassword = null
        pendingVerify = null
    }

    private fun run(operation: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val status = (failure as? PublicApiFailure)?.status
                if (grant != null && (status == 401 || grant?.let { !Instant.parse(it.expiresAt).isAfter(Instant.now()) } == true)) {
                    requireNewSignIn()
                } else {
                    val uncertain = pendingCase != null &&
                        (mutable.value.uncertain || status == null || status == 408 || status >= 500)
                    if (!uncertain) pendingCase = null
                    mutable.value = mutable.value.copy(uncertain = uncertain, error = when {
                        uncertain -> R.string.support_result_unknown
                        status == 429 -> R.string.deletion_limited
                        else -> R.string.appeal_retry
                    })
                }
            } finally {
                mutable.value = mutable.value.copy(busy = false)
                expire()
            }
        }
    }
}

internal fun channels(capabilities: AuthCapabilities?, method: AppealAuthMethod): List<PasswordIdentifier> =
    when (method) {
        AppealAuthMethod.PASSWORD -> capabilities?.password?.takeIf { it.available }?.identifiers
            .orEmpty().filterNot { it == PasswordIdentifier.UNKNOWN }.distinct()
        AppealAuthMethod.CODE -> buildList {
            if (capabilities?.email?.available == true) add(PasswordIdentifier.EMAIL)
            if (capabilities?.phone?.available == true) add(PasswordIdentifier.PHONE)
        }
    }
