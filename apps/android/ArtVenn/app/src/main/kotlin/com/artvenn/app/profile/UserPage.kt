package com.artvenn.app.profile

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.data.LocalUserPageSources
import com.artvenn.app.detail.windowHeight
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileCover
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/** The test tag of the 用户 guest page. */
internal const val USER_PAGE_TAG = "user-page"

/** The 用户 tab's label (作品 / 收藏 / 喜欢 / 历史). */
@Composable
internal fun userTabLabel(tab: UserTab): String = stringResource(
    when (tab) {
        UserTab.WORKS -> R.string.profile_tab_works
        UserTab.FAVORITES -> R.string.profile_tab_favorites
        UserTab.LIKES -> R.string.profile_tab_likes
        UserTab.HISTORY -> R.string.user_tab_history
    },
)

/** The 用户 tab's reading grid label (`作品展读`, `收藏展读`, `喜欢的作品`, `浏览历史`). */
@Composable
internal fun userGridLabel(tab: UserTab): String = stringResource(
    when (tab) {
        UserTab.WORKS -> R.string.profile_grid_works
        UserTab.FAVORITES -> R.string.profile_grid_favorites
        UserTab.LIKES -> R.string.profile_grid_likes
        UserTab.HISTORY -> R.string.profile_grid_history
    },
)

/**
 * The 用户 guest page bound to its [UserPageViewModel] (N11). The model is created when the 用户
 * destination first composes (P5) and kept by the activity, so the lists survive a switch to another
 * destination; [active] is true while the destination is selected with no layer above it.
 */
@Composable
internal fun UserPage(
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenContent: (ContentTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sources = LocalUserPageSources.current
    if (sources == null) {
        val empty = mapOf(UserTab.WORKS to UserPageViewModel.EMPTY, UserTab.LIKES to UserPageViewModel.EMPTY)
        GuestPage(FeedLayout.DEFAULT, empty, active, NoUserPageIntents, contentPadding, onOpenContent, modifier)
        return
    }
    val factory = remember(sources) { viewModelFactory { initializer { UserPageViewModel(sources.value) } } }
    val model: UserPageViewModel = viewModel(factory = factory)
    val layout by model.layout.collectAsStateWithLifecycle()
    val favorites by model.favorites.state.collectAsStateWithLifecycle()
    val history by model.history.state.collectAsStateWithLifecycle()
    val lists = mapOf(
        UserTab.WORKS to UserPageViewModel.EMPTY,
        UserTab.FAVORITES to favorites,
        UserTab.LIKES to UserPageViewModel.EMPTY,
        UserTab.HISTORY to history,
    )
    GuestPage(layout, lists, active, model, contentPadding, onOpenContent, modifier)
}

/**
 * The stateless 用户 guest page (N11; author-profile.tsx with `id = null` and profile-list.tsx): the
 * guest identity (访 avatar, 访客, the Web explanation line; no 登录), the sticky tabs 作品 / 收藏 /
 * 喜欢 / 历史 over a swipe pager of their collections in [layout]. 收藏 carries the device note above
 * its cards (r6 ruling 7). The identity scrolls away before the collections scroll and the tabs pin
 * at the top. The tab, the identity's position and each tab's scroll are saved with the
 * destination. Each time a tab becomes active while the page is [active], its list loads again.
 */
@Composable
internal fun GuestPage(
    layout: FeedLayout,
    lists: Map<UserTab, ProfileListState<ContentCard>>,
    active: Boolean,
    intents: UserPageIntents,
    contentPadding: PaddingValues,
    onOpenContent: (ContentTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = UserTab.entries
    val spacing = ArtVennDesign.spacing
    val scroll = rememberSaveable(saver = ProfileScroll.Saver) { ProfileScroll(0f, restoredCollapsed = false) }
    val pager = rememberPagerState { tabs.size }
    val grids: Map<UserTab, LazyStaggeredGridState> = tabs.associateWith { rememberLazyStaggeredGridState() }
    val tab = tabs[pager.settledPage.coerceIn(0, tabs.lastIndex)]
    val windowHeight = windowHeight()
    val page = ArtVennDesign.colors.getValue("background-page")
    val paper = { page }

    // Each entry of a tab (and each return to the page) loads it again.
    LaunchedEffect(tab, active) { if (active) intents.activate(tab) }
    // While the identity shows, the other tabs start at their tops (the Web keeps one page position).
    LaunchedEffect(scroll, pager) {
        snapshotFlow { scroll.collapsed }.distinctUntilChanged().filter { !it }.collect {
            val current = pager.settledPage
            tabs.forEachIndexed { index, other -> if (index != current) grids.getValue(other).requestScrollToItem(0) }
        }
    }

    // The 用户 header sits above the page, so the frame has no top bar of its own; without a photo
    // the identity scrolls away whole and the tabs pin at the top.
    val metrics = ProfileFrameMetrics(
        photo = false,
        reading = layout == FeedLayout.SINGLE,
        bar = 0.dp,
        headTop = spacing.getValue(4),
        pinShift = spacing.getValue(5) - ProfileCover.PIN_GAP.dp,
        footGap = spacing.getValue(9),
        hintBottom = 0.dp,
    )
    val labels = tabs.map { userTabLabel(it) }
    ProfileFrame(
        scroll = scroll,
        metrics = metrics,
        cover = {},
        panel = { GuestPanel(Modifier.scrollable(scroll.header, Orientation.Vertical)) },
        tabs = { ProfileTabs(labels, pager, paper, Modifier.scrollable(scroll.header, Orientation.Vertical)) },
        pager = {
            HorizontalPager(
                state = pager,
                key = { tabs[it].name },
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                val pageTab = tabs[index]
                ProfileTabContent(
                    label = userGridLabel(pageTab),
                    state = lists[pageTab] ?: ProfileListState(ProfilePageSizes.CONTENT),
                    layout = layout,
                    gridState = grids.getValue(pageTab),
                    active = active && pageTab == tab,
                    windowHeight = windowHeight,
                    contentPadding = contentPadding,
                    onLoadMore = { intents.loadMore(pageTab) },
                    onRetry = { intents.retry(pageTab) },
                    onOpen = onOpenContent,
                    header = if (pageTab == UserTab.FAVORITES) ({ FavoritesNote() }) else null,
                )
            }
        },
        hint = {},
        modifier = modifier
            .testTag(USER_PAGE_TAG)
            .fillMaxSize()
            .drawBehind { drawRect(page) },
    )
}

/** The note above the device favorites (`.phase4-muted`: 14 sp / 1.5 in text-secondary), r6 ruling 7. */
@Composable
private fun FavoritesNote() {
    Text(
        text = stringResource(R.string.user_favorites_note),
        color = ArtVennDesign.colors.getValue("text-secondary"),
        style = ArtVennDesign.type("body-small").copy(lineHeight = 1.5.em),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** No data (tests without sources): nothing loads. */
private object NoUserPageIntents : UserPageIntents {
    override fun activate(tab: UserTab) = Unit

    override fun loadMore(tab: UserTab) = Unit

    override fun retry(tab: UserTab) = Unit
}
