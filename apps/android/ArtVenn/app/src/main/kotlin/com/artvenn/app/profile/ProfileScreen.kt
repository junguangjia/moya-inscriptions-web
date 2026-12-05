package com.artvenn.app.profile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.repeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.data.OwnHeaderBoxes
import com.artvenn.reading.media.CoverGeometry
import com.artvenn.reading.media.HeaderAvatar
import com.artvenn.reading.media.HeaderBox
import com.artvenn.reading.media.HeaderName
import com.artvenn.reading.media.PixelRect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.app.R
import com.artvenn.app.detail.windowHeight
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ProfileMedia
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileCover
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfileAvatars
import com.artvenn.reading.ProfileMediaChoice
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ProfileStage
import com.artvenn.reading.SlotDemand
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

// The author profile overlay of apps/web/features/authors/author-profile.tsx with
// apps/web/features/user/user-presentation.module.css (1 px = 1 dp): the top bar 52 dp, its
// columns 44 | 1fr | auto, --yoyi-space-3 apart, padded --yoyi-space-4 at the sides, transparent
// over the cover until passed; the tabs (min(100% − 32 dp, 928 dp) wide, 48 dp, body-small, the
// selected one 700 in text-primary, a 2 dp seal-red indicator 1/n wide following the swipe, a
// border-subtle rule); the compact summary (32 dp avatar, the name editorial body 600 / 1.2, the
// plaque name or @handle in caption, 资料 with an up chevron, or 返回{tab}展读 with a down chevron);
// the scroll hint (44 × 28 dp, a 22 dp chevron in paper-light at 72 %, --yoyi-space-3 above the
// cover's foot, fading in after 500 ms over 360 ms and floating 5 dp three times from 900 ms).
private val BarHeight = 52.dp
private val BackVisual = 44.dp
private val BackTarget = 48.dp
private val BackIcon = 24.dp
private val TabMinHeight = 48.dp
private val TabIndicator = 2.dp
private val TabsMaxWidth = 928.dp
private val TabsInset = 16.dp
private val SummaryAvatar = 32.dp
private val SummaryMaxWidth = 320.dp
private val SummaryMinHeight = 44.dp
private val ChevronSmall = 16.dp
private val HintWidth = 44.dp
private val HintHeight = 44.dp
private val HintIcon = 22.dp
private val HintFloat = 5.dp
private const val HINT_DELAY_MS = 500
private const val HINT_FADE_MS = 360
private const val HINT_FLOAT_DELAY_MS = 400
private const val HINT_FLOAT_MS = 1800
private const val HINT_FLOATS = 3
private const val TINTED_BACK_ALPHA = 0.72f
private const val HINT_ALPHA = 0.72f
private const val PHOTO_TINT_ALPHA = 0.92f
private const val CARD_ALPHA = 0.8f

/** The test tag of the profile layer's root. */
internal const val PROFILE_LAYER_TAG = "profile-layer"

/** The test tag of the compact summary in the top bar. */
internal const val PROFILE_SUMMARY_TAG = "profile-summary"

/** The test tag of the scroll hint. */
internal const val PROFILE_HINT_TAG = "profile-scroll-hint"

/** What the profile asks of its model (implemented by [ProfileViewModel]). */
internal interface ProfileIntents {
    fun activate(tab: ProfileTab)

    fun loadMore(tab: ProfileTab)

    fun retry(tab: ProfileTab)

    fun retryProfile()
}

/** The tab's label (作品 / 收藏 / 喜欢). */
@Composable
internal fun tabLabel(tab: ProfileTab): String = stringResource(
    when (tab) {
        ProfileTab.WORKS -> R.string.profile_tab_works
        ProfileTab.FAVORITES -> R.string.profile_tab_favorites
        ProfileTab.LIKES -> R.string.profile_tab_likes
    },
)

