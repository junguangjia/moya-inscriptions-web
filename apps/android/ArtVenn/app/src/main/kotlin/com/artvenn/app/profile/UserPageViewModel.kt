package com.artvenn.app.profile

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.UserPageSources
import com.artvenn.app.media.OwnerWorkImageReader
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.PublishingVisibility
import com.artvenn.reading.DeviceCardPages
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListPaging
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePage
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ProfilePageSource
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.WorkCards
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** The tabs of the 用户 page, in the Web's order (the owner's `tabs`: 作品 / 收藏 / 喜欢 / 历史). */
enum class UserTab { WORKS, FAVORITES, LIKES, HISTORY }

/** What the 用户 page asks of its model (implemented by [UserPageViewModel]). */
internal interface UserPageIntents {
    fun activate(tab: UserTab)

    suspend fun pullToRefresh(tab: UserTab) = Unit

    fun loadMore(tab: UserTab)

    fun retry(tab: UserTab)

    /** 重试 after a failed read of the own profile. */
    fun retryProfile() = Unit
}

/** The signed-in owner of the 用户 page: the account, and its stored profile shown until its own read answers. */
@Immutable
data class UserPageOwner(val accountId: String, val stored: AccountProfile?, val revision: Long = 0) {
    internal fun canShowWorks(identity: IdentityState): Boolean = identity.confirmedAccountId == accountId && identity.revision == revision

    internal fun isCurrent(identity: IdentityState): Boolean = identity.accountId == accountId && identity.revision == revision
}

internal data class OwnWorkGridImages(val accountId: String, val revision: Long, val coversByWork: Map<String, String>) {
    fun readerFor(card: ContentCard): OwnerWorkImageReader? {
        val cover = card.media?.id ?: return null
        // The same media may also be used by a different, public work.
        if (card.authorId != accountId || coversByWork[card.target.id] != cover) return null
        return OwnerWorkImageReader(accountId, revision, setOf(cover))
    }
}

/**
 * The 用户 page.
 *
 * Signed out (N11): 收藏 lists the device favorites and 历史 the device history, 12 per page, each
 * page resolving through `readContentCard` only the entries it shows (D22: at most 12 reads in
 * flight, showing hits in order. A missing entry is skipped. Transient errors retain siblings and
 * offer 重试 without committing a partial cursor. The Web resolves the
 * whole list); 作品 and 喜欢 read nothing and are empty (profile-list.tsx resolves an empty local
 * list for them).
 *
 * Signed in (A2b B19): the own profile ([header], read with the account's credential; the stored
 * profile shows meanwhile, cache-first), 作品 (every own work, unavailable ones included, as the
 * Web shows them to the owner), the server 收藏 and 喜欢 (12 per page) and this account's history.
 *
 * A list loads again (pages 1 through the last loaded) each time its tab becomes active, as the
 * Web reloads on every activation. Each revision (ruling 15: a write, a merge round or an identity
 * change) reads the own profile again and grows [refresh], so the page reloads its active list; an
 * identity change also replaces the lists with the new reader's. Nothing retries by itself.
 * [scope] replaces `viewModelScope` in tests.
 */
