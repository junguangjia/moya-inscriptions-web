package com.artvenn.app.actions

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.rememberTextMeasurer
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
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.LocalSocialState
import com.artvenn.app.data.SocialFallback
import com.artvenn.app.data.ProfileNotice
import com.artvenn.reading.media.AvatarSaveMessage
import com.artvenn.app.data.SocialMessage
import com.artvenn.app.data.SocialState
import com.artvenn.app.settings.commandText
import com.artvenn.reading.social.ContentActionNotice
import com.artvenn.reading.social.ContentRelation
import com.artvenn.reading.social.ContentStateView
import com.artvenn.reading.social.FavoriteMergeNotice
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennToast
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.identityKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

// The content actions (A2a N09, N10, N13; A2b B21 and rulings 5, 15 and 17).
//
// Signed in, every row reads the reader's own state through the per-content state store (only
// while composed, ruling 15): 喜欢 and 收藏 are disabled until the state is known, change only after
// the command succeeds and show their counts only when above 0. A guest keeps the A2a device
// favorite; 喜欢 in a post row shows 登录后可以喜欢内容 and in a Detail opens the sign-in layer
// (ruling 5). Without the social state (a composition without a session) the rows are A2a's: 分享
// and 收藏 only when no discussion callback is present.
//
// The post row and the 书法模式 Detail row: apps/web/features/quick-actions/feed-post-actions.tsx
// with feed-post-actions.module.css (1 px = 1 dp): .actions padding 0 4 px, gap --yoyi-space-1;
// The Android row uses equal slots and places each count beside its own glyph.
// The active like or favorite uses a light seal-red fill; counts use body-small, weight 500, tabular,
// zh-CN grouping; the trailing action pushed to the end. Order: 喜欢, 评论, 分享, 收藏.
//
// The 正常模式 Detail row: ContentActionsView of apps/web/features/authors/content-actions.tsx with
// content-actions.module.css and the .phase4-detail-actions rules of author-styles.css: centred,
// wrapping, gap --yoyi-space-4 (the module's gap, which follows the global 24 px in the cascade),
// padding 4 px 8 px; buttons min 48 x 44 px (48 dp targets here), padding 4 px, gap 2 px,
// text-secondary, the active like or favorite seal-red; the count metadata
// size, tabular, unformatted. Order: 收藏, 喜欢, 分享.
private val PostActionTarget = 48.dp
private val PostActionSlot = 60.dp
private val ActionGlyph = 24.dp
private val DetailActionMinWidth = 48.dp
private val DetailActionTarget = 48.dp

/** The test tag of the 内容操作 group of a post or a Detail. */
const val CONTENT_ACTIONS_TAG: String = "content-actions"

/** The sign-in entry of the Detail like (A2b B01, ruling 5), provided by the layer host. */
val LocalSignInEntry = staticCompositionLocalOf<(() -> Unit)?> { null }

/** The content actions of this composition, built on first use; null where none are provided. */
@Composable
internal fun contentActions(): ContentActions? = LocalContentActions.current?.value

/** The social state of this composition, built on first use; null where none is provided. */
@Composable
internal fun socialState(): SocialState? = LocalSocialState.current?.value

/** Whether the state store serves [target] (a Catalog record or a work). */
internal fun stateful(target: ContentTarget): Boolean = target.type != ContentTargetType.UNKNOWN

/**
 * Composes [target]'s state while this surface is shown (ruling 15: a due read starts now, and a
 * revision re-reads only composed contents) and answers what it shows. [includeGuestCounts] is
 * the Detail actions' count read for a guest.
 */
@Composable
internal fun rememberContentState(social: SocialState, target: ContentTarget, includeGuestCounts: Boolean = false): ContentStateView {
    DisposableEffect(social, target, includeGuestCounts) {
        val lease = social.contents.compose(target, includeGuestCounts)
        onDispose { lease.release() }
    }
    val snapshot = social.contents.snapshot.collectAsStateWithLifecycle()
    val view by remember(target) { derivedStateOf { snapshot.value.state(target) } }
    return view
}

/**
 * A card's state (正常模式 cards and 书法模式 profile cards, B21): composed while shown so a
 * revision re-reads it and the long press finds it known; the card shows no control.
 */
@Composable
internal fun ComposeContentState(target: ContentTarget) {
    val handle = LocalSocialState.current ?: return
    if (!stateful(target)) return
    DisposableEffect(handle, target) {
        val lease = handle.value.contents.compose(target)
        onDispose { lease.release() }
    }
}

