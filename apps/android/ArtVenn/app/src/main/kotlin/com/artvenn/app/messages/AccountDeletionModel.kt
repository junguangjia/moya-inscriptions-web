package com.artvenn.app.messages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.R
import com.artvenn.model.AuthAccountDeletionRequest
import com.artvenn.model.AuthAccountSecurity
import com.artvenn.model.AuthChallengeAccepted
import com.artvenn.model.AuthChallengePurpose
import com.artvenn.model.AuthChallengeRequest
import com.artvenn.model.AuthChannel
import com.artvenn.model.AuthFactorState
import com.artvenn.model.AuthProof
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.model.AuthVerifyResult
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityState
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal interface AccountDeletionSources {
    val identity: StateFlow<IdentityState>
    suspend fun deletionSecurity(actor: MessageActor): AuthAccountSecurity
    suspend fun deletionChallenge(actor: MessageActor, request: AuthChallengeRequest): AuthChallengeAccepted
    suspend fun deletionVerify(actor: MessageActor, request: AuthVerifyRequest): AuthVerifyResult
    suspend fun prepareDeletion(actor: MessageActor, request: AuthAccountDeletionRequest): DeletionAttempt
}

internal interface DeletionAttempt {
    suspend fun submit()
    fun release()
}

internal enum class DeletionStep { CONSEQUENCES, CHANNEL, CODE, FINAL }

internal data class DeletionState(
    val step: DeletionStep = DeletionStep.CONSEQUENCES,
    val channels: List<AuthChannel> = emptyList(),
    val channel: AuthChannel? = null,
    val masked: String? = null,
    val resendAt: Instant? = null,
    val inFlight: Boolean = false,
    val uncertain: Boolean = false,
    val notice: Int? = null,
) {
    override fun toString() = "DeletionState($step)"
}

/** Carries step proofs and the exact final request only for this screen and account. */
internal class AccountDeletionModel(private val source: AccountDeletionSources) : ViewModel() {
    private val mutable = MutableStateFlow(DeletionState())
    val state = mutable.asStateFlow()
    val identity get() = source.identity
    private var actor: MessageActor? = null
    private var challenge: AuthChallengeAccepted? = null
    private var challengeRequest: AuthChallengeRequest? = null
    private var verifyRequest: AuthVerifyRequest? = null
    private var proof: AuthProof? = null
    private var finalAttempt: DeletionAttempt? = null

    fun begin(owner: MessageActor) {
        if (actor != null && actor != owner) return
        actor = owner
        run(owner) {
            val account = source.deletionSecurity(owner)
            if (!current(owner)) return@run
            val channels = listOf(account.email, account.phone).filter { factor ->
                factor.state == AuthFactorState.VERIFIED && factor.usable && when (factor.channel) {
                    AuthChannel.EMAIL -> account.capabilities.email.available
                    AuthChannel.PHONE -> account.capabilities.phone.available
                    AuthChannel.UNKNOWN -> false
                }
            }.map { it.channel }.distinct()
            mutable.value = mutable.value.copy(step = DeletionStep.CHANNEL, channels = channels)
        }
    }

    fun sendCode(owner: MessageActor, channel: AuthChannel) {
        val shown = mutable.value
        if (channel !in shown.channels || shown.step !in listOf(DeletionStep.CHANNEL, DeletionStep.CODE)) return
        if (shown.step == DeletionStep.CODE && (channel != shown.channel || shown.resendAt?.isAfter(Instant.now()) == true)) return
        run(owner) {
            val request = challengeRequest?.takeIf { it.channel == channel }
                ?: AuthChallengeRequest(channel, AuthChallengePurpose.REAUTHENTICATE, newKey()).also { challengeRequest = it }
            val answer = source.deletionChallenge(owner, request)
            if (!current(owner)) return@run
            if (answer.continuation == null) {
                mutable.value = mutable.value.copy(notice = R.string.deletion_retry_step)
                return@run
            }
            challengeRequest = null
            verifyRequest = null
            challenge = answer
            val resendAt = answer.resendAvailableAt?.let { encoded ->
                runCatching { OffsetDateTime.parse(encoded).toInstant() }.getOrNull()
            } ?: Instant.now().plusSeconds(60)
            mutable.value = mutable.value.copy(
                step = DeletionStep.CODE, channel = channel, masked = answer.maskedTarget, resendAt = resendAt,
            )
        }
    }

