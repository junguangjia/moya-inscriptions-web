package com.artvenn.app.profile

import com.artvenn.app.shell.ProfilePeople
import com.artvenn.model.WorkPage
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
    private fun TestScope.model(sources: FakeProfileSources, id: String = OWNER) =
        ProfileViewModel(id, sources, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()))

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
    fun anIdTheWebWouldNotOpenIsNotFoundWithoutARequest() = runTest {
        val sources = FakeProfileSources()
        val model = model(sources, id = "user-1")
        advanceUntilIdle()
        assertEquals(ProfileHeader.Failed(ReadingFailure.NOT_FOUND), model.header.value)
        assertTrue(sources.requests.isEmpty())
    }

    @Test
    fun theWorksTabShowsOnlyAvailableWorksAndHoldsEveryWorkItRead() = runTest {
        val sources = FakeProfileSources().apply {
            authors += Scripted.Value(authorProfile())
            works += Scripted.Value(WorkPage(listOf(profileWork(1), profileWork(2, available = false)), total = 2, page = 1, pageSize = 12))
        }
        val model = model(sources)
        model.activate(ProfileTab.WORKS)
        advanceUntilIdle()
        val state = model.list(ProfileTab.WORKS).state.value
        assertEquals(listOf(profileWork(1).id), state.items.map { it.target.id })
        assertEquals(listOf(profileWork(1).id, profileWork(2).id), sources.recorded)
        assertTrue(state.empty.not())
    }

    @Test
    fun aTabLoadsTwelvePerPageNearTheEndAndReloadsEachTimeItBecomesActive() = runTest {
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
        // Back on the tab: pages 1 through 2 again, replacing the records.
        model.activate(ProfileTab.FAVORITES)
        advanceUntilIdle()
        assertEquals(listOf("favorites:1", "favorites:2", "favorites:1", "favorites:2"), sources.requests.filter { it.startsWith("favorites") })
        assertEquals(14, model.list(ProfileTab.FAVORITES).state.value.items.size)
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
}