internal class UserPageViewModel(
    private val sources: UserPageSources,
    scope: CoroutineScope? = null,
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
) : ViewModel(), UserPageIntents {
    private val work: CoroutineScope = scope ?: viewModelScope

    /** The grids' layout: 书法模式 the reading grid, 正常模式 the masonry. */
    val layout: StateFlow<FeedLayout> = sources.feedLayout
        .stateIn(work, SharingStarted.Eagerly, sources.currentFeedLayout ?: FeedLayout.DEFAULT)

    var favorites: ProfileListPaging<ContentCard> = deviceList(sources::favorites)
        private set

    private val mutableOwner = MutableStateFlow(ownerNow())

    /** The signed-in owner, or null for the guest page. */
    val owner: StateFlow<UserPageOwner?> = mutableOwner.asStateFlow()

    private val mutableWorkImages = MutableStateFlow<OwnWorkGridImages?>(null)

    /** The private cover media from this owner revision's own 作品 list. */
    val workImages: StateFlow<OwnWorkGridImages?> = mutableWorkImages.asStateFlow()

    private fun initialHeader(owner: UserPageOwner?): ProfileHeader {
        if (owner == null || !owner.canShowWorks(sources.identity.value)) return ProfileHeader.Loading
        return sources.cachedOwner(owner.accountId)?.takeIf { it.id == owner.accountId && it.isOwner }
            ?.let(ProfileHeader::Loaded) ?: ProfileHeader.Loading
    }

    private val mutableHeader = MutableStateFlow(initialHeader(mutableOwner.value))

    /** The own profile (signed in). */
    val header: StateFlow<ProfileHeader> = mutableHeader.asStateFlow()

    private val mutableRefresh = MutableStateFlow(0L)

    /** Grows with each revision: the page then loads its active list again. */
    val refresh: StateFlow<Long> = mutableRefresh.asStateFlow()

    /** The reader's history (the account's own, or the guest list), replaced on an identity change. */
    var history: ProfileListPaging<ContentCard> = deviceList(sources::history)
        private set

    private var own: Map<UserTab, ProfileListPaging<ContentCard>> = ownLists(mutableOwner.value)
    private var profileRead: Job? = null
    private var visibility = sources.visibility.value
    private val collectionTime = mutableMapOf<UserTab, Long>()

    init {
        readProfile()
        work.launch {
            sources.revision.drop(1).collect { onRevision() }
        }
        work.launch {
            var previous = sources.identity.value
            sources.identity.collect { now ->
                val prior = previous
                previous = now
                val owner = mutableOwner.value ?: return@collect
                if (!owner.isCurrent(now) || !owner.isCurrent(prior)) return@collect
                if (now.sequence != prior.sequence || now.status != prior.status) {
                    collectionTime.clear()
                    own[UserTab.FAVORITES]?.invalidate()
                    own[UserTab.LIKES]?.invalidate()
                    if (owner.canShowWorks(now)) mutableRefresh.value++
                }
            }
        }
    }

    /** The list of [tab] for the current reader, or null for a guest's 作品 and 喜欢 (always [EMPTY]). */
    fun list(tab: UserTab): ProfileListPaging<ContentCard>? = when (tab) {
        UserTab.HISTORY -> history
        UserTab.FAVORITES -> own[tab] ?: favorites
        UserTab.WORKS, UserTab.LIKES -> own[tab]
    }

    override fun activate(tab: UserTab) {
        if (mutableOwner.value != null && (tab == UserTab.FAVORITES || tab == UserTab.LIKES)) {
            val at = collectionTime[tab]
            if (at != null && elapsed() - at !in 0L until 30L * 60 * 1000) {
                own[tab]?.invalidate()
                collectionTime.remove(tab)
            }
        }
        list(tab)?.load()
    }

    override suspend fun pullToRefresh(tab: UserTab) {
        val owner = mutableOwner.value
        val identity = sources.identity.value
        if (owner?.accountId != identity.accountId || (owner != null && !owner.isCurrent(identity))) return
        if (profileRead?.isActive == true) return
        val first = list(tab)?.refresh() ?: return
        readProfile()
        val read = profileRead
        first.join()
        read?.join()
    }

    override fun loadMore(tab: UserTab) {
        list(tab)?.loadMore()
    }

    override fun retry(tab: UserTab) {
        list(tab)?.retry()
    }

    override fun retryProfile() {
        if (mutableHeader.value.readFailure == null || profileRead?.isActive == true) return
        readProfile()
    }

    private fun onRevision() {
        val next = ownerNow()
        val previous = mutableOwner.value
        val changed = next?.accountId != previous?.accountId || next?.revision != previous?.revision
        val clear = changed || visibility != sources.visibility.value
        visibility = sources.visibility.value
        if (clear) collectionTime.clear()
        own.values.forEach { it.invalidate(clear) }
        favorites.invalidate(clear)
        history.invalidate(clear)
        if (changed) {
            mutableWorkImages.value = null
            own = ownLists(next)
            history = deviceList(sources::history)
            favorites = deviceList(sources::favorites)
            mutableHeader.value = initialHeader(next)
        }
        mutableOwner.value = next
        readProfile()
        mutableRefresh.value += 1
    }

    private fun ownerNow(): UserPageOwner? {
        val identity = sources.identity.value
        val accountId = identity.accountId ?: return null
        return UserPageOwner(accountId, identity.profile?.takeIf { it.id == accountId }, identity.revision)
    }

    private fun readProfile() {
        profileRead?.cancel()
        val owner = mutableOwner.value ?: return
        val current = mutableHeader.value
        if (current.readFailure != null) {
            mutableHeader.value = (current as? ProfileHeader.Loaded)?.copy(refreshFailure = null) ?: ProfileHeader.Loading
        }
        profileRead = work.launch {
            try {
                val profile = sources.author(owner.accountId)
                currentCoroutineContext().ensureActive()
                if (!owner.isCurrent(sources.identity.value)) return@launch
                mutableHeader.value = if (profile.id == owner.accountId) ProfileHeader.Loaded(profile)
                    else ProfileHeader.Failed(ReadingFailure.INVALID_RESPONSE)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (!owner.isCurrent(sources.identity.value)) return@launch
                val request = error as? ReadingRequestException
                val failure = request?.failure ?: ReadingFailure.UNEXPECTED
                val verified = mutableHeader.value as? ProfileHeader.Loaded
                mutableHeader.value = if (verified != null && owner.canShowWorks(sources.identity.value) && request.allowsRetainingProfile()) {
                    verified.copy(refreshFailure = failure)
                } else ProfileHeader.Failed(failure)
            }
        }
    }

    /** The account's server lists: 作品, 收藏 and 喜欢. */
    private fun ownLists(owner: UserPageOwner?): Map<UserTab, ProfileListPaging<ContentCard>> {
        if (owner == null) return emptyMap()
        val accountId = owner.accountId
        val privateCovers = mutableMapOf<String, String>()
        val works = ProfilePageSource { page, _ ->
            if (!owner.isCurrent(sources.identity.value)) throw CancellationException()
            val result = sources.works(accountId, page)
            currentCoroutineContext().ensureActive()
            if (!owner.isCurrent(sources.identity.value)) throw CancellationException()
            sources.recordWorks(result.items)
            val cards = result.items.map { work ->
                val card = WorkCards.card(work)
                privateCovers.remove(work.id)
                if (work.canEdit && work.authorId == accountId && (work.visibility == PublishingVisibility.SELF || work.publiclyVisible == false)) {
                    card.media?.id?.let { privateCovers[work.id] = it }
                }
                card
            }
            mutableWorkImages.value = OwnWorkGridImages(accountId, owner.revision, privateCovers.toMap())
            ProfilePage(cards, result.total.toLong())
        }
        fun collection(tab: UserTab, read: suspend (String, Long) -> com.artvenn.model.ContentCollectionPage) =
            ProfilePageSource { page, _ ->
                val started = sources.identity.value
                if (!owner.isCurrent(started)) throw CancellationException()
                val result = read(accountId, page)
                currentCoroutineContext().ensureActive()
                if (!owner.isCurrent(sources.identity.value) || started.sequence != sources.identity.value.sequence) {
                    throw CancellationException()
                }
                if (page == 1L && owner.canShowWorks(started)) collectionTime[tab] = elapsed()
                ProfilePage(result.items, result.total)
            }
        val favorites = collection(UserTab.FAVORITES, sources::ownFavorites)
        val likes = collection(UserTab.LIKES, sources::ownLikes)
        return mapOf(
            UserTab.WORKS to ProfileListPaging(work, ProfilePageSizes.CONTENT, works, ::cardKey),
            UserTab.FAVORITES to ProfileListPaging(work, ProfilePageSizes.CONTENT, favorites, ::cardKey),
            UserTab.LIKES to ProfileListPaging(work, ProfilePageSizes.CONTENT, likes, ::cardKey),
        )
    }

    /**
     * A device list as a profile list: its first page reads the stored targets afresh, and each
     * page resolves only what it shows, so a removed favorite or a withdrawn record leaves.
     */
    private fun deviceList(read: suspend () -> List<ContentTarget>): ProfileListPaging<ContentCard> {
        val reader = sources.identity.value
        fun checkReader() {
            val now = sources.identity.value
            if (reader.revision != now.revision || reader.accountId != now.accountId) throw CancellationException()
        }
        val pages = DeviceCardPages(
            targets = {
                checkReader()
                read().also { checkReader() }
            },
            reader = com.artvenn.reading.ContentCardReader { target ->
                checkReader()
                sources.cards.card(target).also { checkReader() }
            },
            cached = { target ->
                checkReader()
                sources.cachedCard(target)
            },
            stored = { target ->
                checkReader()
                sources.storedCard(target).also { checkReader() }
            },
        )
        return ProfileListPaging(work, ProfilePageSizes.CONTENT, pages, ::cardKey)
    }

    companion object {
        /** 作品 and 喜欢 of a guest: loaded and empty (暂无可显示的内容), with no request. */
        val EMPTY: ProfileListState<ContentCard> = ProfileListState(ProfilePageSizes.CONTENT, page = 1)
    }
}
