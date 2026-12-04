package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.model.AuthChallengePurpose
import com.artvenn.model.AuthChallengeRequest
import com.artvenn.model.AuthPasswordLoginRequest
import com.artvenn.model.AuthPasswordResetRequest
import com.artvenn.model.AuthProof
import com.artvenn.model.AuthRegistrationRequest
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.reading.account.AddAdmission
import com.artvenn.reading.account.AuthAnswer
import com.artvenn.reading.account.AuthBuild
import com.artvenn.reading.account.AuthCapabilities
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.ChallengeAnswer
import com.artvenn.reading.account.PasswordIdentifier
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.StudioNameWrite
import com.artvenn.reading.account.VerifyAnswer
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

// The sign-in layer's calls (A2b r7 B02 to B08): getAuthCapabilities, createSignInChallenge,
// verifySignInChallenge, passwordSignIn, registerPublicAccount and resetPublicAccountPassword.
// None carries a credential: a native guest holds none, and add mode never sends the current
// one (ruling 5). Each request runs and decodes on the io dispatcher; nothing is logged.

/** The answer of one auth call. */
sealed interface AuthResult<out T> {
    data class Done<T>(val value: T) : AuthResult<T>

    /** A non-success status, a client timeout or a connection failure. */
    data class Failed(val answer: AuthAnswer) : AuthResult<Nothing>

    /** A success status whose body the client cannot use (the Web's unusable body). */
    data object Unusable : AuthResult<Nothing>
}

/** A verify answer and, for `signed_in`, the grant to store. */
class VerifyReply(val answer: VerifyAnswer, val grant: SessionGrant?) {
    override fun toString(): String = "VerifyReply(${answer.outcome})"
}

/** What the sign-in layer reaches: the auth calls, the add-mode admission and the writer. */
interface SignInSources {
    /** Ruling 26: DEVELOPMENT in the debug build, RELEASE otherwise. */
    val build: AuthBuild

    /** The capabilities, or null when they cannot be read (B02's error state). */
    suspend fun capabilities(): AuthCapabilities?

    suspend fun sendChallenge(
        channel: AuthChannel,
        purpose: String,
        identifier: String,
        invitationCode: String?,
        key: String,
    ): AuthResult<ChallengeAnswer>

    suspend fun verify(challengeId: String, code: String, continuation: String, key: String): AuthResult<VerifyReply>

    suspend fun passwordSignIn(channel: PasswordIdentifier, identifier: String, password: String, key: String): AuthResult<SessionGrant>

    suspend fun register(
        handoff: String,
        displayName: String,
        password: String,
        studio: StudioNameWrite,
        agreementVersion: String?,
        key: String,
    ): AuthResult<SessionGrant>

    suspend fun resetPassword(handoff: String, password: String, key: String): AuthResult<Unit>

    /** Ruling 6's local limit check. */
    suspend fun admitAddition(): AddAdmission

    /** Stores the grant through the serialized writer, makes it current and announces it. */
    suspend fun completeSignIn(grant: SessionGrant, kind: SignInKind, uncounted: Set<String>): SignInCompletion
}

/** The sign-in sources, as a lazy handle: nothing is built until the sign-in layer opens. */
val LocalSignInSources = staticCompositionLocalOf<Lazy<SignInSources>?> { null }

/** The app's sign-in sources over the Public API and the session transport. */
class PublicSignInSources(
    private val api: PublicApiAccess,
    private val transport: () -> SessionTransport,
    override val build: AuthBuild,
    private val io: CoroutineDispatcher,
) : SignInSources {
    override suspend fun capabilities(): AuthCapabilities? = withContext(io) {
        try {
            api.read { it.authCapabilities() }.toReading()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun sendChallenge(
        channel: AuthChannel,
        purpose: String,
        identifier: String,
        invitationCode: String?,
        key: String,
    ): AuthResult<ChallengeAnswer> = call {
        val request = AuthChallengeRequest(
            channel = channel.toWire(),
            purpose = when (purpose) {
                "register" -> AuthChallengePurpose.REGISTER
                "password_reset" -> AuthChallengePurpose.PASSWORD_RESET
                else -> AuthChallengePurpose.SIGN_IN
            },
            idempotencyKey = key,
            identifier = identifier,
            invitationCode = invitationCode,
        )
        api.read { it.createSignInChallenge(request, credential = null) }.toAnswer()
    }

    override suspend fun verify(challengeId: String, code: String, continuation: String, key: String): AuthResult<VerifyReply> =
        call {
            val result = api.read { it.verifySignInChallenge(AuthVerifyRequest(challengeId, code, AuthProof(continuation), key)) }
            val grant = (result as? com.artvenn.model.AuthVerifyResult.SignedIn)?.session?.toGrant()
            VerifyReply(result.toAnswer(), grant)
        }

    override suspend fun passwordSignIn(
        channel: PasswordIdentifier,
        identifier: String,
        password: String,
        key: String,
    ): AuthResult<SessionGrant> = call {
        api.read { it.passwordSignIn(AuthPasswordLoginRequest(channel.toWire(), identifier, password, key)) }.toGrant()
    }

    override suspend fun register(
        handoff: String,
        displayName: String,
        password: String,
        studio: StudioNameWrite,
        agreementVersion: String?,
        key: String,
    ): AuthResult<SessionGrant> = call {
        val named = !studio.clears
        val request = AuthRegistrationRequest(
            handoff = AuthProof(handoff),
            displayName = displayName,
            idempotencyKey = key,
            passwordText = password,
            agreementVersion = agreementVersion,
            studioName = if (named) studio.studioName else null,
            studioNameSuffix = if (named) studio.studioNameSuffix else null,
        )
        api.read { it.registerPublicAccount(request) }.toGrant()
    }

    override suspend fun resetPassword(handoff: String, password: String, key: String): AuthResult<Unit> = call {
        api.read { it.resetPublicAccountPassword(AuthPasswordResetRequest(AuthProof(handoff), password, key)) }
    }

    override suspend fun admitAddition(): AddAdmission = transport().admitAddition()

    override suspend fun completeSignIn(grant: SessionGrant, kind: SignInKind, uncounted: Set<String>): SignInCompletion =
        transport().completeSignIn(grant, kind, uncounted)

    /**
     * One request on [io]. A request the contract would refuse (a DTO grammar check) is never
     * sent and reads as unusable, as an unusable body does.
     */
    private suspend fun <T> call(block: suspend () -> T): AuthResult<T> = withContext(io) {
        try {
            AuthResult.Done(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            failure.toAuthAnswer()?.let { AuthResult.Failed(it) } ?: AuthResult.Unusable
        }
    }
}
