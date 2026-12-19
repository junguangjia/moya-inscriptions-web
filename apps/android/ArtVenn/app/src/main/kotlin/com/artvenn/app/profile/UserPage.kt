package com.artvenn.app.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import com.artvenn.app.data.ListSlot
import com.artvenn.app.data.recentList
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.artvenn.app.data.LocalProfileMediaSources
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.data.DisplayProfile
import com.artvenn.app.data.LocalProfileSources
import com.artvenn.app.data.LocalUserPageSources
import com.artvenn.app.detail.windowHeight
import com.artvenn.app.shell.ProfilePeople
import androidx.compose.runtime.key
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import com.artvenn.model.AuthorProfile
import com.artvenn.reading.ProfileStage
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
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
 * The 用户 page bound to its [UserPageViewModel]: the guest page (N11), or the own profile once an
 * account is current (A2b B19). The model is created when the 用户 destination first composes (P5)
 * and kept by the product, so the lists survive a switch to another destination; [active] is true
 * while the destination is selected with no layer above it. [onSignIn] is the guest page's 登录
 * (B01); [onOpenPeople] opens the own 关注 or 粉丝 list.
 */
@Composable
internal fun UserPage(
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenContent: (ContentTarget) -> Unit,
    modifier: Modifier = Modifier,
    onSignIn: () -> Unit = {},
    onOpenPeople: (String, ProfilePeople) -> Unit = { _, _ -> },
    onOpenAvatarEditor: (String) -> Unit = {},
    onEditBackground: () -> Unit = {},
    topBar: UserPageHeader? = null,
    coverBottomInset: Dp = 0.dp,
    onOpenArticleDrafts: (() -> Unit)? = null,
    overlayBack: (() -> Unit)? = null,
    shellOwner: ViewModelStoreOwner? = null,
    onOpenOwnWork: ((String) -> Unit)? = null,
) {
    val sources = LocalUserPageSources.current
    if (sources == null) {
        val empty = mapOf(UserTab.WORKS to UserPageViewModel.EMPTY, UserTab.LIKES to UserPageViewModel.EMPTY)
        GuestPage(FeedLayout.DEFAULT, empty, active, NoUserPageIntents, contentPadding, onOpenContent, modifier, onSignIn = onSignIn, topBar = topBar)
        return
    }
    val factory = remember(sources) {
        viewModelFactory { initializer { UserPageViewModel(sources.value, initiallyVisible = active) } }
    }
    val model: UserPageViewModel = viewModel(
        viewModelStoreOwner = shellOwner ?: checkNotNull(LocalViewModelStoreOwner.current),
        factory = factory,
    )
    // Only the top presentation owns refresh work. The covered copy keeps its scroll.
    if (active) DisposableEffect(model) {
        model.present(true)
        onDispose { model.present(false) }
    }
    val layout by model.layout.collectAsStateWithLifecycle()
    val owner by model.owner.collectAsStateWithLifecycle()
    val currentIdentity by sources.value.identity.collectAsStateWithLifecycle()
    val denied by model.profileDenied.collectAsStateWithLifecycle()
    val refresh by model.refresh.collectAsStateWithLifecycle()
    val current = owner
    // Hide a previous account immediately, even before the revision bus rebuilds its lists.
    if (current?.accountId != currentIdentity.accountId || (current != null && !current.isCurrent(currentIdentity))) return
    // Each reader has its own lists: a new account (or the guest) starts its page afresh.
    key(current?.accountId, current?.revision) {
        val history by model.history.state.collectAsStateWithLifecycle()
        if (current == null) {
            val favorites by model.favorites.state.collectAsStateWithLifecycle()
            val lists = mapOf(
                UserTab.WORKS to UserPageViewModel.EMPTY,
                UserTab.FAVORITES to favorites,
                UserTab.LIKES to UserPageViewModel.EMPTY,
                UserTab.HISTORY to history,
            )
            GuestPage(layout, lists, active, model, contentPadding, onOpenContent, modifier, refresh, onSignIn, topBar)
        } else {
            val header by model.header.collectAsStateWithLifecycle()
            val confirmed = current.canShowWorks(currentIdentity)
            val identity = if (confirmed) header else ProfileHeader.Loading
            val display = LocalProfileSources.current?.value?.displays
            val saved = if (display != null && active && confirmed && !denied && identity !is ProfileHeader.Loaded) {
                val flow = remember(display, current.accountId, current.revision) { display.observe(current.accountId) }
                flow.collectAsStateWithLifecycle(display.now(current.accountId)).value?.takeIf {
                    it.id == current.accountId && it == display.now(current.accountId)
                }
            } else null
            val works by checkNotNull(model.list(UserTab.WORKS)).state.collectAsStateWithLifecycle()
            val favorites by checkNotNull(model.list(UserTab.FAVORITES)).state.collectAsStateWithLifecycle()
            val likes by checkNotNull(model.list(UserTab.LIKES)).state.collectAsStateWithLifecycle()
            val canShowWorks = confirmed && !denied
            val ownerWorkImages = remember(current, currentIdentity, works.ownerOnly, works.page) {
                current.images(currentIdentity, works)
            }
            val lists = if (!canShowWorks) emptyMap() else mapOf(
                UserTab.WORKS to works,
                UserTab.FAVORITES to favorites,
                UserTab.LIKES to likes,
                UserTab.HISTORY to history,
            )
            OwnPage(
                current,
                identity,
                layout,
                lists,
                active && canShowWorks,
                model,
                contentPadding,
                { target ->
                    if (canShowWorks && onOpenOwnWork != null && model.opensOwnerVersion(target)) {
                        onOpenOwnWork(target.id)
                    } else onOpenContent(target)
                },
                onOpenPeople,
                modifier,
                refresh,
                media = rememberOwnMediaEntries(onOpenAvatarEditor, onEditBackground).takeIf {
                    canShowWorks && identity is ProfileHeader.Loaded && identity.profile.isOwner
                },
                preview = saved,
                topBar = topBar,
                coverBottomInset = coverBottomInset,
                ownerWorkImages = ownerWorkImages,
                onOpenArticleDrafts = onOpenArticleDrafts?.takeIf { canShowWorks },
                overlayBack = overlayBack,
            )
        }
    }
}

