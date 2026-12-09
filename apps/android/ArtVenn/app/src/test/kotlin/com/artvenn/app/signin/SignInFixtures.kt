package com.artvenn.app.signin

import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.SignInSources
import com.artvenn.app.data.VerifyReply
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AddAdmission
import com.artvenn.reading.account.AuthAnswer
import com.artvenn.reading.account.AuthBuild
import com.artvenn.reading.account.AuthCapabilities
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.AuthProfileKind
import com.artvenn.reading.account.ChallengeAnswer
import com.artvenn.reading.account.PasswordCapability
import com.artvenn.reading.account.PasswordIdentifier
import com.artvenn.reading.account.RegistrationAgreement
import com.artvenn.reading.account.RegistrationCapability
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.StudioNameWrite
import com.artvenn.reading.account.VerifyAnswer
import kotlinx.coroutines.CompletableDeferred

// Synthetic sign-in fixtures. Credential and proof values are SYNTHETIC_* constants of the
// contract's 43-character grammar; passwords are SYNTHETIC_* values that pass the creation policy.

const val SYNTHETIC_CREDENTIAL = "synthetic_credentialSssssssssssssssssssssss"
const val SYNTHETIC_CONTINUATION = "synthetic_continuationCcccccccccccccccccccc"
const val SYNTHETIC_HANDOFF = "synthetic_handoffHhhhhhhhhhhhhhhhhhhhhhhhhh"
const val SYNTHETIC_SECRET = "synthetic_Pw1"
const val SYNTHETIC_EXPIRY = "2026-12-10T00:00:00.000Z"
const val CHALLENGE_ID = "challenge-0123456789abcdef0123456789abcdef"
const val SYNTHETIC_EMAIL = "reader@example.test"

/** A wall clock the tests move: the resend countdown is measured against it. */
const val NOW = 1_800_000_000_000L

val READER = AccountProfile("user-" + "a".repeat(32), "reader", "读者甲")

fun syntheticGrant(profile: AccountProfile = READER): SessionGrant =
    SessionGrant(SessionCredential(SYNTHETIC_CREDENTIAL, SYNTHETIC_EXPIRY), profile)

fun authCapabilities(
    profile: AuthProfileKind = AuthProfileKind.FULL_LOCAL,
    email: Boolean = true,
    phone: Boolean = true,
    identifiers: Set<PasswordIdentifier> = setOf(PasswordIdentifier.EMAIL, PasswordIdentifier.PHONE),
    developmentOnly: Boolean = true,
    registration: RegistrationCapability? = null,
) = AuthCapabilities(profile, PasswordCapability(true, identifiers), email, phone, developmentOnly, registration)

val APPROVED = RegistrationCapability(true, RegistrationAgreement("2026-12-01", "用户协议", "第一条\n第二条"), invitationRequired = false)

fun challengeAnswer(resendAt: String = instantAfter(60), continuation: String? = SYNTHETIC_CONTINUATION) =
    ChallengeAnswer(CHALLENGE_ID, "r***@example.test", resendAt, continuation)

/** An ISO instant [seconds] after [NOW]. */
fun instantAfter(seconds: Long): String = java.time.Instant.ofEpochMilli(NOW + seconds * 1000).toString()

/** A scripted fake of the sign-in calls: each answer is set by the test; every call is recorded. */
class FakeSignInSources(override val build: AuthBuild = AuthBuild.DEVELOPMENT) : SignInSources {
    var capabilityAnswer: AuthCapabilities? = authCapabilities()
    var capabilityGate: CompletableDeferred<Unit>? = null
    var sendAnswer: AuthResult<ChallengeAnswer> = AuthResult.Done(challengeAnswer(instantAfter(60)))
    var verifyAnswer: AuthResult<VerifyReply> =
        AuthResult.Done(VerifyReply(VerifyAnswer("signed_in", true, null, null, null), syntheticGrant()))
    var passwordAnswer: AuthResult<SessionGrant> = AuthResult.Done(syntheticGrant())
    var registerAnswer: AuthResult<SessionGrant> = AuthResult.Done(syntheticGrant())
    var resetAnswer: AuthResult<Unit> = AuthResult.Done(Unit)
    var admission: AddAdmission = AddAdmission.Admitted(emptySet(), currentRefused = false)
    var completion: SignInCompletion = SignInCompletion.SignedIn(READER, null)

    /** Holds every call until completed, to observe pending states. */
    var callGate: CompletableDeferred<Unit>? = null

    val calls = mutableListOf<String>()
    val keys = mutableListOf<String>()
    val completed = mutableListOf<Pair<SessionGrant, SignInKind>>()
    var lastRegistration: Triple<String, StudioNameWrite, String?>? = null
    var lastSend: Triple<AuthChannel, String, String>? = null
    var lastInvitation: String? = null

    override suspend fun capabilities(): AuthCapabilities? {
        calls += "capabilities"
        capabilityGate?.await()
        return capabilityAnswer
    }

    override suspend fun sendChallenge(
        channel: AuthChannel,
        purpose: String,
        identifier: String,
        invitationCode: String?,
        key: String,
    ): AuthResult<ChallengeAnswer> {
        calls += "send:$purpose"
        keys += key
        lastSend = Triple(channel, purpose, identifier)
        lastInvitation = invitationCode
        callGate?.await()
        return sendAnswer
    }

    override suspend fun verify(challengeId: String, code: String, continuation: String, key: String): AuthResult<VerifyReply> {
        calls += "verify"
        keys += key
        callGate?.await()
        return verifyAnswer
    }

    override suspend fun passwordSignIn(
        channel: PasswordIdentifier,
        identifier: String,
        password: String,
        key: String,
    ): AuthResult<SessionGrant> {
        calls += "password:${channel.wire}:$identifier"
        keys += key
        callGate?.await()
        return passwordAnswer
    }

    override suspend fun register(
        handoff: String,
        displayName: String,
        password: String,
        studio: StudioNameWrite,
        agreementVersion: String?,
        key: String,
    ): AuthResult<SessionGrant> {
        calls += "register"
        keys += key
        lastRegistration = Triple(displayName, studio, agreementVersion)
        callGate?.await()
        return registerAnswer
    }

    override suspend fun resetPassword(handoff: String, password: String, key: String): AuthResult<Unit> {
        calls += "reset"
        keys += key
        callGate?.await()
        return resetAnswer
    }

    override suspend fun admitAddition(): AddAdmission {
        calls += "admit"
        return admission
    }

    override suspend fun completeSignIn(grant: SessionGrant, kind: SignInKind, uncounted: Set<String>): SignInCompletion {
        calls += "complete:${kind.name}"
        completed += grant to kind
        return completion
    }

    companion object {
        val THROWN: AuthResult<Nothing> = AuthResult.Failed(AuthAnswer.Thrown)
        val TIMED_OUT: AuthResult<Nothing> = AuthResult.Failed(AuthAnswer.TimedOut)

        fun refused(status: Int, reason: String?): AuthResult<Nothing> = AuthResult.Failed(AuthAnswer.Status(status, reason))
    }
}