/**
 * The stateless author profile (N02, N03, N15): the cover (the photo, when the author set one,
 * with its stages, snapping and glass card), the identity, the sticky tabs 作品 / 收藏 / 喜欢 over a
 * swipe pager of their collections in [layout], and the top bar with 返回 and, in 书法模式, the
 * compact summary once the identity has scrolled away. The tab, the cover's position and each
 * tab's scroll are saved with the layer. Each time a tab becomes active while the layer is on top
 * ([active]), its list loads again. [onOpenPeople] opens 关注 or 粉丝. For a guest,
 * [onSignInToFollow] shows 登录后关注, which opens the sign-in layer (A2b B01); for a signed-in
 * reader on another author's profile, [relation] shows 关注 / 取消关注 and ⋯ 屏蔽 (B24, B26).
 * [revision] is the app's revision: each bump loads the active tab again. With [media] (the reader's
 * own profile, `ownProfile` in author-profile.tsx), the avatar is the 更换头像 entry (B31) and the
 * 编辑主页背景 pencil opens the background editor (B32), as on the 用户 page.
 */
@Composable
internal fun ProfileScreen(
    header: ProfileHeader,
    layout: FeedLayout,
    lists: Map<ProfileTab, ProfileListState<ContentCard>>,
    active: Boolean,
    intents: ProfileIntents,
    onBack: () -> Unit,
    onOpenContent: (ContentTarget) -> Unit,
    onOpenPeople: (ProfilePeople) -> Unit,
    modifier: Modifier = Modifier,
    onSignInToFollow: (() -> Unit)? = null,
    relation: ProfileRelation? = null,
    revision: Long = 0L,
    media: OwnMediaEntries? = null,
) {
    val tabs = ProfileTab.entries
    val reading = layout == FeedLayout.SINGLE
    val profile = (header as? ProfileHeader.Loaded)?.profile
    val background = profile?.background
    val photo = background != null
    val scroll = rememberSaveable(saver = ProfileScroll.Saver) { ProfileScroll(0f, restoredCollapsed = false) }
    val pager = rememberPagerState { tabs.size }
    val grids: Map<ProfileTab, LazyStaggeredGridState> = tabs.associateWith { rememberLazyStaggeredGridState() }
    val tab = tabs[pager.settledPage.coerceIn(0, tabs.lastIndex)]
    val label = tabLabel(tab)
    val reducedMotion = ArtVennDesign.reducedMotion
    val coroutines = rememberCoroutineScope()
    var returningTab by rememberSaveable { mutableStateOf<ProfileTab?>(null) }
    val windowHeight = windowHeight()

    val cover = rememberCoverView(scroll, photo, loaded = profile != null)
    val condensed = cover.condensed
    val stage = cover.stage
    val passed = cover.passed
    val progress = cover.progress
    val readingReturn = reading && returningTab == tab && !condensed

    // Each entry of a tab (and each return to the top of the stack) loads it again, and so does
    // each revision for the active tab (A2b: an unfavorited item leaves 收藏, an unliked one 喜欢).
    LaunchedEffect(tab, active, revision) { if (active) intents.activate(tab) }
    // A return to the collections, or another tab, ends the summary's reading return.
    LaunchedEffect(condensed, tab) { if (condensed || returningTab != tab) returningTab = null }
    // While the cover is open the other tabs start at their tops (the Web keeps one page position).
    LaunchedEffect(scroll, pager) {
        snapshotFlow { scroll.collapsed }.distinctUntilChanged().filter { !it }.collect {
            val current = pager.settledPage
            tabs.forEachIndexed { index, other -> if (index != current) grids.getValue(other).requestScrollToItem(0) }
        }
    }
    // Native snapping between the two resting places, once the cover and the collections rest.
    CoverSnapping(scroll, pager, { grids.getValue(tabs[pager.currentPage]) }, reducedMotion)

    val enterCollection: () -> Unit = {
        coroutines.launch { scroll.moveTo(scroll.layout?.collapse ?: 0f, instant = reducedMotion) }
    }
    val showComplete: () -> Unit = {
        returningTab = tab
        coroutines.launch { scroll.moveTo(0f, instant = true) }
    }

    val colors = ArtVennDesign.colors
    val page = colors.getValue("background-page")
    val shade = colors.getValue("paper-dark")
    val paper = { if (photo) lerp(shade, page, progress()) else page }
    val metrics = profileFrameMetrics(photo, reading, BarHeight)

    Box(
        modifier
            .testTag(PROFILE_LAYER_TAG)
            .fillMaxSize()
            .drawBehind { drawRect(paper()) },
    ) {
        ProfileFrame(
            scroll = scroll,
            metrics = metrics,
            cover = {
                if (background != null) {
                    CoverPhoto(background, scroll, progress, Modifier.scrollable(scroll.header, Orientation.Vertical), ownerId = profile.takeIf { it.isOwner }?.id)
                }
            },
            panel = {
                ProfilePanel(
                    header = header,
                    photo = photo,
                    reading = reading,
                    tabLabel = label,
                    contentStage = stage == ProfileStage.CONTENT,
                    hidden = condensed,
                    progress = progress,
                    onEnterCollection = enterCollection,
                    onOpenPeople = onOpenPeople,
                    onRetry = intents::retryProfile,
                    modifier = Modifier.scrollable(scroll.header, Orientation.Vertical),
                    onSignInToFollow = onSignInToFollow,
                    relation = relation,
                    avatarEntry = media?.let { AvatarEntry(enabled = !it.avatarSaving, onClick = it.onChangeAvatar) },
                )
            },
            tabs = {
                ProfileTabs(
                    labels = tabs.map { tabLabel(it) },
                    pager = pager,
                    paper = paper,
                    modifier = Modifier.scrollable(scroll.header, Orientation.Vertical),
                )
            },
            pager = {
                HorizontalPager(
                    state = pager,
                    key = { tabs[it].name },
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind { drawRect(paper()) },
                ) { index ->
                    val pageTab = tabs[index]
                    ProfileTabContent(
                        label = gridLabel(pageTab),
                        state = lists[pageTab] ?: ProfileListState(ProfilePageSizes.CONTENT),
                        layout = layout,
                        gridState = grids.getValue(pageTab),
                        active = active && pageTab == tab,
                        windowHeight = windowHeight,
                        contentPadding = profilePanelPadding(),
                        onLoadMore = { intents.loadMore(pageTab) },
                        onRetry = { intents.retry(pageTab) },
                        onOpen = onOpenContent,
                    )
                }
            },
            hint = {
                if (photo) ScrollHint(stage == ProfileStage.COVER, label, reducedMotion, enterCollection)
            },
            onMeasured = ownHeaderReport(profile?.takeIf { it.isOwner && photo }?.id),
        )
        if (media != null && profile?.isOwner == true) OwnerPencil(scroll, photo, BarHeight, media.onEditBackground, PROFILE_BACKGROUND_PENCIL_TAG)
        ProfileTopBar(
            photo = photo,
            passed = passed,
            paper = paper,
            onBack = onBack,
            summary = {
                if (reading && profile != null && (condensed || readingReturn)) {
                    Summary(
                        name = profile.displayName,
                        avatar = profile.avatar?.let { remember(it) { ImageMedia(it.id, ProfileAvatars.thumb(it), null) } },
                        secondary = profile.studioName?.ifEmpty { null } ?: "@${profile.handle}",
                        returnLabel = if (readingReturn) stringResource(R.string.profile_summary_return, label) else null,
                        onClick = if (condensed) showComplete else enterCollection,
                    )
                }
            },
        )
    }
}