/**
 * The signed-in 用户 page (A2b B19; author-profile.tsx with the viewer's own id): the own identity
 * (the stored profile until the own read answers, then the profile with its 关注 / 粉丝 counts),
 * no 登录 and no guest line, and the tabs 作品 / 收藏 / 喜欢 / 历史 with the server collections and
 * this account's history. As the Web's own AuthorProfile, a profile with a background shows it as
 * the cover (its renditions, the profile layer's cover composition: stages, snapping, glass card,
 * scroll hint) under the 用户 [topBar]. With [media], the avatar is the 更换头像 entry (B31) and the
 * 编辑主页背景 pencil floats over the cover (B32); this cover is the one the background editor
 * measures and waits for (ruling 24).
 */
@Composable
internal fun OwnPage(
    owner: UserPageOwner,
    header: ProfileHeader,
    layout: FeedLayout,
    lists: Map<UserTab, ProfileListState<ContentCard>>,
    active: Boolean,
    intents: UserPageIntents,
    contentPadding: PaddingValues,
    onOpenContent: (ContentTarget) -> Unit,
    onOpenPeople: (String, ProfilePeople) -> Unit,
    modifier: Modifier = Modifier,
    refresh: Long = 0,
    media: OwnMediaEntries? = null,
    topBar: UserPageHeader? = null,
    coverBottomInset: Dp = 0.dp,
    ownerWorkImages: OwnWorkGridImages? = null,
    preview: DisplayProfile? = null,
    onOpenArticleDrafts: (() -> Unit)? = null,
    overlayBack: (() -> Unit)? = null,
) {
    val reading = layout == FeedLayout.SINGLE
    val profile = (header as? ProfileHeader.Loaded)?.profile
    UserPageFrame(
        layout,
        lists,
        active,
        intents,
        contentPadding,
        onOpenContent,
        modifier,
        refresh,
        guest = false,
        topBar = topBar,
        own = profile,
        preview = preview,
        media = media,
        coverBottomInset = coverBottomInset,
        ownerWorkImages = ownerWorkImages,
        onOpenArticleDrafts = onOpenArticleDrafts.takeIf { overlayBack == null },
        overlayBack = overlayBack,
    ) { tabLabel, headerModifier, cover, enterCollection ->
        if (header is ProfileHeader.Loaded || preview != null) {
            ProfilePanel(
                header = header,
                preview = preview,
                stored = owner.stored,
                photo = cover.photo,
                reading = reading,
                tabLabel = tabLabel,
                contentStage = cover.stage == ProfileStage.CONTENT,
                hidden = cover.identityBehindBar,
                progress = cover.progress,
                onEnterCollection = enterCollection,
                onOpenPeople = { people -> onOpenPeople(owner.accountId, people) },
                onRetry = intents::retryProfile,
                modifier = headerModifier,
                avatarEntry = media?.let { AvatarEntry(enabled = !it.avatarSaving, onClick = it.onChangeAvatar) },
                coverBottomInset = coverBottomInset,
            )
        } else {
            StoredIdentityPanel(owner.stored, (header as? ProfileHeader.Failed)?.failure, intents::retryProfile, headerModifier)
        }
    }
}

