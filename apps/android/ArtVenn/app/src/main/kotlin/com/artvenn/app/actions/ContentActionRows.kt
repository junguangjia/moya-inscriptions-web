package com.artvenn.app.actions

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.data.ContentActions
import com.artvenn.app.data.ContentNotice
import com.artvenn.reading.social.FavoriteMergeNotice
import com.artvenn.app.data.LocalContentActions
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennToast
import com.artvenn.model.ContentTarget
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.identityKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

// The guest's content actions (N09, N10, N13; r6 rulings 2, 4 and 5): 分享 and 收藏 only. No 喜欢
// and no like count, no 评论 (A3), no 更多操作 (举报 is A3), no long press (A2b).
//
// The post row and the 书法模式 Detail row: apps/web/features/quick-actions/feed-post-actions.tsx
// with feed-post-actions.module.css (1 px = 1 dp): .actions padding 0 4 px, gap --yoyi-space-1;
// .action min 44 x 44 px (a 48 dp target here), padding 0 4 px, gap 6 px, text-primary, the active
// favorite seal-red and filled; glyph 24 px; the count body-small, weight 500, tabular, zh-CN
// grouping; the trailing action pushed to the end. Order: 分享, 收藏 (喜欢 and 评论 absent).
//
// The 正常模式 Detail row: ContentActionsView of apps/web/features/authors/content-actions.tsx with
// content-actions.module.css and the .phase4-detail-actions rules of author-styles.css: centred,
// wrapping, gap --yoyi-space-4 (the module's gap, which follows the global 24 px in the cascade),
// padding 4 px 8 px; buttons min 48 x 44 px (48 dp targets here), padding 4 px, gap 2 px,
// text-secondary, the active favorite seal-red and filled; glyph 22 px; the count metadata size,
// tabular, unformatted. Order: 收藏, 分享 (喜欢 absent).
private val PostActionTarget = 48.dp
private val PostGlyph = 24.dp
private val PostCountGap = 6.dp
private val DetailActionMinWidth = 48.dp
private val DetailActionTarget = 48.dp
private val DetailGlyph = 22.dp

/** The test tag of the 内容操作 group of a post or a Detail. */
const val CONTENT_ACTIONS_TAG: String = "content-actions"

/** The content actions of this composition, built on first use; null where none are provided. */
@Composable
internal fun contentActions(): ContentActions? = LocalContentActions.current?.value

/** Whether a Detail of [target] shows its actions row (分享 with a Web origin, or 收藏). */
@Composable
internal fun hasDetailActions(target: ContentTarget): Boolean {
    val actions = contentActions() ?: return false
    return actions.shareLink(target) != null || actions.canFavorite(target)
}

/**
 * The action row of a 书法模式 post: 分享 (with a Web origin), 收藏 (device), then [trailing] at the
 * end (展开正文 / 收起正文 or 查看详情). Nothing is drawn when none of them applies. The row reads
 * no state for counts (the Web's feed makes no state read for a guest).
 */
@Composable
internal fun PostActionRow(target: ContentTarget, label: String, trailing: (@Composable () -> Unit)?) {
    val actions = contentActions()
    val link = actions?.shareLink(target)
    val favorite = actions?.takeIf { it.canFavorite(target) }
    if (link == null && favorite == null && trailing == null) return
    ActionGroup(Modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(2))) {
        FeedStyleActions(target, label, link, favorite, count = null)
        if (trailing != null) {
            Spacer(Modifier.weight(1f))
            trailing()
        }
    }
}

/**
 * The actions of a Catalog or work Detail (N13): 收藏 (device) and 分享 with the favorite total of
 * the guest state read, in the row of [layout] (书法模式 the post row, 正常模式 the centred row).
 * The state is read once per Detail layer (its ViewModel lives in the layer's store), when the row
 * first appears; a failed read keeps the total hidden.
 */
@Composable
internal fun DetailContentActions(target: ContentTarget, label: String, layout: FeedLayout, modifier: Modifier = Modifier) {
    val actions = contentActions() ?: return
    val link = actions.shareLink(target)
    val favorite = actions.takeIf { it.canFavorite(target) }
    if (link == null && favorite == null) return
    val counts: ContentCountViewModel = viewModel(
        key = "content-count:${target.identityKey}",
        factory = remember(actions, target) { viewModelFactory { initializer { ContentCountViewModel(target, actions::favoriteCount) } } },
    )
    val count by counts.favoriteCount.collectAsStateWithLifecycle()
    when (layout) {
        FeedLayout.SINGLE -> ActionGroup(modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(2))) {
            FeedStyleActions(target, label, link, favorite, count = count?.takeIf { it > 0 }?.let(::groupedCount))
        }
        FeedLayout.DOUBLE -> HeroActions(target, label, link, favorite, count?.takeIf { it > 0 }?.toString(), modifier)
    }
}

