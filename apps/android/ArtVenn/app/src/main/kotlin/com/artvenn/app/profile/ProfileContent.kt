package com.artvenn.app.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.catalog.CatalogMasonry
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.catalog.InscriptionCard
import com.artvenn.app.catalog.NearEndEffect
import com.artvenn.app.catalog.inscriptionsFailureMessage
import com.artvenn.app.discover.KeepTopOnNewRows
import com.artvenn.app.discover.restsAtTop
import com.artvenn.app.actions.LocalQuickActionOverlay
import com.artvenn.app.media.LocalOwnerWorkImageReader
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennEmptyLine
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.designsystem.ArtVennLoadingLine
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.CardCover
import com.artvenn.reading.CardText
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListState

/** The test tag of a profile tab's grid (either layout), for tests and the P2 benchmark. */
internal const val PROFILE_GRID_TAG = "profile-grid"

private const val FOOTER_KEY = "footer"
private const val HEADER_KEY = "header"
private const val READING_TYPE = "reading-card"
private const val DRAFT_SLOT = "article-drafts"

/** The profile lists' near-end distance: the Web's sentinel with `rootMargin: 200px`. */
private const val NEAR_END_DP = 200

// profile-reading.module.css .card: height clamp(160px, (100svh − 22rem) / 2, 240px); 22rem = 352 dp.
private val ReadingMinHeight = 160.dp
private val ReadingMaxHeight = 240.dp
private val ReadingReserve = 352.dp

// author-styles.css .phase4-load: min-height 60 px.
private val FooterMinHeight = 60.dp

/** The reading card's height on a window [windowHeight] tall. */
internal fun readingCardHeight(windowHeight: Dp): Dp = ((windowHeight - ReadingReserve) / 2).coerceIn(ReadingMinHeight, ReadingMaxHeight)

/** The reading grid's label of an author's tab (`作品展读`, `收藏展读`, `喜欢的作品`). */
@Composable
internal fun gridLabel(tab: ProfileTab): String = stringResource(
    when (tab) {
        ProfileTab.WORKS -> R.string.profile_grid_works
        ProfileTab.FAVORITES -> R.string.profile_grid_favorites
        ProfileTab.LIKES -> R.string.profile_grid_likes
    },
)

/** The lazy keys of a card: its target. */
internal fun cardKey(card: ContentCard): String = "${card.target.type.pathValue}:${card.target.id}"

/**
 * One tab's collection (`ProfileList`): in 书法模式 the reading grid labelled [label] (two columns of
 * independent heights on Works), in 正常模式 the masonry of two-column cards (an ultra-wide cover across both
 * columns), each with its states below: the error line with 重试 (内容不可用或此列表未公开 for a
 * private list), 暂无可显示的内容 once a loaded list is empty, 正在加载… while loading (and before
 * the first answer), else 加载更多 while more exist. [header] (the 用户 收藏 note) spans the grid
 * above the cards. The next page loads when the end comes within 200 dp while the tab is
 * [active]. A card opens its Detail through [onOpen].
 */