/**
 * The stateless 用户 guest page (N11; author-profile.tsx with `id = null` and profile-list.tsx): the
 * guest identity (访 avatar, 访客, the Web explanation line and its 登录 pill, A2b B01), the sticky
 * tabs 作品 / 收藏 / 喜欢 / 历史 over a swipe pager of their collections in [layout]. 收藏 carries
 * the device note above its cards (r6 ruling 7).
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
    refresh: Long = 0,
    onSignIn: () -> Unit = {},
    topBar: UserPageHeader? = null,
) {
    UserPageFrame(layout, lists, active, intents, contentPadding, onOpenContent, modifier, refresh, guest = true, topBar = topBar) { _, headerModifier, _, _ ->
        GuestPanel(onSignIn, headerModifier)
    }
}

/**
 * The 用户 header (search and 设置, Destinations.kt) of [height], drawn over the page as the Web's
 * `.header.coverHeader`: given whether it lies over the photo, whether the cover has passed under
 * it, and the page's paper at this point of the scroll.
 */
@Immutable
internal class UserPageHeader(
    val height: Dp,
    val content: @Composable (overPhoto: Boolean, passed: Boolean, paper: () -> Color) -> Unit,
)

/**
 * The 用户 page's frame: [panel] (given the active tab's label, the header's scroll modifier, the
 * cover's state and the move to the collections), the sticky tabs 作品 / 收藏 / 喜欢 / 历史 over a
 * swipe pager of their collections in [layout], and the 用户 [topBar] on top. The identity scrolls
 * away before the collections scroll and the tabs pin under the header. With an [own] profile that
 * has a background, the page composes the profile layer's cover (the photo, its stages and
 * snapping, the scroll hint, the measured header) and [media]'s pencil floats over it. The tab, the
 * identity's position and each tab's scroll are saved with the destination. Each time a tab
 * becomes active while the page is [active], and on each [refresh], its list loads again.
 */
