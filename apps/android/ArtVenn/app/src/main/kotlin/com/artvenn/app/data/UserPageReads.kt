package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentCollectionPage
import com.artvenn.model.ContentTarget
import com.artvenn.model.UserWork
import com.artvenn.model.WorkPage
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.account.IdentityChecks
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The reads of the 用户 page. Signed out (N11): the device favorites and the device history,
 * `readContentCard` to resolve them into cards (profile-list.tsx with local-content-list.ts), and
 * the feed layout of its grids; 作品 and 喜欢 are empty. Signed in (A2b B19): the account's own
 * profile (`readAuthor`), its works and its server 收藏 and 喜欢 (12 per page), and this account's
 * device history, all carrying the account's credential; the lists read again on each [revision]
 * (ruling 15).
 */
interface UserPageSources {
    /** `readContentCard`; failures arrive as [com.artvenn.reading.ReadingRequestException]. */
    val cards: ContentCardReader

    /** The device favorites, newest first. */
    suspend fun favorites(): List<ContentTarget>

    /** The device history of the current reader (the account's own, or the guest list), newest first. */
    suspend fun history(): List<ContentTarget>

    /** The layout known now (null before the preferences were first read), then every change. */
    val currentFeedLayout: FeedLayout?
    val feedLayout: Flow<FeedLayout>

    /** The current account (the stored profile until a check confirms it), or a guest. */
    val identity: StateFlow<IdentityState> get() = GUEST_IDENTITY

    /** The revision bus (ruling 15): writes, merge rounds and identity changes bump it. */
    val revision: StateFlow<Long> get() = NO_REVISION

    /** The account's own profile. */
    suspend fun author(authorId: String): AuthorProfile = throw UnsupportedOperationException()

    suspend fun works(authorId: String, page: Long): WorkPage = throw UnsupportedOperationException()

    suspend fun ownFavorites(authorId: String, page: Long): ContentCollectionPage = throw UnsupportedOperationException()

    suspend fun ownLikes(authorId: String, page: Long): ContentCollectionPage = throw UnsupportedOperationException()

    /** Record the works a 作品 page returned, so their Details open at once. */
    fun recordWorks(works: List<UserWork>) = Unit

    private companion object {
        val GUEST_IDENTITY: StateFlow<IdentityState> = MutableStateFlow(IdentityChecks.initial(null, null))
        val NO_REVISION: StateFlow<Long> = MutableStateFlow(0L)
    }
}

/**
 * [UserPageSources] on the session transport and the reader identity's device stores, off the
 * main thread. [revisions] is the app's revision bus.
 */
class PublicUserPageSources(
    private val transport: () -> SessionTransport,
    private val favoritesStore: () -> DeviceFavoritesStore,
    private val historyStore: () -> DeviceHistoryStore,
    private val preferences: () -> DevicePreferenceStore,
    private val revisions: RevisionBus,
    private val known: KnownWorks,
) : UserPageSources {
    override val cards = ContentCardReader { target: ContentTarget ->
        transport().reading<ContentCard> { api, credential -> api.contentCard(target.type, target.id, credential) }
    }

    override suspend fun favorites(): List<ContentTarget> = favoritesStore().targets()

    override suspend fun history(): List<ContentTarget> = historyStore().read()

    override val currentFeedLayout: FeedLayout? get() = preferences().latest?.effectiveFeedLayout

    override val feedLayout: Flow<FeedLayout>
        get() = preferences().preferences.map { it.effectiveFeedLayout }.distinctUntilChanged()

    override val identity: StateFlow<IdentityState> get() = transport().identity

    override val revision: StateFlow<Long> get() = revisions.revision

    override suspend fun author(authorId: String): AuthorProfile =
        transport().reading { api, credential -> api.author(authorId, credential) }

    override suspend fun works(authorId: String, page: Long): WorkPage =
        transport().reading { api, credential -> api.authorWorks(authorId, page, credential) }

    override suspend fun ownFavorites(authorId: String, page: Long): ContentCollectionPage =
        transport().reading { api, credential -> api.authorFavorites(authorId, page, credential) }

    override suspend fun ownLikes(authorId: String, page: Long): ContentCollectionPage =
        transport().reading { api, credential -> api.authorLikes(authorId, page, credential) }

    override fun recordWorks(works: List<UserWork>) {
        works.forEach(known::record)
    }
}

/** The 用户 page reads as a lazy handle: nothing is built until the 用户 destination first opens (P5). */
val LocalUserPageSources = staticCompositionLocalOf<Lazy<UserPageSources>?> { null }
