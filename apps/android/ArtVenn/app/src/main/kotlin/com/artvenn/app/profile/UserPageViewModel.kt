package com.artvenn.app.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.UserPageSources
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.reading.DeviceCardPages
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListPaging
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ProfilePageSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** The tabs of the 用户 guest page, in the Web's order (the owner's `tabs`: 作品 / 收藏 / 喜欢 / 历史). */
enum class UserTab { WORKS, FAVORITES, LIKES, HISTORY }

/** What the guest page asks of its model (implemented by [UserPageViewModel]). */
internal interface UserPageIntents {
    fun activate(tab: UserTab)

    fun loadMore(tab: UserTab)

    fun retry(tab: UserTab)
}

/**
 * The 用户 guest page (N11): 收藏 lists the device favorites and 历史 the device history, each
 * resolved into cards through `readContentCard` 12 at a time (a 404 entry is skipped, any other
 * failure fails the list with 重试) and shown 12 per page; 作品 and 喜欢 read nothing and are empty
 * (profile-list.tsx resolves an empty local list for them). A device list loads again (pages 1
 * through the last loaded, from the stored list as it is now) each time its tab becomes active, as
 * the Web reloads on every activation. Nothing retries by itself. [scope] replaces
 * `viewModelScope` in tests.
 */
internal class UserPageViewModel(
    private val sources: UserPageSources,
    scope: CoroutineScope? = null,
) : ViewModel(), UserPageIntents {
    private val work: CoroutineScope = scope ?: viewModelScope

    /** The grids' layout: 书法模式 the reading grid, 正常模式 the masonry. */
    val layout: StateFlow<FeedLayout> = sources.feedLayout
        .stateIn(work, SharingStarted.Eagerly, sources.currentFeedLayout ?: FeedLayout.DEFAULT)

    val favorites: ProfileListPaging<ContentCard> = deviceList(sources::favorites)
    val history: ProfileListPaging<ContentCard> = deviceList(sources::history)

    /** The device list of [tab], or null for 作品 and 喜欢 (always [EMPTY]). */
    fun list(tab: UserTab): ProfileListPaging<ContentCard>? = when (tab) {
        UserTab.FAVORITES -> favorites
        UserTab.HISTORY -> history
        UserTab.WORKS, UserTab.LIKES -> null
    }

    override fun activate(tab: UserTab) {
        list(tab)?.load()
    }

    override fun loadMore(tab: UserTab) {
        list(tab)?.loadMore()
    }

    override fun retry(tab: UserTab) {
        list(tab)?.retry()
    }

    /**
     * A device list as a profile list: its first page reads the stored targets afresh and resolves
     * them all (later pages slice that result), so a removed favorite or a withdrawn record leaves.
     */
    private fun deviceList(read: suspend () -> List<ContentTarget>): ProfileListPaging<ContentCard> {
        var targets: List<ContentTarget> = emptyList()
        val pages = DeviceCardPages({ targets }, sources.cards)
        val source = ProfilePageSource { page, pageSize ->
            if (page <= 1L) targets = read()
            pages.page(page, pageSize)
        }
        return ProfileListPaging(work, ProfilePageSizes.CONTENT, source, ::cardKey)
    }

    companion object {
        /** 作品 and 喜欢 of a guest: loaded and empty (暂无可显示的内容), with no request. */
        val EMPTY: ProfileListState<ContentCard> = ProfileListState(ProfilePageSizes.CONTENT, page = 1)
    }
}