/**
 * Where the cover stands (author-profile.tsx): the identity condensed into the bar's summary, the
 * stage (photo or collections), whether the bar has been passed, and the photo-to-paper progress.
 * Shared by the profile layer and the own 用户 page, which compose the same cover.
 */
@Stable
internal class CoverView(private val scroll: ProfileScroll, val photo: Boolean, loaded: Boolean) {
    val condensed: Boolean by derivedStateOf { scroll.layout?.let { ProfileCover.condensed(it, scroll.top, loaded) } == true }
    val stage: ProfileStage by derivedStateOf { scroll.layout?.let { ProfileCover.stage(it, scroll.top) } ?: ProfileStage.CONTENT }
    val passed: Boolean by derivedStateOf { scroll.layout?.let { ProfileCover.passed(it, scroll.top) } ?: !photo }
    val progress: () -> Float = { scroll.layout?.let { ProfileCover.progress(it, scroll.top) } ?: if (photo) 0f else 1f }
}

@Composable
internal fun rememberCoverView(scroll: ProfileScroll, photo: Boolean, loaded: Boolean): CoverView =
    remember(scroll, photo, loaded) { CoverView(scroll, photo, loaded) }

/** Native snapping between the cover's two resting places, once the cover, [grid] and the pager rest. */
@Composable
internal fun CoverSnapping(scroll: ProfileScroll, pager: PagerState, grid: () -> LazyStaggeredGridState, reducedMotion: Boolean) {
    val currentGrid by rememberUpdatedState(grid)
    LaunchedEffect(scroll, pager) {
        snapshotFlow {
            scroll.header.isScrollInProgress || currentGrid().isScrollInProgress || pager.isScrollInProgress
        }.distinctUntilChanged().filter { !it }.collect {
            val current = scroll.layout ?: return@collect
            val target = ProfileCover.snapTarget(current, scroll.top)
            if (target != scroll.top) scroll.moveTo(target, instant = reducedMotion)
        }
    }
}