@Composable
internal fun ProfileTabContent(
    label: String,
    state: ProfileListState<ContentCard>,
    layout: FeedLayout,
    gridState: LazyStaggeredGridState,
    active: Boolean,
    windowHeight: Dp,
    contentPadding: PaddingValues,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpen: ((ContentTarget) -> Unit)?,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    ownerWorkImages: OwnWorkGridImages? = null,
    fitWorkCover: Boolean = false,
    onOpenArticleDrafts: (() -> Unit)? = null,
) {
    // One local slot, never a post, in the same masonry measurements as the real cards.
    // Keep it out of the server total, post ordinals, previews and interaction state.
    val hasDrafts = onOpenArticleDrafts != null
    val items: List<ContentCard?> = remember(state.items, hasDrafts) {
        if (hasDrafts) listOf(null) + state.items else state.items
    }
    val extra = if (header != null) 2 else 1
    val opener = { card: ContentCard ->
        when (card.target.type) {
            ContentTargetType.CATALOG, ContentTargetType.WORK -> onOpen?.let { action -> ({ action(card.target) }) }
            ContentTargetType.UNKNOWN -> null
        }
    }
    KeepTopOnNewRows(items, gridState::restsAtTop) { gridState.requestScrollToItem(0) }
    NearEndEffect(gridState, armed = active && state.canLoadMore, onNearEnd = onLoadMore, itemCount = items.size + extra, thresholdDp = NEAR_END_DP)
    val footer: @Composable () -> Unit = { ProfileListFooter(state, onLoadMore, onRetry) }
    when (layout) {
        FeedLayout.SINGLE -> {
            val gap = ArtVennCardDefaults.FeedGap
            val cardHeight = readingCardHeight(windowHeight)
            BoxWithConstraints(modifier.fillMaxSize()) {
                val density = LocalDensity.current
                val slotWidthPx = with(density) {
                    ((maxWidth - gap - contentPaddingWidth(contentPadding)) / 2).coerceAtLeast(0.dp).toPx()
                }
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    state = gridState,
                    overscrollEffect = null,
                    contentPadding = contentPadding,
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalItemSpacing = gap,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(PROFILE_GRID_TAG)
                        .semantics { contentDescription = label },
                ) {
                    if (header != null) item(key = HEADER_KEY, contentType = HEADER_KEY, span = StaggeredGridItemSpan.FullLine) { header() }
                    itemsIndexed(
                        items,
                        key = { _, card -> if (card == null) DRAFT_SLOT else "card:${cardKey(card)}" },
                        contentType = { _, card -> if (card == null) DRAFT_SLOT else READING_TYPE },
                    ) { index, card ->
                        if (card == null) {
                            onOpenArticleDrafts?.let { ArticleDraftsCard(it) }
                        } else WithOwnWorkCover(ownerWorkImages, card, card in state.ownerOnly) {
                            ReadingCard(
                                card, if (hasDrafts) index else index + 1, cardHeight, slotWidthPx, windowHeight.value, opener(card),
                                fitWorkCover = fitWorkCover,
                            )
                        }
                    }
                    item(key = FOOTER_KEY, contentType = FOOTER_KEY, span = StaggeredGridItemSpan.FullLine) { footer() }
                }
            }
        }
        FeedLayout.DOUBLE -> CatalogMasonry(
            items = items,
            key = { it?.let(::cardKey) ?: DRAFT_SLOT },
            contentType = { if (it == null) DRAFT_SLOT else if (CardText.textOnly(it)) "profile-text" else "profile-card" },
            wantsSpan = { card -> card?.media?.let { CardCover.isUltraWide(it.width, it.height) } == true },
            state = gridState,
            contentPadding = contentPadding,
            label = null,
            modifier = modifier.fillMaxSize().testTag(PROFILE_GRID_TAG),
            header = header,
            footer = footer,
        ) { card, slotWidthPx, span ->
            if (card == null) {
                onOpenArticleDrafts?.let { ArticleDraftsCard(it) }
            } else WithOwnWorkCover(ownerWorkImages, card, card in state.ownerOnly) {
                InscriptionCard(card, slotWidthPx, span, opener(card))
            }
        }
    }
}

@Composable
private fun WithOwnWorkCover(images: OwnWorkGridImages?, card: ContentCard, restricted: Boolean, content: @Composable () -> Unit) {
    val reader = images?.readerFor(card)
    if (!restricted && reader == null) content()
    else CompositionLocalProvider(
        LocalOwnerWorkImageReader provides reader,
        LocalQuickActionOverlay provides if (restricted) null else LocalQuickActionOverlay.current,
        content = content,
    )
}

private fun contentPaddingWidth(padding: PaddingValues): Dp =
    padding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + padding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)

/** The states below a profile list (profile-list.tsx). */
@Composable
internal fun ProfileListFooter(state: ProfileListState<ContentCard>, onLoadMore: () -> Unit, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val failure = state.failure
        if (failure != null) {
            ArtVennErrorLine(
                message = stringResource(inscriptionsFailureMessage(failure.kind)),
                retryLabel = stringResource(R.string.retry),
                onRetry = onRetry,
            )
        } else if (state.empty) {
            ArtVennEmptyLine(stringResource(R.string.profile_list_empty))
        }
        // Keep the footer quiet while a populated page is only being rechecked.
        val loading = failure == null && (state.appending || (state.items.isEmpty() && !state.empty))
        if (loading || (failure == null && !state.loading && state.hasMore)) {
            Column(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = FooterMinHeight),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (loading) {
                    ArtVennLoadingLine(stringResource(R.string.loading))
                } else {
                    FooterButton(stringResource(R.string.inscriptions_load_more), enabled = true, onClick = onLoadMore)
                }
            }
        }
    }
}

/** The panel padding (`.panelContent`): --yoyi-space-4 above and at the sides, --yoyi-space-7 below. */
@Composable
internal fun profilePanelPadding(): PaddingValues {
    val spacing = ArtVennDesign.spacing
    return PaddingValues(start = spacing.getValue(4), end = spacing.getValue(4), top = spacing.getValue(4), bottom = spacing.getValue(7))
}