/** Whether a Detail of [target] shows its actions row (喜欢 with the social state, 分享 with a Web origin, or 收藏). */
@Composable
internal fun hasDetailActions(target: ContentTarget): Boolean {
    if (LocalSocialState.current != null && stateful(target)) return true
    val actions = contentActions() ?: return false
    return actions.shareLink(target) != null || actions.canFavorite(target)
}

private enum class ActionKind { LIKE, COMMENT, SHARE, FAVORITE }

/** One action of a row: [active] is its `aria-pressed` (null for 评论 and 分享); [count] the shown count, if any. */
private class ActionSpec(
    val kind: ActionKind,
    val active: Boolean?,
    val enabled: Boolean,
    val count: Long?,
    val onClick: () -> Unit,
)

/**
 * The action row of a 书法模式 post: 喜欢 (with the social state), 评论 (when navigable), 分享 (with a Web origin), 收藏,
 * then [trailing] at the end (展开正文 / 收起正文 or 查看详情). Nothing is drawn when none of them
 * applies. A guest's row reads no state (the Web's feed makes no state read for a guest).
 */
@Composable
internal fun PostActionRow(
    target: ContentTarget,
    label: String,
    trailing: (@Composable () -> Unit)?,
    onComment: (() -> Unit)? = null,
    onReport: (() -> Unit)? = null,
    onSignIn: () -> Unit = {},
) {
    val actions = contentActions()
    val social = socialState()
    val share = shareSpec(actions, target, label)
    val session = social?.session?.collectAsStateWithLifecycle()?.value
    val specs = if (social != null && session != null && stateful(target)) {
        if (session.signedIn) {
            val view = rememberContentState(social, target)
            listOfNotNull(
                likeSpec(social, target, view, view.ready), commentSpec(onComment, view.shownCommentCount),
                share, favoriteSpec(social, target, view, view.ready),
            )
        } else {
            val like = actions?.let { ActionSpec(ActionKind.LIKE, active = false, enabled = !session.checking, count = null, onClick = it::signInToLike) }
            listOfNotNull(like, commentSpec(onComment), share, deviceFavoriteSpec(actions, target, count = null))
        }
    } else {
        listOfNotNull(commentSpec(onComment), share, deviceFavoriteSpec(actions, target, count = null))
    }
    if (specs.isEmpty() && trailing == null && onReport == null) return
    ActionGroup(Modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(2))) {
        FeedStyleActions(specs, Modifier.weight(1f))
        if (onReport != null) {
            var open by remember(target, session?.accountId) { mutableStateOf(false) }
            Box {
                ActionButton(
                    ArtVennIcons.ProfileMore, stringResource(R.string.profile_more_actions),
                    ArtVennDesign.colors.getValue("text-primary"), pressed = null, enabled = true,
                    onClick = { open = !open }, minWidth = PostActionTarget, contentGap = 0.dp,
                )
                DropdownMenu(
                    expanded = open,
                    onDismissRequest = { open = false },
                    containerColor = ArtVennDesign.colors.getValue("background-elevated"),
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.support_report), style = ArtVennDesign.type("body-small")) },
                        enabled = session?.checking != true,
                        onClick = {
                            open = false
                            when {
                                session?.unavailable == true -> actions?.showSocial(SocialMessage.Notice(ContentActionNotice.ACCOUNT_PENDING))
                                session?.signedIn == false -> onSignIn()
                                else -> onReport()
                            }
                        },
                    )
                }
            }
        }
        trailing?.invoke()
    }
}

/**
 * The actions of a Catalog or work Detail (N13, B21) in the row of [layout] (书法模式 the post row,
 * 正常模式 the centred row). With the social state the Detail reads its state (counts for a guest
 * too); a guest's 喜欢 opens the sign-in layer. Without it the A2a row reads the guest favorite
 * total once per Detail layer (its ViewModel lives in the layer's store); a failed read keeps the
 * total hidden.
 */
