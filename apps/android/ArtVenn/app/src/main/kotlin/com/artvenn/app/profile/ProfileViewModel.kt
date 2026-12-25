package com.artvenn.app.profile

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.ProfileSources
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.model.AuthorPerson
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTargetType
import com.artvenn.model.AuthorWorkCardPage
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListPaging
import com.artvenn.reading.ProfilePage
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ProfilePageSource
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.artvenn.reading.social.OwnPeopleList
import com.artvenn.reading.social.PeopleCommand
import com.artvenn.reading.social.PeopleListKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** The content tabs a visitor sees on another author's profile, in the Web's order (`publicTabs`). */
enum class ProfileTab { WORKS, FAVORITES, LIKES }

/** What the profile header shows (author-profile.tsx, the profile read's states). */
@Immutable
sealed interface ProfileHeader {
    /** No profile yet: the name 作者主页 and the letter 作, no meta, bio, IP or counts. */
    data object Loading : ProfileHeader

    /** The profile, shown from this process's earlier read or its own read. */
    data class Loaded(val profile: AuthorProfile, val refreshFailure: ReadingFailure? = null) : ProfileHeader

    /**
     * The read failed: 作者主页 with the error line (内容不可用或此列表未公开 for 404, otherwise
     * 暂时无法完成，请重试) and 重试 (the Web re-reads only on window focus, which an app lacks).
     */
    data class Failed(val failure: ReadingFailure) : ProfileHeader

    val readFailure: ReadingFailure?
        get() = when (this) {
            is Failed -> failure
            is Loaded -> refreshFailure
            Loading -> null
        }
}

internal fun ReadingRequestException?.allowsRetainingProfile(): Boolean =
    this?.failure == ReadingFailure.NETWORK || (this?.status ?: 0) in 500..599

internal fun ReadingRequestException?.refusesProfile(): Boolean =
    this != null && (status in setOf(401, 403, 404, 410) || failure == ReadingFailure.NOT_FOUND ||
        failure == ReadingFailure.INVALID_RESPONSE)

/** Only a live, confirmed owner's page can carry the restricted cover transport. */
internal fun AuthorWorkCardPage.gridPage(authorId: String, owner: Boolean): ProfilePage<ContentCard> {
    val ownerOnly = mutableSetOf<ContentCard>()
    val cards = items.mapNotNull { row ->
        if (row.card.authorId != authorId || row.card.target.type != ContentTargetType.WORK) return@mapNotNull null
        if (!owner && (!row.available || row.ownerVersion || row.visibility != null || row.publiclyVisible != null)) {
            return@mapNotNull null
        }
        // A visibility label alone cannot authorize an authenticated image read.
        if (!row.ownerVersion && (row.publiclyVisible == false ||
                row.visibility == com.artvenn.model.PublishingVisibility.SELF)
        ) return@mapNotNull null
        val card = row.card.copy(mediaCount = row.mediaCount.takeIf { it > 0L })
        if (owner && row.ownerVersion) ownerOnly += card
        card
    }
    return ProfilePage(cards, total.toLong(), ownerOnly)
}

/** A rejected detail ends the authority of the matching page, even on a warm return. */
internal fun ProfileListPaging<ContentCard>.withdraw(workId: String) {
    if (state.value.items.any { it.target.type == ContentTargetType.WORK && it.target.id == workId }) invalidate()
}

