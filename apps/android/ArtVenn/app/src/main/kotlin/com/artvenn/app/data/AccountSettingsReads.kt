package com.artvenn.app.data

import com.artvenn.model.AuthAccountSecurity
import com.artvenn.model.AuthChallengePurpose
import com.artvenn.model.AuthChallengeRequest
import com.artvenn.model.AuthFactor
import com.artvenn.model.AuthFactorCompleteRequest
import com.artvenn.model.AuthFactorState
import com.artvenn.model.AuthProof
import com.artvenn.model.AuthUnlinkRequest
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.model.AuthVerifyResult
import com.artvenn.model.AuthorPeoplePage
import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.AuthorProfile
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PrivacyUpdate
import com.artvenn.model.RelationshipUpdate
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublicApiUnreachable
import com.artvenn.reading.account.AccountsListing
import com.artvenn.reading.account.AccountsView
import com.artvenn.reading.account.AuthAnswer
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.ChallengeAnswer
import com.artvenn.reading.account.FactorState
import com.artvenn.reading.account.FactorStatus
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.RemoveResult
import com.artvenn.reading.account.ReplaceResult
import com.artvenn.reading.account.ReauthProof
import com.artvenn.reading.account.SecurityAccount
import com.artvenn.reading.account.SignOutAllDecision
import com.artvenn.reading.account.SignOutCurrentResult
import com.artvenn.reading.account.SwitchResult
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

// What the signed-in Settings reach (A2b r7 B11 to B16, B27 to B29, B33): the account state and
// the owner's profile, 列表隐私 and 已屏蔽账户 (community commands, ruling 8: one attempt per tap
// with a fresh requestId and the confirmed account's assertion), 切换账号 (the account set
// through the session transport and its one writer), and 账号与安全 (the factor calls with the
// current credential as Bearer, ruling 25). Every call runs and decodes off the main thread;
// nothing is logged and no credential or proof leaves this file except as a request value.

/** Which Web message a failed community command shows (apps/web/lib/public-api/author-community-client.ts). */
enum class CommandMessage {
    /** 「请先登录」: 401, or the current account was refused (ruling 3). */
    SIGN_IN_REQUIRED,

    /** 「请先确认当前账户」: no confirmed account; nothing was sent (ruling 8). */
    UNCONFIRMED,

    /** 「内容不可用或此列表未公开」: 404. */
    NOT_FOUND,

    /** 409: the Backend's own `error.message` when it has one, else 「状态已变化，请检查后重试」. */
    CONFLICT,

    /** 「暂时无法完成，请重试」: any other status. */
    GENERIC,

    /**
     * No answer, or one the client cannot use: the page's own fallback (the Web shows the
     * browser's raw failure text here, which a native client does not have).
     */
    FALLBACK,
}

/**
 * A failed community command or account-scoped read. [serverText] is the Backend's 409
 * `error.message`, shown verbatim as the Web does; the exception's own message never carries it.
 */
class CommandFailure(
    val kind: CommandMessage,
    val status: Int?,
    val serverText: String? = null,
) : Exception("community command failed: ${kind.name}")

/** `getAuthAccountSecurity` as 账号与安全 reads it. */
sealed interface SecurityRead {
    data class Account(val account: SecurityAccount) : SecurityRead

    /** A non-200 answer: 「登录方式暂未开放，或当前没有可用会话。」 */
    data object NotOpen : SecurityRead

    /** A thrown request: 「登录方式暂时无法读取，请重试。」 */
    data object Thrown : SecurityRead
}

/** The proof step's verify answer: its outcome and, for `reauthenticated`, the proof. */
class ProofReply(val outcome: String?, val reauth: String?) {
    override fun toString(): String = "ProofReply($outcome)"
}

/**
 * A factor command's 200 answer after the writer stored its new session (ruling 25): the applied
 * account (null when the answer's account could not be used) and how the credential was stored.
 */
data class FactorApplied(val account: SecurityAccount?, val replaced: ReplaceResult)

/** What the signed-in Settings reach; tests supply their own. */
interface AccountSettingsSources {
    /** The current account and whether it is confirmed (B10). */
    val identity: StateFlow<IdentityState>

    /**
     * True while this account's avatar save is pending and has not failed: 切换账号 names it as
     * 头像仍在保存 (ruling 14). The durable avatar save arrives with A2b slice 9; until then it
     * stays false.
     */
    val avatarSaving: StateFlow<Boolean>

    /** The identity check (重试 after 账户状态暂时无法确认，请重试。). */
    suspend fun checkIdentity()

    /** The owner's own profile (`readAuthor` with the session); failures are thrown. */
    suspend fun ownProfile(accountId: String): AuthorProfile

    /** `updateOwnPrivacy` with all four values; a failure is a [CommandFailure]. */
    suspend fun savePrivacy(privacy: AuthorPrivacy)

    /** One page of `readOwnBlocks` (20 per page); a failure is a [CommandFailure]. */
    suspend fun blocks(page: Long): AuthorPeoplePage

    /** `setBlocking` with `enabled: false`; a failure is a [CommandFailure]. */
    suspend fun unblock(targetId: String)

