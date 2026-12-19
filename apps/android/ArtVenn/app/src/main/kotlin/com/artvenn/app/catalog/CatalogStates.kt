package com.artvenn.app.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennEmptyLine
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.designsystem.ArtVennLoadingLine
import com.artvenn.reading.InscriptionListState
import com.artvenn.reading.PagingRequestState
import com.artvenn.reading.ReadingFailure

// apps/web/features/catalog-paging/catalog-paging.module.css: the container is padded
// --yoyi-space-5 above and --yoyi-space-2 below; the button is at least 136 x 44 px (48 dp as a
// touch target), padded --yoyi-space-2 x --yoyi-space-5, radius full, surface background with
// a 1 px border-subtle line, weight 600; disabled it turns text-secondary at opacity 0.72.
private val PagingButtonMinWidth = 136.dp
private val PagingButtonMinHeight = 48.dp
private const val DisabledAlpha = 0.72f

// apps/web/features/calligraphy/calligraphy-category.module.css .stateMessage: min-height 240 px,
// padding --yoyi-space-8 x --yoyi-space-5, gap --yoyi-space-3; .stateMark 40 x 40 px circle.
private val MessageMinHeight = 240.dp
private val MarkSize = 40.dp

/**
 * `CatalogPagingControl` (catalog-paging-control.tsx): 继续加载 when idle, 正在加载… disabled while
 * loading, 加载失败，重新加载 after a failed page (a retry of that same page); nothing once complete.
 */
@Composable
internal fun PagingControl(requestState: PagingRequestState, onLoadNextPage: () -> Unit, modifier: Modifier = Modifier) {
    val label = when (requestState) {
        PagingRequestState.IDLE -> R.string.paging_continue
        PagingRequestState.LOADING -> R.string.loading
        PagingRequestState.NEXT_PAGE_ERROR -> R.string.paging_failed
        PagingRequestState.COMPLETE -> return
    }
    Box(
        modifier
            .fillMaxWidth()
            .padding(top = ArtVennDesign.spacing.getValue(5), bottom = ArtVennDesign.spacing.getValue(2)),
        contentAlignment = Alignment.Center,
    ) {
        PillButton(stringResource(label), enabled = requestState != PagingRequestState.LOADING, onClick = onLoadNextPage)
    }
}

/** The paging control's pill button, also used for 重试 in the 书帖 states. */
@Composable
internal fun PillButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = PagingButtonMinWidth, minHeight = PagingButtonMinHeight)
            .then(if (enabled) Modifier else Modifier.alpha(DisabledAlpha))
            .background(colors.getValue("background-surface"), shape)
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(PaddingValues(horizontal = ArtVennDesign.spacing.getValue(5), vertical = ArtVennDesign.spacing.getValue(2))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = colors.getValue(if (enabled) "text-primary" else "text-secondary"),
            style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.SemiBold),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * `CategoryMessage` (calligraphy-category-screen.tsx): the mark (! or 空, hidden from
 * accessibility), the heading and the text, as a status or, for an unexpected error, an alert.
 * [onRetry] adds 重试 (M33; the Web reloads its page instead).
 */
@Composable
internal fun CategoryMessage(
    title: String,
    text: String,
    mark: String,
    alert: Boolean,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    val colors = ArtVennDesign.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MessageMinHeight)
            .padding(horizontal = ArtVennDesign.spacing.getValue(5), vertical = ArtVennDesign.spacing.getValue(8))
            .semantics { liveRegion = if (alert) LiveRegionMode.Assertive else LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3), Alignment.CenterVertically),
    ) {
        Box(
            modifier = Modifier
                .size(MarkSize)
                .background(colors.getValue("background-muted"), RoundedCornerShape(ArtVennDesign.radii.getValue("full")))
                .clearAndSetSemantics { },
            contentAlignment = Alignment.Center,
        ) {
            Text(text = mark, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.Bold))
        }
        Text(
            text = title,
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("section-title"),
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(text = text, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("body"), textAlign = TextAlign.Center)
        if (onRetry != null) PillButton(stringResource(R.string.retry), enabled = true, onClick = onRetry)
    }
}

