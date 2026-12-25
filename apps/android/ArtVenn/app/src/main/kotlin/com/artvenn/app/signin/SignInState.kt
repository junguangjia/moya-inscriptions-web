package com.artvenn.app.signin

import androidx.compose.runtime.Immutable
import com.artvenn.reading.account.AgreementSource
import com.artvenn.reading.account.AuthBuild
import com.artvenn.reading.account.AuthCapabilities
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.CapabilityState
import com.artvenn.reading.account.ChallengeRules
import com.artvenn.reading.account.JsText
import com.artvenn.reading.account.SignInCapabilityRules
import com.artvenn.reading.account.SignInContext
import com.artvenn.reading.account.SignInFeedback
import com.artvenn.reading.account.SignInField
import com.artvenn.reading.account.SignInMethod
import com.artvenn.reading.account.SignInMode
import com.artvenn.reading.account.SignInOperation
import com.artvenn.reading.account.SignInStep
import com.artvenn.reading.account.SignInSubtitle
import com.artvenn.reading.account.SignInSwitches
import com.artvenn.reading.account.SignInTitle
import com.artvenn.reading.account.StudioNames

// The sign-in layer's immutable UI state (A2b B01 to B08), the Web AuthFlow's component state
// (apps/web/features/auth/auth-flow.tsx). Proofs (the challenge continuation and the handoff)
// never enter it: the ViewModel keeps them privately. The state lives only in memory, in the
// layer's ViewModel; nothing of it is saved (ruling 9, B34), and toString names no input.

/** A request to move focus to [field] (and select a code after AUTH_CODE_INVALID). */
@Immutable
data class FocusRequest(val field: SignInField, val sequence: Int, val select: Boolean = false)

/** The label of the primary action (auth-flow.tsx, the submit button). */
enum class PrimaryLabel {
    PENDING_SEND, PENDING_VERIFY, PENDING_CONFIRM, PENDING_PASSWORD_LOGIN, PENDING_RESET,
    SIGN_IN, COUNTDOWN, SEND, RESET, NEXT, CREATE, CONFIRM_CODE,
}

@Immutable
data class SignInUiState(
    val addAccount: Boolean,
    val build: AuthBuild,
    val mode: SignInMode = SignInMode.SIGN_IN,
    val method: SignInMethod = SignInMethod.PASSWORD,
    val resetting: Boolean = false,
    val channel: AuthChannel = AuthChannel.EMAIL,
    val step: SignInStep = SignInStep.IDENTIFIER,
    val capabilityState: CapabilityState = CapabilityState.LOADING,
    val capabilities: AuthCapabilities? = null,
    val email: String = "",
    val handle: String = "",
    val phone: String = "",
    val invitation: String = "",
    val code: String = "",
    val passwordText: String = "",
    val passwordConfirm: String = "",
    val displayName: String = "",
    val studioName: String = "",
    val studioSuffix: String = StudioNames.DEFAULT_SUFFIX,
    val agreed: Boolean = false,
    val agreementOpen: Boolean = false,
    val masked: String = "",
    val hasChallenge: Boolean = false,
    val hasHandoff: Boolean = false,
    val resendAtMillis: Long = 0,
    val nowMillis: Long = 0,
    val feedback: SignInFeedback? = null,
    val pending: SignInOperation? = null,
    /** The new account's display name on the avatar step (its initial is the preview). */
    val createdName: String? = null,
    /** The new account's id: the avatar step continues only while it is the confirmed account (B06). */
    val createdAccountId: String? = null,
    val focus: FocusRequest? = null,
    /** The layer is done: success or 返回原页面. The layer pops back to its opener. */
    val closed: Boolean = false,
) {
    private fun context(identifier: String) = SignInContext(
        build, mode, method, resetting, channel, capabilityState, capabilities, identifier, addAccount,
    )

    /** What the identifier field shows: the handle when only handles sign in, else the channel's text. */
    val identifier: String
        get() = when {
            SignInCapabilityRules.derive(context("")).handleOnly -> handle
            channel == AuthChannel.EMAIL -> email
            else -> phone
        }

    val switches: SignInSwitches get() = SignInCapabilityRules.derive(context(identifier))

    /** Any operation but a send is pending: back, channel, method, mode and agreement controls are off. */
    val locked: Boolean get() = pending != null && pending != SignInOperation.SEND

    /** The resend countdown in seconds, from `resendAvailableAt` only. */
    val remaining: Int get() = ChallengeRules.cooldownSeconds(resendAtMillis, nowMillis)

    val agreementAvailable: Boolean get() = switches.agreement != AgreementSource.Unavailable

    val title: SignInTitle get() = SignInCapabilityRules.title(step, mode, resetting, addAccount)

    val subtitle: SignInSubtitle? get() = SignInCapabilityRules.subtitle(context(identifier), step)

    /** The registration part of the flow (register mode, or a code sign-in that continued into it). */
    val registrationStep: Boolean
        get() = !resetting && (mode == SignInMode.REGISTER || step == SignInStep.PASSWORD || step == SignInStep.PROFILE)

    fun channelEnabled(option: AuthChannel): Boolean = SignInCapabilityRules.channelEnabled(context(identifier), option, locked)

    fun feedbackFor(field: SignInField): SignInFeedback? = feedback?.takeIf { it.field == field }

    val formFeedback: SignInFeedback? get() = feedback?.takeIf { it.field == null }

    val primaryLabel: PrimaryLabel
        get() = when (pending) {
            SignInOperation.SEND -> PrimaryLabel.PENDING_SEND
            SignInOperation.VERIFY -> PrimaryLabel.PENDING_VERIFY
            SignInOperation.CONFIRM -> PrimaryLabel.PENDING_CONFIRM
            SignInOperation.PASSWORD_LOGIN -> PrimaryLabel.PENDING_PASSWORD_LOGIN
            SignInOperation.RESET -> PrimaryLabel.PENDING_RESET
            null -> when (step) {
                SignInStep.IDENTIFIER -> when {
                    switches.passwordLogin -> PrimaryLabel.SIGN_IN
                    remaining > 0 -> PrimaryLabel.COUNTDOWN
                    else -> PrimaryLabel.SEND
                }
                SignInStep.PASSWORD -> if (resetting) PrimaryLabel.RESET else PrimaryLabel.NEXT
                SignInStep.PROFILE -> PrimaryLabel.CREATE
                else -> if (registrationStep || resetting) PrimaryLabel.CONFIRM_CODE else PrimaryLabel.SIGN_IN
            }
        }

    /** The submit's disabled rules (auth-flow.tsx); a pending operation also blocks it. */
    val primaryEnabled: Boolean
        get() {
            val rules = switches
            val blocked = !rules.available || rules.registrationUnavailable ||
                (step == SignInStep.IDENTIFIER && !rules.passwordLogin && remaining > 0) ||
                (step == SignInStep.CODE && (code.length != CODE_LENGTH || !hasChallenge)) ||
                (step == SignInStep.PASSWORD && (passwordText.isEmpty() || passwordConfirm.isEmpty() || !hasHandoff)) ||
                (step == SignInStep.PROFILE && (!agreementAvailable || !agreed || JsText.trim(displayName).isEmpty() || !hasHandoff))
            return !blocked && pending == null
        }

    override fun toString(): String = "SignInUiState(step=$step, mode=$mode, method=$method, pending=$pending)"

    companion object {
        const val CODE_LENGTH: Int = 6
    }
}