@Composable
internal fun DetailContentActions(
    target: ContentTarget,
    label: String,
    layout: FeedLayout,
    modifier: Modifier = Modifier,
    onComment: (() -> Unit)? = null,
) {
    val actions = contentActions()
    val social = socialState()
    if (social != null && stateful(target)) {
        val session by social.session.collectAsStateWithLifecycle()
        val view = rememberContentState(social, target, includeGuestCounts = true)
        val share = shareSpec(actions, target, label)
        // 正常模式 holds every action while checking or busy; the post row holds only 喜欢 and 收藏.
        val hero = layout == FeedLayout.DOUBLE
        val comment = commentSpec(onComment, view.shownCommentCount)
        val held = view.checking || view.busy
        val ordered: List<ActionSpec?> = if (session.signedIn) {
            val like = likeSpec(social, target, view, view.ready)
            val favorite = favoriteSpec(social, target, view, view.ready)
            if (hero) listOf(favorite, like, comment, share?.held(held)) else listOf(like, comment, share, favorite)
        } else {
            val signIn = LocalSignInEntry.current ?: actions?.let { it::signInToLike }
            val like = ActionSpec(ActionKind.LIKE, active = false, enabled = !(hero && held), count = view.shownLikeCount, onClick = { signIn?.invoke() })
            val favorite = deviceFavoriteSpec(actions, target, view.shownFavoriteCount)?.held(hero && held)
            if (hero) listOf(favorite, like, comment, share?.held(held)) else listOf(like, comment, share, favorite)
        }
        val specs = ordered.filterNotNull()
        when (layout) {
            FeedLayout.SINGLE -> ActionGroup(modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(2))) { FeedStyleActions(specs) }
            FeedLayout.DOUBLE -> HeroActions(specs, modifier)
        }
        return
    }
    val comment = commentSpec(onComment)
    if (actions == null || (actions.shareLink(target) == null && !actions.canFavorite(target))) {
        if (comment != null) when (layout) {
            FeedLayout.SINGLE -> ActionGroup(modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(2))) {
                FeedStyleActions(listOf(comment))
            }
            FeedLayout.DOUBLE -> HeroActions(listOf(comment), modifier)
        }
        return
    }
    val counts: ContentCountViewModel = viewModel(
        key = "content-count:${target.identityKey}",
        factory = remember(actions, target) { viewModelFactory { initializer { ContentCountViewModel(target, actions::favoriteCount) } } },
    )
    val count by counts.favoriteCount.collectAsStateWithLifecycle()
    val shown = count?.takeIf { it > 0 }
    val share = shareSpec(actions, target, label)
    val favorite = deviceFavoriteSpec(actions, target, shown)
    when (layout) {
        FeedLayout.SINGLE -> ActionGroup(modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(2))) {
            FeedStyleActions(listOfNotNull(comment, share, favorite))
        }
        FeedLayout.DOUBLE -> HeroActions(listOfNotNull(favorite, comment, share), modifier)
    }
}

private fun ActionSpec.held(held: Boolean): ActionSpec = if (!held) this else ActionSpec(kind, active, enabled = false, count, onClick)

private fun commentSpec(onComment: (() -> Unit)?, count: Long? = null): ActionSpec? =
    onComment?.let { ActionSpec(ActionKind.COMMENT, active = null, enabled = true, count = count, onClick = it) }

@Composable
private fun shareSpec(actions: ContentActions?, target: ContentTarget, label: String): ActionSpec? {
    val link = actions?.shareLink(target) ?: return null
    val context = LocalContext.current
    return ActionSpec(ActionKind.SHARE, active = null, enabled = true, count = null, onClick = { shareContent(context, link, label) })
}

/** 喜欢 of a signed-in reader: pressed while liked, enabled when [enabled], the like count above 0. */
private fun likeSpec(social: SocialState, target: ContentTarget, view: ContentStateView, enabled: Boolean): ActionSpec =
    ActionSpec(ActionKind.LIKE, view.liked, enabled, view.shownLikeCount) { social.toggle(target, ContentRelation.LIKE) }

/** 收藏 of a signed-in reader (the server favorite): never the device's, which never inflates its count. */
private fun favoriteSpec(social: SocialState, target: ContentTarget, view: ContentStateView, enabled: Boolean): ActionSpec =
    ActionSpec(ActionKind.FAVORITE, view.favorite, enabled, view.shownFavoriteCount) { social.toggle(target, ContentRelation.FAVORITE) }

/** 收藏 of a guest (the device favorite, A2a): held until the device favorites are read. */
@Composable
private fun deviceFavoriteSpec(actions: ContentActions?, target: ContentTarget, count: Long?): ActionSpec? {
    val favorite = actions?.takeIf { it.canFavorite(target) } ?: return null
    val favorites by favorite.favorites.collectAsStateWithLifecycle()
    val active = favorites?.contains(target) == true
    return ActionSpec(ActionKind.FAVORITE, active, enabled = favorites != null, count = count, onClick = { favorite.toggle(target) })
}

