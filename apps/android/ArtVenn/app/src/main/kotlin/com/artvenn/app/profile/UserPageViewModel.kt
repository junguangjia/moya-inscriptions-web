package com.artvenn.app.profile

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.UserPageSources
import com.artvenn.app.media.OwnerWorkImageReader
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.DeviceCardPages
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListPaging
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePage
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ProfilePageSource
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** The tabs of the 用户 page, in the Web's order (the owner's `tabs`: 作品 / 收藏 / 喜欢 / 历史). */
enum class UserTab { WORKS, FAVORITES, LIKES, HISTORY }

/** What the 用户 page asks of its model (implemented by [UserPageViewModel]). */
internal interface UserPageIntents {
    fun activate(tab: UserTab)

    fun activate(tab: UserTab, firstVisibleIndex: Int) = activate(tab)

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

    internal fun images(identity: IdentityState, works: ProfileListState<ContentCard>): OwnWorkGridImages? {
        if (!canShowWorks(identity) || works.page == 0L) return null
        val covers = works.ownerOnly.mapNotNull { card ->
            card.media?.takeIf { it.src.startsWith("/api/community/") }?.let { media -> card.target.id to media.id }
        }.toMap()
        return OwnWorkGridImages(accountId, revision, covers)
    }
}

internal data class OwnWorkGridImages(val accountId: String, val revision: Long, val coversByWork: Map<String, String>) {
    fun readerFor(card: ContentCard): OwnerWorkImageReader? {
        val cover = card.media?.id ?: return null
        // The same media may also be used by a different, public work.
        if (card.target.type != ContentTargetType.WORK || card.authorId != accountId || coversByWork[card.target.id] != cover) return null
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
 * The user's destination and overlays share this model. Activation reuses recent pages.
 * Access changes discard every visible copy. Other changes are reconciled on presentation.
 * [scope] replaces `viewModelScope` in tests.
 */
internal class UserPageViewModel(
    private val sources: UserPageSources,
    scope: CoroutineScope? = null,
    initiallyVisible: Boolean = true,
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

    private val denied = MutableStateFlow(false)
    val profileDenied: StateFlow<Boolean> = denied.asStateFlow()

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
    private var revision = sources.revision.value
    private var visible = initiallyVisible
    private var activeTab: UserTab? = null
    private var headerDue = !initiallyVisible

    init {
        if (visible) readProfile()
        work.launch {
            combine(sources.revision, sources.visibility) { change, access -> change to access }.collect { (change, access) ->
                if (change != revision || visibility != access) onRevision()
            }
        }
        val initial = sources.identity.value
        work.launch {
            var previous = initial
            sources.identity.collect { now ->
                val prior = previous
                previous = now
                // A same-account re-check keeps the pages: the page hides them and refuses reads
                // until the check confirms, and a read started before it is dropped.
                if (prior.accountId != now.accountId || prior.revision != now.revision) {
                    if (mutableOwner.value != ownerNow()) onRevision()
                } else if (prior.confirmedAccountId == null && now.confirmedAccountId != null &&
                    mutableHeader.value.readFailure != null
                ) {
                    // A header that failed (offline at start, say) tries again once the check confirms.
                    requestHeader()
                }
            }
        }
        work.launch {
            sources.refusedWorks.collect { id ->
                // The owner's own 作品 keeps a work set to 仅自己可见: keep the range and let the
                // next return check the head and the visible page; the counts change either way.
                val works = own[UserTab.WORKS]
                if (works != null && works.state.value.items.any { it.target.type == ContentTargetType.WORK && it.target.id == id }) {
                    works.invalidate(clear = false)
                    requestHeader()
                }
                own.forEach { (tab, list) -> if (tab != UserTab.WORKS) list.withdraw(id) }
                favorites.withdraw(id)
                history.withdraw(id)
            }
        }
        followCollection(UserTab.FAVORITES, sources.favoritesRevision)
        followCollection(UserTab.LIKES, sources.likesRevision)
    }

    private fun followCollection(tab: UserTab, changes: StateFlow<Long>) {
        var previous = changes.value
        work.launch {
            changes.collect { value ->
                if (previous == value) return@collect
                previous = value
                list(tab)?.invalidate(clear = false)
                if (visible && activeTab == tab) mutableRefresh.value++
            }
        }
    }

    fun present(active: Boolean) {
        visible = active
        if (active && headerDue) readProfile()
    }

    private fun requestHeader() {
        if (visible) readProfile() else {
            profileRead?.cancel()
            headerDue = true
        }
    }

    /** The list of [tab] for the current reader, or null for a guest's 作品 and 喜欢 (always [EMPTY]). */
    fun list(tab: UserTab): ProfileListPaging<ContentCard>? = when (tab) {
        UserTab.HISTORY -> history
        UserTab.FAVORITES -> own[tab] ?: favorites
        UserTab.WORKS, UserTab.LIKES -> own[tab]
    }

    private fun mayRead(): Boolean {
        val identity = sources.identity.value
        val owner = mutableOwner.value ?: return identity.accountId == null
        return !denied.value && owner.canShowWorks(identity)
    }

    // A like or a history item can name the same work as a pending edit in 作品.
    fun opensOwnerVersion(target: ContentTarget): Boolean =
        activeTab == UserTab.WORKS && mayRead() &&
            own[UserTab.WORKS]?.state?.value?.ownerOnly?.any { it.target == target } == true

    override fun activate(tab: UserTab) = activate(tab, 0)

    override fun activate(tab: UserTab, firstVisibleIndex: Int) {
        activeTab = tab
        if (!mayRead()) return
        val grid = list(tab) ?: return
        if (tab in own) grid.resume(firstVisibleIndex) else grid.resumeDevice()
    }

    override suspend fun pullToRefresh(tab: UserTab) {
        if (!mayRead()) return
        if (profileRead?.isActive == true) return
        val first = list(tab)?.refresh() ?: return
        readProfile()
        val read = profileRead
        first.join()
        read?.join()
    }

    override fun loadMore(tab: UserTab) {
        if (mayRead()) list(tab)?.loadMore()
    }

    override fun retry(tab: UserTab) {
        if (mayRead()) list(tab)?.retry()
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
        revision = sources.revision.value
        own.values.forEach { it.invalidate(clear) }
        favorites.invalidate(clear)
        history.invalidate(clear)
        if (clear) {
            denied.value = false
            mutableHeader.value = ProfileHeader.Loading
        }
        if (changed) {
            own = ownLists(next)
            history = deviceList(sources::history)
            favorites = deviceList(sources::favorites)
            mutableHeader.value = initialHeader(next)
        }
        mutableOwner.value = next
        requestHeader()
        mutableRefresh.value += 1
    }

    private fun ownerNow(): UserPageOwner? {
        val identity = sources.identity.value
        val accountId = identity.accountId ?: return null
        return UserPageOwner(accountId, identity.profile?.takeIf { it.id == accountId }, identity.revision)
    }

    private fun readProfile() {
        headerDue = false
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
                if (profile.id != owner.accountId || !profile.isOwner) {
                    refuseProfile()
                    mutableHeader.value = ProfileHeader.Failed(ReadingFailure.INVALID_RESPONSE)
                } else {
                    mutableHeader.value = ProfileHeader.Loaded(profile)
                    if (denied.value) {
                        denied.value = false
                        mutableRefresh.value++
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (!owner.isCurrent(sources.identity.value)) return@launch
                val request = error as? ReadingRequestException
                if (request.refusesProfile()) refuseProfile()
                val failure = request?.failure ?: ReadingFailure.UNEXPECTED
                val verified = mutableHeader.value as? ProfileHeader.Loaded
                mutableHeader.value = if (verified != null && owner.canShowWorks(sources.identity.value) && request.allowsRetainingProfile()) {
                    verified.copy(refreshFailure = failure)
                } else ProfileHeader.Failed(failure)
            }
        }
    }

    private fun refuseProfile() {
        denied.value = true
        own.values.forEach { it.invalidate() }
        history.invalidate()
    }

    private fun ownLists(owner: UserPageOwner?): Map<UserTab, ProfileListPaging<ContentCard>> {
        if (owner == null) return emptyMap()
        val id = owner.accountId
        fun grid(read: suspend (Long) -> ProfilePage<ContentCard>): ProfileListPaging<ContentCard> {
            val source = ProfilePageSource { page, _ ->
                val started = sources.identity.value
                if (!owner.canShowWorks(started) || denied.value) throw CancellationException()
                val result = read(page)
                currentCoroutineContext().ensureActive()
                if (started != sources.identity.value || denied.value) throw CancellationException()
                result
            }
            return ProfileListPaging(work, ProfilePageSizes.CONTENT, source, elapsed, ::cardKey)
        }
        return mapOf(
            UserTab.WORKS to grid { page -> sources.works(id, page).gridPage(id, owner = true) },
            UserTab.FAVORITES to grid { page -> sources.ownFavorites(id, page).let { ProfilePage(it.items, it.total) } },
            UserTab.LIKES to grid { page -> sources.ownLikes(id, page).let { ProfilePage(it.items, it.total) } },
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
            if (reader.revision != now.revision || reader.accountId != now.accountId || !mayRead()) throw CancellationException()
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
        return ProfileListPaging(work, ProfilePageSizes.CONTENT, pages, elapsed, ::cardKey)
    }

    companion object {
        /** 作品 and 喜欢 of a guest: loaded and empty (暂无可显示的内容), with no request. */
        val EMPTY: ProfileListState<ContentCard> = ProfileListState(ProfilePageSizes.CONTENT, page = 1)
    }
}