/** A visitor's three lists plus the layer's people flow. The owner profile itself uses UserPage. */
internal class ProfileViewModel(
    private val authorId: String,
    private val sources: ProfileSources,
    scope: CoroutineScope? = null,
    private val revisions: StateFlow<Long>? = null,
    private val visibility: StateFlow<Long>? = null,
    private val identities: StateFlow<IdentityState>? = null,
    private val peopleOnly: Boolean = false,
    initiallyVisible: Boolean = true,
    refusedWorks: Flow<String>? = null,
) : ViewModel(), ProfileIntents {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutableHeader = MutableStateFlow<ProfileHeader>(
        if (peopleOnly) ProfileHeader.Loading else sources.cachedAuthor(authorId)?.let(ProfileHeader::Loaded) ?: ProfileHeader.Loading,
    )
    val header: StateFlow<ProfileHeader> = mutableHeader.asStateFlow()

    /** The grids' layout: 书法模式 the reading grid, 正常模式 the masonry. */
    val layout: StateFlow<FeedLayout> = sources.feedLayout
        .stateIn(work, SharingStarted.Eagerly, sources.currentFeedLayout ?: FeedLayout.DEFAULT)

    private var profileRead: Job? = null
    private val lists = HashMap<ProfileTab, ProfileListPaging<ContentCard>>()
    private val people = HashMap<ProfilePeople, ProfileListPaging<AuthorPerson>>()
    private val ownPeople = HashMap<ProfilePeople, OwnPeopleList>()

    private var visible = initiallyVisible
    private var pending = !visible
    private val mutableRefresh = MutableStateFlow(0L)
    val refresh = mutableRefresh.asStateFlow()
    private var denied = false

    init {
        if (visible && !peopleOnly) profileRead = work.launch { readProfile() }
        watch(revisions, clear = false)
        watch(visibility, clear = true)
        // Only another reader (an account change or a sign-out) ends the pages; a same-account re-check does not.
        watch(identities, clear = true) { it.accountId to it.revision }
        if (!peopleOnly && refusedWorks != null) work.launch {
            refusedWorks.collect { id ->
                lists.values.forEach { it.withdraw(id) }
            }
        }
    }

    private fun <T> watch(source: StateFlow<T>?, clear: Boolean, key: (T) -> Any? = { it }) {
        if (source == null) return
        var seen = key(source.value)
        work.launch {
            source.collect { value ->
                val next = key(value)
                if (seen == next) return@collect
                seen = next
                if (source === identities) closePeople()
                if (clear) {
                    mutableHeader.value = ProfileHeader.Loading
                    denied = false
                }
                lists.values.forEach { it.invalidate(clear) }
                people.values.forEach { it.invalidate(clear) }
                profileRead?.cancel()
                pending = true
                if (visible) reconcile()
            }
        }
    }

    fun present(active: Boolean) {
        visible = active
        if (active && pending) reconcile()
    }

    private fun reconcile() {
        pending = false
        if (!peopleOnly) profileRead = work.launch { readProfile() }
        people.values.forEach { it.load() }
        ownPeople.values.forEach { it.load() }
        mutableRefresh.value++
    }

    private fun refuse() {
        denied = true
        sources.forgetAuthor(authorId)
        lists.values.forEach { it.invalidate() }
        people.values.forEach { it.invalidate() }
    }

    /** 重试 after a failed profile read: one new read. */
    override fun retryProfile() {
        if (mutableHeader.value.readFailure == null || profileRead?.isActive == true) return
        rereadProfile()
    }

    private fun rereadProfile(): Job {
        val current = mutableHeader.value as? ProfileHeader.Loaded
        mutableHeader.value = current?.copy(refreshFailure = null) ?: ProfileHeader.Loading
        return work.launch { readProfile() }.also { profileRead = it }
    }

    private suspend fun readProfile() {
        if (identities?.value?.accountId == authorId) return
        if (!CommunityIdentifiers.isAuthorId(authorId)) {
            mutableHeader.value = ProfileHeader.Failed(ReadingFailure.NOT_FOUND)
            return
        }
        try {
            val profile = sources.author(authorId)
            currentCoroutineContext().ensureActive()
            if (profile.id != authorId || (identities != null && profile.isOwner)) {
                refuse()
                mutableHeader.value = ProfileHeader.Failed(ReadingFailure.INVALID_RESPONSE)
                return
            }
            sources.rememberAuthor(profile)
            mutableHeader.value = ProfileHeader.Loaded(profile)
            if (denied) {
                denied = false
                mutableRefresh.value++
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val request = error as? ReadingRequestException
            if (request.refusesProfile()) refuse()
            val failure = request?.failure ?: ReadingFailure.UNEXPECTED
            val current = (mutableHeader.value as? ProfileHeader.Loaded)?.takeIf {
                // SessionLifecycle clears this memory when the reader changes.
                sources.cachedAuthor(authorId) == it.profile
            }
            mutableHeader.value = if (current != null && request.allowsRetainingProfile()) {
                current.copy(refreshFailure = failure)
            } else ProfileHeader.Failed(failure)
        }
    }

    /** The list of [tab], created on first use. */
    fun list(tab: ProfileTab): ProfileListPaging<ContentCard> = lists.getOrPut(tab) {
        ProfileListPaging(work, ProfilePageSizes.CONTENT, contentSource(tab)) { "${it.target.type.pathValue}:${it.target.id}" }
    }

    override fun activate(tab: ProfileTab) = activate(tab, 0)

    override fun activate(tab: ProfileTab, firstVisibleIndex: Int) {
        if (!denied && !peopleOnly) list(tab).resume(firstVisibleIndex)
    }

    override suspend fun pullToRefresh(tab: ProfileTab) {
        if (profileRead?.isActive == true || denied || peopleOnly) return
        val first = list(tab).refresh() ?: return
        val read = rereadProfile()
        first.join()
        read.join()
    }

    override fun loadMore(tab: ProfileTab) {
        list(tab).loadMore()
    }

    override fun retry(tab: ProfileTab) {
        list(tab).retry()
    }

    /** The open people list of [kind], created (and first loaded) when it opens. */
    fun people(kind: ProfilePeople): ProfileListPaging<AuthorPerson> = people.getOrPut(kind) {
        ProfileListPaging(work, ProfilePageSizes.PEOPLE, peopleSource(kind)) { it.id }.also { it.load() }
    }

    /**
     * The own 关注 or 粉丝 list (B25) with its management, created (and first loaded) when it
     * opens: [command] unfollows or blocks one person, [allowed] is a confirmed own list,
     * [accountEpoch] changes with the account, [onBlocked] is told each blocked follower and
     * [onChanged] runs once after a run with any success.
     */
    fun ownPeople(
        kind: ProfilePeople,
        command: PeopleCommand,
        allowed: () -> Boolean,
        accountEpoch: () -> Long,
        onBlocked: (String) -> Unit,
        onChanged: () -> Unit,
    ): OwnPeopleList = ownPeople.getOrPut(kind) {
        val listKind = if (kind == ProfilePeople.FOLLOWING) PeopleListKind.FOLLOWING else PeopleListKind.FOLLOWERS
        OwnPeopleList(work, listKind, peopleSource(kind), command, allowed, accountEpoch, onBlocked, onChanged).also { it.load() }
    }

    /** The people list closed: the next opening starts afresh, as the Web mounts a new list. */
    fun closePeople() {
        people.values.forEach { it.invalidate() }
        people.clear()
        ownPeople.values.forEach { it.close() }
        ownPeople.clear()
    }

    private fun contentSource(tab: ProfileTab): ProfilePageSource<ContentCard> = when (tab) {
        ProfileTab.WORKS -> ProfilePageSource { page, _ ->
            sources.works(authorId, page).gridPage(authorId, owner = false)
        }
        ProfileTab.FAVORITES -> ProfilePageSource { page, _ ->
            val result = sources.favorites(authorId, page)
            ProfilePage(result.items, result.total)
        }
        ProfileTab.LIKES -> ProfilePageSource { page, _ ->
            val result = sources.likes(authorId, page)
            ProfilePage(result.items, result.total)
        }
    }

    private fun peopleSource(kind: ProfilePeople): ProfilePageSource<AuthorPerson> = ProfilePageSource { page, _ ->
        val result = when (kind) {
            ProfilePeople.FOLLOWING -> sources.following(authorId, page)
            ProfilePeople.FOLLOWERS -> sources.followers(authorId, page)
        }
        ProfilePage(result.items, result.total.toLong())
    }
}
