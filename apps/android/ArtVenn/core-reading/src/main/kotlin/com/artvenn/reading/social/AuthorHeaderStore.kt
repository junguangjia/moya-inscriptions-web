package com.artvenn.reading.social

import com.artvenn.model.AuthorProfile
import com.artvenn.model.ProfileMedia
import com.artvenn.reading.RequestIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

// The post header author store and follow (r7 B24, ruling 17), ported from the module store and
// `follow` of apps/web/features/authors/feed-post-author.tsx. One store serves every post header
// of every author: one read per author and revision, a read overtaken by a newer read or a local
// follow never overwrites it, and one follow per author at a time. The profile's 关注 / 取消关注
// uses the same guard (ruling 17 adds it to the profile).

/** The header of a work post: the author's name, studio name, avatar, ownership and follow state. */
public data class PostAuthorHeader(
    public val displayName: String,
    public val studioName: String?,
    public val isOwner: Boolean,
    public val following: Boolean,
    public val avatar: ProfileMedia?,
) {
    public companion object {
        public fun of(profile: AuthorProfile): PostAuthorHeader =
            PostAuthorHeader(profile.displayName, profile.studioName, profile.isOwner, profile.following, profile.avatar)
    }
}

/** What a header shows. */
public sealed interface AuthorHeaderLookup {
    /** No answer yet for this reader: the header waits (`undefined`). */
    public data object Loading : AuthorHeaderLookup

    /** The author could not be read and no earlier header exists: a bare header (查看作者, no follow). */
    public data object Unavailable : AuthorHeaderLookup

    public data class Known(public val header: PostAuthorHeader) : AuthorHeaderLookup
}

/** `readAuthor`; throws on any failure. */
public fun interface AuthorHeaderApi {
    public suspend fun read(authorId: String): AuthorProfile
}

/** `setFollowing` for [accountId] (its `x-author-account`), one attempt per tap; throws on failure. */
public fun interface FollowApi {
    public suspend fun setFollowing(accountId: String, requestId: String, authorId: String, enabled: Boolean)
}

/** The outcome of a follow tap. */
public sealed interface FollowResult {
    /** Ignored: a follow for this author is running, or the header is not known yet. */
    public data object Ignored : FollowResult

    /** Followed or unfollowed: every header of the author shows [following]; the app bumps the revision. */
    public data class Saved(public val following: Boolean) : FollowResult

    /** Failed: toast [cause]'s mapped message, fallback 关注未完成. Nothing changes. */
    public data class Failed(public val cause: Exception) : FollowResult
}

/** One stored header: [revision] is the revision it was read for; a null [value] is a bare header. */
public data class AuthorHeaderEntry(public val revision: Long, public val value: PostAuthorHeader?)

/** The published state: the [viewer] scope it belongs to, the headers, and the authors with a follow under way. */
public data class AuthorHeaderState(
    public val viewer: String? = null,
    public val headers: Map<String, AuthorHeaderEntry> = emptyMap(),
    public val following: Set<String> = emptySet(),
) {
    public fun lookup(viewer: String, authorId: String): AuthorHeaderLookup {
        if (this.viewer != viewer) return AuthorHeaderLookup.Loading
        val entry = headers[authorId] ?: return AuthorHeaderLookup.Loading
        return entry.value?.let(AuthorHeaderLookup::Known) ?: AuthorHeaderLookup.Unavailable
    }

    /** A follow for [authorId] is running (`aria-busy`; the button is disabled). */
    public fun isFollowing(authorId: String): Boolean = authorId in following
}

/** Whether the header shows 关注 / 已关注: signed in, not the reader's own post, and the author is known. */
public object FollowVisibility {
    public fun showsHeaderFollow(viewerId: String?, authorId: String, header: PostAuthorHeader?): Boolean =
        viewerId != null && viewerId != authorId && header != null && !header.isOwner
}

/**
 * The header store. Call [load] whenever a header composes and whenever the revision changes
 * for a composed header (nothing loads while the identity is checked or unavailable). [viewer]
 * is the account id, or `guest`. A change of viewer drops every header.
 */
public class AuthorHeaderStore(
    private val scope: CoroutineScope,
    private val api: AuthorHeaderApi,
    private val follow: FollowApi,
    private val requestId: () -> String = RequestIdentity::next,
) {
    private val lock = Any()
    private val mutable = MutableStateFlow(AuthorHeaderState())
    public val state: StateFlow<AuthorHeaderState> = mutable.asStateFlow()
    private val pending = HashSet<String>()
    private val latest = HashMap<String, Long>()
    private var sequence = 0L

    /** Reads [authorId] for [revision] unless it already has that revision or such a read is under way. */
    public fun load(viewer: String, revision: Long, authorId: String): Job? {
        val sequenceNumber: Long
        val key = "$revision:$authorId"
        synchronized(lock) {
            resetFor(viewer)
            if (mutable.value.headers[authorId]?.revision == revision) return null
            if (!pending.add(key)) return null
            sequenceNumber = ++sequence
            latest[authorId] = sequenceNumber
        }
        return scope.launch {
            val value = try {
                PostAuthorHeader.of(api.read(authorId))
            } catch (cancelled: CancellationException) {
                synchronized(lock) { pending.remove(key) }
                throw cancelled
            } catch (_: Exception) {
                // An unavailable author keeps the last known header, else a bare one.
                synchronized(lock) { mutable.value.headers[authorId]?.value }
            }
            synchronized(lock) {
                if (mutable.value.viewer != viewer) return@launch
                pending.remove(key)
                if (latest[authorId] != sequenceNumber) return@launch
                val state = mutable.value
                mutable.value = state.copy(headers = state.headers + (authorId to AuthorHeaderEntry(revision, value)))
            }
        }
    }

    /**
     * 关注 / 已关注 on a header ([enabled] null: the opposite of the header's state), or the
     * profile's 关注 / 取消关注 ([enabled] given). Not optimistic: on success every header of the
     * author shows the new state at once and a read from before it can never overwrite it.
     */
    public suspend fun follow(accountId: String, authorId: String, enabled: Boolean? = null): FollowResult {
        val value = synchronized(lock) {
            val state = mutable.value
            if (authorId in state.following) return FollowResult.Ignored
            val header = if (state.viewer == accountId) state.headers[authorId]?.value else null
            val next = enabled ?: header?.following?.not() ?: return FollowResult.Ignored
            mutable.value = state.copy(following = state.following + authorId)
            next
        }
        try {
            follow.setFollowing(accountId, requestId(), authorId, value)
            synchronized(lock) {
                val state = mutable.value
                val entry = state.headers[authorId]
                val header = entry?.value
                if (state.viewer == accountId && entry != null && header != null) {
                    latest[authorId] = ++sequence
                    mutable.value = state.copy(headers = state.headers + (authorId to entry.copy(value = header.copy(following = value))))
                }
            }
            return FollowResult.Saved(value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return FollowResult.Failed(error)
        } finally {
            synchronized(lock) { mutable.value = mutable.value.let { it.copy(following = it.following - authorId) } }
        }
    }

    private fun resetFor(viewer: String) {
        if (mutable.value.viewer == viewer) return
        mutable.value = AuthorHeaderState(viewer = viewer)
        pending.clear()
        latest.clear()
    }
}
