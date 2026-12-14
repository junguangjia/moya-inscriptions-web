package com.artvenn.app.profile

import com.artvenn.app.shell.ProfilePeople
import com.artvenn.model.PublishingVisibility
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.social.PeopleCommand
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The profile's reads and lists (N02 to N04) through its ViewModel on fake sources, against
 * apps/web/features/authors/author-profile.tsx (the profile read's states), profile-list.test.tsx
 * ("omits unavailable third-party works in reading mode", "holds a visitor's works too…", "clears
 * cached $tab after a deferred 403 and recovers on retry") and people-list.test.tsx ("clears loaded
 * identities when a fresh read denies privacy", "retains prior public rows on transient error and
 * offers retry").
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileViewModelTest {
    private fun TestScope.model(sources: FakeProfileSources, id: String = OWNER, revisions: MutableStateFlow<Long>? = null) =
        ProfileViewModel(id, sources, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()), revisions)

    private fun FakeProfileSources.authorReads(): Int = requests.count { it.startsWith("author:") }

    @Test
    fun theProfileLoadsAndIsKeptForTheProcess() = runTest {
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            gate = CompletableDeferred()
        }
        val model = model(sources)
        assertEquals(ProfileHeader.Loading, model.header.value)
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("作者", (model.header.value as ProfileHeader.Loaded).profile.displayName)
        assertEquals(listOf(OWNER), sources.remembered)
        assertEquals(listOf("author:$OWNER"), sources.requests)
    }

    @Test
    fun aProfileReadEarlierShowsAtOnceAndIsReadAgain() = runTest {
        val sources = FakeProfileSources(cached = authorProfile(name = "旧名")).apply {
            authors += Scripted.Value(authorProfile(name = "改名后的作者"))
        }
        val model = model(sources)
        assertEquals("旧名", (model.header.value as ProfileHeader.Loaded).profile.displayName)
        advanceUntilIdle()
        assertEquals("改名后的作者", (model.header.value as ProfileHeader.Loaded).profile.displayName)
    }

    @Test
    fun aRefusedProfileIsForgottenAndRetryReadsOnceMore() = runTest {
        val sources = FakeProfileSources(cached = authorProfile()).apply {
            authors += Scripted.Failure(404)
            authors += Scripted.Value(authorProfile())
        }
        val model = model(sources)
        advanceUntilIdle()
        assertEquals(ProfileHeader.Failed(ReadingFailure.NOT_FOUND), model.header.value)
        assertEquals(listOf(OWNER), sources.forgotten)
        model.retryProfile()
        assertEquals(ProfileHeader.Loading, model.header.value)
        advanceUntilIdle()
        assertTrue(model.header.value is ProfileHeader.Loaded)
        assertEquals(2, sources.requests.count { it.startsWith("author:") })
    }

    @Test
    fun aTransportFailureKeepsTheKeptProfileAndShowsTheGenericLine() = runTest {
        val sources = FakeProfileSources().apply { authors += Scripted.Failure(null) }
        val model = model(sources)
        advanceUntilIdle()
        assertEquals(ProfileHeader.Failed(ReadingFailure.NETWORK), model.header.value)
        assertTrue(sources.forgotten.isEmpty())
    }

    @Test
    fun aTransientRefreshKeepsTheVerifiedHeaderAndRetriesInPlace() = runTest {
        val cached = authorProfile(name = "已读资料")
        val sources = FakeProfileSources(cached = cached).apply {
            authors += Scripted.Failure(503)
            authors += Scripted.Value(authorProfile(name = "新资料"))
        }
        val model = model(sources)
        advanceUntilIdle()
        assertEquals(ProfileHeader.Loaded(cached, ReadingFailure.UNAVAILABLE), model.header.value)
        model.retryProfile()
        assertEquals(ProfileHeader.Loaded(cached), model.header.value)
        advanceUntilIdle()
        assertEquals("新资料", (model.header.value as ProfileHeader.Loaded).profile.displayName)
        assertEquals(2, sources.authorReads())
    }

    @Test
    fun aTransientRefreshCannotRetainTheHeaderAfterReaderMemoryWasCleared() = runTest {
        val cached = authorProfile()
        val sources = FakeProfileSources(cached = cached).apply {
            authors += Scripted.Failure(null)
            gate = CompletableDeferred()
        }
        val model = model(sources)
        runCurrent()
        assertEquals(ProfileHeader.Loaded(cached), model.header.value)
        sources.forgetAuthor(OWNER)
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(ProfileHeader.Failed(ReadingFailure.NETWORK), model.header.value)
    }

    @Test
    fun aResponseForADifferentAuthorDiscardsTheCachedProfile() = runTest {
        val sources = FakeProfileSources(cached = authorProfile()).apply {
            authors += Scripted.Value(authorProfile(id = "user-" + "0".repeat(32)))
        }
        val model = model(sources)
        advanceUntilIdle()
        assertEquals(ProfileHeader.Failed(ReadingFailure.INVALID_RESPONSE), model.header.value)
        assertEquals(listOf(OWNER), sources.forgotten)
        assertTrue(sources.remembered.isEmpty())
    }

    @Test
    fun anIdTheWebWouldNotOpenIsNotFoundWithoutARequest() = runTest {
        val sources = FakeProfileSources()
        val model = model(sources, id = "user-1")
        advanceUntilIdle()
        assertEquals(ProfileHeader.Failed(ReadingFailure.NOT_FOUND), model.header.value)
        assertTrue(sources.requests.isEmpty())
    }

    @Test
    fun anOwnerEditOpensItsOwnVersionEvenWhenAnOlderWorkIsPublicOrNoCoverExists() {
        val base = gridFixture((1..3).map {
            profileWork(it).copy(canEdit = true, visibility = PublishingVisibility.PUBLIC, publiclyVisible = true)
        })
        val rows = base.copy(items = base.items.mapIndexed { index, item ->
            if (index == 0) item.copy(card = workCardOf(1), mediaCount = 1, ownerVersion = true)
            else item.copy(ownerVersion = index == 1)
        })
        val page = rows.gridPage(OWNER, owner = true)
        assertEquals(page.items.take(2).toSet(), page.ownerOnly)
        assertEquals(3, page.items.size)
        assertNull(page.items[1].media)
        assertTrue(rows.gridPage(OWNER, owner = false).items.isEmpty())
    }

    @Test
    fun aVisitorCannotAdoptAnUnavailableForeignOrOwnerRevision() = runTest {
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            works += Scripted.Value(gridFixture(listOf(
                profileWork(1), profileWork(2, available = false),
                profileWork(3).copy(canEdit = true, visibility = PublishingVisibility.SELF),
                profileWork(4).copy(authorId = FRIEND),
                profileWork(5).copy(visibility = PublishingVisibility.PUBLIC, publiclyVisible = true),
            )))
        }
        val model = model(sources)
        model.activate(ProfileTab.WORKS)
        advanceUntilIdle()
        val state = model.list(ProfileTab.WORKS).state.value
        assertEquals(listOf(profileWork(1).id), state.items.map { it.target.id })
        assertTrue(state.ownerOnly.isEmpty())
        assertNull(state.items.single().gallery)
        assertEquals(5L, state.total)
        assertTrue(state.empty.not())
    }

    @Test
    fun aRejectedDetailDropsOnlyItsMatchingGridBeforeAnImmediateReturn() = runTest {
        val removed = profileWork(1)
        val refused = kotlinx.coroutines.flow.MutableSharedFlow<String>()
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            works += Scripted.Value(gridFixture(listOf(removed)))
            works += Scripted.Value(gridFixture(emptyList()))
            favorites += Scripted.Value(collection(listOf(workCardOf(2)), total = 1))
        }
        val model = ProfileViewModel(OWNER, sources, backgroundScope, refusedWorks = refused)
        model.activate(ProfileTab.WORKS)
        model.activate(ProfileTab.FAVORITES)
        runCurrent()
        val grid = model.list(ProfileTab.WORKS).state
        assertEquals(1, grid.value.items.size)
        model.present(false)
        refused.emit(removed.id)
        runCurrent()
        assertTrue(grid.value.items.isEmpty())
        val reads = sources.requests.size
        model.present(true)
        model.activate(ProfileTab.WORKS)
        model.activate(ProfileTab.FAVORITES)
        runCurrent()
        assertTrue(grid.value.empty)
        assertEquals(1, model.list(ProfileTab.FAVORITES).state.value.items.size)
        assertEquals(reads + 1, sources.requests.size)
    }

    // A return to the foreground re-checks the same reader: the visitor's pages and header stay.
    @Test
    fun aSameAccountRecheckKeepsTheVisitorsPagesAndAnotherAccountClearsThem() = runTest {
        val reader = IdentityState(FRIEND, null, IdentityStatus.CONFIRMED, 2L, 4L)
        val identities = MutableStateFlow(reader)
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            favorites += Scripted.Value(collection((1..12).map { workCardOf(it) }, total = 14))
            favorites += Scripted.Value(collection((13..14).map { workCardOf(it) }, total = 14, page = 2))
        }
        val model = ProfileViewModel(
            OWNER, sources, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()), identities = identities,
        )
        val list = model.list(ProfileTab.FAVORITES)
        model.activate(ProfileTab.FAVORITES)
        advanceUntilIdle()
        model.loadMore(ProfileTab.FAVORITES)
        advanceUntilIdle()
        val header = model.header.value
        assertTrue(header is ProfileHeader.Loaded)
        val reads = sources.requests.toList()

        identities.value = reader.copy(status = IdentityStatus.CHECKING, sequence = 5L)
        advanceUntilIdle()
        identities.value = reader.copy(sequence = 5L)
        advanceUntilIdle()
        model.activate(ProfileTab.FAVORITES, 13)
        advanceUntilIdle()
        assertEquals(reads, sources.requests.toList())
        assertSame(header, model.header.value)
        assertEquals(14, list.state.value.items.size)
        assertEquals(0L, model.refresh.value)

        identities.value = IdentityState(null, null, IdentityStatus.GUEST, 3L, 5L)
        runCurrent()
        assertTrue(list.state.value.items.isEmpty())
        assertEquals(1L, model.refresh.value)
    }

    @Test
    fun aTabLoadsTwelvePerPageAndReusesTheConfirmedRangeOnQuickReturn() = runTest {
        val first = (1..12).map { workCardOf(it) }
        val second = (13..14).map { workCardOf(it) }
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            favorites += Scripted.Value(collection(first, total = 14))
            favorites += Scripted.Value(collection(second, total = 14, page = 2))
            favorites += Scripted.Value(collection(first, total = 14))
            favorites += Scripted.Value(collection(second, total = 14, page = 2))
        }
        val model = model(sources)
        model.activate(ProfileTab.FAVORITES)
        advanceUntilIdle()
        assertTrue(model.list(ProfileTab.FAVORITES).state.value.canLoadMore)
        model.loadMore(ProfileTab.FAVORITES)
        advanceUntilIdle()
        val loaded = model.list(ProfileTab.FAVORITES).state.value
        assertEquals(14, loaded.items.size)
        assertEquals(2L, loaded.page)
        assertTrue(!loaded.hasMore)
        // Back on the tab without a change: keep the complete range and its stable keys.
        model.activate(ProfileTab.FAVORITES)
        advanceUntilIdle()
        assertEquals(listOf("favorites:1", "favorites:2"), sources.requests.filter { it.startsWith("favorites") })
        assertEquals(first + second, model.list(ProfileTab.FAVORITES).state.value.items)
        assertEquals(14, model.list(ProfileTab.FAVORITES).state.value.items.size)
    }

    @Test
    fun pullingReloadsOnlyTheSelectedFirstPageAndHeaderOnceAndHonorsPrivacy() = runTest {
        val old = (1..12).map { workCardOf(it) }
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            authors += Scripted.Failure(503)
            authors += Scripted.Value(authorProfile(name = "改名"))
            favorites += Scripted.Value(collection(old, total = 13))
            favorites += Scripted.Value(collection(listOf(workCardOf(13)), total = 13, page = 2))
            favorites += Scripted.Failure(503)
            favorites += Scripted.Value(collection(listOf(workCardOf(21))))
            favorites += Scripted.Failure(403)
        }
        val model = model(sources)
        val tab = ProfileTab.FAVORITES
        val state = model.list(tab).state
        model.activate(tab)
        advanceUntilIdle()
        model.loadMore(tab)
        advanceUntilIdle()
        val before = state.value.items
        assertEquals(13, before.size)
        sources.gate = CompletableDeferred()
        val pending = launch { model.pullToRefresh(tab) }
        runCurrent()
        model.pullToRefresh(tab)
        model.loadMore(tab)
        assertTrue(pending.isActive)
        assertTrue(state.value.loading)
        assertEquals(before, state.value.items)
        assertEquals(2, sources.authorReads())
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(before, state.value.items)
        assertEquals(2L, state.value.page)
        assertEquals(503, state.value.failure?.status)
        assertFalse(state.value.canLoadMore)
        assertEquals(ProfileHeader.Loaded(authorProfile(), ReadingFailure.UNAVAILABLE), model.header.value)

        model.pullToRefresh(tab)
        assertEquals(ProfileHeader.Loaded(authorProfile(name = "改名")), model.header.value)
        assertEquals(listOf(workCardOf(21)), state.value.items)
        assertEquals(1L, state.value.page)
        model.pullToRefresh(tab)
        assertTrue(state.value.items.isEmpty())
        assertEquals(403, state.value.failure?.status)
        assertEquals(
            listOf("favorites:1", "favorites:2", "favorites:1", "favorites:1", "favorites:1"),
            sources.requests.filterNot { it.startsWith("author:") },
        )
    }

    @Test
    fun revisionDuringAPullLetsTheNewActivationReadWithoutWaiting() = runTest {
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            likes += Scripted.Value(collection(listOf(workCardOf(1))))
        }
        val revision = MutableStateFlow(0L)
        val model = model(sources, revisions = revision)
        val tab = ProfileTab.LIKES
        model.activate(tab)
        advanceUntilIdle()
        val gate = CompletableDeferred<Unit>()
        sources.gate = gate
        launch { model.pullToRefresh(tab) }
        runCurrent()
        sources.gate = null
        sources.likes.clear()
        sources.likes += Scripted.Value(collection(emptyList()))
        revision.value++
        runCurrent()
        model.activate(tab)
        advanceUntilIdle()
        assertTrue(model.list(tab).state.value.empty)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(3, sources.requests.count { it == "likes:1" })
    }

    @Test
    fun aPrivateListShowsNoRecordsAndRetryRepeatsTheSameRead() = runTest {
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            likes += Scripted.Failure(404)
            likes += Scripted.Value(collection(listOf(workCardOf(2))))
        }
        val model = model(sources)
        model.activate(ProfileTab.LIKES)
        advanceUntilIdle()
        val refused = model.list(ProfileTab.LIKES).state.value
        assertTrue(refused.failure!!.privateList)
        assertTrue(refused.items.isEmpty())
        model.retry(ProfileTab.LIKES)
        advanceUntilIdle()
        val recovered = model.list(ProfileTab.LIKES).state.value
        assertNull(recovered.failure)
        assertEquals(listOf(workCardOf(2).target), recovered.items.map { it.target })
        assertEquals(listOf("likes:1", "likes:1"), sources.requests.filter { it.startsWith("likes") })
    }

    @Test
    fun aPeopleListLoadsTwentyAtATimeWhenItOpensAndStartsAfreshNextTime() = runTest {
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            followers += Scripted.Value(peoplePage((1..20).map(::person), total = 21))
            followers += Scripted.Value(peoplePage(listOf(person(21)), total = 21, page = 2))
            followers += Scripted.Value(peoplePage((1..20).map(::person), total = 21))
        }
        val model = model(sources)
        val list = model.people(ProfilePeople.FOLLOWERS)
        assertSame(list, model.people(ProfilePeople.FOLLOWERS))
        advanceUntilIdle()
        assertEquals(20, list.state.value.items.size)
        list.loadMore()
        advanceUntilIdle()
        assertEquals(21, list.state.value.items.size)
        model.closePeople()
        val again = model.people(ProfilePeople.FOLLOWERS)
        runCurrent()
        advanceUntilIdle()
        assertEquals(20, again.state.value.items.size)
        assertEquals(listOf("followers:1", "followers:2", "followers:1"), sources.requests.filter { it.startsWith("followers") })
    }

    @Test
    fun aPeopleListKeepsItsRowsAfterATransientFailureAndClearsThemWhenPrivate() = runTest {
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            following += Scripted.Value(peoplePage(listOf(person(1)), total = 30))
            following += Scripted.Failure(503)
            following += Scripted.Failure(404)
        }
        val model = model(sources)
        val list = model.people(ProfilePeople.FOLLOWING)
        advanceUntilIdle()
        list.loadMore()
        advanceUntilIdle()
        assertEquals(1, list.state.value.items.size)
        assertTrue(list.state.value.failure != null)
        list.retry()
        advanceUntilIdle()
        assertTrue(list.state.value.items.isEmpty())
        assertTrue(list.state.value.failure!!.privateList)
    }

    @Test
    fun theLayoutFollowsThePreference() = runTest {
        val sources = FakeProfileSources().apply { authors += Scripted.Value(authorProfile()) }
        val model = model(sources)
        assertEquals(FeedLayout.SINGLE, model.layout.value)
        sources.layoutFlow.value = FeedLayout.DOUBLE
        advanceUntilIdle()
        assertEquals(FeedLayout.DOUBLE, model.layout.value)
    }

    // A2b B24 to B26: a revision (a follow, a block, a people-list run) reads the profile again,
    // as the Web's `authorRevision` dependency in author-profile.tsx does; the counts and the
    // reader's `following` change only when that read answers.
    @Test
    fun aRevisionReadsTheProfileAgainKeepingTheShownOneUntilTheAnswer() = runTest {
        val revisions = MutableStateFlow(4L)
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile(followers = 2))
            authors += Scripted.Value(authorProfile(followers = 3).copy(following = true))
        }
        val model = model(sources, revisions = revisions)
        advanceUntilIdle()
        val before = (model.header.value as ProfileHeader.Loaded).profile
        assertFalse(before.following)
        assertEquals(2, before.totals.followers)
        assertEquals(1, sources.authorReads())

        sources.gate = CompletableDeferred()
        revisions.value = 5L
        advanceUntilIdle()
        // The re-read is under way: the header still shows the last answer, not 作者主页.
        assertEquals(2, sources.authorReads())
        assertSame(before, (model.header.value as ProfileHeader.Loaded).profile)

        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        val after = (model.header.value as ProfileHeader.Loaded).profile
        assertTrue(after.following)
        assertEquals(3, after.totals.followers)
    }

    @Test
    fun theRevisionSeenAtTheStartIsNotAChange() = runTest {
        val revisions = MutableStateFlow(9L)
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            followers += Scripted.Value(peoplePage(listOf(person(1)), total = 1))
        }
        val model = model(sources, revisions = revisions)
        val list = model.people(ProfilePeople.FOLLOWERS)
        advanceUntilIdle()
        assertTrue(model.header.value is ProfileHeader.Loaded)
        assertEquals(1, list.state.value.items.size)
        // One profile read and one list read: the first revision value is where the layer starts.
        assertEquals(1, sources.authorReads())
        assertEquals(listOf("followers:1"), sources.requests.filter { it.startsWith("followers") })
    }

    @Test
    fun aRevisionReloadsTheOpenPeopleListAndTheOpenOwnList() = runTest {
        val revisions = MutableStateFlow(0L)
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            followers += Scripted.Value(peoplePage(listOf(person(1), person(2)), total = 2))
            followers += Scripted.Value(peoplePage(listOf(person(2)), total = 1))
            following += Scripted.Value(peoplePage(listOf(person(3), person(4)), total = 2))
            following += Scripted.Value(peoplePage(listOf(person(4)), total = 1))
        }
        val model = model(sources, revisions = revisions)
        val others = model.people(ProfilePeople.FOLLOWERS)
        val own = model.ownPeople(
            kind = ProfilePeople.FOLLOWING,
            command = PeopleCommand { _, _, _ -> },
            allowed = { true },
            accountEpoch = { 1L },
            onBlocked = {},
            onChanged = {},
        )
        advanceUntilIdle()
        assertEquals(2, others.state.value.items.size)
        assertEquals(2, own.state.value.items.size)

        revisions.value = 1L
        advanceUntilIdle()
        assertEquals(listOf(person(2).id), others.state.value.items.map { it.id })
        assertEquals(listOf(person(4).id), own.state.value.items.map { it.id })
        assertEquals(listOf("followers:1", "followers:1"), sources.requests.filter { it.startsWith("followers") })
        assertEquals(listOf("following:1", "following:1"), sources.requests.filter { it.startsWith("following") })
        assertEquals(2, sources.authorReads())

        // A closed list is not read again by the next revision.
        model.closePeople()
        revisions.value = 2L
        advanceUntilIdle()
        assertEquals(2, sources.requests.count { it.startsWith("followers") })
        assertEquals(2, sources.requests.count { it.startsWith("following") })
        assertEquals(3, sources.authorReads())
    }
}