/** The 墨迹 or 拓本 panel: 「{label}分类数据尚未接入」 and 当前公开目录尚未提供规范分类。 Never inferred. */
@Composable
internal fun UnclassifiedMessage(label: String, modifier: Modifier = Modifier) {
    CategoryMessage(
        title = stringResource(R.string.calligraphy_unclassified_title, label),
        text = stringResource(R.string.calligraphy_unclassified_text),
        mark = stringResource(R.string.calligraphy_mark_notice),
        alert = false,
        modifier = modifier,
    )
}

/**
 * 暂无公开书帖 / 当前没有可展示的公开书帖。; for a classified category [label] (墨迹 or 拓本) the title
 * is 「暂无{label}书帖」.
 */
@Composable
internal fun CalligraphyEmptyMessage(modifier: Modifier = Modifier, label: String? = null) {
    CategoryMessage(
        title = if (label == null) {
            stringResource(R.string.calligraphy_empty_title)
        } else {
            stringResource(R.string.calligraphy_category_empty_title, label)
        },
        text = stringResource(R.string.calligraphy_empty_text),
        mark = stringResource(R.string.calligraphy_mark_empty),
        alert = false,
        modifier = modifier,
    )
}

/** 档案服务暂时不可用 / 请稍后再试。 (status) or 无法加载公开档案 / 发生了未预期的错误。 (alert), with 重试. */
@Composable
internal fun CalligraphyFailureMessage(unavailable: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    CategoryMessage(
        title = stringResource(if (unavailable) R.string.catalog_unavailable_title else R.string.catalog_error_title),
        text = stringResource(if (unavailable) R.string.catalog_unavailable_text else R.string.catalog_error_text),
        mark = stringResource(R.string.calligraphy_mark_notice),
        alert = !unavailable,
        modifier = modifier,
        onRetry = onRetry,
    )
}

/**
 * The 碑刻 list's states below its cards (discovery-feed.tsx): 没有符合条件的内容 once a loaded list
 * is empty; the error line with 重试 (重新加载内容（顺序将更新） after a refusal); then the footer
 * with 加载更多 while more exist (disabled while loading) and 正在加载… while a load runs.
 */
@Composable
internal fun InscriptionsFooter(
    state: InscriptionListState,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (state.empty) ArtVennEmptyLine(stringResource(R.string.inscriptions_empty))
        val failure = state.failure
        if (failure != null) {
            ArtVennErrorLine(
                message = stringResource(if (failure.queryTooLong) R.string.filter_too_long else inscriptionsFailureMessage(failure.kind)),
                retryLabel = stringResource(if (failure.restart) R.string.inscriptions_restart else R.string.retry),
                onRetry = onRetry,
            )
        }
        val more = state.cursor?.hasMore == true
        if (more || state.loading) {
            Column(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 60.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (more) FooterButton(stringResource(R.string.inscriptions_load_more), enabled = !state.loading, onClick = onLoadMore)
                if (state.loading) ArtVennLoadingLine(stringResource(R.string.loading))
            }
        }
    }
}

/**
 * The 碑刻 error copy (author-community-client.ts): 404 内容不可用或此列表未公开; 409 状态已变化，
 * 请检查后重试 (the Web shows the Backend's own message when it has one); every other failure,
 * including 401 and 403 under A1 ruling 8, an unreadable answer and no network, the generic
 * 暂时无法完成，请重试.
 */
internal fun inscriptionsFailureMessage(kind: ReadingFailure): Int = when (kind) {
    ReadingFailure.NOT_FOUND -> R.string.inscriptions_not_found
    ReadingFailure.CONFLICT -> R.string.inscriptions_conflict
    else -> R.string.inscriptions_failed
}

// author-styles.css .phase4-button: min-height 40 px (48 dp target), padding 8 x 12 px, radius
// 12 px (radius lg), 1 px border-subtle, surface background.
/** The feed footer's button (加载更多, 再看一轮); disabled while a load runs. */
@Composable
internal fun FooterButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val busy = !enabled
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .background(colors.getValue("background-surface"), shape)
                .border(1.dp, colors.getValue("border-subtle"), shape)
                .padding(horizontal = ArtVennDesign.spacing.getValue(4), vertical = ArtVennDesign.spacing.getValue(3)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = colors.getValue(if (busy) "text-secondary" else "text-primary"),
                style = ArtVennDesign.type("body"),
            )
        }
    }
}
