package com.artvenn.app.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.SignInSources
import com.artvenn.model.RequestIdentity
import com.artvenn.reading.account.AddAdmission
import com.artvenn.reading.account.AuthAnswer
import com.artvenn.reading.account.AuthChallenge
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.AuthProfileKind
import com.artvenn.reading.account.CapabilityState
import com.artvenn.reading.account.ChallengeAcceptance
import com.artvenn.reading.account.ChallengeRules
import com.artvenn.reading.account.Checked
import com.artvenn.reading.account.Nicknames
import com.artvenn.reading.account.RegistrationOutcome
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInCapabilityRules
import com.artvenn.reading.account.SignInChecks
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInFailure
import com.artvenn.reading.account.SignInFeedback
import com.artvenn.reading.account.SignInField
import com.artvenn.reading.account.SignInInputs
import com.artvenn.reading.account.SignInKeys
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.SignInMessage
import com.artvenn.reading.account.SignInMethod
import com.artvenn.reading.account.SignInMode
import com.artvenn.reading.account.SignInOperation
import com.artvenn.reading.account.SignInOutcomes
import com.artvenn.reading.account.SignInReasons
import com.artvenn.reading.account.SignInRecovery
import com.artvenn.reading.account.SignInStep
import com.artvenn.reading.account.VerifyOutcome
import com.artvenn.reading.account.AddRefusal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the sign-in screen can ask for. */
interface SignInIntents {
    fun retryCapabilities() {}
    fun updateIdentifier(value: String) {}
    fun updateInvitation(value: String) {}
    fun updateCode(value: String) {}
    fun updatePassword(value: String) {}
    fun updatePasswordConfirm(value: String) {}
    fun updateDisplayName(value: String) {}
    fun updateStudio(name: String, suffix: String) {}
    fun setAgreed(value: Boolean) {}
    fun openAgreement() {}
    fun closeAgreement() {}
    fun changeChannel(channel: AuthChannel) {}
    fun changeMethod(method: SignInMethod) {}
    fun beginReset() {}
    fun changeMode(mode: SignInMode) {}
    fun restart() {}
    fun submit() {}
    fun resend() {}
    fun recover() {}
    fun returnToSource() {}
    fun completeAvatar() {}
}

/**
 * The sign-in layer's flow (A2b B01 to B08; rulings 5, 6, 8, 9 and 26), ported from the Web
 * AuthFlow (apps/web/features/auth/auth-flow.tsx) over the core-reading rules: one operation at a
 * time, answers to a superseded flow ignored (the flow counter), the Web's key reuse for the same
 * payload until a definite answer (SignInKeys), no automatic retry. Proofs and keys live here in
 * memory only and die with the layer: nothing is saved, so process death reopens the first step.
 *
 * [clock] is wall time (`resendAvailableAt` is an instant); the ticker refreshes it every second.
 */
