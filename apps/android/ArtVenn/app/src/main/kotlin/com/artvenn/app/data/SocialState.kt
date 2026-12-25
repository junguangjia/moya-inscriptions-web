package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.model.ContentState
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentRelationUpdate
import com.artvenn.model.RelationshipUpdate
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.RequestIdentity
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.social.AuthorHeaderApi
import com.artvenn.reading.social.AuthorHeaderStore
import com.artvenn.reading.social.ContentActionNotice
import com.artvenn.reading.social.ContentRelation
import com.artvenn.reading.social.ContentStateApi
import com.artvenn.reading.social.ContentStateStore
import com.artvenn.reading.social.ContentToggleResult
import com.artvenn.reading.social.FollowApi
import com.artvenn.reading.social.FollowResult
import com.artvenn.reading.social.PeopleCommand
import com.artvenn.reading.social.PeopleListKind
import com.artvenn.reading.social.SocialSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

// The signed-in social state in the app (A2b r7 rulings 8, 15 and 17; B21, B24 to B26): the
// per-content state store and the post header store of core-reading on the session transport,
// the follow and block commands, and the feedback each outcome shows. Every command is one
// attempt per tap with a fresh requestId and the confirmed account's assertion (ruling 8); a
// failure shows the Web's community transport copy, else its fallback.

/** The social state for the composition, as a lazy handle: nothing is built until a surface asks. */
val LocalSocialState = staticCompositionLocalOf<Lazy<SocialState>?> { null }

/** The store's reader for an identity state: the current account, checking, or unanswered (ruling 2). */
internal fun IdentityState.socialSession(): SocialSession =
    SocialSession(accountId = accountId, checking = checking, unavailable = status == IdentityStatus.UNAVAILABLE)

/**
 * The social state (ruling 15). [contents] follows the session ([SessionTransport.identity]) and
 * every revision bump that is not its own ([RevisionBus.contentRevision]); [headers] holds the
 * post headers per viewer and revision. A successful write bumps [revisions]; a block also drops
 * the author's held works ([forgetAuthor]) and makes 发现's cards revalidate. [feedback] shows
 * each outcome in the feedback bar. Runs on [scope] (the main thread in the app); every call
 * runs and decodes on the transport's dispatcher.
 */
