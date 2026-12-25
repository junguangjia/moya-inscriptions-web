package com.artvenn.app.settings

import com.artvenn.app.data.AccountSettingsSources
import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.CommandFailure
import com.artvenn.app.data.FactorApplied
import com.artvenn.app.data.ProofReply
import com.artvenn.app.data.SecurityRead
import com.artvenn.model.AuthorPeoplePage
import com.artvenn.model.AuthorPerson
import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.AuthorProfile
import com.artvenn.model.AuthorTotals
import com.artvenn.model.ListPrivacy
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AccountRow
import com.artvenn.reading.account.AccountsListing
import com.artvenn.reading.account.AccountsView
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.ChallengeAnswer
import com.artvenn.reading.account.FactorState
import com.artvenn.reading.account.FactorStatus
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.ReauthProof
import com.artvenn.reading.account.RemoveResult
import com.artvenn.reading.account.ReplaceResult
import com.artvenn.reading.account.SecurityAccount
import com.artvenn.reading.account.SignOutAllDecision
import com.artvenn.reading.account.SignOutCurrentResult
import com.artvenn.reading.account.SwitchResult
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

internal val OWNER_ID = "user-" + "1".repeat(32)
internal val OTHER_ID = "user-" + "2".repeat(32)
internal val THIRD_ID = "user-" + "3".repeat(32)
internal val BLOCKED_ID = "user-" + "4".repeat(32)
internal const val SYNTHETIC_CONTINUATION = "synthetic_continuation"
internal const val SYNTHETIC_REAUTH = "synthetic_reauth"
internal val CHALLENGE = "challenge-" + "c".repeat(32)
internal val FACTOR_CHALLENGE = "challenge-" + "d".repeat(32)

internal val ownerAccount = AccountProfile(OWNER_ID, "owner", "主人甲", "听雨斋")
internal val otherAccount = AccountProfile(OTHER_ID, "other", "乙")

internal fun identity(accountId: String?, status: IdentityStatus, sequence: Long = 1): IdentityState =
    IdentityState(accountId, if (accountId == OWNER_ID) ownerAccount else null, status, revision = 1, sequence = sequence)

internal fun ownProfile(
    id: String = OWNER_ID,
    privacy: AuthorPrivacy = AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.PRIVATE, ListPrivacy.PRIVATE, ListPrivacy.PUBLIC),
    owner: Boolean = true,
) = AuthorProfile(
    id = id,
    handle = "owner",
    displayName = "主人甲",
    bio = "",
    avatar = null,
    isOwner = owner,
    following = false,
    privacy = privacy,
    totals = AuthorTotals(0, 0, 0, 0, 0),
    nextAvatarChangeAt = null,
)

internal fun blocked(index: Int) = AuthorPerson("user-" + index.toString().padStart(32, 'b'), "blocked$index", "屏蔽$index", null)

internal fun factor(state: FactorState, usable: Boolean, masked: String?, version: Long = 2) = FactorStatus(usable, state, version, masked)

/** An owner with a verified email and an unbound phone, both channels available. */
internal fun securityAccount(
    email: FactorStatus = factor(FactorState.VERIFIED, true, "m***@example.test", 3),
    phone: FactorStatus = factor(FactorState.UNBOUND, false, null, 0),
    userId: String = OWNER_ID,
) = SecurityAccount(userId, email, phone, emailCapability = true, phoneCapability = true)

internal fun challengeAnswer(id: String = CHALLENGE, masked: String = "m***@example.test", resendAt: String? = null) =
    ChallengeAnswer(id, masked, resendAt, SYNTHETIC_CONTINUATION)

/** One recorded factor command: its key and its main inputs. */
internal data class FactorCall(val kind: String, val key: String, val code: String?, val channel: AuthChannel?)

/**
 * Scripted account sources. Each answer list is consumed in order (the last one repeats); a
 * [gate] holds the next answer of that call until completed.
 */