class SignInViewModel(
    private val sources: SignInSources,
    addAccount: Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    newKey: () -> String = RequestIdentity::next,
    scope: CoroutineScope? = null,
) : ViewModel(), SignInIntents {
    private val work: CoroutineScope = scope ?: viewModelScope
    private val mutableState = MutableStateFlow(SignInUiState(addAccount = addAccount, build = sources.build))
    val state: StateFlow<SignInUiState> = mutableState.asStateFlow()

    private val keys = SignInKeys(newKey)
    private val kind = if (addAccount) SignInKind.ADD else SignInKind.ORDINARY
    private var flow = 0
    private var capabilityRequest = 0
    private var pendingOperation: SignInOperation? = null
    private var challenge: AuthChallenge? = null
    private var handoff: String? = null
    private var uncounted: Set<String> = emptySet()
    private var ticker: Job? = null
    private var focusSequence = 0

    init {
        loadCapabilities()
    }

    private val current: SignInUiState get() = mutableState.value

    private fun update(change: (SignInUiState) -> SignInUiState) = mutableState.update(change)

    // Capabilities (B02): only the newest answer counts.

    override fun retryCapabilities() = loadCapabilities()

    private fun loadCapabilities() {
        val request = ++capabilityRequest
        update { it.copy(capabilityState = CapabilityState.LOADING) }
        work.launch {
            val answer = sources.capabilities()
            if (request != capabilityRequest) return@launch
            val accepted = SignInCapabilityRules.accept(answer, sources.build)?.takeUnless { it.profile == AuthProfileKind.UNKNOWN }
            update {
                if (accepted == null) it.copy(capabilityState = CapabilityState.ERROR)
                else it.copy(capabilities = accepted, capabilityState = CapabilityState.READY)
            }
        }
    }

    // Inputs: typing clears that field's error.

    override fun updateIdentifier(value: String) {
        val state = current
        val switches = state.switches
        update {
            val next = when {
                switches.handleLogin -> it.copy(handle = value, email = if (switches.handleOnly) it.email else value)
                state.channel == AuthChannel.EMAIL -> it.copy(email = value)
                else -> it.copy(phone = SignInInputs.typedPhone(value))
            }
            next.clearing(SignInField.IDENTIFIER)
        }
    }

    override fun updateInvitation(value: String) =
        update { it.copy(invitation = value.take(INVITATION_MAX)).clearing(SignInField.INVITATION_CODE) }

    override fun updateCode(value: String) = update { it.copy(code = SignInInputs.code(value)).clearing(SignInField.CODE) }

    override fun updatePassword(value: String) = update { it.copy(passwordText = value).clearing(SignInField.PASSWORD) }

    override fun updatePasswordConfirm(value: String) =
        update { it.copy(passwordConfirm = value).clearing(SignInField.PASSWORD_CONFIRM) }

    override fun updateDisplayName(value: String) =
        update { it.copy(displayName = value.take(Nicknames.MAX)).clearing(SignInField.DISPLAY_NAME) }

    override fun updateStudio(name: String, suffix: String) =
        update { it.copy(studioName = name, studioSuffix = suffix).clearing(SignInField.STUDIO_NAME) }

    override fun setAgreed(value: Boolean) = update { it.copy(agreed = value).clearing(SignInField.AGREEMENT) }

    override fun openAgreement() {
        if (current.locked || !current.agreementAvailable) return
        update { it.copy(agreementOpen = true) }
    }

    override fun closeAgreement() = update { it.copy(agreementOpen = false) }

    private fun SignInUiState.clearing(field: SignInField): SignInUiState =
        if (feedback?.field == field) copy(feedback = null) else this

    // Navigation inside the flow.

    override fun changeChannel(channel: AuthChannel) {
        val state = current
        if (state.locked || state.capabilities?.available(channel) != true || channel == state.channel) return
        restart()
        update { it.copy(channel = channel) }
    }

    override fun changeMethod(method: SignInMethod) {
        if (current.locked) return
        restart()
        update { it.copy(resetting = false, method = method) }
    }

    override fun beginReset() {
        if (current.locked) return
        restart()
        update { it.copy(resetting = true, method = SignInMethod.CODE) }
    }

    override fun changeMode(mode: SignInMode) {
        if (current.locked) return
        restart()
        update { it.copy(resetting = false, method = SignInMethod.PASSWORD, mode = mode, displayName = "", studioName = "") }
    }

    /** `restart()`: proofs, code, passwords, keys and the countdown are dropped; back to the first step. */
    override fun restart() {
        flow++
        pendingOperation = null
        keys.clear()
        challenge = null
        handoff = null
        ticker?.cancel()
        ticker = null
        update {
            it.copy(
                pending = null,
                code = "",
                agreed = false,
                hasChallenge = false,
                hasHandoff = false,
                step = SignInStep.IDENTIFIER,
                feedback = null,
                agreementOpen = false,
                masked = "",
                resendAtMillis = 0,
                passwordText = "",
                passwordConfirm = "",
                createdName = null,
            )
        }
    }

    override fun recover() {
        when (current.feedback?.recovery) {
            SignInRecovery.LOGIN -> changeMode(SignInMode.SIGN_IN)
            SignInRecovery.RESTART -> restart()
            null -> Unit
        }
    }

    /** The back icon 返回原页面: leaves without change; nothing happens while locked. */
    override fun returnToSource() {
        if (current.locked) return
        finish()
    }

    override fun completeAvatar() = finish()

    private fun finish() {
        restart()
        update { it.copy(closed = true) }
    }

    // Submissions.

    override fun submit() {
        val state = current
        if (pendingOperation != null || state.feedback?.recovery != null) return
        when (state.step) {
            SignInStep.IDENTIFIER -> if (state.switches.passwordLogin) loginWithPassword() else send()
            SignInStep.CODE -> verify()
            SignInStep.PASSWORD -> acceptPassword()
            SignInStep.PROFILE -> confirm()
            else -> Unit
        }
    }

    override fun resend() = send()

    private fun send() {
        val state = current
        val switches = state.switches
        if (!switches.available || switches.registrationUnavailable || pendingOperation != null || state.remaining > 0) return
        val checked = SignInChecks.send(switches, state.channel, state.identifier, state.invitation)
        if (checked is Checked.Invalid) return invalid(checked.feedback)
        val (identifier, invitation) = (checked as Checked.Valid).value
        val purpose = SignInCapabilityRules.purpose(state.mode, state.resetting)
        val previous = challenge
        val channel = state.channel
        perform(
            operation = SignInOperation.SEND,
            payload = listOf(channel.wire, purpose, identifier, invitation.orEmpty()),
            admit = state.addAccount && purpose != RESET_PURPOSE,
            call = { key -> sources.sendChallenge(channel, purpose, identifier, invitation, key) },
        ) { result ->
            when (result) {
                is AuthResult.Failed -> fail(SignInOperation.SEND, result.answer, switches.invitationRequired)
                AuthResult.Unusable -> acceptChallenge(ChallengeAcceptance.Rejected(null))
                is AuthResult.Done -> acceptChallenge(ChallengeRules.accept(result.value, previous))
            }
        }
    }

    private fun acceptChallenge(acceptance: ChallengeAcceptance) {
        val resendAt = when (acceptance) {
            is ChallengeAcceptance.Accepted -> acceptance.challenge.resendAtMillis
            is ChallengeAcceptance.Rejected -> acceptance.resendAtMillis
        }
        if (resendAt != null) startCountdown(resendAt)
        when (acceptance) {
            is ChallengeAcceptance.Rejected -> {
                clearProof()
                update { it.copy(step = SignInStep.IDENTIFIER, feedback = SignInFeedback(SignInMessage.SEND_CANNOT_CONTINUE)) }
            }
            is ChallengeAcceptance.Accepted -> {
                challenge = acceptance.challenge
                handoff = null
                update {
                    it.copy(
                        hasChallenge = true,
                        hasHandoff = false,
                        masked = acceptance.challenge.maskedTarget,
                        code = "",
                        agreed = false,
                        step = SignInStep.CODE,
                    )
                }
            }
        }
    }

    private fun verify() {
        val held = challenge ?: return
        val state = current
        if (!ChallengeRules.isProof(held.continuation) || !SignInInputs.isCode(state.code)) return
        val code = state.code
        perform(
            operation = SignInOperation.VERIFY,
            payload = listOf(held.challengeId, code, held.continuation),
            admit = false,
            call = { key -> sources.verify(held.challengeId, code, held.continuation, key) },
        ) { result ->
            when (result) {
                is AuthResult.Failed -> fail(SignInOperation.VERIFY, result.answer, state.switches.invitationRequired)
                AuthResult.Unusable -> apply(SignInOutcomes.feedback(VerifyOutcome.CannotContinue)!!)
                is AuthResult.Done -> {
                    val outcome = SignInOutcomes.verify(state.mode, state.resetting, state.channel, result.value.answer)
                    val grant = result.value.grant
                    when {
                        outcome == VerifyOutcome.SignedIn && grant != null -> complete(grant) { finish() }
                        outcome is VerifyOutcome.ContinueToPassword -> {
                            challenge = null
                            handoff = outcome.handoff
                            update {
                                it.copy(
                                    masked = outcome.maskedTarget,
                                    hasChallenge = false,
                                    hasHandoff = true,
                                    code = "",
                                    agreed = false,
                                    passwordText = "",
                                    passwordConfirm = "",
                                    step = SignInStep.PASSWORD,
                                )
                            }
                        }
                        else -> apply(
                            SignInOutcomes.feedback(outcome) ?: SignInOutcomes.feedback(VerifyOutcome.CannotContinue)!!,
                        )
                    }
                }
            }
        }
    }

    private fun loginWithPassword() {
        val state = current
        val switches = state.switches
        if (!switches.available || pendingOperation != null) return
        val checked = SignInChecks.passwordLogin(switches, state.channel, state.identifier, state.passwordText)
        if (checked is Checked.Invalid) return invalid(checked.feedback)
        val login = (checked as Checked.Valid).value
        val chosen = state.passwordText
        perform(
            operation = SignInOperation.PASSWORD_LOGIN,
            payload = listOf(login.channel.wire, login.identifier, chosen),
            admit = state.addAccount,
            call = { key -> sources.passwordSignIn(login.channel, login.identifier, chosen, key) },
        ) { result ->
            when (result) {
                is AuthResult.Done -> complete(result.value) { finish() }
                is AuthResult.Failed -> fail(SignInOperation.PASSWORD_LOGIN, result.answer, false)
                // A 200 without a complete session: handleFailure with a body that has no reason.
                AuthResult.Unusable -> apply(SignInReasons.failure(SignInOperation.PASSWORD_LOGIN, null, state.step, false))
            }
        }
    }

    private fun acceptPassword() {
        val state = current
        val held = handoff
        if (pendingOperation != null || held == null || !ChallengeRules.isProof(held)) return
        SignInChecks.newPassword(state.passwordText, state.passwordConfirm)?.let { return invalid(it) }
        if (!state.resetting) {
            update { it.copy(feedback = null, step = SignInStep.PROFILE) }
            return
        }
        val chosen = state.passwordText
        perform(
            operation = SignInOperation.RESET,
            payload = listOf(held, chosen),
            admit = false,
            call = { key -> sources.resetPassword(held, chosen, key) },
        ) { result ->
            when (result) {
                is AuthResult.Done -> {
                    clearProof()
                    update { it.copy(passwordText = "", passwordConfirm = "", step = SignInStep.RESET_COMPLETE) }
                }
                is AuthResult.Failed -> fail(SignInOperation.RESET, result.answer, false)
                AuthResult.Unusable -> apply(SignInReasons.failure(SignInOperation.RESET, null, state.step, false))
            }
        }
    }

    private fun confirm() {
        val state = current
        val held = handoff ?: return
        if (!ChallengeRules.isProof(held)) return
        // Positional: nickname, agreement, 斋号 pair, then the chosen password and its confirmation.
        val checked = SignInChecks.profile(
            state.displayName,
            state.agreed,
            state.agreementAvailable,
            state.studioName,
            state.studioSuffix,
            state.passwordText,
            state.passwordConfirm,
        )
        when (checked) {
            is SignInChecks.ProfileCheck.Invalid -> invalid(checked.feedback)
            is SignInChecks.ProfileCheck.BackToPassword -> {
                invalid(checked.feedback)
                update { it.copy(step = SignInStep.PASSWORD) }
            }
            is SignInChecks.ProfileCheck.Valid -> {
                val chosen = state.passwordText
                val version = state.switches.agreementVersion
                perform(
                    operation = SignInOperation.CONFIRM,
                    payload = listOf(held, checked.displayName, chosen, checked.studio.studioName, checked.studio.studioNameSuffix, version.orEmpty()),
                    admit = state.addAccount,
                    call = { key -> sources.register(held, checked.displayName, chosen, checked.studio, version, key) },
                ) { result ->
                    val outcome = when (result) {
                        is AuthResult.Done -> RegistrationOutcome.REGISTERED
                        AuthResult.Unusable -> RegistrationOutcome.UNCONFIRMED
                        is AuthResult.Failed -> RegistrationOutcome.FAILED
                    }
                    when (outcome) {
                        RegistrationOutcome.REGISTERED -> {
                            val grant = (result as AuthResult.Done).value
                            complete(grant) {
                                clearProof()
                                update {
                                    it.copy(
                                        passwordText = "",
                                        passwordConfirm = "",
                                        createdName = grant.profile.displayName,
                                        createdAccountId = grant.profile.id,
                                        step = SignInStep.AVATAR,
                                    )
                                }
                            }
                        }
                        RegistrationOutcome.UNCONFIRMED -> {
                            clearProof()
                            update {
                                it.copy(feedback = SignInFeedback(SignInMessage.REGISTRATION_UNCONFIRMED, recovery = SignInRecovery.RESTART))
                            }
                        }
                        RegistrationOutcome.FAILED ->
                            fail(SignInOperation.CONFIRM, (result as AuthResult.Failed).answer, false)
                    }
                }
            }
        }
    }

    /**
     * Stores the grant through the writer and makes it current (B09). In add mode a fourth
     * account is signed out again and shows the limit; a store that cannot be written signs the
     * grant out again and shows the state line (ruling 6).
     */
    private suspend fun complete(grant: SessionGrant, onSignedIn: () -> Unit) {
        when (sources.completeSignIn(grant, kind, uncounted)) {
            is SignInCompletion.SignedIn -> onSignedIn()
            SignInCompletion.LimitRefused -> apply(SignInReasons.addRefusal(AddRefusal.LIMIT, current.step))
            SignInCompletion.StoreUnavailable -> apply(SignInReasons.addRefusal(AddRefusal.STATE_UNAVAILABLE, current.step))
        }
    }

    /**
     * One operation (`perform`): ignored while another runs; its key is reused for the same
     * payload until a definite answer; its answer is dropped when the flow moved on meanwhile.
     * In add mode the local limit check runs first (ruling 6) and may refuse the step.
     */
    private fun <T> perform(
        operation: SignInOperation,
        payload: List<String>,
        admit: Boolean,
        call: suspend (key: String) -> AuthResult<T>,
        accept: suspend (AuthResult<T>) -> Unit,
    ) {
        if (pendingOperation != null) return
        val started = ++flow
        pendingOperation = operation
        update { it.copy(pending = operation, feedback = null) }
        work.launch {
            try {
                if (admit) {
                    when (val admission = sources.admitAddition()) {
                        is AddAdmission.Admitted -> uncounted = admission.uncounted
                        is AddAdmission.Refused -> {
                            if (started == flow) apply(SignInReasons.addRefusal(admission.reason, current.step))
                            return@launch
                        }
                    }
                    if (started != flow) return@launch
                }
                val key = keys.keyFor(operation, payload.joinToString(PAYLOAD_SEPARATOR))
                val result = call(key)
                if (started != flow) return@launch
                keys.settle(operation, result.settlement())
                accept(result)
            } finally {
                if (started == flow) {
                    pendingOperation = null
                    update { it.copy(pending = null) }
                }
            }
        }
    }

    /** How an answer settles its key: a usable or unusable 2xx is definite. */
    private fun AuthResult<*>.settlement(): AuthAnswer = when (this) {
        is AuthResult.Failed -> answer
        else -> AuthAnswer.Status(SUCCESS_STATUS)
    }

    private fun fail(operation: SignInOperation, answer: AuthAnswer, invitationRequired: Boolean) =
        apply(SignInReasons.failure(operation, answer, current.step, invitationRequired))

    /** `handleFailure`: the feedback and its effects on the flow. */
    private fun apply(failure: SignInFailure) {
        if (failure.reloadCapabilities) loadCapabilities()
        if (failure.clearProofs) clearProof()
        update { state ->
            var next = state
            if (failure.toIdentifier) next = next.copy(step = SignInStep.IDENTIFIER, masked = "")
            if (failure.clearPasswords) next = next.copy(passwordText = "", passwordConfirm = "")
            if (failure.toPasswordStep) next = next.copy(step = SignInStep.PASSWORD)
            next = next.copy(feedback = failure.feedback)
            if (failure.selectCode) next = next.copy(focus = FocusRequest(SignInField.CODE, ++focusSequence, select = true))
            next
        }
    }

    /** A client check failed: its message at its field, and focus there. */
    private fun invalid(feedback: SignInFeedback) {
        update { state ->
            state.copy(
                feedback = feedback,
                focus = feedback.field?.let { FocusRequest(it, ++focusSequence) } ?: state.focus,
            )
        }
    }

    private fun clearProof() {
        challenge = null
        handoff = null
        update { it.copy(hasChallenge = false, hasHandoff = false, code = "", agreed = false) }
    }

    /** The countdown from `resendAvailableAt`: a one-second ticker while it runs. */
    private fun startCountdown(resendAt: Long) {
        ticker?.cancel()
        update { it.copy(resendAtMillis = resendAt, nowMillis = clock()) }
        ticker = work.launch {
            while (isActive) {
                val now = clock()
                update { it.copy(nowMillis = now) }
                if (resendAt <= now) break
                delay(TICK_MS)
            }
        }
    }

    override fun onCleared() {
        flow++
        keys.clear()
        challenge = null
        handoff = null
    }

    private companion object {
        const val INVITATION_MAX = 22
        const val RESET_PURPOSE = "password_reset"
        const val PAYLOAD_SEPARATOR = "\u0000"
        const val SUCCESS_STATUS = 200
        const val TICK_MS = 1_000L
    }
}
