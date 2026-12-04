package com.artvenn.app.profile

import com.artvenn.app.data.UserPageSources
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentCollectionPage
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.UserWork
import com.artvenn.model.WorkPage
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityChecks
import com.artvenn.reading.account.IdentityState
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
        val calls = CopyOnWriteArrayList<String>()
        val recorded = CopyOnWriteArrayList<String>()
        var authorFailure: Int? = null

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
            return authorProfile(id = authorId)
        }

        override suspend fun works(authorId: String, page: Long): WorkPage {
            calls += "works:$authorId:$page"
            return WorkPage(listOf(profileWork(1), profileWork(2, available = false)), 2, page, 12)
        }

        override suspend fun ownFavorites(authorId: String, page: Long): ContentCollectionPage {
            calls += "favorites:$authorId:$page"
            return ContentCollectionPage(listOf(workCardOf(3)), 1, page, 12)
        }

        override suspend fun ownLikes(authorId: String, page: Long): ContentCollectionPage {
            calls += "likes:$authorId:$page"
            return ContentCollectionPage(listOf(workCardOf(4)), 1, page, 12)
        }

        override fun recordWorks(works: List<UserWork>) {
            recorded += works.map { it.id }
        }
    }

    private fun TestScope.model(sources: FakeSources) =
        UserPageViewModel(sources, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()))

    private fun ids(cards: List<ContentCard>) = cards.map { it.target.id.takeLast(1) }

    @Test
    fun theStoredProfileShowsFirstThenTheOwnRead() = runTest {
        val sources = FakeSources(IdentityChecks.initial(OWNER, stored))
        val model = model(sources)
        assertEquals(UserPageOwner(OWNER, stored), model.owner.value)
        assertEquals(ProfileHeader.Loading, model.header.value)
        advanceUntilIdle()
        assertEquals(ProfileHeader.Loaded(authorProfile(id = OWNER)), model.header.value)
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
    fun theOwnTabsReadTheServerCollectionsAndTheAccountsHistory() = runTest {
        val sources = FakeSources(IdentityChecks.initial(OWNER, stored))
        val model = model(sources)
        UserTab.entries.forEach(model::activate)
        advanceUntilIdle()
        // Unavailable own works are shown to the owner; each work read is recorded.
        assertEquals(listOf("1", "2"), ids(model.list(UserTab.WORKS)!!.state.value.items))
        assertEquals(2, sources.recorded.size)
        assertEquals(listOf("3"), ids(model.list(UserTab.FAVORITES)!!.state.value.items))
        assertEquals(listOf("4"), ids(model.list(UserTab.LIKES)!!.state.value.items))
        assertEquals(listOf("7"), ids(model.list(UserTab.HISTORY)!!.state.value.items))
        assertTrue("works:$OWNER:1" in sources.calls && "favorites:$OWNER:1" in sources.calls && "likes:$OWNER:1" in sources.calls)
        assertTrue("history:$OWNER" in sources.calls)
        assertTrue("The device favorites are the guest page's", "device-favorites" !in sources.calls)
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
        assertEquals(UserPageOwner(FRIEND, other), model.owner.value)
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
}