/** The 内容操作 group: one traversal group named as the Web's `role="group"`. */
@Composable
private fun ActionGroup(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    val label = stringResource(R.string.content_actions_label)
    Row(
        modifier = modifier
            .testTag(CONTENT_ACTIONS_TAG)
            .semantics {
                contentDescription = label
                isTraversalGroup = true
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(1)),
        content = content,
    )
}

@Composable
private fun FeedStyleActions(target: ContentTarget, label: String, link: String?, favorite: ContentActions?, count: String?) {
    val colors = ArtVennDesign.colors
    val primary = colors.getValue("text-primary")
    val countStyle = ArtVennDesign.type("body-small").copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum", lineHeight = 1.em)
    val context = LocalContext.current
    if (link != null) {
        ActionButton(
            glyph = ArtVennIcons.PostShare,
            label = stringResource(R.string.content_action_share),
            color = primary,
            glyphSize = PostGlyph,
            pressed = null,
            enabled = true,
            onClick = { shareContent(context, link, label) },
            minWidth = PostActionTarget,
            contentGap = PostCountGap,
        )
    }
    if (favorite != null) {
        val favorites by favorite.favorites.collectAsStateWithLifecycle()
        val active = favorites?.contains(target) == true
        ActionButton(
            glyph = if (active) ArtVennIcons.PostFavoriteFilled else ArtVennIcons.PostFavorite,
            label = stringResource(R.string.content_action_favorite),
            color = if (active) colors.getValue("seal-red") else primary,
            glyphSize = PostGlyph,
            pressed = active,
            enabled = favorites != null,
            onClick = { favorite.toggle(target) },
            minWidth = PostActionTarget,
            contentGap = PostCountGap,
            count = count,
            countStyle = countStyle,
            // .count: text-primary, also beside the active favorite.
            countColor = primary,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroActions(target: ContentTarget, label: String, link: String?, favorite: ContentActions?, count: String?, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    val secondary = colors.getValue("text-secondary")
    val spacing = ArtVennDesign.spacing
    val context = LocalContext.current
    val groupLabel = stringResource(R.string.content_actions_label)
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag(CONTENT_ACTIONS_TAG)
            .semantics {
                contentDescription = groupLabel
                isTraversalGroup = true
            }
            .padding(horizontal = spacing.getValue(3), vertical = spacing.getValue(2)),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4), Alignment.CenterHorizontally),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (favorite != null) {
            val favorites by favorite.favorites.collectAsStateWithLifecycle()
            val active = favorites?.contains(target) == true
            ActionButton(
                glyph = if (active) ArtVennIcons.PostFavoriteFilled else ArtVennIcons.PostFavorite,
                label = stringResource(R.string.content_action_favorite),
                color = if (active) colors.getValue("seal-red") else secondary,
                glyphSize = DetailGlyph,
                pressed = active,
                enabled = favorites != null,
                onClick = { favorite.toggle(target) },
                minWidth = DetailActionMinWidth,
                contentGap = spacing.getValue(1),
                count = count,
                countStyle = ArtVennDesign.type("metadata").copy(fontFeatureSettings = "tnum"),
                padding = spacing.getValue(2),
                minHeight = DetailActionTarget,
            )
        }
        if (link != null) {
            ActionButton(
                glyph = ArtVennIcons.PostShare,
                label = stringResource(R.string.content_action_share),
                color = secondary,
                glyphSize = DetailGlyph,
                pressed = null,
                enabled = true,
                onClick = { shareContent(context, link, label) },
                minWidth = DetailActionMinWidth,
                contentGap = spacing.getValue(1),
                padding = spacing.getValue(2),
                minHeight = DetailActionTarget,
            )
        }
    }
}

/**
 * One round action button: the glyph and an optional count, named [label]; [pressed] (when not
 * null) is its `aria-pressed`. The count takes [countColor], else the button's [color].
 */