/** The cover's geometry under a bar of [bar] (the profile's top bar, or the 用户 header). */
@Composable
internal fun profileFrameMetrics(
    photo: Boolean,
    reading: Boolean,
    bar: Dp,
    coverBottomInset: Dp = 0.dp,
): ProfileFrameMetrics = ProfileFrameMetrics(
    photo = photo,
    reading = reading,
    bar = bar,
    headTop = if (photo) PanelTopPhoto else ArtVennDesign.spacing.getValue(4),
    pinShift = profileIdentityBottomPadding(photo, coverBottomInset) - ProfileCover.PIN_GAP.dp,
    footGap = ArtVennDesign.spacing.getValue(9),
    hintBottom = ArtVennDesign.spacing.getValue(if (coverBottomInset > 0.dp) 5 else 3) -
        (HintHeight - 28.dp) / 2 + coverBottomInset,
    coverBottomInset = coverBottomInset,
)

/**
 * The owner's 编辑主页背景 pencil over the profile (`.coverProfile > .backgroundEdit`): at the end,
 * --yoyi-space-2 below the bar of height [bar], scrolling with the identity and passing under the
 * bar (clipped there, so it takes no touch through it). Over the photo it wears the cover's dark
 * theme; with a pinned photo it is out of reach once the collections stage begins
 * (author-profile.tsx `inert` when `photo && !free && !onPhoto`).
 */
@Composable
internal fun OwnerPencil(scroll: ProfileScroll, photo: Boolean, bar: Dp, onClick: () -> Unit, tag: String) {
    val reachable by remember(scroll, photo) {
        derivedStateOf {
            val layout = scroll.layout
            !photo || layout == null || layout.free || ProfileCover.stage(layout, scroll.top) == ProfileStage.COVER
        }
    }
    val pencil: @Composable () -> Unit = {
        Box(
            Modifier
                .fillMaxSize()
                .padding(top = bar)
                .clipToBounds(),
        ) {
            BackgroundPencil(
                onClick = onClick,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, -scroll.top.coerceIn(0f, scroll.layout?.collapse ?: 0f).roundToInt()) },
                tag = tag,
                reachable = reachable,
            )
        }
    }
    if (photo) ArtVennTheme(appearance = ArtVennAppearance.DARK, content = pencil) else pencil()
}

/** The test tag of the owner's pencil on the profile layer. */
internal const val PROFILE_BACKGROUND_PENCIL_TAG = "profile-background-pencil"