@Composable
private fun actionLabel(kind: ActionKind): String = stringResource(
    when (kind) {
        ActionKind.LIKE -> R.string.content_action_like
        ActionKind.COMMENT -> R.string.content_action_comment
        ActionKind.SHARE -> R.string.content_action_share
        ActionKind.FAVORITE -> R.string.content_action_favorite
    },
)

private fun glyph(kind: ActionKind, active: Boolean): ImageVector = when (kind) {
    ActionKind.LIKE -> if (active) ArtVennIcons.PostLikeSelected else ArtVennIcons.PostLike
    ActionKind.COMMENT -> ArtVennIcons.PostComment
    ActionKind.SHARE -> ArtVennIcons.PostShare
    ActionKind.FAVORITE -> if (active) ArtVennIcons.PostFavoriteSelected else ArtVennIcons.PostFavorite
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
private fun FeedStyleActions(specs: List<ActionSpec>, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val countGap = spacing.getValue(2)
    val sideInset = spacing.getValue(3)
    val primary = colors.getValue("text-primary")
    val countStyle = ArtVennDesign.type("body-small").copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum", lineHeight = 1.em)
    val counts = specs.map { it.count?.let(::groupedCount) }
    val measurer = rememberTextMeasurer()
    // Reserve the same lane even beside a count-free icon. When a longer count needs room,
    // widen the whole row's pitch and keep the counts fully readable in the scroll area.
    val slotWidth = with(LocalDensity.current) {
        val countWidth = counts.filterNotNull().maxOfOrNull {
            measurer.measure(it, style = countStyle, softWrap = false, maxLines = 1).size.width
        }
        val contents = ActionGlyph.roundToPx() + 2 * sideInset.roundToPx() +
            (countWidth?.let { countGap.roundToPx() + it } ?: 0)
        maxOf(PostActionSlot.roundToPx(), contents).toDp()
    }
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(1)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((index, spec) in specs.withIndex()) {
            val active = spec.active == true
            ActionButton(
                glyph = glyph(spec.kind, active),
                label = actionLabel(spec.kind),
                color = if (active) colors.getValue("seal-red") else primary,
                pressed = spec.active,
                enabled = spec.enabled,
                onClick = spec.onClick,
                minWidth = PostActionTarget,
                padding = sideInset,
                contentAlignment = Alignment.Start,
                contentGap = countGap,
                count = counts[index],
                countStyle = countStyle,
                countColor = primary,
                modifier = Modifier.width(slotWidth),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroActions(specs: List<ActionSpec>, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    val secondary = colors.getValue("text-secondary")
    val spacing = ArtVennDesign.spacing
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
        for (spec in specs) {
            val active = spec.active == true
            ActionButton(
                glyph = glyph(spec.kind, active),
                label = actionLabel(spec.kind),
                color = if (active) colors.getValue("seal-red") else secondary,
                pressed = spec.active,
                enabled = spec.enabled,
                onClick = spec.onClick,
                minWidth = DetailActionMinWidth,
                contentGap = spacing.getValue(1),
                // The 正常模式 row prints the raw integer.
                count = spec.count?.toString(),
                countStyle = ArtVennDesign.type("metadata").copy(fontFeatureSettings = "tnum"),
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
    pressed: Boolean?,
    enabled: Boolean,
    onClick: () -> Unit,
    minWidth: Dp,
    contentGap: Dp,
    count: String? = null,
    countStyle: TextStyle = TextStyle.Default,
    countColor: Color? = null,
    padding: Dp = ArtVennDesign.spacing.getValue(2),
    contentAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    minHeight: Dp = PostActionTarget,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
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
        horizontalArrangement = Arrangement.spacedBy(contentGap, contentAlignment),
    ) {
        Icon(imageVector = glyph, contentDescription = null, tint = color, modifier = Modifier.size(ActionGlyph))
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

internal fun shareContent(context: Context, link: String, title: String) {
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
 * nothing to say. It never builds the content actions (P5): it waits until a post row, a Detail
 * row or a posted notice built them, and only then reads their feedback.
 */
@Composable
internal fun ContentNoticeHost(modifier: Modifier = Modifier) {
    val handle = LocalContentActions.current ?: return
    val built by handle.built.collectAsStateWithLifecycle()
    val actions = built ?: return
    val feedback by actions.feedback.collectAsStateWithLifecycle()
    if (!feedback.visible) return
    val merge = feedback.merge
    val session = feedback.session
    val social = feedback.social
    val avatar = feedback.avatar
    val profile = feedback.profile
    val message = when {
        // The avatar status replaces every other message while it is present (ruling 19).
        avatar != null -> stringResource(avatarStatusMessage(avatar.message))
        session != null -> stringResource(R.string.session_partial_notice, session.count, session.quotedNames)
        profile != null -> stringResource(profileNoticeMessage(profile))
        merge != null -> stringResource(mergeMessage(merge))
        social != null -> socialMessage(social)
        else -> when (feedback.notice) {
            ContentNotice.SAVED -> stringResource(R.string.favorite_saved)
            ContentNotice.REMOVED -> stringResource(R.string.favorite_removed)
            ContentNotice.RESTORED -> stringResource(R.string.favorite_restored)
            ContentNotice.FAILED -> stringResource(R.string.favorite_failed)
            ContentNotice.HISTORY_FAILED -> stringResource(R.string.history_failed)
            ContentNotice.SIGN_IN_TO_LIKE -> stringResource(R.string.like_sign_in)
            null -> ""
        }
    }
    // One action: 重试合并 on the two merge failures (ruling 11), else 撤销取消收藏 while offered
    // (the account offer of a signed-in unfavorite, or the device offer of a guest).
    val retryMerge = merge?.offersRetry == true
    val retryAvatar = avatar?.failed == true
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
                avatar != null -> if (retryAvatar) stringResource(R.string.avatar_retry_save) else null
                retryMerge -> stringResource(R.string.merge_retry)
                feedback.undoOffered -> stringResource(R.string.favorite_undo)
                else -> null
            },
            onAction = {
                when {
                    avatar != null -> actions.retryAvatar()
                    retryMerge -> actions.retryMerge()
                    else -> actions.undoOffered()
                }
            },
        )
    }
}

/** The Web copy of a signed-in social message (author-context.tsx, content-actions.tsx; ruling 17). */
@Composable
private fun socialMessage(message: SocialMessage): String = when (message) {
    is SocialMessage.Notice -> stringResource(
        when (message.notice) {
            ContentActionNotice.STATE_UNKNOWN -> R.string.content_state_unknown
            ContentActionNotice.ACCOUNT_PENDING -> R.string.content_account_pending
            ContentActionNotice.SIGN_IN_TO_LIKE -> R.string.like_sign_in
            ContentActionNotice.FAVORITE_REMOVED -> R.string.favorite_removed_account
            ContentActionNotice.FAVORITE_RESTORED -> R.string.favorite_restored
        },
    )
    is SocialMessage.Failed -> commandText(
        message.failure,
        when (message.fallback) {
            SocialFallback.LIKE -> R.string.like_failed
            SocialFallback.FAVORITE -> R.string.favorite_command_failed
            SocialFallback.FOLLOW -> R.string.follow_failed
            SocialFallback.BLOCK -> R.string.block_failed
        },
    )
}

/** The avatar status line (avatar-save.ts; r7 ruling 28 for the lines naming a refresh or the browser). */
internal fun avatarStatusMessage(message: AvatarSaveMessage): Int = when (message) {
    AvatarSaveMessage.PENDING -> R.string.avatar_status_pending
    AvatarSaveMessage.WAITING_FOR_NETWORK -> R.string.avatar_status_waiting
    AvatarSaveMessage.CONFLICT -> R.string.avatar_status_conflict
    AvatarSaveMessage.NOT_ACCEPTED -> R.string.avatar_status_not_accepted
    AvatarSaveMessage.UNREADABLE_RECORD -> R.string.avatar_status_unreadable
}

/** The profile editors' notices (profile-editor.tsx, author-context.tsx, profile-background-editor.tsx). */
private fun profileNoticeMessage(notice: ProfileNotice): Int = when (notice) {
    ProfileNotice.PROFILE_SAVED -> R.string.profile_saved
    ProfileNotice.AVATAR_CHANGED -> R.string.avatar_changed
    ProfileNotice.AVATAR_ELSEWHERE -> R.string.avatar_changed_elsewhere
    ProfileNotice.BACKGROUND_UPDATED -> R.string.background_updated
    ProfileNotice.BACKGROUND_REMOVED -> R.string.background_removed
    ProfileNotice.BACKGROUND_SAVED_LATER -> R.string.background_saved_later
    ProfileNotice.BACKGROUND_SAVED -> R.string.background_saved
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