    fun verify(owner: MessageActor, code: String) {
        if (mutable.value.step != DeletionStep.CODE || code.length != 6 || code.any { it !in '0'..'9' }) return
        val shown = challenge ?: return
        val continuation = shown.continuation ?: return
        run(owner) {
            val request = verifyRequest?.takeIf { it.code == code }
                ?: AuthVerifyRequest(shown.challengeId, code, continuation, newKey()).also { verifyRequest = it }
            val result = source.deletionVerify(owner, request) as? AuthVerifyResult.Reauthenticated
            if (!current(owner)) return@run
            if (result == null) {
                mutable.value = mutable.value.copy(notice = R.string.deletion_retry_step)
            } else {
                proof = result.reauthProof
                challenge = null
                verifyRequest = null
                mutable.value = mutable.value.copy(step = DeletionStep.FINAL, masked = null, resendAt = null)
            }
        }
    }

    fun delete(owner: MessageActor) {
        val verified = proof ?: return
        if (mutable.value.step != DeletionStep.FINAL) return
        run(owner, final = true) {
            val attempt = finalAttempt ?: source.prepareDeletion(
                owner, AuthAccountDeletionRequest(verified, newKey()),
            ).also { finalAttempt = it }
            attempt.submit()
            finalAttempt = null
            proof = null
        }
    }

    private fun current(owner: MessageActor) = actor == owner && identity.value.messageActor() == owner

    private fun run(owner: MessageActor, final: Boolean = false, task: suspend () -> Unit) {
        if (!current(owner) || mutable.value.inFlight) return
        mutable.value = mutable.value.copy(inFlight = true, notice = null)
        viewModelScope.launch {
            try {
                task()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (current(owner)) handleFailure(failure, final)
            } finally {
                mutable.value = mutable.value.copy(inFlight = false)
            }
        }
    }

    private fun handleFailure(failure: Exception, final: Boolean) {
        val refusal = failure as? PublicApiFailure
        val reason = refusal?.reason
        val status = refusal?.status
        when {
            final && reason == "AUTH_PROOF_REJECTED" -> {
                endAttempt()
                mutable.value = mutable.value.copy(
                    step = DeletionStep.CHANNEL, uncertain = false, notice = R.string.deletion_proof_rejected,
                )
            }
            final && finalAttempt != null && (mutable.value.uncertain || status == null || status == 408 || status >= 500) -> {
                mutable.value = mutable.value.copy(uncertain = true, notice = R.string.deletion_unknown)
            }
            final && status != 429 -> {
                endAttempt()
                mutable.value = mutable.value.copy(
                    step = DeletionStep.CHANNEL, uncertain = false, notice = R.string.deletion_retry_step,
                )
            }
            !final && reason == "AUTH_PROOF_REJECTED" -> {
                challenge = null
                verifyRequest = null
                mutable.value = mutable.value.copy(
                    step = DeletionStep.CHANNEL, masked = null, resendAt = null, notice = R.string.deletion_code_expired,
                )
            }
            reason == "AUTH_CODE_REJECTED" -> {
                verifyRequest = null
                mutable.value = mutable.value.copy(notice = R.string.deletion_code_wrong)
            }
            else -> mutable.value = mutable.value.copy(
                notice = if (status == 429) R.string.deletion_limited else R.string.deletion_retry_step,
            )
        }
    }

    private fun endAttempt() {
        finalAttempt?.release()
        finalAttempt = null
        proof = null
    }

    override fun onCleared() {
        endAttempt()
        challenge = null
        challengeRequest = null
        verifyRequest = null
    }

    private fun newKey(): String = UUID.randomUUID().toString()
}