internal class FakeAccountSettingsSources(
    initial: IdentityState = identity(OWNER_ID, IdentityStatus.CONFIRMED),
) : AccountSettingsSources {
    override val identity = MutableStateFlow(initial)
    override val avatarSaving = MutableStateFlow(false)
    private val keys = AtomicInteger()

    val checks = AtomicInteger()
    val profiles = ArrayDeque<Result<AuthorProfile>>(listOf(Result.success(ownProfile())))
    val profileReads = AtomicInteger()
    val privacyWrites = CopyOnWriteArrayList<AuthorPrivacy>()
    var privacyFailure: CommandFailure? = null
    var privacyGate: CompletableDeferred<Unit>? = null
    val blockPages = ArrayDeque<Result<AuthorPeoplePage>>()
    val blockReads = CopyOnWriteArrayList<Long>()
    val unblocks = CopyOnWriteArrayList<String>()
    var unblockFailure: CommandFailure? = null
    val revisions = AtomicInteger()
    val listings = ArrayDeque<AccountsListing>()
    val listReads = AtomicInteger()
    var switchResult: SwitchResult = SwitchResult.Unavailable
    val switches = CopyOnWriteArrayList<String>()
    var removeResult: RemoveResult = RemoveResult.REMOVED
    val removals = CopyOnWriteArrayList<String>()
    var signOutAllDecision: SignOutAllDecision? = SignOutAllDecision.ResetSignedOut(null)
    val signOutAllShown = CopyOnWriteArrayList<AccountsView>()
    var signOutResult = SignOutCurrentResult.SIGNED_OUT
    val signOuts = CopyOnWriteArrayList<String>()
    val securityReads = ArrayDeque<SecurityRead>(listOf(SecurityRead.Account(securityAccount())))
    val securityCount = AtomicInteger()
    val proofs = ArrayDeque<AuthResult<ChallengeAnswer>>(listOf(AuthResult.Done(challengeAnswer())))
    val proofCalls = CopyOnWriteArrayList<AuthChannel>()
    val factorChallenges = ArrayDeque<AuthResult<ChallengeAnswer>>(listOf(AuthResult.Done(challengeAnswer(FACTOR_CHALLENGE, "n***@example.test"))))
    val factorChallengeCalls = CopyOnWriteArrayList<Pair<Boolean, String>>()
    val verifies = ArrayDeque<AuthResult<ProofReply>>(listOf(AuthResult.Done(ProofReply("reauthenticated", SYNTHETIC_REAUTH))))
    val verifyCalls = CopyOnWriteArrayList<String>()
    val completes = ArrayDeque<AuthResult<FactorApplied>>()
    val unlinks = ArrayDeque<AuthResult<FactorApplied>>()
    val factorCalls = CopyOnWriteArrayList<FactorCall>()

    private fun <T> ArrayDeque<T>.next(): T = if (size > 1) removeFirst() else first()

    override suspend fun checkIdentity() {
        checks.incrementAndGet()
    }

    override suspend fun ownProfile(accountId: String): AuthorProfile {
        profileReads.incrementAndGet()
        return profiles.next().getOrThrow()
    }

    override suspend fun savePrivacy(privacy: AuthorPrivacy) {
        privacyWrites += privacy
        privacyGate?.await()
        privacyFailure?.let { throw it }
    }

    override suspend fun blocks(page: Long): AuthorPeoplePage {
        blockReads += page
        return blockPages.next().getOrThrow()
    }

    override suspend fun unblock(targetId: String) {
        unblocks += targetId
        unblockFailure?.let { throw it }
    }

    override fun bumpRevision() {
        revisions.incrementAndGet()
    }

    override suspend fun listAccounts(): AccountsListing {
        listReads.incrementAndGet()
        return listings.next()
    }

    override suspend fun switchTo(accountId: String): SwitchResult {
        switches += accountId
        return switchResult
    }

    override suspend fun remove(accountId: String): RemoveResult {
        removals += accountId
        return removeResult
    }

    override suspend fun signOutAll(shown: AccountsView): SignOutAllDecision? {
        signOutAllShown += shown
        return signOutAllDecision
    }

    override suspend fun signOutCurrent(accountId: String): SignOutCurrentResult {
        signOuts += accountId
        return signOutResult
    }

    override suspend fun accountSecurity(): SecurityRead {
        securityCount.incrementAndGet()
        return securityReads.next()
    }

    override suspend fun sendProof(channel: AuthChannel, key: String): AuthResult<ChallengeAnswer> {
        proofCalls += channel
        return proofs.next()
    }

    override suspend fun sendFactor(
        replace: Boolean,
        channel: AuthChannel,
        identifier: String,
        reauth: ReauthProof,
        key: String,
    ): AuthResult<ChallengeAnswer> {
        factorChallengeCalls += replace to identifier
        return factorChallenges.next()
    }

    override suspend fun verifyProof(challengeId: String, code: String, continuation: String, key: String): AuthResult<ProofReply> {
        verifyCalls += code
        return verifies.next()
    }

    override suspend fun completeFactor(
        challengeId: String,
        code: String,
        continuation: String,
        reauth: ReauthProof,
        expectedVersion: Long,
        key: String,
    ): AuthResult<FactorApplied> {
        factorCalls += FactorCall("complete", key, code, null)
        return completes.next()
    }

    override suspend fun unlinkFactor(channel: AuthChannel, reauth: ReauthProof, expectedVersion: Long, key: String): AuthResult<FactorApplied> {
        factorCalls += FactorCall("unlink", key, null, channel)
        return unlinks.next()
    }

    override fun newKey(): String = "00000000-0000-4000-8000-" + keys.incrementAndGet().toString().padStart(12, '0')
}

internal fun applied(account: SecurityAccount? = securityAccount(), replaced: ReplaceResult = ReplaceResult.REPLACED) =
    AuthResult.Done(FactorApplied(account, replaced))

internal fun view(current: AccountProfile?, vararg others: AccountRow) = AccountsView(current, others.toList())

internal fun blocksPage(total: Int, page: Long, vararg people: AuthorPerson) = AuthorPeoplePage(people.toList(), total, page, 20)