/**
 * The photo layer: the cover image (the smallest rendition covering the slot in physical pixels,
 * top-anchored, covering the cover; record section 6) over
 * paper-dark, its top melting into the status-bar tint, and the glass card where the identity
 * rests, arriving over the last 8 % of the way (the reduced-transparency card: the photo's shade at
 * 80 %, no blur). Colors sampled from the photo are not computed: the stylesheet defaults hold.
 * On the owner's own cover ([ownerId]) the picture's arrival (or failure) is reported to the own
 * header boxes: the background editor closes once the header shows its new picture (A2b B32).
 */
@Composable
internal fun CoverPhoto(background: ProfileMedia, scroll: ProfileScroll, progress: () -> Float, modifier: Modifier, ownerId: String? = null) {
    val colors = ArtVennDesign.colors
    val shade = colors.getValue("paper-dark")
    val label = stringResource(R.string.profile_cover_label)
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(shade)
            .semantics { contentDescription = label },
    ) {
        // Every rendition is offered ([ProfileMediaChoice.bySlot]); record section 6: the slot's
        // demand picks the smallest rendition covering the cropped, top-anchored photo.
        val media = remember(background) { ImageMedia(background.id, ProfileMediaChoice.cover(background), null) }
        val demand = with(density) {
            SlotDemand.cover(maxWidth.toPx().toDouble(), maxHeight.toPx().toDouble(), media.responsive.width, media.responsive.height)
        }
        val boxes = LocalOwnHeaderBoxes.current
        val shown = remember(boxes, ownerId, media.id) {
            if (boxes != null && ownerId != null) ({ boxes.showed(ownerId, media.id) }) else null
        }
        ProfilePipelineImage(media, demand, ContentScale.Crop, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, onSettled = shown)
        val barPx = with(density) { (BarHeight + ArtVennDesign.spacing.getValue(4)).toPx() }
        val cardInset = with(density) { (ArtVennDesign.spacing.getValue(5) - ProfileCover.CARD_PAD.dp).toPx() }
        val radius = with(density) { 20.dp.toPx() }
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val p = progress()
                    val frost = minOf(1f, p * 2f)
                    drawRect(
                        Brush.verticalGradient(0f to shade.copy(alpha = PHOTO_TINT_ALPHA), 1f to Color.Transparent, endY = barPx),
                        size = size.copy(height = barPx),
                        alpha = 1f - 0.7f * frost,
                    )
                    val layout = scroll.layout ?: return@drawBehind
                    val fade = ProfileCover.cardFade(p)
                    if (fade <= 0f) return@drawBehind
                    val card = ProfileCover.card(layout)
                    if (card.height <= 0f) return@drawBehind
                    val path = Path().apply {
                        addRoundRect(
                            RoundRect(cardInset, card.top, size.width - cardInset, card.top + card.height, CornerRadius(radius)),
                        )
                    }
                    drawPath(path, shade.copy(alpha = CARD_ALPHA), alpha = fade)
                },
        )
    }
}