    /** A successful write: composed items and lists read again (ruling 15). */
    fun bumpRevision()

    suspend fun listAccounts(): AccountsListing

    suspend fun switchTo(accountId: String): SwitchResult

    suspend fun remove(accountId: String): RemoveResult

    /** Null when the store cannot be read: nothing was signed out. */
    suspend fun signOutAll(shown: AccountsView): SignOutAllDecision?

    /** B16: the asserted sign-out of the account the page shows. */
    suspend fun signOutCurrent(accountId: String): SignOutCurrentResult

    suspend fun accountSecurity(): SecurityRead

    /** The reauthentication code to [channel] (`createSignInChallenge`, purpose `reauthenticate`). */
    suspend fun sendProof(channel: AuthChannel, key: String): AuthResult<ChallengeAnswer>

    /** The new contact's code (`link` or `replace`), with the proof. */
    suspend fun sendFactor(
        replace: Boolean,
        channel: AuthChannel,
        identifier: String,
        reauth: ReauthProof,
        key: String,
    ): AuthResult<ChallengeAnswer>

    /** `verifySignInChallenge` for the proof code. It never carries the credential. */
    suspend fun verifyProof(challengeId: String, code: String, continuation: String, key: String): AuthResult<ProofReply>

    /** `completeAuthFactor`, then the credential replacement (ruling 25). */
    suspend fun completeFactor(
        challengeId: String,
        code: String,
        continuation: String,
        reauth: ReauthProof,
        expectedVersion: Long,
        key: String,
    ): AuthResult<FactorApplied>

    /** `unlinkAuthFactor`, then the credential replacement (ruling 25). */
    suspend fun unlinkFactor(channel: AuthChannel, reauth: ReauthProof, expectedVersion: Long, key: String): AuthResult<FactorApplied>

    /** A fresh RFC 4122 v4 request identity. */
    fun newKey(): String = UUID.randomUUID().toString()
}

/** The app's account Settings over the session transport. */
class PublicAccountSettingsSources(
    private val api: PublicApiAccess,
    private val transport: () -> SessionTransport,
    private val revisions: RevisionBus,
    private val io: CoroutineDispatcher,
    override val avatarSaving: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow(),
) : AccountSettingsSources {
    override val identity: StateFlow<IdentityState> get() = transport().identity

    override suspend fun checkIdentity() {
        transport().checkIdentity().await()
    }

    override suspend fun ownProfile(accountId: String): AuthorProfile =
        transport().reading { client, credential -> client.author(accountId, credential) }

    override suspend fun savePrivacy(privacy: AuthorPrivacy) = command {
        transport().write { client, credential, account ->
            client.updateOwnPrivacy(PrivacyUpdate(newKey(), privacy), credential, account)
        }
    }

    // `me/blocks` is not account-scoped on the Web: it sends no assertion.
    override suspend fun blocks(page: Long): AuthorPeoplePage = command {
        transport().write { client, credential, _ -> client.ownBlocks(page, credential) }
    }

    override suspend fun unblock(targetId: String) = command {
        transport().write { client, credential, account ->
            client.setBlocking(RelationshipUpdate(newKey(), targetId, enabled = false), credential, account)
        }
        // Ruling 15: 发现's cards revalidate after an unblock.
        revisions.requestRevalidation()
    }

    override fun bumpRevision() {
        revisions.bump()
    }

    override suspend fun listAccounts(): AccountsListing = transport().listAccounts()

    override suspend fun switchTo(accountId: String): SwitchResult = transport().switchTo(accountId)

    override suspend fun remove(accountId: String): RemoveResult = transport().remove(accountId)

    override suspend fun signOutAll(shown: AccountsView): SignOutAllDecision? = transport().signOutAll(shown)

    override suspend fun signOutCurrent(accountId: String): SignOutCurrentResult = transport().signOutCurrent(accountId)

    override suspend fun accountSecurity(): SecurityRead = withContext(io) {
        try {
            SecurityRead.Account(transport().authorized { client, credential, _ -> client.authAccountSecurity(credential) }.toReading())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: PublicApiFailure) {
            reportRefusal(failure)
            SecurityRead.NotOpen
        } catch (_: InvalidPublicApiPayload) {
            SecurityRead.NotOpen
        } catch (_: Exception) {
            SecurityRead.Thrown
        }
    }

    override suspend fun sendProof(channel: AuthChannel, key: String): AuthResult<ChallengeAnswer> = auth {
        val request = AuthChallengeRequest(channel.toWire(), AuthChallengePurpose.REAUTHENTICATE, key)
        transport().authorized { client, credential, _ -> client.createSignInChallenge(request, credential) }.toAnswer()
    }

    override suspend fun sendFactor(
        replace: Boolean,
        channel: AuthChannel,
        identifier: String,
        reauth: ReauthProof,
        key: String,
    ): AuthResult<ChallengeAnswer> = auth {
        val request = AuthChallengeRequest(
            channel = channel.toWire(),
            purpose = if (replace) AuthChallengePurpose.REPLACE else AuthChallengePurpose.LINK,
            idempotencyKey = key,
            identifier = identifier,
            reauthProof = AuthProof(reauth.value),
        )
        transport().authorized { client, credential, _ -> client.createSignInChallenge(request, credential) }.toAnswer()
    }

    override suspend fun verifyProof(challengeId: String, code: String, continuation: String, key: String): AuthResult<ProofReply> =
        auth {
            // verifySignInChallenge declares no security: no credential is sent (ruling 25).
            when (val result = api.read { it.verifySignInChallenge(AuthVerifyRequest(challengeId, code, AuthProof(continuation), key)) }) {
                is AuthVerifyResult.Reauthenticated -> ProofReply("reauthenticated", result.reauthProof.value)
                AuthVerifyResult.Unknown -> ProofReply(null, null)
                else -> ProofReply("other", null)
            }
        }

    override suspend fun completeFactor(
        challengeId: String,
        code: String,
        continuation: String,
        reauth: ReauthProof,
        expectedVersion: Long,
        key: String,
    ): AuthResult<FactorApplied> = auth {
        val request = AuthFactorCompleteRequest(
            challengeId = challengeId,
            code = code,
            continuation = AuthProof(continuation),
            reauthProof = AuthProof(reauth.value),
            expectedVersion = expectedVersion.toInt(),
            idempotencyKey = key,
        )
        val updated = transport().authorized { client, credential, _ -> client.completeAuthFactor(request, credential) }
        FactorApplied(updated.account.toReading(), transport().replaceCredential(updated.session.toGrant()))
    }

    override suspend fun unlinkFactor(
        channel: AuthChannel,
        reauth: ReauthProof,
        expectedVersion: Long,
        key: String,
    ): AuthResult<FactorApplied> = auth {
        val request = AuthUnlinkRequest(channel.toWire(), AuthProof(reauth.value), expectedVersion.toInt(), key)
        val updated = transport().authorized { client, credential, _ -> client.unlinkAuthFactor(request, credential) }
        FactorApplied(updated.account.toReading(), transport().replaceCredential(updated.session.toGrant()))
    }

    /** As on the Web, only a 403 reaches the product access watcher (B17); a 401 follows the session rules. */
    private fun reportRefusal(failure: Throwable) {
        if (failure is PublicApiFailure && failure.status == 403) api.reportFailure(failure)
    }

    /** A community call on [io]; every failure becomes a [CommandFailure] (a 403 also reaches the access gate). */
    private suspend fun <T> command(block: suspend () -> T): T = withContext(io) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            reportRefusal(failure)
            throw failure.toCommandFailure()
        }
    }

    /**
     * An auth call of 账号与安全 on [io]. A call refused before it was sent (no confirmed
     * account) reads as a thrown request (「网络暂时不可用，请稍后重试。」); a request the contract
     * would refuse is never sent and reads as unusable.
     */
    private suspend fun <T> auth(block: suspend () -> T): AuthResult<T> = withContext(io) {
        try {
            AuthResult.Done(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SessionRequired) {
            AuthResult.Failed(AuthAnswer.Thrown)
        } catch (failure: Exception) {
            reportRefusal(failure)
            failure.toAuthAnswer()?.let { AuthResult.Failed(it) } ?: AuthResult.Unusable
        }
    }
}

