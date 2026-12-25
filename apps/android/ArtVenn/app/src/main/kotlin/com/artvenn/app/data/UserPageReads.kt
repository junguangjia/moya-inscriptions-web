package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentCollectionPage
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.AuthorWorkCardPage
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReaderIdentity
import com.artvenn.reading.ReadingRequestException
import kotlinx.coroutines.CancellationException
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
 * device history. Reactions invalidate only the affected collection.
 */
interface UserPageSources {
    /** `readContentCard`; failures arrive as [com.artvenn.reading.ReadingRequestException]. */
    val cards: ContentCardReader

    fun cachedCard(target: ContentTarget): ContentCard? = null
    suspend fun storedCard(target: ContentTarget): ContentCard? = null
    val visibility: StateFlow<Long> get() = NO_REVISION
    val refusedWorks: Flow<String> get() = kotlinx.coroutines.flow.emptyFlow()

    fun cachedOwner(authorId: String): AuthorProfile? = null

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

    val favoritesRevision: StateFlow<Long> get() = NO_REVISION
    val likesRevision: StateFlow<Long> get() = NO_REVISION

    /** The account's own profile. */
    suspend fun author(authorId: String): AuthorProfile = throw UnsupportedOperationException()

    suspend fun works(authorId: String, page: Long): AuthorWorkCardPage = throw UnsupportedOperationException()

    suspend fun ownFavorites(authorId: String, page: Long): ContentCollectionPage = throw UnsupportedOperationException()

    suspend fun ownLikes(authorId: String, page: Long): ContentCollectionPage = throw UnsupportedOperationException()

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
    private val profiles: (() -> ProfileSources)? = null,
    private val snapshots: (() -> ReaderSnapshotStore)? = null,
    private val recent: RecentLists? = null,
    private val readerIdentity: () -> String = { transport().identity.value.accountId ?: ReaderIdentity.GUEST },
) : UserPageSources {
    override val cards = ContentCardReader { target: ContentTarget ->
        readCard(transport(), target, known, snapshots?.invoke())
    }

    override val visibility: StateFlow<Long> get() = revisions.revalidations
    override val refusedWorks: Flow<String> get() = revisions.refusedWorks
    override val favoritesRevision: StateFlow<Long> get() = revisions.favoritesRevision
    override val likesRevision: StateFlow<Long> get() = revisions.likesRevision

    override suspend fun storedCard(target: ContentTarget): ContentCard? {
        val reader = known.begin() ?: return null
        if (readerIdentity() != (reader.account ?: ReaderIdentity.GUEST)) return null
        val store = snapshots?.invoke() ?: return null
        return store.historyCard(target)?.takeIf {
            known.current(reader, target) && readerIdentity() == (reader.account ?: ReaderIdentity.GUEST)
        }
    }

    override fun cachedCard(target: ContentTarget): ContentCard? =
        known.card(target)?.takeIf { readerIdentity() == (identity.value.accountId ?: ReaderIdentity.GUEST) }

    override fun cachedOwner(authorId: String): AuthorProfile? =
        profiles?.invoke()?.cachedAuthor(authorId)?.takeIf {
            it.id == authorId && it.isOwner && identity.value.confirmedAccountId == authorId && readerIdentity() == authorId
        }

    override suspend fun favorites(): List<ContentTarget> = favoritesStore().targets()

    override suspend fun history(): List<ContentTarget> {
        val id = identity.value.accountId ?: ReaderIdentity.GUEST
        if (readerIdentity() != id) throw CancellationException()
        val targets = historyStore().read()
        if (readerIdentity() != id) throw CancellationException()
        return targets
    }

    override val currentFeedLayout: FeedLayout? get() = preferences().latest?.effectiveFeedLayout

    override val feedLayout: Flow<FeedLayout>
        get() = preferences().preferences.map { it.effectiveFeedLayout }.distinctUntilChanged()

    override val identity: StateFlow<IdentityState> get() = transport().identity

    override val revision: StateFlow<Long> get() = revisions.revision

    override suspend fun author(authorId: String): AuthorProfile {
        val start = identity.value
        val shared = profiles?.invoke()
        val result = try {
            shared?.author(authorId) ?: transport().reading { api, credential -> api.author(authorId, credential) }
        } catch (failure: ReadingRequestException) {
            if (identity.value == start && (failure.status in setOf(401, 403, 404, 410) ||
                    failure.failure == com.artvenn.reading.ReadingFailure.NOT_FOUND ||
                    failure.failure == com.artvenn.reading.ReadingFailure.INVALID_RESPONSE)) {
                shared?.forgetAuthor(authorId)
                recent?.denyProfile()
            }
            throw failure
        }
        if (identity.value == start && start.confirmedAccountId == authorId && readerIdentity() == authorId) {
            if (result.id == authorId && result.isOwner) shared?.rememberAuthor(result) else {
                shared?.forgetAuthor(authorId)
                recent?.denyProfile()
            }
        }
        return result
    }

    override suspend fun works(authorId: String, page: Long): AuthorWorkCardPage =
        recent.rememberFirstPage(ListSlot.WORKS, authorId, page, { ListPreview.works(authorId, it.items) }) {
            val owner = identity.value
            transport().reading { api, credential ->
                if (owner.confirmedAccountId != authorId || identity.value != owner ||
                    readerIdentity() != authorId || credential == null
                ) throw CancellationException()
                api.authorWorkCards(authorId, page, credential)
            }.also { rows ->
                if (identity.value != owner || readerIdentity() != authorId) throw CancellationException()
                if (rows.items.any { it.visibility == null || it.publiclyVisible == null }) {
                    throw ReadingRequestException(com.artvenn.reading.ReadingFailure.INVALID_RESPONSE)
                }
            }
        }

    override suspend fun ownFavorites(authorId: String, page: Long): ContentCollectionPage =
        recent.rememberFirstPage(ListSlot.FAVORITES, authorId, page, { ListPreview.cards(it.items) }) {
            transport().reading { api, credential -> api.authorFavorites(authorId, page, credential) }
        }

    override suspend fun ownLikes(authorId: String, page: Long): ContentCollectionPage =
        recent.rememberFirstPage(ListSlot.LIKES, authorId, page, { ListPreview.cards(it.items) }) {
            transport().reading { api, credential -> api.authorLikes(authorId, page, credential) }
        }
}

/** The 用户 page reads as a lazy handle: nothing is built until the 用户 destination first opens (P5). */
val LocalUserPageSources = staticCompositionLocalOf<Lazy<UserPageSources>?> { null }


/** A late public response may never refill a previous reader's card slot. */
internal suspend fun readCard(
    transport: SessionTransport, target: ContentTarget, known: KnownWorks?, store: ReaderSnapshotStore?,
): ContentCard {
    val owner = transport.identity.value
    val ticket = known?.begin()
    fun checkReader() {
        val now = transport.identity.value
        if (owner.accountId != now.accountId || owner.revision != now.revision) throw CancellationException()
    }
    val result = try {
        transport.reading { client, credential ->
            checkReader()
            client.contentCard(target.type, target.id, credential)
        }
    } catch (failure: ReadingRequestException) {
        checkReader()
        if (failure.status in setOf(401, 403, 404, 410)) {
            known?.withdraw(target)
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                when (target.type) {
                    ContentTargetType.CATALOG -> store?.removeDetail(target.id)
                    ContentTargetType.WORK -> store?.removeWork(target.id)
                    ContentTargetType.UNKNOWN -> Unit
                }
            }
        }
        throw failure
    }
    checkReader()
    if (result.target == target) known?.remember(ticket, result)
    return result
}