class SocialState(
    private val transport: () -> SessionTransport,
    private val revisions: RevisionBus,
    private val feedback: () -> ContentActions,
    private val forgetAuthor: suspend (String) -> Unit,
    private val reportRefusal: (Throwable) -> Unit,
    private val scope: CoroutineScope,
    private val profiles: (() -> ProfileSources)? = null,
) {
    private val identity: StateFlow<IdentityState> get() = transport().identity

    val contents: ContentStateStore = ContentStateStore(
        scope,
        object : ContentStateApi {
            override suspend fun read(target: ContentTarget): ContentState =
                transport().reading { api, credential -> api.contentState(target.type, target.id, credential) }

            override suspend fun setLike(accountId: String, requestId: String, target: ContentTarget, enabled: Boolean) = command {
                transport().write { api, credential, account ->
                    asserted(account, accountId)
                    api.setContentLike(ContentRelationUpdate(requestId, target, enabled), credential, account)
                }
            }

            override suspend fun setFavorite(accountId: String, requestId: String, target: ContentTarget, enabled: Boolean) = command {
                transport().write { api, credential, account ->
                    asserted(account, accountId)
                    api.setContentFavorite(ContentRelationUpdate(requestId, target, enabled), credential, account)
                }
            }
        },
    )

    val headers: AuthorHeaderStore = AuthorHeaderStore(
        scope,
        AuthorHeaderApi { authorId ->
            val badge = profiles?.invoke()?.badge(authorId) ?: transport().reading { api, credential ->
                api.authorBadge(authorId, credential)
            }
            check(badge.id == authorId)
            com.artvenn.reading.social.PostAuthorHeader(
                badge.displayName, badge.studioName, identity.value.accountId == authorId, badge.following, badge.avatar,
            )
        },
        FollowApi { accountId, requestId, authorId, enabled ->
            command {
                transport().write { api, credential, account ->
                    asserted(account, accountId)
                    api.setFollowing(RelationshipUpdate(requestId, authorId, enabled), credential, account)
                }
            }
        },
    )

    /** The reader the stores serve. */
    val session: StateFlow<SocialSession> = identity.map { it.socialSession() }
        .stateIn(scope, SharingStarted.Eagerly, identity.value.socialSession())

    /** The revision headers and lists follow. */
    val revision: StateFlow<Long> get() = revisions.revision

    /** `setFollowing(enabled=false)` / `setBlocking(enabled=true)` for the own people lists (B25). */
    val peopleCommand: PeopleCommand = PeopleCommand { kind, requestId, targetId ->
        command {
            transport().write { api, credential, account ->
                when (kind) {
                    PeopleListKind.FOLLOWING -> api.setFollowing(RelationshipUpdate(requestId, targetId, false), credential, account)
                    PeopleListKind.FOLLOWERS -> api.setBlocking(RelationshipUpdate(requestId, targetId, true), credential, account)
                }
            }
        }
    }

    /** Whether this state put 撤销取消收藏 in the feedback bar (so an identity change withdraws it). */
    private var undoOffered = false

    init {
        contents.setSession(session.value)
        scope.launch {
            var shown = session.value.accountId
            session.collect { next ->
                contents.setSession(next)
                if (next.accountId != shown) {
                    shown = next.accountId
                    withdrawUndo()
                }
            }
        }
        scope.launch {
            var seen = revisions.contentRevision.value
            revisions.contentRevision.collect { value ->
                if (value != seen) {
                    seen = value
                    contents.bump()
                }
            }
        }
    }

    /** The confirmed account (writes assert it), or null. */
    val confirmedAccountId: String? get() = identity.value.confirmedAccountId

    /** Changes whenever the shown account changes (a people-list run stops then). */
    val accountEpoch: Long get() = identity.value.revision

    /** 喜欢 / 收藏 of a signed-in reader (B21): no optimistic change; the outcome's toast, if any. */
    fun toggle(target: ContentTarget, relation: ContentRelation): Job = scope.launch {
        report(contents.toggle(target, relation, nowMillis = feedback().now()))
    }

    /** An assistive 喜欢 / 收藏 named for [value]: an unknown state is read once first. */
    fun set(target: ContentTarget, relation: ContentRelation, value: Boolean): Job = scope.launch {
        report(contents.setNamed(target, relation, value, nowMillis = feedback().now()))
    }

    /**
     * The double-tap like (B23): `ensureLiked`, which likes an unliked content and never un-likes
     * (a liked one sends nothing); the outcome's toast, if any.
     */
    fun ensureLiked(target: ContentTarget): Job = scope.launch {
        report(contents.ensureLiked(target))
    }

    /** 撤销取消收藏 of a signed-in unfavorite: 已恢复收藏 on success. */
    fun undoUnfavorite(): Job = scope.launch {
        report(contents.undoUnfavorite(feedback().now()))
    }

    /**
     * 关注 / 已关注 on a post header ([enabled] null) or 关注 / 取消关注 on a profile (B24, ruling
     * 17): one follow per author at a time. Success bumps the revision (headers and the profile
     * read again); a failure shows its toast, fallback 关注未完成.
     */
    suspend fun follow(authorId: String, enabled: Boolean? = null): FollowResult {
        val account = confirmedAccountId ?: run {
            val refusal = if (identity.value.accountId == null) CommandMessage.SIGN_IN_REQUIRED else CommandMessage.UNCONFIRMED
            feedback().showSocial(SocialMessage.Failed(CommandFailure(refusal, 401), SocialFallback.FOLLOW))
            return FollowResult.Ignored
        }
        val result = headers.follow(account, authorId, enabled)
        when (result) {
            is FollowResult.Saved -> revisions.bump()
            is FollowResult.Failed -> feedback().showSocial(SocialMessage.Failed(result.cause.toCommandFailure(), SocialFallback.FOLLOW))
            FollowResult.Ignored -> Unit
        }
        return result
    }

    /** [follow] in this state's scope: the command outlives the surface that started it. */
    fun followAsync(authorId: String, enabled: Boolean? = null): Job = scope.launch { follow(authorId, enabled) }

    /** [block] in this state's scope; [onBlocked] runs after a success (the profile closes). */
    fun blockAsync(authorId: String, onBlocked: () -> Unit): Job = scope.launch { if (block(authorId)) onBlocked() }

    /**
     * 屏蔽 (B26) after its confirmation: `setBlocking(enabled=true)`. Success drops the author's held
     * works, bumps the revision and makes 发现's cards revalidate, with no toast; a failure shows
     * its toast, fallback 屏蔽未完成. True on success.
     */
    suspend fun block(authorId: String): Boolean {
        try {
            command {
                transport().write { api, credential, account ->
                    api.setBlocking(RelationshipUpdate(RequestIdentity.next(), authorId, true), credential, account)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            feedback().showSocial(SocialMessage.Failed(error.toCommandFailure(), SocialFallback.BLOCK))
            return false
        }
        blocked(authorId)
        revisions.bump()
        return true
    }

    /** A follower blocked from the own 粉丝 list: drop the author's held works; 发现 revalidates. */
    fun blockedFollower(authorId: String) {
        scope.launch { blocked(authorId) }
    }

    /** A people-list run with any success: one revision bump. */
    fun peopleChanged() {
        revisions.bump()
    }

    private suspend fun blocked(authorId: String) {
        revisions.requestRevalidation()
        forgetAuthor(authorId)
    }

    private fun report(result: ContentToggleResult) {
        val actions = feedback()
        when (result) {
            is ContentToggleResult.Saved -> {
                // The store reconciles this target. Only its membership list changed.
                revisions.relationChanged(result.relation == ContentRelation.FAVORITE)
                when (result.notice) {
                    ContentActionNotice.FAVORITE_REMOVED -> contents.snapshot.value.undo
                        ?.takeIf { it.accountId == session.value.accountId }
                        ?.let { offer ->
                            undoOffered = true
                            actions.offerAccountUndo(offer)
                        }
                    ContentActionNotice.FAVORITE_RESTORED -> withdrawUndo()
                    else -> Unit
                }
                result.notice?.let { actions.showSocial(SocialMessage.Notice(it)) }
            }
            is ContentToggleResult.Failed -> actions.showSocial(
                SocialMessage.Failed(
                    result.cause.toCommandFailure(),
                    if (result.relation == ContentRelation.LIKE) SocialFallback.LIKE else SocialFallback.FAVORITE,
                ),
            )
            is ContentToggleResult.Refused -> actions.showSocial(SocialMessage.Notice(result.notice))
            is ContentToggleResult.GuestFavorite -> actions.toggle(result.target)
            ContentToggleResult.Ignored, ContentToggleResult.AlreadyLiked, ContentToggleResult.Dropped -> Unit
        }
    }

    /**
     * The account offer of 撤销取消收藏 closes: spent, or the shown account changed (a switch, a
     * sign-out or a refused current account), as the Web clears its undo when another identity
     * is confirmed (apps/web/features/authors/author-context.tsx).
     */
    private fun withdrawUndo() {
        if (!undoOffered) return
        undoOffered = false
        feedback().withdrawAccountUndo()
    }

    /** A command; every failure becomes a [CommandFailure] (a 403 also reaches the access gate). */
    private suspend fun <T> command(block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        if (failure is PublicApiFailure && failure.status == 403) reportRefusal(failure)
        throw failure.toCommandFailure()
    }

    /** The store's account must be the one the transport asserts; otherwise nothing is sent. */
    private fun asserted(account: String, expected: String) {
        if (account != expected) throw SessionRequired(SessionRefusal.ACCOUNT_UNCONFIRMED)
    }
}