@Composable
private fun UserPageFrame(
    layout: FeedLayout,
    lists: Map<UserTab, ProfileListState<ContentCard>>,
    active: Boolean,
    intents: UserPageIntents,
    contentPadding: PaddingValues,
    onOpenContent: (ContentTarget) -> Unit,
    modifier: Modifier,
    refresh: Long,
    guest: Boolean,
    topBar: UserPageHeader? = null,
    own: AuthorProfile? = null,
    preview: DisplayProfile? = null,
    media: OwnMediaEntries? = null,
    coverBottomInset: Dp = 0.dp,
    ownerWorkImages: OwnWorkGridImages? = null,
    onOpenArticleDrafts: (() -> Unit)? = null,
    overlayBack: (() -> Unit)? = null,
    panel: @Composable (tabLabel: String, headerModifier: Modifier, cover: CoverView, enterCollection: () -> Unit) -> Unit,
) {
    val tabs = UserTab.entries
    val scroll = rememberSaveable(saver = ProfileScroll.Saver) { ProfileScroll(0f, restoredCollapsed = false) }
    val pager = rememberPagerState { tabs.size }
    val grids: Map<UserTab, LazyStaggeredGridState> = tabs.associateWith { rememberLazyStaggeredGridState() }
    val tab = tabs[pager.settledPage.coerceIn(0, tabs.lastIndex)]
    val windowHeight = windowHeight()
    val reducedMotion = ArtVennDesign.reducedMotion
    val coroutines = rememberCoroutineScope()
    val background = if (own == null) preview?.background else own.background
    val photo = background != null
    val cover = rememberCoverView(scroll, photo, loaded = own != null || preview != null)
    val colors = ArtVennDesign.colors
    val page = colors.getValue("background-page")
    val shade = colors.getValue("paper-dark")
    val paper = { if (photo) lerp(shade, page, cover.progress()) else page }
    val bar = if (overlayBack != null) ProfileBarHeight else topBar?.height ?: 0.dp

    // An identity re-check of the same account hides the lists for a moment, and the emptied grid
    // falls back to its top: each tab's last place while active brings it back. The caller's
    // key(account, revision) gives every reader its own places.
    val places = remember { HashMap<UserTab, Int>() }
    val hasDraftCard = tab == UserTab.WORKS && onOpenArticleDrafts != null
    LaunchedEffect(tab, active, refresh, hasDraftCard) {
        if (active) {
            val grid = grids.getValue(tab)
            val held = places[tab] ?: 0
            val back = held > 0 && grid.firstVisibleItemIndex == 0
            if (back) grid.requestScrollToItem(held)
            // Save the actual grid slot for Back, but pass a post index to the page reader.
            val index = if (back) held else grid.firstVisibleItemIndex
            intents.activate(tab, if (hasDraftCard) (index - 1).coerceAtLeast(0) else index)
            var settled = !back
            snapshotFlow { grid.firstVisibleItemIndex }.collect {
                // Settle once the grid has items again, so a place it cannot reach is dropped.
                if (!settled) settled = it > 0 || grid.layoutInfo.totalItemsCount > 0
                if (settled) places[tab] = it
            }
        }
    }
    // While the identity shows, the other tabs start at their tops (the Web keeps one page position).
    LaunchedEffect(scroll, pager) {
        snapshotFlow { scroll.collapsed }.distinctUntilChanged().filter { !it }.collect {
            val current = pager.settledPage
            tabs.forEachIndexed { index, other ->
                if (index != current) {
                    places.remove(other)
                    grids.getValue(other).requestScrollToItem(0)
                }
            }
        }
    }
    val enterCollection: () -> Unit = {
        coroutines.launch { scroll.moveTo(scroll.layout?.collapse ?: 0f, instant = reducedMotion) }
    }

    val label = userTabLabel(tab)
    val labels = tabs.map { userTabLabel(it) }
    ProfileRefreshBox(
        scroll = scroll,
        pager = pager,
        grid = grids.getValue(tab),
        enabled = active && lists[tab]?.loading == false &&
            (!guest || tab == UserTab.FAVORITES || tab == UserTab.HISTORY),
        onRefresh = { intents.pullToRefresh(tab) },
        modifier = modifier
            .testTag(USER_PAGE_TAG)
            .fillMaxSize()
            .drawBehind { drawRect(paper()) },
    ) {
        ProfileFrame(
            scroll = scroll,
            metrics = profileFrameMetrics(photo, layout == FeedLayout.SINGLE, bar, coverBottomInset),
            cover = {
                if (background != null) {
                    CoverPhoto(background, scroll, cover.progress, Modifier.scrollable(scroll.header, Orientation.Vertical), ownerId = own?.takeIf { it.isOwner }?.id)
                }
            },
            panel = { panel(label, Modifier.scrollable(scroll.header, Orientation.Vertical), cover, enterCollection) },
            tabs = { ProfileTabs(labels, pager, paper, Modifier.scrollable(scroll.header, Orientation.Vertical)) },
            pager = {
                HorizontalPager(
                    state = pager,
                    key = { tabs[it].name },
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind { drawRect(paper()) },
                ) { index ->
                    val pageTab = tabs[index]
                    val current = lists[pageTab] ?: ProfileListState<ContentCard>(ProfilePageSizes.CONTENT)
                    val slot = when (pageTab) {
                        UserTab.WORKS -> ListSlot.WORKS
                        UserTab.FAVORITES -> ListSlot.FAVORITES
                        UserTab.LIKES -> ListSlot.LIKES
                        else -> null
                    }
                    // The pager composes the incoming page before it settles. Start its bounded
                    // local preview then, keeping network reads and actions on the active page.
                    val entering = pageTab == tab || index == pager.targetPage || index == pager.currentPage
                    val saved = recentList(slot, !guest && active && entering && current.page == 0L &&
                        current.items.isEmpty() && current.failure?.clearsRecords != true)
                    ProfileTabContent(
                        label = userGridLabel(pageTab),
                        state = if (saved == null) current else current.copy(items = saved.cards),
                        layout = layout,
                        gridState = grids.getValue(pageTab),
                        active = active && pageTab == tab,
                        windowHeight = windowHeight,
                        contentPadding = contentPadding,
                        onLoadMore = { intents.loadMore(pageTab) },
                        onRetry = { intents.retry(pageTab) },
                        onOpen = onOpenContent.takeIf { saved == null },
                        header = if (guest && pageTab == UserTab.FAVORITES) ({ FavoritesNote() }) else null,
                        fitWorkCover = pageTab == UserTab.WORKS,
                        onOpenArticleDrafts = onOpenArticleDrafts.takeIf { pageTab == UserTab.WORKS },
                        ownerWorkImages = ownerWorkImages.takeIf { saved == null && pageTab == UserTab.WORKS },
                    )
                }
            },
            hint = {
                if (photo) ScrollHint(cover.stage == ProfileStage.COVER, label, reducedMotion, enterCollection)
            },
            modifier = Modifier.fillMaxSize(),
            onMeasured = ownHeaderReport(own?.takeIf { it.isOwner && photo }?.id),
        )
        if (media != null && own?.isOwner == true) {
            val tag = if (overlayBack == null) USER_BACKGROUND_PENCIL_TAG else PROFILE_BACKGROUND_PENCIL_TAG
            OwnerPencil(scroll, photo, bar, media.onEditBackground, tag)
        }
        if (overlayBack != null) {
            ProfileOverlayTopBar(cover, own, layout == FeedLayout.SINGLE, label, paper, scroll, overlayBack, enterCollection)
        } else topBar?.content?.invoke(photo, cover.passed, paper)
    }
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

/** The own identity's media entries (B31, B32): 更换头像 opens the photo picker first, then the editor. */
internal class OwnMediaEntries(
    val avatarSaving: Boolean,
    val onChangeAvatar: () -> Unit,
    val onEditBackground: () -> Unit,
)

/**
 * The entries of the own identity (the 用户 page and the own profile layer), or null where no
 * profile sources exist. The picker is the system photo picker (no storage permission; the
 * document picker where it is unavailable, A2b ruling 21); cancelling it opens nothing.
 */
@Composable
internal fun rememberOwnMediaEntries(onOpenAvatarEditor: (String) -> Unit, onEditBackground: () -> Unit): OwnMediaEntries? {
    val sources = LocalProfileMediaSources.current ?: return null
    val saving by sources.value.avatarSaving.collectAsStateWithLifecycle()
    val latestOpen by rememberUpdatedState(onOpenAvatarEditor)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) latestOpen(uri.toString())
    }
    return OwnMediaEntries(
        avatarSaving = saving,
        onChangeAvatar = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onEditBackground = onEditBackground,
    )
}