@Composable
private fun ActionButton(
    glyph: ImageVector,
    label: String,
    color: Color,
    glyphSize: Dp,
    pressed: Boolean?,
    enabled: Boolean,
    onClick: () -> Unit,
    minWidth: Dp,
    contentGap: Dp,
    count: String? = null,
    countStyle: TextStyle = TextStyle.Default,
    countColor: Color? = null,
    padding: Dp = ArtVennDesign.spacing.getValue(2),
    minHeight: Dp = PostActionTarget,
) {
    Row(
        modifier = Modifier
            .widthIn(min = minWidth)
            .heightIn(min = minHeight)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                if (pressed != null) toggleableState = if (pressed) ToggleableState.On else ToggleableState.Off
            }
            .padding(horizontal = padding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(contentGap, Alignment.CenterHorizontally),
    ) {
        Icon(imageVector = glyph, contentDescription = null, tint = color, modifier = Modifier.size(glyphSize))
        if (count != null) Text(text = count, color = countColor ?: color, style = countStyle)
    }
}

private val CountFormat: NumberFormat get() = NumberFormat.getIntegerInstance(Locale.SIMPLIFIED_CHINESE)

/** `Intl.NumberFormat("zh-CN")`: 9410 -> 9,410. */
internal fun groupedCount(value: Long): String = CountFormat.format(value)

/**
 * 分享 (r6 ruling 4): the Android share sheet (`ACTION_SEND` through a chooser) with the Web link
 * as the text and the record's label as the preview title. No toast: the share sheet is the
 * feedback.
 */
internal fun shareIntent(link: String, title: String): Intent {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, link)
        putExtra(Intent.EXTRA_TITLE, title)
    }
    return Intent.createChooser(send, null)
}

private fun shareContent(context: Context, link: String, title: String) {
    val chooser = shareIntent(link, title)
    if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (_: ActivityNotFoundException) {
        // No share target on this device: nothing to show, as the Web shows nothing on cancel.
    }
}

/**
 * The favorite total of one Detail's guest state read (`readOwnContentState`), read once when
 * created; null while pending or after a failure (the count stays hidden; nothing retries).
 */
internal class ContentCountViewModel(target: ContentTarget, read: suspend (ContentTarget) -> Long?) : ViewModel() {
    private val count = MutableStateFlow<Long?>(null)
    val favoriteCount: StateFlow<Long?> = count.asStateFlow()

    init {
        viewModelScope.launch { count.value = read(target) }
    }
}

/**
 * The feedback region (the Web's `.phase4-feedback`): the current toast and 撤销取消收藏, 88 dp
 * above the bottom of the window, centred, over every layer. Nothing is drawn while there is
 * nothing to say.
 */
@Composable
internal fun ContentNoticeHost(modifier: Modifier = Modifier) {
    val actions = contentActions() ?: return
    val feedback by actions.feedback.collectAsStateWithLifecycle()
    if (!feedback.visible) return
    val merge = feedback.merge
    val session = feedback.session
    val message = when {
        session != null -> stringResource(R.string.session_partial_notice, session.count, session.quotedNames)
        merge != null -> stringResource(mergeMessage(merge))
        else -> when (feedback.notice) {
            ContentNotice.SAVED -> stringResource(R.string.favorite_saved)
            ContentNotice.REMOVED -> stringResource(R.string.favorite_removed)
            ContentNotice.RESTORED -> stringResource(R.string.favorite_restored)
            ContentNotice.FAILED -> stringResource(R.string.favorite_failed)
            ContentNotice.SIGN_IN_TO_LIKE -> stringResource(R.string.like_sign_in)
            null -> ""
        }
    }
    // One action: 重试合并 on the two merge failures (ruling 11), else 撤销取消收藏 while offered.
    val retryMerge = merge?.offersRetry == true
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = NoticeBottom),
        contentAlignment = Alignment.BottomCenter,
    ) {
        ArtVennToast(
            message = message,
            actionLabel = when {
                retryMerge -> stringResource(R.string.merge_retry)
                feedback.undo != null -> stringResource(R.string.favorite_undo)
                else -> null
            },
            onAction = { if (retryMerge) actions.retryMerge() else actions.undo() },
        )
    }
}

/** The Web copy of a merge notice (author-context.tsx). */
private fun mergeMessage(notice: FavoriteMergeNotice): Int = when (notice) {
    FavoriteMergeNotice.MERGED -> R.string.merge_merged
    FavoriteMergeNotice.PARTIAL -> R.string.merge_partial
    FavoriteMergeNotice.FAILED -> R.string.merge_failed
    FavoriteMergeNotice.OTHER_ACCOUNT -> R.string.merge_other_account
}

// .phase4-feedback: bottom 88 px.
private val NoticeBottom = 88.dp