/** A failure as the Web's community transport words it. */
internal fun Throwable.toCommandFailure(): CommandFailure = when (this) {
    is CommandFailure -> this
    is SessionRequired -> when (refusal) {
        SessionRefusal.SIGN_IN_REQUIRED -> CommandFailure(CommandMessage.SIGN_IN_REQUIRED, 401)
        SessionRefusal.ACCOUNT_UNCONFIRMED -> CommandFailure(CommandMessage.UNCONFIRMED, 401)
    }
    is PublicApiFailure -> when (status) {
        401 -> CommandFailure(CommandMessage.SIGN_IN_REQUIRED, status)
        404 -> CommandFailure(CommandMessage.NOT_FOUND, status)
        409 -> CommandFailure(CommandMessage.CONFLICT, status, reason)
        else -> CommandFailure(CommandMessage.GENERIC, status)
    }
    is PublicApiUnreachable -> CommandFailure(CommandMessage.FALLBACK, null)
    else -> CommandFailure(CommandMessage.FALLBACK, null)
}

/** `getAuthAccountSecurity` mapped onto the 账号与安全 rules. Unfamiliar states read as UNKNOWN (D24). */
internal fun AuthAccountSecurity.toReading(): SecurityAccount =
    SecurityAccount(userId, email.toStatus(), phone.toStatus(), capabilities.email.available, capabilities.phone.available)

private fun AuthFactor.toStatus(): FactorStatus = FactorStatus(
    usable = usable,
    state = when (state) {
        AuthFactorState.UNBOUND -> FactorState.UNBOUND
        AuthFactorState.VERIFIED -> FactorState.VERIFIED
        AuthFactorState.UNAVAILABLE -> FactorState.UNAVAILABLE
        AuthFactorState.PENDING -> FactorState.PENDING
        AuthFactorState.UNKNOWN -> FactorState.UNKNOWN
    },
    version = version.toLong(),
    masked = masked,
)
