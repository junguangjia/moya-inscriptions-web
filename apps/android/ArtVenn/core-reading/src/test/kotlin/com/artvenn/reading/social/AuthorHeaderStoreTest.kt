package com.artvenn.reading.social

import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.AuthorProfile
import com.artvenn.model.AuthorTotals
import com.artvenn.model.ListPrivacy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The post header store and follow (r7 B24, ruling 17), ported from the logic cases of
 * apps/web/features/authors/feed-post-author.test.tsx: "reads each distinct author once for
 * every post of that author", "follows in place and updates every post of that author", "never
 * lets a profile read from before a follow overwrite it", "keeps the follow state and reports a
 * failed follow", "offers no follow on the viewer's own posts", "offers no follow to a guest"
 * and "keeps a bare header when the author cannot be read". The avatar rendition and profile
 * navigation cases are UI cases. The in-flight guard shared with the profile button is ruling 17.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthorHeaderStoreTest {
    private fun user(n: Int) = "user-" + n.toString().repeat(32)

    private fun profile(following: Boolean = false, isOwner: Boolean = false) = AuthorProfile(
        id = user(9),
        handle = "synthetic-author",
        displayName = "墨池拾遗",
        bio = "",
        avatar = null,
        isOwner = isOwner,
        following = following,
        privacy = AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PRIVATE, ListPrivacy.PRIVATE),
        totals = AuthorTotals(0, 0, 0, null, null),
        nextAvatarChangeAt = null,
    )

    private class Reads(var answer: suspend (String) -> AuthorProfile) : AuthorHeaderApi {
        val calls = mutableListOf<String>()

        override suspend fun read(authorId: String): PostAuthorHeader {
            calls += authorId
            return PostAuthorHeader.of(answer(authorId))
        }
    }

    private class Follows(var answer: suspend () -> Unit = {}) : FollowApi {
        val calls = mutableListOf<List<Any>>()

        override suspend fun setFollowing(accountId: String, requestId: String, authorId: String, enabled: Boolean) {
            calls += listOf(accountId, requestId, authorId, enabled)
            answer()
        }
    }

    private fun TestScope.store(reads: Reads, follows: Follows = Follows()) =
        AuthorHeaderStore(backgroundScope, reads, follows) { "request-1" }

    private fun AuthorHeaderStore.header(viewer: String, authorId: String) =
        (state.value.lookup(viewer, authorId) as? AuthorHeaderLookup.Known)?.header

    // "reads each distinct author once for every post of that author"
    @Test
    fun readsEachAuthorOncePerRevision() = runTest {
        val reads = Reads { profile() }
        val store = store(reads)
        assertEquals(AuthorHeaderLookup.Loading, store.state.value.lookup(user(1), user(2)))
        store.load(user(1), 0, user(2))
        store.load(user(1), 0, user(2))
        runCurrent()
        store.load(user(1), 0, user(2))
        assertEquals(listOf(user(2)), reads.calls)
        assertEquals("墨池拾遗", store.header(user(1), user(2))?.displayName)
        // A new revision reads once more, showing the previous header meanwhile.
        store.load(user(1), 1, user(2))
        assertEquals("墨池拾遗", store.header(user(1), user(2))?.displayName)
        runCurrent()
        assertEquals(2, reads.calls.size)
    }

    // "follows in place and updates every post of that author"
    @Test
    fun followsInPlaceForEveryPostOfTheAuthor() = runTest {
        val follows = Follows()
        val store = store(Reads { profile() }, follows)
        store.load(user(5), 0, user(6))
        runCurrent()
        assertEquals(FollowResult.Saved(true), store.follow(user(5), user(6)))
        assertEquals(listOf(listOf<Any>(user(5), "request-1", user(6), true)), follows.calls)
        assertTrue(store.header(user(5), user(6))!!.following)
        // Following again unfollows.
        assertEquals(FollowResult.Saved(false), store.follow(user(5), user(6)))
        assertFalse(store.header(user(5), user(6))!!.following)
    }

    // "never lets a profile read from before a follow overwrite it"
    @Test
    fun aReadFromBeforeAFollowNeverOverwritesIt() = runTest {
        val reads = Reads { profile() }
        val store = store(reads)
        store.load(user(4), 0, user(5))
        runCurrent()
        val stale = CompletableDeferred<AuthorProfile>()
        reads.answer = { stale.await() }
        // A like bumps the revision: a refetch starts and is still in flight.
        store.load(user(4), 1, user(5))
        runCurrent()
        assertEquals(FollowResult.Saved(true), store.follow(user(4), user(5)))
        assertTrue(store.header(user(4), user(5))!!.following)
        stale.complete(profile(following = false))
        runCurrent()
        assertTrue(store.header(user(4), user(5))!!.following)
    }

    // "keeps the follow state and reports a failed follow"
    @Test
    fun aFailedFollowChangesNothing() = runTest {
        val failure = IllegalStateException("关注未完成")
        val store = store(Reads { profile() }, Follows { throw failure })
        store.load(user(7), 0, user(8))
        runCurrent()
        assertEquals(FollowResult.Failed(failure), store.follow(user(7), user(8)))
        assertFalse(store.header(user(7), user(8))!!.following)
        assertFalse(store.state.value.isFollowing(user(8)))
    }

    // "offers no follow on the viewer's own posts" and "offers no follow to a guest"
    @Test
    fun offersNoFollowToTheAuthorOrAGuest() {
        val other = PostAuthorHeader.of(profile())
        val own = PostAuthorHeader.of(profile(isOwner = true))
        assertTrue(FollowVisibility.showsHeaderFollow(user(1), user(2), other))
        assertFalse(FollowVisibility.showsHeaderFollow(user(1), user(2), own))
        assertFalse(FollowVisibility.showsHeaderFollow(user(2), user(2), other))
        assertFalse(FollowVisibility.showsHeaderFollow(null, user(2), other))
        assertFalse(FollowVisibility.showsHeaderFollow(user(1), user(2), null))
    }

    // "keeps a bare header when the author cannot be read" (and an unavailable author keeps its last header)
    @Test
    fun keepsABareOrTheLastHeaderWhenTheAuthorCannotBeRead() = runTest {
        val reads = Reads { throw IllegalStateException("unavailable") }
        val store = store(reads)
        store.load(user(1), 0, user(3))
        runCurrent()
        assertEquals(AuthorHeaderLookup.Unavailable, store.state.value.lookup(user(1), user(3)))
        assertEquals(FollowResult.Ignored, store.follow(user(1), user(3)))
        reads.answer = { profile() }
        store.load(user(1), 1, user(3))
        runCurrent()
        reads.answer = { throw IllegalStateException("unavailable") }
        store.load(user(1), 2, user(3))
        runCurrent()
        assertEquals("墨池拾遗", store.header(user(1), user(3))?.displayName)
        assertEquals(2L, store.state.value.headers.getValue(user(3)).revision)
    }

    // Ruling 17: one follow per author at a time, shared by the headers and the profile button.
    @Test
    fun guardsAFollowInFlight() = runTest {
        val gate = CompletableDeferred<Unit>()
        val follows = Follows { gate.await() }
        val store = store(Reads { profile() }, follows)
        store.load(user(1), 0, user(2))
        runCurrent()
        val first = async { store.follow(user(1), user(2)) }
        runCurrent()
        assertTrue(store.state.value.isFollowing(user(2)))
        assertEquals(FollowResult.Ignored, store.follow(user(1), user(2)))
        assertEquals(FollowResult.Ignored, store.follow(user(1), user(2), enabled = false))
        gate.complete(Unit)
        assertEquals(FollowResult.Saved(true), first.await())
        assertFalse(store.state.value.isFollowing(user(2)))
        assertEquals(1, follows.calls.size)
        // The profile states its own value, even for an author no header has read.
        follows.answer = {}
        assertEquals(FollowResult.Saved(true), store.follow(user(1), user(3), enabled = true))
        assertNull(store.header(user(1), user(3)))
    }

    // A different viewer drops every header and its late reads.
    @Test
    fun aViewerChangeDropsEveryHeader() = runTest {
        val gate = CompletableDeferred<AuthorProfile>()
        val reads = Reads { gate.await() }
        val store = store(reads)
        store.load(user(1), 0, user(2))
        runCurrent()
        reads.answer = { profile(following = true) }
        store.load("guest", 0, user(2))
        runCurrent()
        gate.complete(profile())
        runCurrent()
        assertEquals("guest", store.state.value.viewer)
        assertEquals(true, store.header("guest", user(2))?.following)
        assertIs<AuthorHeaderLookup.Loading>(store.state.value.lookup(user(1), user(2)))
    }
}
