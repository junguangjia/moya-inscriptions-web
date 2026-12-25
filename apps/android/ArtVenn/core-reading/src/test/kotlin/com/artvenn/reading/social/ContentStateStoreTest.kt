package com.artvenn.reading.social

import com.artvenn.model.ContentState
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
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
 * The per-content state store (r7 ruling 15, B21), ported from
 * apps/web/features/authors/content-actions.test.tsx: "Detail reaction totals" (4 cases), the
 * logic of "shares one controller with double tap and never un-likes an already liked work",
 * and "useContentActions like helpers" (8 cases). The guest Detail sign-in navigation case is a
 * UI case (slice 8). The native cases follow ruling 15 (keyed by account, composed-only
 * re-reads, no bump on a same-account re-check), the single-flight guard and the account-bound
 * 6 s undo of author-context.tsx (with ruling 17's 已取消收藏).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContentStateStoreTest {
    private val target = ContentTarget(ContentTargetType.CATALOG, "catalog-test")
    private val other = ContentTarget(ContentTargetType.CATALOG, "catalog-other")
    private val viewer = "user-" + "1".repeat(32)
    private val second = "user-" + "2".repeat(32)
    private val signedIn = SocialSession(viewer)

    private fun snapshot(
        favorite: Boolean = false,
        liked: Boolean = false,
        favoriteCount: Long = 0,
        likeCount: Long = 0,
        commentCount: Long = 0,
    ) = ContentState(favorite, liked, favoriteCount, likeCount, commentCount)

    private class Command(val accountId: String, val requestId: String, val target: ContentTarget, val enabled: Boolean)

    private inner class Api : ContentStateApi {
        var state: suspend (ContentTarget) -> ContentState = { snapshot() }
        var like: suspend (Boolean) -> Unit = {}
        var favorite: suspend (Boolean) -> Unit = {}
        val reads = mutableListOf<ContentTarget>()
        val likes = mutableListOf<Command>()
        val favorites = mutableListOf<Command>()

        override suspend fun read(target: ContentTarget): ContentState {
            reads += target
            return state(target)
        }

        override suspend fun setLike(accountId: String, requestId: String, target: ContentTarget, enabled: Boolean) {
            likes += Command(accountId, requestId, target, enabled)
            like(enabled)
        }

        override suspend fun setFavorite(accountId: String, requestId: String, target: ContentTarget, enabled: Boolean) {
            favorites += Command(accountId, requestId, target, enabled)
            favorite(enabled)
        }
    }

    private class Ids {
        var next = 0
        fun next(): String = "request-${next++}"
    }

    private fun TestScope.store(api: Api, session: SocialSession = signedIn, ids: Ids = Ids()): ContentStateStore =
        ContentStateStore(backgroundScope, api, ids::next).also { it.setSession(session) }

    // "hides zero totals and renders exact server totals beside the symbols"
    @Test
    fun hidesZeroTotalsAndShowsExactServerTotals() = runTest {
        val api = Api().apply { state = { snapshot(favoriteCount = 12, likeCount = 1234) } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        val view = store.state(target)
        assertEquals(12L, view.shownFavoriteCount)
        assertEquals(1234L, view.shownLikeCount)
        assertNull(view.shownCommentCount)
        assertNull(ContentCounts.shown(0))
        assertNull(ContentCounts.shown(null))
    }

    // "updates a successful toggle then confirms the actual aggregate, and hides zero again"
    @Test
    fun confirmsTheActualAggregateAfterAToggleAndHidesZeroAgain() = runTest {
        val api = Api()
        val store = store(api)
        store.compose(target)
        runCurrent()
        assertNull(store.state(target).shownFavoriteCount)
        api.state = { snapshot(favorite = true, favoriteCount = 2) }
        assertEquals(ContentToggleResult.Saved(ContentRelation.FAVORITE, true), store.toggle(target, ContentRelation.FAVORITE))
        assertEquals(2L, store.state(target).shownFavoriteCount)
        assertTrue(store.state(target).favorite)
        api.state = { snapshot() }
        val off = store.toggle(target, ContentRelation.FAVORITE, nowMillis = 1_000)
        // Ruling 17: a signed-in unfavorite says 已取消收藏 beside 撤销取消收藏.
        assertEquals(ContentToggleResult.Saved(ContentRelation.FAVORITE, false, ContentActionNotice.FAVORITE_REMOVED), off)
        assertNull(store.state(target).shownFavoriteCount)
        assertEquals(FavoriteUndoOffer(target, viewer, 7_000), store.snapshot.value.undo)
        assertEquals(listOf(true, false), api.favorites.map { it.enabled })
        assertEquals(listOf(viewer, viewer), api.favorites.map { it.accountId })
        // One attempt per tap, each with a fresh request id (ruling 8).
        assertEquals(2, api.favorites.map { it.requestId }.toSet().size)
    }

    // "never invents a total for a failed toggle or an unavailable read-back"
    @Test
    fun neverInventsATotal() = runTest {
        val api = Api().apply { state = { snapshot(likeCount = 3) } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        val failure = IllegalStateException("synthetic failure")
        api.like = { throw failure }
        assertEquals(ContentToggleResult.Failed(ContentRelation.LIKE, failure), store.toggle(target, ContentRelation.LIKE))
        assertFalse(store.state(target).liked)
        assertEquals(3L, store.state(target).shownLikeCount)
        api.like = {}
        api.state = { throw IllegalStateException("offline") }
        assertIs<ContentToggleResult.Saved>(store.toggle(target, ContentRelation.LIKE))
        assertTrue(store.state(target).liked)
        assertNull(store.state(target).likeCount)
    }

    // "loads aggregate counts for guests while local favorites do not inflate server totals"
    @Test
    fun guestDetailReadsCountsAndDeviceFavoritesNeverInflateThem() = runTest {
        val api = Api().apply { state = { snapshot(favoriteCount = 4, likeCount = 6) } }
        val store = store(api, SocialSession())
        // A guest card or row reads nothing; the Detail actions read the counts.
        store.compose(other)
        store.compose(target, includeGuestCounts = true)
        runCurrent()
        assertEquals(listOf(target), api.reads)
        assertTrue(store.state(other).known)
        assertEquals(4L, store.state(target).shownFavoriteCount)
        assertEquals(6L, store.state(target).shownLikeCount)
        val result = store.toggle(target, ContentRelation.FAVORITE)
        assertEquals(ContentToggleResult.GuestFavorite(target, true), result)
        assertEquals(emptyList(), api.favorites.map { it.target })
        store.setGuestFavorites(listOf(target))
        assertTrue(store.state(target).favorite)
        assertEquals(4L, store.state(target).shownFavoriteCount)
        assertFalse(store.state(target).busy)
    }

    // "shares one controller with double tap and never un-likes an already liked work"
    @Test
    fun doubleTapSharesTheStateAndNeverUnlikes() = runTest {
        val api = Api()
        val store = store(api)
        store.compose(target)
        store.compose(target)
        runCurrent()
        assertEquals(1, api.reads.size)
        api.state = { snapshot(liked = true, likeCount = 1) }
        assertIs<ContentToggleResult.Saved>(store.ensureLiked(target))
        assertEquals(listOf(true), api.likes.map { it.enabled })
        assertTrue(store.state(target).liked)
        assertEquals(ContentToggleResult.AlreadyLiked, store.ensureLiked(target))
        assertEquals(1, api.likes.size)
    }

    // "ensureLiked likes an unliked item once with an explicit true"
    @Test
    fun ensureLikedLikesOnceWithAnExplicitTrue() = runTest {
        val api = Api()
        val store = store(api)
        store.compose(target)
        runCurrent()
        assertFalse(store.state(target).liked)
        api.state = { snapshot(liked = true, likeCount = 1) }
        assertEquals(ContentToggleResult.Saved(ContentRelation.LIKE, true), store.ensureLiked(target))
        assertEquals(1, api.likes.size)
        assertEquals(target, api.likes.single().target)
        assertTrue(api.likes.single().enabled)
        assertTrue(api.favorites.isEmpty())
        assertTrue(store.state(target).liked)
        assertEquals(1L, store.state(target).likeCount)
        assertEquals(ContentToggleResult.AlreadyLiked, store.ensureLiked(target))
        assertEquals(1, api.likes.size)
    }

    // "ensureLiked never un-likes a liked item and sends nothing"
    @Test
    fun ensureLikedNeverUnlikesAndSendsNothing() = runTest {
        val api = Api().apply { state = { snapshot(liked = true, likeCount = 5) } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        val reads = api.reads.size
        assertEquals(ContentToggleResult.AlreadyLiked, store.ensureLiked(target))
        assertTrue(api.likes.isEmpty())
        assertEquals(reads, api.reads.size)
        assertTrue(store.state(target).liked)
        assertFalse(store.state(target).busy)
    }

    // "ensureLiked for a guest ends at the sign-in notice without a read-back"
    @Test
    fun guestEnsureLikedEndsAtTheSignInNotice() = runTest {
        val api = Api()
        val store = store(api, SocialSession())
        store.compose(target)
        runCurrent()
        assertFalse(store.state(target).canLike)
        assertEquals(ContentToggleResult.Refused(ContentActionNotice.SIGN_IN_TO_LIKE), store.ensureLiked(target))
        assertTrue(api.likes.isEmpty())
        assertTrue(api.reads.isEmpty())
        assertFalse(store.state(target).liked)
    }

    // "canLike is false for a guest even with a known state"
    @Test
    fun canLikeIsFalseForAGuest() = runTest {
        val store = store(Api(), SocialSession())
        assertTrue(store.state(target).known)
        assertFalse(store.state(target).canLike)
    }

    // "canLike waits for the signed-in state to be known"
    @Test
    fun canLikeWaitsForTheStateToBeKnown() = runTest {
        val pending = CompletableDeferred<ContentState>()
        val api = Api().apply { state = { pending.await() } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        assertFalse(store.state(target).known)
        assertFalse(store.state(target).canLike)
        assertFalse(store.state(target).ready)
        // A toggle before the state is known is refused with 内容状态尚未确认，请稍后重试.
        assertEquals(ContentToggleResult.Refused(ContentActionNotice.STATE_UNKNOWN), store.toggle(target, ContentRelation.LIKE))
        pending.complete(snapshot())
        runCurrent()
        assertTrue(store.state(target).known)
        assertTrue(store.state(target).canLike)
        assertTrue(store.state(target).ready)
    }

    // "canLike is false while the session is still being checked"
    @Test
    fun canLikeIsFalseWhileCheckingAndNothingIsRead() = runTest {
        val api = Api()
        val store = store(api, SocialSession(viewer, checking = true))
        store.compose(target)
        runCurrent()
        assertFalse(store.state(target).canLike)
        assertTrue(api.reads.isEmpty())
        // When the check confirms the same account, the due read runs.
        store.setSession(signedIn)
        runCurrent()
        assertEquals(listOf(target), api.reads)
        assertTrue(store.state(target).canLike)
    }

    // "canLike is false while a like is in flight" (and the single-flight guard)
    @Test
    fun canLikeIsFalseWhileALikeIsInFlight() = runTest {
        val saving = CompletableDeferred<Unit>()
        val api = Api()
        val store = store(api)
        store.compose(target)
        runCurrent()
        assertTrue(store.state(target).canLike)
        api.like = { saving.await() }
        val done = async { store.ensureLiked(target) }
        runCurrent()
        assertTrue(store.state(target).busy)
        assertEquals(ContentRelation.LIKE, store.state(target).pending)
        assertFalse(store.state(target).canLike)
        assertFalse(store.state(target).ready)
        // A second tap while the command runs does nothing: no queue, no toast.
        assertEquals(ContentToggleResult.Ignored, store.toggle(target, ContentRelation.FAVORITE))
        assertTrue(api.favorites.isEmpty())
        saving.complete(Unit)
        assertIs<ContentToggleResult.Saved>(done.await())
        assertFalse(store.state(target).busy)
        assertTrue(store.state(target).canLike)
    }

    // "exposes the state's aggregates, including the comment total, on the environment"
    @Test
    fun exposesTheAggregatesIncludingTheCommentTotal() = runTest {
        val api = Api().apply { state = { snapshot(commentCount = 7, likeCount = 3, favoriteCount = 2) } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        val view = store.state(target)
        assertEquals(7L, view.commentCount)
        assertEquals(3L, view.likeCount)
        assertEquals(2L, view.favoriteCount)
        assertTrue(view.ready)
    }

    @Test
    fun everyHoldChecksOnlyItsOwnTargetAndRequiresANewAnswerBeforeToggling() = runTest {
        val api = Api().apply { state = { snapshot(liked = true, favorite = true, favoriteCount = 9) } }
        val store = store(api)
        store.compose(other)
        store.confirmForHold(target)
        runCurrent()
        assertTrue(store.state(target).ready)
        assertTrue(store.state(target).liked)
        api.reads.clear()

        val second = CompletableDeferred<ContentState>()
        api.state = { second.await() }
        store.confirmForHold(target)
        // Before dispatch and during the read, last time's flags cannot authorize a write.
        assertFalse(store.state(target).ready)
        assertEquals(9L, store.state(target).shownFavoriteCount)
        val refused = ContentToggleResult.Refused(ContentActionNotice.STATE_UNKNOWN)
        assertEquals(refused, store.toggle(target, ContentRelation.LIKE))
        runCurrent()
        assertEquals(listOf(target), api.reads)
        assertTrue(store.state(other).ready)
        assertEquals(refused, store.toggle(target, ContentRelation.FAVORITE))
        assertTrue(api.likes.isEmpty() && api.favorites.isEmpty())
        second.complete(snapshot())
        runCurrent()
        assertTrue(store.state(target).ready)
        assertFalse(store.state(target).liked)
        assertTrue(api.likes.isEmpty() && api.favorites.isEmpty())
        api.state = { snapshot(liked = true) }
        assertEquals(ContentToggleResult.Saved(ContentRelation.LIKE, true), store.toggle(target, ContentRelation.LIKE))
        assertTrue(api.likes.single().enabled)
        assertEquals(listOf(target, target), api.reads)
    }

    @Test
    fun aFailedSecondHoldDoesNotRestoreOldToggleAuthorityAndANewHoldCanRecover() = runTest {
        val api = Api().apply { state = { snapshot(favorite = true, likeCount = 7) } }
        val store = store(api)
        store.confirmForHold(target)
        runCurrent()
        assertTrue(store.state(target).favorite)
        api.state = { throw com.artvenn.reading.ReadingRequestException(503) }
        store.confirmForHold(target)
        runCurrent()
        assertFalse(store.state(target).known)
        assertEquals(7L, store.state(target).shownLikeCount)
        assertEquals(ContentToggleResult.Refused(ContentActionNotice.STATE_UNKNOWN), store.toggle(target, ContentRelation.FAVORITE))
        assertTrue(api.favorites.isEmpty())
        api.state = { snapshot() }
        store.confirmForHold(target)
        runCurrent()
        assertTrue(store.state(target).ready)
        assertFalse(store.state(target).favorite)
        assertEquals(List(3) { target }, api.reads)
    }

    @Test
    fun oldHoldRepliesDoNotConfirmANewerGestureOrAnotherLogin() = runTest {
        val late = CompletableDeferred<ContentState>()
        val api = Api().apply { state = { late.await() } }
        val store = store(api)
        store.confirmForHold(target)
        runCurrent()
        val current = CompletableDeferred<ContentState>()
        api.state = { current.await() }
        store.setSession(SocialSession())
        store.confirmForHold(target)
        runCurrent()
        assertEquals(listOf(target), api.reads)
        store.setSession(signedIn)
        store.confirmForHold(target)
        runCurrent()
        late.complete(snapshot(liked = true))
        runCurrent()
        assertFalse(store.state(target).known)
        assertTrue(api.likes.isEmpty())
        current.complete(snapshot())
        runCurrent()
        assertTrue(store.state(target).ready)
        assertFalse(store.state(target).liked)
        assertEquals(listOf(target, target), api.reads)
    }

    @Test
    fun aRelationChangeReadsBackOnlyThatTargetEvenWithOtherCardsOnScreen() = runTest {
        val api = Api()
        val store = store(api)
        val lease = store.compose(other)
        store.compose(target)
        runCurrent()
        assertEquals(setOf(target, other), api.reads.toSet())
        api.reads.clear()
        val revision = store.snapshot.value.revision
        assertIs<ContentToggleResult.Saved>(store.toggle(target, ContentRelation.LIKE))
        runCurrent()
        assertEquals(revision, store.snapshot.value.revision)
        assertEquals(listOf(target), api.reads)
        lease.release()
        store.compose(other)
        runCurrent()
        assertEquals(listOf(target), api.reads)
        // A real access/identity or merge revision still rechecks both visible records.
        store.bump()
        runCurrent()
        assertEquals(3, api.reads.size)
        assertEquals(setOf(target, other), api.reads.drop(1).toSet())
    }

    // Ruling 15: a same-account re-check neither bumps nor re-reads; an identity change does both and clears.
    @Test
    fun aRefusalOnReadBackRevokesTheFlagWithoutTouchingOtherTargets() = runTest {
        val api = Api()
        val store = store(api)
        store.compose(target)
        store.compose(other)
        runCurrent()
        api.reads.clear()
        api.state = { throw com.artvenn.reading.ReadingRequestException(404) }
        assertIs<ContentToggleResult.Saved>(store.toggle(target, ContentRelation.LIKE))
        runCurrent()
        assertEquals(listOf(target), api.reads)
        assertFalse(store.state(target).ready)
        assertTrue(store.state(other).ready)
    }

    @Test
    fun aSameAccountRecheckChangesNothingAndAnIdentityChangeStartsUnknown() = runTest {
        val api = Api().apply { state = { snapshot(liked = true, likeCount = 2) } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        val revision = store.snapshot.value.revision
        store.setSession(SocialSession(viewer, checking = true))
        store.setSession(signedIn)
        runCurrent()
        assertEquals(revision, store.snapshot.value.revision)
        assertEquals(1, api.reads.size)
        assertTrue(store.state(target).liked)

        val pending = CompletableDeferred<ContentState>()
        api.state = { pending.await() }
        store.setSession(SocialSession(second))
        assertEquals(revision + 1, store.snapshot.value.revision)
        // Another account starts unknown until its own read answers.
        assertFalse(store.state(target).known)
        assertFalse(store.state(target).liked)
        assertNull(store.state(target).likeCount)
        runCurrent()
        assertEquals(2, api.reads.size)
        pending.complete(snapshot(favorite = true, favoriteCount = 1))
        runCurrent()
        assertTrue(store.state(target).favorite)
        assertFalse(store.state(target).liked)
    }

    // B10: a late answer for another account is dropped.
    @Test
    fun dropsALateReadForAnotherAccount() = runTest {
        val first = CompletableDeferred<ContentState>()
        val api = Api().apply { state = { first.await() } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        api.state = { snapshot() }
        store.setSession(SocialSession(second))
        runCurrent()
        first.complete(snapshot(liked = true, likeCount = 9))
        runCurrent()
        assertFalse(store.state(target).liked)
        assertNull(store.state(target).shownLikeCount)
    }

    // A read started before a toggle never overwrites it (`readEpoch`).
    @Test
    fun aReadFromBeforeAToggleNeverOverwritesIt() = runTest {
        val api = Api()
        val store = store(api)
        store.compose(target)
        runCurrent()
        val stale = CompletableDeferred<ContentState>()
        api.state = { stale.await() }
        store.bump()
        runCurrent()
        api.state = { snapshot(liked = true, likeCount = 1) }
        assertIs<ContentToggleResult.Saved>(store.toggle(target, ContentRelation.LIKE))
        stale.complete(snapshot())
        runCurrent()
        assertTrue(store.state(target).liked)
        assertEquals(1L, store.state(target).likeCount)
    }

    // A same-scope read failure keeps the last known state, and the read is due again on the next composition.
    @Test
    fun aFailedReadKeepsTheLastStateAndRetriesOnTheNextComposition() = runTest {
        val api = Api().apply { state = { snapshot(likeCount = 4) } }
        val store = store(api)
        val lease = store.compose(target)
        runCurrent()
        api.state = { throw IllegalStateException("offline") }
        store.bump()
        runCurrent()
        assertEquals(4L, store.state(target).likeCount)
        assertTrue(store.state(target).known)
        lease.release()
        api.state = { snapshot(likeCount = 5) }
        store.compose(target)
        runCurrent()
        assertEquals(5L, store.state(target).likeCount)
        assertEquals(3, api.reads.size)
    }

    // author.favorite / author.like: unsettled identities refuse with the Web's copy.
    @Test
    fun refusesWritesWhileTheIdentityIsUnsettled() = runTest {
        val api = Api()
        val store = store(api)
        store.compose(target)
        runCurrent()
        store.setSession(SocialSession(viewer, unavailable = true))
        assertEquals(ContentToggleResult.Refused(ContentActionNotice.ACCOUNT_PENDING), store.toggle(target, ContentRelation.FAVORITE))
        assertEquals(ContentToggleResult.Refused(ContentActionNotice.SIGN_IN_TO_LIKE), store.toggle(target, ContentRelation.LIKE))
        assertTrue(api.likes.isEmpty() && api.favorites.isEmpty())
        assertFalse(store.state(target).busy)
    }

    // A command that answers after an account change is dropped, with no revision bump and no undo.
    @Test
    fun dropsACommandAnsweredAfterAnAccountChange() = runTest {
        val saving = CompletableDeferred<Unit>()
        val api = Api().apply { state = { snapshot(favorite = true, favoriteCount = 1) } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        api.favorite = { saving.await() }
        val done = async { store.toggle(target, ContentRelation.FAVORITE, nowMillis = 0) }
        runCurrent()
        store.setSession(SocialSession(second))
        val revision = store.snapshot.value.revision
        saving.complete(Unit)
        assertEquals(ContentToggleResult.Dropped, done.await())
        assertEquals(revision, store.snapshot.value.revision)
        assertNull(store.snapshot.value.undo)
    }

    // The 6 s undo is bound to the account that removed the favorite.
    @Test
    fun undoIsAccountBoundAndExpires() = runTest {
        val api = Api().apply { state = { snapshot(favorite = true, favoriteCount = 1) } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        api.state = { snapshot() }
        store.toggle(target, ContentRelation.FAVORITE, nowMillis = 10_000)
        val offer = store.snapshot.value.undo!!
        assertEquals(16_000, offer.expiresAtMillis)
        // Expired: nothing is sent and the offer is gone.
        assertEquals(ContentToggleResult.Ignored, store.undoUnfavorite(nowMillis = 16_000))
        assertNull(store.snapshot.value.undo)
        assertEquals(1, api.favorites.size)

        api.state = { snapshot(favorite = true, favoriteCount = 1) }
        store.toggle(target, ContentRelation.FAVORITE, nowMillis = 20_000)
        api.state = { snapshot() }
        store.toggle(target, ContentRelation.FAVORITE, nowMillis = 20_000)
        assertFalse(store.state(target).favorite)
        val revision = store.snapshot.value.revision
        api.state = { snapshot(favorite = true, favoriteCount = 1) }
        assertEquals(
            ContentToggleResult.Saved(ContentRelation.FAVORITE, true, ContentActionNotice.FAVORITE_RESTORED),
            store.undoUnfavorite(nowMillis = 25_999),
        )
        assertNull(store.snapshot.value.undo)
        assertEquals(revision, store.snapshot.value.revision)
        runCurrent()
        assertTrue(store.state(target).favorite)
        assertEquals(1L, store.state(target).shownFavoriteCount)
        assertEquals(listOf(false, true, false, true), api.favorites.map { it.enabled })
    }

    @Test
    fun undoDoesNothingForAnotherAccount() = runTest {
        val api = Api().apply { state = { snapshot(favorite = true) } }
        val store = store(api)
        store.compose(target)
        runCurrent()
        store.toggle(target, ContentRelation.FAVORITE, nowMillis = 0)
        // A different account clears the offer; a stale offer object can never act for it.
        store.setSession(SocialSession(second))
        assertNull(store.snapshot.value.undo)
        assertEquals(ContentToggleResult.Ignored, store.undoUnfavorite(nowMillis = 1))
        assertEquals(1, api.favorites.size)
    }
}
