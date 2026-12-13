package com.artvenn.app.profile

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.ProfileSources
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.model.AuthorPerson
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ContentCard
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListPaging
import com.artvenn.reading.ProfilePage
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ProfilePageSource
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.WorkCards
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

/**
 * One author's profile (N02 to N04): the profile read, the three content lists and the open people
 * list, each created on first use. Every open reads the profile once; a profile read earlier in the
 * process shows meanwhile. A tab's list loads (pages 1 through the last loaded, replacing its
 * records) each time it becomes active, as the Web rechecks privacy and availability on return;
 * the 作品 list keeps only available works and records every work it read. Nothing retries by
 * itself. [scope] replaces `viewModelScope` in tests.
 */
internal class ProfileViewModel(
    private val authorId: String,
    private val sources: ProfileSources,
    scope: CoroutineScope? = null,
    revisions: Flow<Long>? = null,
) : ViewModel(), ProfileIntents {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutableHeader = MutableStateFlow<ProfileHeader>(
        sources.cachedAuthor(authorId)?.let(ProfileHeader::Loaded) ?: ProfileHeader.Loading,
    )
    val header: StateFlow<ProfileHeader> = mutableHeader.asStateFlow()

    /** The grids' layout: 书法模式 the reading grid, 正常模式 the masonry. */
    val layout: StateFlow<FeedLayout> = sources.feedLayout
        .stateIn(work, SharingStarted.Eagerly, sources.currentFeedLayout ?: FeedLayout.DEFAULT)

    private var profileRead: Job? = null
    private val lists = HashMap<ProfileTab, ProfileListPaging<ContentCard>>()
    private val people = HashMap<ProfilePeople, ProfileListPaging<AuthorPerson>>()
    private val ownPeople = HashMap<ProfilePeople, OwnPeopleList>()

    init {
        profileRead = work.launch { readProfile() }
        // A2b B24 to B26: each revision (a follow, a block, a like elsewhere) reads the profile
        // again, its counts and `following` included, keeping the shown one meanwhile, and the
        // open people list again (the Web's `authorRevision` dependency).
        if (revisions != null) {
            work.launch {
                var seen: Long? = null
                revisions.collect { revision ->
                    val previous = seen
                    seen = revision
                    if (previous != null && previous != revision) onRevision()
                }
            }
        }
    }

    private fun onRevision() {
        lists.values.forEach { it.cancelRefresh() }
        profileRead?.cancel()
        profileRead = work.launch { readProfile() }
        people.values.forEach { it.load() }
        ownPeople.values.forEach { it.load() }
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
        if (!CommunityIdentifiers.isAuthorId(authorId)) {
            mutableHeader.value = ProfileHeader.Failed(ReadingFailure.NOT_FOUND)
            return
        }
        try {
            val profile = sources.author(authorId)
            currentCoroutineContext().ensureActive()
            if (profile.id != authorId) {
                sources.forgetAuthor(authorId)
                mutableHeader.value = ProfileHeader.Failed(ReadingFailure.INVALID_RESPONSE)
                return
            }
            sources.rememberAuthor(profile)
            mutableHeader.value = ProfileHeader.Loaded(profile)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val request = error as? ReadingRequestException
            if (request?.status?.let { it in REFUSALS } == true || request?.failure == ReadingFailure.NOT_FOUND) sources.forgetAuthor(authorId)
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

    /** [tab] became the active tab: load it (again). */
    override fun activate(tab: ProfileTab) {
        list(tab).load()
    }

    override suspend fun pullToRefresh(tab: ProfileTab) {
        if (profileRead?.isActive == true) return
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
        people.clear()
        ownPeople.values.forEach { it.close() }
        ownPeople.clear()
    }

    private fun contentSource(tab: ProfileTab): ProfilePageSource<ContentCard> = when (tab) {
        ProfileTab.WORKS -> ProfilePageSource { page, _ ->
            val result = sources.works(authorId, page)
            currentCoroutineContext().ensureActive()
            sources.recordWorks(result.items)
            ProfilePage(result.items.filter { it.available }.map(WorkCards::card), result.total.toLong())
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

    private companion object {
        /** Answers that mean the reader may not see the profile: the kept copy is dropped. */
        val REFUSALS = setOf(401, 403, 404, 410)
    }
}