/** The top bar: 返回 (tinted over the photo), the compact summary in the middle, nothing at the end. */
@Composable
private fun ProfileTopBar(
    photo: Boolean,
    passed: Boolean,
    paper: () -> Color,
    onBack: () -> Unit,
    summary: @Composable () -> Unit,
) {
    val content: @Composable () -> Unit = {
        val colors = ArtVennDesign.colors
        val label = stringResource(R.string.profile_back)
        val tinted = photo && !passed
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(BarHeight)
                .then(if (passed) Modifier.drawBehind { drawRect(paper()) } else Modifier)
                .padding(horizontal = ArtVennDesign.spacing.getValue(4)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
        ) {
            Box(
                Modifier
                    .size(BackTarget)
                    .clickable(role = Role.Button, onClick = onBack)
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(BackVisual)
                        .then(if (tinted) Modifier.background(colors.getValue("background-page").copy(alpha = TINTED_BACK_ALPHA), CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(ArtVennIcons.Back, contentDescription = null, tint = colors.getValue("text-primary"), modifier = Modifier.size(BackIcon))
                }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { summary() }
            Box(Modifier.size(BackVisual))
        }
    }
    if (photo && !passed) ArtVennTheme(appearance = ArtVennAppearance.DARK, content = content) else content()
}

/** The compact summary (`查看{name}的完整资料`), or the reading return (`返回{tab}展读`). */
@Composable
private fun Summary(name: String, avatar: ImageMedia?, secondary: String, returnLabel: String?, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val openLabel = stringResource(R.string.profile_summary_open, name)
    val accessible = returnLabel ?: openLabel
    Row(
        modifier = Modifier
            .testTag(PROFILE_SUMMARY_TAG)
            .widthIn(max = SummaryMaxWidth)
            .heightIn(min = SummaryMinHeight)
            .clip(RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
            .clearAndSetSemantics {
                contentDescription = accessible
                role = Role.Button
                onClick { onClick(); true }
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(spacing.getValue(2)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3), if (returnLabel != null) Alignment.CenterHorizontally else Alignment.Start),
    ) {
        if (returnLabel != null) {
            Text(returnLabel, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body-small"))
            Chevron(down = true, color = colors.getValue("text-primary"), size = ChevronSmall, strokeUnits = 1.5f)
            return@Row
        }
        AvatarCircle(
            media = avatar,
            letter = firstLetter(name),
            size = SummaryAvatar,
            background = colors.getValue("background-muted"),
            letterStyle = ArtVennDesign.type("body", editorial = true).copy(color = colors.getValue("text-secondary")),
        )
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(spacing.getValue(1))) {
            Text(
                text = name,
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("body", editorial = true).copy(fontWeight = FontWeight.SemiBold, lineHeight = 1.2.em),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = secondary,
                color = colors.getValue("text-secondary"),
                style = ArtVennDesign.type("caption").copy(lineHeight = 1.2.em),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.getValue(1))) {
            Text(stringResource(R.string.profile_summary_disclosure), color = colors.getValue("text-secondary"), style = ArtVennDesign.type("caption"))
            Chevron(down = false, color = colors.getValue("text-secondary"), size = ChevronSmall, strokeUnits = 1.5f)
        }
    }
}

/** The tablist `用户内容分类` of [labels] (作品 / 收藏 / 喜欢, and 历史 on the 用户 page); a tap pages to its collection. */
@Composable
internal fun ProfileTabs(labels: List<String>, pager: PagerState, paper: () -> Color, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val coroutines = rememberCoroutineScope()
    val tabsLabel = stringResource(R.string.profile_tabs_label)
    val rule = colors.getValue("border-subtle")
    val seal = colors.getValue("seal-red")
    Box(
        modifier
            .fillMaxWidth()
            .drawBehind { drawRect(paper()) },
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            Modifier
                .widthIn(max = TabsMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = TabsInset)
                .semantics { contentDescription = tabsLabel }
                .drawBehind {
                    val line = 1.dp.toPx()
                    drawLine(rule, Offset(0f, size.height - line / 2f), Offset(size.width, size.height - line / 2f), line)
                    val width = size.width / labels.size
                    val position = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, (labels.size - 1).toFloat())
                    val height = TabIndicator.toPx()
                    drawRoundRect(
                        seal,
                        topLeft = Offset(position * width, size.height - height),
                        size = androidx.compose.ui.geometry.Size(width, height),
                        cornerRadius = CornerRadius(height / 2f),
                    )
                },
        ) {
            Row(Modifier.fillMaxWidth()) {
                labels.forEachIndexed { index, entry ->
                    val selected = pager.settledPage == index
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = TabMinHeight)
                            .semantics { this.selected = selected }
                            .clickable(role = Role.Tab) { coroutines.launch { pager.animateScrollToPage(index) } }
                            .padding(horizontal = ArtVennDesign.spacing.getValue(4)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = entry,
                            color = colors.getValue(if (selected) "text-primary" else "text-secondary"),
                            style = ArtVennDesign.type("body-small").copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The scroll hint `向下查看{tab}` at the photo's foot: shown, floating, each time the reader is back
 * on the photo ([shown]); in the collections stage it fades out and takes no input.
 */
@Composable
internal fun ScrollHint(shown: Boolean, tabLabel: String, reducedMotion: Boolean, onClick: () -> Unit) {
    val alpha = remember { Animatable(0f) }
    val float = remember { Animatable(0f) }
    val currentShown by rememberUpdatedState(shown)
    LaunchedEffect(shown) {
        if (!shown) {
            float.snapTo(0f)
            alpha.animateTo(0f, tween(160))
            return@LaunchedEffect
        }
        delay(HINT_DELAY_MS.toLong())
        if (reducedMotion) {
            alpha.snapTo(1f)
            return@LaunchedEffect
        }
        launch { alpha.animateTo(1f, tween(HINT_FADE_MS, easing = ArtVennDesign.easing.getValue("standard"))) }
        delay(HINT_FLOAT_DELAY_MS.toLong())
        if (currentShown) {
            float.animateTo(1f, repeatable(HINT_FLOATS * 2, tween(HINT_FLOAT_MS / 2, easing = LinearEasing), RepeatMode.Reverse))
            float.snapTo(0f)
        }
    }
    val label = stringResource(R.string.profile_scroll_hint, tabLabel)
    val floatPx = with(LocalDensity.current) { HintFloat.toPx() }
    val color = ArtVennDesign.colors.getValue("paper-light").copy(alpha = HINT_ALPHA)
    Box(
        Modifier
            .testTag(PROFILE_HINT_TAG)
            .size(HintWidth, HintHeight)
            .graphicsLayer {
                this.alpha = alpha.value
                translationY = float.value * floatPx
            }
            .then(
                if (shown) {
                    Modifier
                        .semantics { contentDescription = label }
                        .clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier.clearAndSetSemantics { }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Chevron(down = true, color = color, size = HintIcon, strokeUnits = 2f)
    }
}

/** The own header boxes of the app (A2b ruling 24); null where none are kept. */
val LocalOwnHeaderBoxes = staticCompositionLocalOf<OwnHeaderBoxes?> { null }

/**
 * The report of the own header once laid out with its photo (ruling 24): the cover's width and
 * height and the identity panel's top, in dp, with the reference's offsets inside the panel and its
 * round controls at the same places from the edges.
 */
@Composable
internal fun ownHeaderReport(ownerId: String?): ((Int, Int, Int) -> Unit)? {
    val boxes = LocalOwnHeaderBoxes.current ?: return null
    val id = ownerId ?: return null
    val density = LocalDensity.current
    return remember(boxes, id, density) {
        { width: Int, cover: Int, panelTop: Int ->
            with(density) { boxes.report(id, OwnHeaders.measured(width.toDp().value.toDouble(), cover.toDp().value.toDouble(), panelTop.toDp().value.toDouble())) }
        }
    }
}

/** The measured header box (pure, so it is tested on the JVM). */
internal object OwnHeaders {
    /**
     * A header [width] × [height] dp whose identity panel starts at [panelTop]: the avatar and the
     * name keep the reference's offsets from the panel's top and start, and the three round
     * controls keep their distances from the top and the side edges (profile-cover.ts
     * REFERENCE_HEADERS.phone).
     */
    fun measured(width: Double, height: Double, panelTop: Double): HeaderBox {
        val reference = CoverGeometry.PHONE_HEADER
        val avatarOffset = reference.avatar.y - reference.panelTop
        val nameOffset = reference.name.y - reference.panelTop
        return HeaderBox(
            width = width,
            height = height,
            panelTop = panelTop,
            avatar = HeaderAvatar(reference.avatar.x, panelTop + avatarOffset, reference.avatar.size),
            name = HeaderName(reference.name.x, panelTop + nameOffset, reference.name.size),
            controls = reference.controls.map { control ->
                val fromEnd = reference.width - control.x
                val x = if (control.x > reference.width / 2) width - fromEnd else control.x
                PixelRect(x, control.y, control.width, control.height)
            },
        )
    }
}