/**
 * The owner's pencil (`.backgroundEdit`): a 44 dp round button (48 dp target) labelled 编辑主页背景.
 * While not [reachable] it stays drawn but takes no touch and leaves the semantics tree (the Web's
 * `inert` on a pinned cover's pencil).
 */
@Composable
internal fun BackgroundPencil(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String = USER_BACKGROUND_PENCIL_TAG,
    reachable: Boolean = true,
) {
    val colors = ArtVennDesign.colors
    val label = stringResource(R.string.background_edit)
    Box(
        modifier
            .padding(top = ArtVennDesign.spacing.getValue(2), end = ArtVennDesign.spacing.getValue(4))
            .size(PencilTarget)
            .clip(CircleShape)
            .then(
                if (reachable) {
                    Modifier
                        .clickable(role = Role.Button, onClick = onClick)
                        .semantics { contentDescription = label }
                } else {
                    Modifier.clearAndSetSemantics { }
                },
            )
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(PencilSize)
                .background(colors.getValue("background-surface"), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(ProfileMediaIcons.edit(), contentDescription = null, tint = colors.getValue("text-primary"), modifier = Modifier.size(PencilIcon))
        }
    }
}

private val PencilTarget = 48.dp
private val PencilSize = 44.dp
private val PencilIcon = 20.dp

internal const val USER_BACKGROUND_PENCIL_TAG = "user-background-pencil"
