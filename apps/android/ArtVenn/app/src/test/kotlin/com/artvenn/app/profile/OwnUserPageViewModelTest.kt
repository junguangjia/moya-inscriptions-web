package com.artvenn.app.profile

import com.artvenn.app.data.UserPageSources
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentCollectionPage
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.WorkMedia
import com.artvenn.model.UserWork
import com.artvenn.model.AuthorWorkCardPage
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityChecks
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The signed-in 用户 page (A2b B19, B10): the own profile read with the account (the stored
 * profile shows meanwhile), the server 作品 / 收藏 / 喜欢 (12 per page, unavailable own works shown)
 * and this account's history; each revision reads again, an identity change replaces the lists,
 * and a sign-out returns to the guest page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnUserPageViewModelTest {
    private val stored = AccountProfile(OWNER, "synthetic-owner", "作者")

    private class FakeSources(initial: IdentityState) : UserPageSources {
        val identityFlow = MutableStateFlow(initial)
        val revisionFlow = MutableStateFlow(0L)
        override val visibility = MutableStateFlow(0L)
        val calls = CopyOnWriteArrayList<String>()
        override val likesRevision = MutableStateFlow(0L)
        override val favoritesRevision = MutableStateFlow(0L)
        val refusals = kotlinx.coroutines.flow.MutableSharedFlow<String>()
        override val refusedWorks: kotlinx.coroutines.flow.Flow<String> get() = refusals
        var gate: CompletableDeferred<Unit>? = null
        var workFailure: Int? = null
        var cached: AuthorProfile? = null
        override fun cachedOwner(authorId: String): AuthorProfile? = cached
        var authorFailure: Int? = null
        var worksAnswer: List<UserWork> = listOf(profileWork(1), profileWork(2, available = false))

        override val identity get() = identityFlow
        override val revision get() = revisionFlow
        override val cards = ContentCardReader { target -> workCardOf(target.id.takeLast(2).toInt()) }

        override suspend fun favorites(): List<ContentTarget> {
            calls += "device-favorites"
            return emptyList()
        }

        override suspend fun history(): List<ContentTarget> {
            calls += "history:${identityFlow.value.accountId}"
            return listOf(ContentTarget(ContentTargetType.WORK, "work-" + "7".padStart(32, '0')))
        }

        override val currentFeedLayout: FeedLayout = FeedLayout.SINGLE
        override val feedLayout = MutableStateFlow(FeedLayout.SINGLE)

        override suspend fun author(authorId: String): AuthorProfile {
            calls += "author:$authorId"
            authorFailure?.let { throw ReadingRequestException(it) }
            return authorProfile(id = authorId).copy(isOwner = true)
        }

        override suspend fun works(authorId: String, page: Long): AuthorWorkCardPage {
            calls += "works:$authorId:$page"
            gate?.await()
            workFailure?.let { throw ReadingRequestException(it) }
            return gridFixture(worksAnswer.drop(((page - 1) * 12).toInt()).take(12), worksAnswer.size, page)
        }

        override suspend fun ownFavorites(authorId: String, page: Long): ContentCollectionPage {
            calls += "favorites:$authorId:$page"
            return ContentCollectionPage(listOf(workCardOf(3)), 1, page, 12)
        }

        override suspend fun ownLikes(authorId: String, page: Long): ContentCollectionPage {
            calls += "likes:$authorId:$page"
            return ContentCollectionPage(listOf(workCardOf(4)), 1, page, 12)
        }
    }

    private fun TestScope.model(sources: FakeSources) =
        UserPageViewModel(sources, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()))

    private fun ids(cards: List<ContentCard>) = cards.map { it.target.id.takeLast(1) }

    @Test
    fun onlyTheConfirmedOwnerCanAdoptTheHeaderAndRemovedMediaStaysGone() = runTest {
        val identity = IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L)
        val media = com.artvenn.model.ProfileMedia("picture", "/api/community/profile/picture", 320, 320)
        val cached = authorProfile().copy(isOwner = true, avatar = media, background = media)
        val sources = FakeSources(identity).also { it.cached = cached }
        val shown = model(sources)
        assertEquals(ProfileHeader.Loaded(cached), shown.header.value)
        val checking = FakeSources(identity.copy(status = IdentityStatus.CHECKING)).also { it.cached = cached }
        assertEquals(ProfileHeader.Loading, model(checking).header.value)
        val other = FakeSources(identity).also { it.cached = cached.copy(id = FRIEND) }
        assertEquals(ProfileHeader.Loading, model(other).header.value)
        advanceUntilIdle()
        val fresh = (shown.header.value as ProfileHeader.Loaded).profile
        assertNull(fresh.avatar)
        assertNull(fresh.background)
    }

    @Test
    fun ownerListsExpireOnReentry() = runTest {
        var elapsed = 0L
        val identity = IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L)
        val sources = FakeSources(identity)
        val model = UserPageViewModel(sources, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())) { elapsed }
        val likes = checkNotNull(model.list(UserTab.LIKES))
        model.activate(UserTab.LIKES)
        advanceUntilIdle()
        assertEquals(1, likes.state.value.items.size)
        elapsed = 30L * 60 * 1000
        model.activate(UserTab.LIKES)
        assertTrue(likes.state.value.items.isEmpty())
        advanceUntilIdle()
        assertEquals(1, likes.state.value.items.size)
    }

    // A return to the foreground re-checks the same account: no list, history or profile is read again.
    @Test
    fun aSameAccountRecheckKeepsThePagesAndTheHeaderWithoutAnyRead() = runTest {
        val identity = IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L)
        val sources = FakeSources(identity)
        sources.worksAnswer = (1..30).map { profileWork(it) }
        val model = model(sources)
        val works = checkNotNull(model.list(UserTab.WORKS))
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        model.loadMore(UserTab.WORKS)
        advanceUntilIdle()
        model.activate(UserTab.HISTORY)
        advanceUntilIdle()
        val header = model.header.value
        assertTrue(header is ProfileHeader.Loaded)
        sources.calls.clear()

        sources.identityFlow.value = identity.copy(sequence = 5L, status = IdentityStatus.CHECKING)
        advanceUntilIdle()
        sources.identityFlow.value = identity.copy(sequence = 5L)
        advanceUntilIdle()
        model.activate(UserTab.WORKS, 13)
        advanceUntilIdle()
        assertEquals(emptyList<String>(), sources.calls)
        assertEquals(2L, works.state.value.page)
        assertEquals(24, works.state.value.items.size)
        assertEquals(1, model.history.state.value.items.size)
        assertEquals(header, model.header.value)
        assertEquals(0L, model.refresh.value)

        // Another account still replaces everything.
        sources.identityFlow.value = IdentityState(FRIEND, null, IdentityStatus.CHECKING, 3L, 6L)
        advanceUntilIdle()
        assertEquals(FRIEND, model.owner.value?.accountId)
        assertNotSame(works, model.list(UserTab.WORKS))
        assertTrue(model.list(UserTab.WORKS)!!.state.value.items.isEmpty())
        assertTrue(model.header.value != header)
    }

    @Test
    fun aFailedHeaderIsReadAgainWhenARecheckConfirms() = runTest {
        val identity = IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L)
        val sources = FakeSources(identity)
        sources.authorFailure = 503
        val model = model(sources)
        advanceUntilIdle()
        assertTrue(model.header.value.readFailure != null)
        sources.authorFailure = null
        sources.calls.clear()

        sources.identityFlow.value = identity.copy(sequence = 5L, status = IdentityStatus.CHECKING)
        advanceUntilIdle()
        sources.identityFlow.value = identity.copy(sequence = 5L)
        advanceUntilIdle()
        assertEquals(listOf("author:$OWNER"), sources.calls.toList())
        assertTrue(model.header.value is ProfileHeader.Loaded)
    }

    // A follow elsewhere bumps the revision: 作品 keeps its range and the return checks two pages.
    @Test
    fun aRevisionLeavesTheRangeAndTheReturnRechecksOnlyTheHeadAndTheVisiblePage() = runTest {
        val sources = FakeSources(IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L))
        sources.worksAnswer = (1..120).map { profileWork(it) }
        val model = model(sources)
        val works = checkNotNull(model.list(UserTab.WORKS))
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        repeat(9) {
            model.loadMore(UserTab.WORKS)
            advanceUntilIdle()
        }
        assertEquals(10L, works.state.value.page)
        sources.calls.clear()

        sources.revisionFlow.value++
        advanceUntilIdle()
        model.activate(UserTab.WORKS, 86)
        advanceUntilIdle()
        assertEquals(listOf("works:$OWNER:1", "works:$OWNER:8"), sources.calls.filter { it.startsWith("works:") })
        assertEquals(10L, works.state.value.page)
        assertEquals(120, works.state.value.items.size)
    }

    @Test
    fun aWorkTheOwnerWithdrawsKeepsTheWorksRangeAndRereadsTheHeader() = runTest {
        val sources = FakeSources(IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L))
        sources.worksAnswer = (1..30).map { profileWork(it) }
        val model = model(sources)
        val works = checkNotNull(model.list(UserTab.WORKS))
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        repeat(2) {
            model.loadMore(UserTab.WORKS)
            advanceUntilIdle()
        }
        assertEquals(3L, works.state.value.page)
        sources.calls.clear()

        // Set to 仅自己可见 from the Detail of work 20 (page 2): the owner's 作品 still lists it.
        launch { sources.refusals.emit(profileWork(20).id) }
        advanceUntilIdle()
        assertEquals(3L, works.state.value.page)
        assertEquals(30, works.state.value.items.size)
        assertEquals(listOf("author:$OWNER"), sources.calls.toList())
        sources.calls.clear()

        model.activate(UserTab.WORKS, 18)
        advanceUntilIdle()
        assertEquals(listOf("works:$OWNER:1", "works:$OWNER:2"), sources.calls.filter { it.startsWith("works:") })
        assertEquals(30, works.state.value.items.size)
    }

    @Test
    fun ordinaryRevisionsPreserveLoadedRangesAndAnAccessChangeClearsThem() = runTest {
        val sources = FakeSources(IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L))
        val model = model(sources)
        val list = checkNotNull(model.list(UserTab.WORKS))
        sources.worksAnswer = (1..15).map { profileWork(it) }
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        model.loadMore(UserTab.WORKS)
        advanceUntilIdle()
        sources.revisionFlow.value++
        advanceUntilIdle()
        assertEquals(2L, list.state.value.page)
        assertEquals(15, list.state.value.items.size)
        sources.visibility.value++
        sources.revisionFlow.value++
        advanceUntilIdle()
        assertEquals(0L, list.state.value.page)
        assertTrue(list.state.value.items.isEmpty())
    }

    @Test
    fun theStoredProfileShowsFirstThenTheOwnRead() = runTest {
        val sources = FakeSources(IdentityChecks.initial(OWNER, stored))
        val model = model(sources)
        assertEquals(UserPageOwner(OWNER, stored), model.owner.value)
        assertEquals(ProfileHeader.Loading, model.header.value)
        advanceUntilIdle()
        assertEquals(ProfileHeader.Loaded(authorProfile(id = OWNER).copy(isOwner = true)), model.header.value)
        assertEquals(listOf("author:$OWNER"), sources.calls)
    }

    @Test
    fun anUnreachableBackendKeepsTheStoredProfileWithItsRetry() = runTest {
        val sources = FakeSources(IdentityChecks.initial(OWNER, stored)).apply { authorFailure = 503 }
        val model = model(sources)
        advanceUntilIdle()
        assertEquals(ProfileHeader.Failed(ReadingFailure.UNAVAILABLE), model.header.value)
        assertEquals(stored, model.owner.value?.stored)
        sources.authorFailure = null
        model.retryProfile()
        advanceUntilIdle()
        assertTrue(model.header.value is ProfileHeader.Loaded)
    }

    @Test
    fun sameConfirmedOwnerCanRetryAStaleProfileWithoutLosingItsContent() = runTest {
        val confirmed = IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, revision = 2, sequence = 1)
        val sources = FakeSources(confirmed)
        val model = model(sources)
        advanceUntilIdle()
        val cached = (model.header.value as ProfileHeader.Loaded).profile
        sources.authorFailure = 503
        sources.revisionFlow.value = 1
        advanceUntilIdle()
        assertEquals(ProfileHeader.Loaded(cached, ReadingFailure.UNAVAILABLE), model.header.value)
        sources.authorFailure = 403
        model.retryProfile()
        assertEquals(ProfileHeader.Loaded(cached), model.header.value)
        advanceUntilIdle()
        assertEquals(ProfileHeader.Failed(ReadingFailure.UNAVAILABLE), model.header.value)
    }

    @Test
    fun theOwnTabsReadTheServerCollectionsAndTheAccountsHistory() = runTest {
        val sources = FakeSources(IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L))
        val model = model(sources)
        UserTab.entries.forEach(model::activate)
        advanceUntilIdle()
        // The confirmed owner sees even unavailable works without materializing a full detail.
        assertEquals(listOf("1", "2"), ids(model.list(UserTab.WORKS)!!.state.value.items))
        assertTrue(model.list(UserTab.WORKS)!!.state.value.items.all { it.gallery == null })
        assertEquals(listOf("3"), ids(model.list(UserTab.FAVORITES)!!.state.value.items))
        assertEquals(listOf("4"), ids(model.list(UserTab.LIKES)!!.state.value.items))
        assertEquals(listOf("7"), ids(model.list(UserTab.HISTORY)!!.state.value.items))
        assertTrue("works:$OWNER:1" in sources.calls && "favorites:$OWNER:1" in sources.calls && "likes:$OWNER:1" in sources.calls)
        assertTrue("history:$OWNER" in sources.calls)
        assertTrue("The device favorites are the guest page's", "device-favorites" !in sources.calls)
    }

    @Test
    fun pullRechecksTheCurrentOwnerAndSelectedListWithoutBumpingOtherTabs() = runTest {
        val identity = IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, revision = 2, sequence = 1)
        val sources = FakeSources(identity)
        val model = model(sources)
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        sources.calls.clear()
        sources.worksAnswer = listOf(profileWork(5, available = false))
        model.pullToRefresh(UserTab.WORKS)
        assertEquals(listOf("author:$OWNER", "works:$OWNER:1"), sources.calls.sorted())
        assertEquals(listOf("5"), ids(model.list(UserTab.WORKS)!!.state.value.items))
        assertEquals(0L, model.refresh.value)

        // A pull arriving after an account change but before the revision cannot use the old owner.
        sources.identityFlow.value = identity.copy(accountId = FRIEND, revision = 3)
        model.pullToRefresh(UserTab.FAVORITES)
        assertEquals(2, sources.calls.size)
    }

    @Test
    fun aRevisionReadsTheProfileAgainAndAsksForTheActiveList() = runTest {
        val sources = FakeSources(IdentityChecks.initial(OWNER, stored))
        val model = model(sources)
        advanceUntilIdle()
        val works = model.list(UserTab.WORKS)
        sources.revisionFlow.value = 1
        advanceUntilIdle()
        assertEquals(1, model.refresh.value)
        assertEquals(2, sources.calls.count { it == "author:$OWNER" })
        // The same account keeps its lists.
        assertTrue(works === model.list(UserTab.WORKS))
    }

    @Test
    fun onlyConfirmedOwnersPrivateCoversUseTheScopedImages() = runTest {
        val identity = IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, revision = 4, sequence = 1)
        val sources = FakeSources(identity)
        val privateWork = profileWork(1).copy(canEdit = true, visibility = PublishingVisibility.SELF)
        val unpublished = profileWork(2).copy(canEdit = true, visibility = PublishingVisibility.PUBLIC, publiclyVisible = false)
        val publicWork = profileWork(3).copy(canEdit = true, visibility = PublishingVisibility.PUBLIC, publiclyVisible = true)
        val legacy = profileWork(4).copy(canEdit = true)
        val foreign = profileWork(5).copy(authorId = FRIEND, canEdit = true, visibility = PublishingVisibility.SELF)
        val readOnly = profileWork(6).copy(visibility = PublishingVisibility.SELF)
        val expectedIds = (1..6).map { "media-item-" + it.toString().repeat(32) }
        sources.worksAnswer = listOf(privateWork, unpublished, publicWork, legacy, foreign, readOnly).mapIndexed { index, row ->
            val id = expectedIds[if (index == 2) 0 else index]
            row.copy(media = listOf(WorkMedia(id, "/api/community/publishing/media/$id/display/base", 800, 600)))
        }
        val model = model(sources)
        model.activate(UserTab.WORKS)
        advanceUntilIdle()

        val owner = checkNotNull(model.owner.value)
        val images = checkNotNull(owner.images(identity, model.list(UserTab.WORKS)!!.state.value))
        assertTrue(owner.canShowWorks(identity))
        assertEquals(OWNER, images.accountId)
        assertEquals(4L, images.revision)
        val cards = model.list(UserTab.WORKS)!!.state.value.items
        assertEquals(mapOf(privateWork.id to expectedIds[0], unpublished.id to expectedIds[1]), images.coversByWork)
        assertEquals(setOf(expectedIds[0]), images.readerFor(cards[0])?.mediaIds)
        assertEquals(setOf(expectedIds[1]), images.readerFor(cards[1])?.mediaIds)
        assertEquals(cards[0].media?.id, cards[2].media?.id)
        assertTrue(cards.drop(2).all { images.readerFor(it) == null })
        assertTrue(cards.none { it.authorId == FRIEND || it.target.id == readOnly.id })
        assertTrue(model.opensOwnerVersion(cards[0].target))
        assertFalse(model.opensOwnerVersion(cards[2].target))
        model.activate(UserTab.HISTORY)
        assertFalse(model.opensOwnerVersion(cards[0].target))
        assertTrue(cards.all { it.mediaCount == 1L && it.gallery == null })
        assertNull(images.readerFor(cards.first().copy(authorId = FRIEND)))
        assertNull(images.readerFor(cards.first().copy(media = cards[1].media)))
        assertFalse(owner.canShowWorks(identity.copy(status = IdentityStatus.CHECKING)))
        assertFalse(owner.canShowWorks(identity.copy(revision = 5)))

        sources.identityFlow.value = identity.copy(accountId = FRIEND, revision = 5)
        sources.revisionFlow.value = 1
        advanceUntilIdle()
        assertNull(owner.images(sources.identityFlow.value, model.list(UserTab.WORKS)!!.state.value))
        assertTrue(model.list(UserTab.WORKS)!!.state.value.items.isEmpty())
    }

    @Test
    fun anIdentityChangeReplacesTheListsAndASignOutReturnsToTheGuestPage() = runTest {
        val sources = FakeSources(IdentityChecks.initial(OWNER, stored))
        val model = model(sources)
        advanceUntilIdle()
        val works = model.list(UserTab.WORKS)
        val history = model.history
        val other = AccountProfile(FRIEND, "synthetic-friend", "友人")
        sources.identityFlow.value = IdentityChecks.current(sources.identityFlow.value, FRIEND, other)
        sources.revisionFlow.value = 1
        advanceUntilIdle()
        assertEquals(UserPageOwner(FRIEND, other, sources.identityFlow.value.revision), model.owner.value)
        assertNotSame(works, model.list(UserTab.WORKS))
        assertNotSame(history, model.history)
        assertTrue("author:$FRIEND" in sources.calls)

        sources.identityFlow.value = IdentityChecks.current(sources.identityFlow.value, null, null)
        sources.revisionFlow.value = 2
        advanceUntilIdle()
        assertNull(model.owner.value)
        assertNull("A guest's 作品 is empty again", model.list(UserTab.WORKS))
        assertTrue(model.list(UserTab.FAVORITES) === model.favorites)
    }

    @Test
    fun hiddenReactionChangesAreAppliedOnlyToTheAffectedListOnDemand() = runTest {
        val sources = FakeSources(IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L))
        val model = model(sources)
        model.activate(UserTab.LIKES)
        model.activate(UserTab.FAVORITES)
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        sources.calls.clear()
        model.present(false)
        sources.likesRevision.value++
        advanceUntilIdle()
        assertTrue(sources.calls.isEmpty())
        assertEquals(0L, model.refresh.value)
        model.present(true)
        model.activate(UserTab.WORKS)
        model.activate(UserTab.FAVORITES)
        advanceUntilIdle()
        assertTrue(sources.calls.isEmpty())
        model.activate(UserTab.LIKES)
        advanceUntilIdle()
        assertEquals(listOf("likes:$OWNER:1"), sources.calls)
        sources.favoritesRevision.value++
        advanceUntilIdle()
        assertEquals(0L, model.refresh.value)
        sources.likesRevision.value++
        advanceUntilIdle()
        assertEquals(1L, model.refresh.value)
        model.activate(UserTab.LIKES)
        advanceUntilIdle()
        assertEquals(listOf("likes:$OWNER:1", "likes:$OWNER:1"), sources.calls)
    }

    @Test
    fun aCheckingReaderCannotStartPrivateReadsOrRestoreAnEarlierReply() = runTest {
        val verified = IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L)
        val sources = FakeSources(verified)
        val model = model(sources)
        val state = checkNotNull(model.list(UserTab.WORKS)).state
        sources.gate = CompletableDeferred()
        model.activate(UserTab.WORKS)
        runCurrent()
        assertTrue(state.value.loading)
        sources.identityFlow.value = verified.copy(sequence = 5, status = IdentityStatus.CHECKING)
        runCurrent()
        model.activate(UserTab.WORKS)
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(state.value.items.isEmpty())
        assertFalse(state.value.loading)
        assertEquals(1, sources.calls.count { it.startsWith("works:") })
        sources.identityFlow.value = verified.copy(sequence = 5)
        advanceUntilIdle()
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        assertEquals(2, state.value.items.size)
        assertEquals(2, sources.calls.count { it.startsWith("works:") })
    }

    @Test
    fun aDeniedPageOrProfileWithdrawsOwnerContentAndAVisibilityChangeStandsAlone() = runTest {
        val sources = FakeSources(IdentityState(OWNER, stored, IdentityStatus.CONFIRMED, 2L, 4L))
        val model = model(sources)
        val state = checkNotNull(model.list(UserTab.WORKS)).state
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        sources.workFailure = 403
        model.pullToRefresh(UserTab.WORKS)
        assertTrue(state.value.items.isEmpty())
        assertTrue(state.value.ownerOnly.isEmpty())
        sources.workFailure = null
        model.retry(UserTab.WORKS)
        advanceUntilIdle()
        assertEquals(2, state.value.items.size)
        sources.visibility.value++
        advanceUntilIdle()
        assertTrue(state.value.items.isEmpty())
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        assertEquals(2, state.value.items.size)
        sources.authorFailure = 404
        sources.revisionFlow.value++
        advanceUntilIdle()
        assertTrue(model.profileDenied.value)
        assertTrue(state.value.items.isEmpty())
        model.activate(UserTab.WORKS)
        advanceUntilIdle()
        assertTrue(state.value.items.isEmpty())
    }
}
