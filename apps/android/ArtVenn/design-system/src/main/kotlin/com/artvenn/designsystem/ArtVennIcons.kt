package com.artvenn.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.unit.dp

/**
 * The Web's icons as Compose vectors, built from the exact SVG path data of
 * packages/ui/src/assets/icons (generated into GeneratedArtVennIcons by
 * scripts/android-assets.mjs). They are masks: draw them with a tint.
 */
public object ArtVennIcons {
    private const val COMMENT_OUTLINE =
        "M5 4.5h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-9l-6 3v-3a2 2 0 0 1-1-1.7V6.5a2 2 0 0 1 2-2ZM7 9h10M7 13h7"

    public val Home: ImageVector by lazy { vector("home", GeneratedArtVennIcons.home) }
    public val Discussion: ImageVector by lazy { vector("discussion", GeneratedArtVennIcons.discussion) }
    public val User: ImageVector by lazy { vector("user", GeneratedArtVennIcons.user) }
    public val Search: ImageVector by lazy { vector("search", GeneratedArtVennIcons.search) }
    /** packages/ui/src/assets/icons/message.svg, used in the Web primary headers. */
    public val Message: ImageVector by lazy {
        vector(
            "message",
            listOf(GeneratedIconPart(
                COMMENT_OUTLINE,
                false, 1.7f, StrokeCap.Round, StrokeJoin.Round,
            )),
        )
    }
    public val Settings: ImageVector by lazy { vector("settings", GeneratedArtVennIcons.settings) }
    public val Timeline: ImageVector by lazy { vector("timeline", GeneratedArtVennIcons.timeline) }
    public val Inscriptions: ImageVector by lazy { vector("inscriptions", GeneratedArtVennIcons.inscriptions) }
    public val Calligraphy: ImageVector by lazy { vector("calligraphy", GeneratedArtVennIcons.calligraphy) }
    public val News: ImageVector by lazy { vector("news", GeneratedArtVennIcons.news) }
    public val AcademicCap: ImageVector by lazy { vector("academic-cap", GeneratedArtVennIcons.academicCap) }

    /** The missing-media mark (apps/web/features/home/card-media-parts.tsx MediaFallback). */
    public val Image: ImageVector by lazy { vector("image", GeneratedArtVennIcons.image) }

    /** The failed-media mark (apps/web/features/home/card-media-parts.tsx MediaFallback). */
    public val Error: ImageVector by lazy { vector("error", GeneratedArtVennIcons.error) }

    /** The layer header's 返回 control (Detail, Settings). */
    public val Back: ImageVector by lazy { vector("back", GeneratedArtVennIcons.back) }

    /** The 关闭搜索 control. */
    public val Close: ImageVector by lazy { vector("close", GeneratedArtVennIcons.close) }

    /** The empty Search state. */
    public val Empty: ImageVector by lazy { vector("empty", GeneratedArtVennIcons.empty) }

    /** The 书法模式 post's 展开/收起 glyph (feed-post-actions.tsx EXPAND_PATH). */
    public val PostExpand: ImageVector by lazy { vector("post-expand", GeneratedArtVennIcons.postExpand) }

    /** The 书法模式 post's Detail glyph (feed-post-actions.tsx DETAIL_PATH). */
    public val PostDetail: ImageVector by lazy { vector("post-detail", GeneratedArtVennIcons.postDetail) }

    /** 喜欢 on the post row and the Detail actions, outlined (QuickActionIcon QUICK_ACTION_LIKE_PATH). */
    public val PostLike: ImageVector by lazy { postVector("post-like", GeneratedArtVennIcons.postLike.single()) }

    /** 喜欢 while active: the same heart filled as well as stroked (`svg[data-filled="true"]`). */
    public val PostLikeFilled: ImageVector by lazy {
        postVector("post-like-filled", GeneratedArtVennIcons.postLike.single(), filled = true)
    }

    /** 评论 in the post action row, with the same stroke as the other controls. */
    public val PostComment: ImageVector by lazy {
        postVector("post-comment", GeneratedIconPart(COMMENT_OUTLINE, false, 1.75f, StrokeCap.Round, StrokeJoin.Round))
    }

    /** 分享 on the post row and the Detail actions (quick-action-card-action.tsx QuickActionIcon). */
    public val PostShare: ImageVector by lazy {
        postVector(
            "post-share",
            // The Web arrow, with both head edges and the tail in one closed contour.
            GeneratedIconPart(
                "M20.5 6.4 L14.8 2 L14.8 5.3 C8.3 5.8 4.5 9 3.5 15.5 C5.7 12.3 9.3 10.7 14.8 10.7 L14.8 14 L20.5 9.6 L20.5 6.4 Z",
                false, 1.75f, StrokeCap.Round, StrokeJoin.Round,
            ),
        )
    }

    /** 收藏 on the post row and the Detail actions, outlined (QuickActionIcon). */
    public val PostFavorite: ImageVector by lazy { postVector("post-favorite", GeneratedArtVennIcons.postFavorite.single()) }

    /** 收藏 while active: the same star filled as well as stroked (`svg[data-filled="true"]`). */
    public val PostFavoriteFilled: ImageVector by lazy {
        postVector("post-favorite-filled", GeneratedArtVennIcons.postFavorite.single(), filled = true)
    }

    /** The profile's 更多操作 (⋯) opener (author-profile.tsx ProfileMoreMenu). */
    public val ProfileMore: ImageVector by lazy { vector("profile-more", GeneratedArtVennIcons.profileMore) }
}

/** The Settings icons: the Lucide subset of apps/web/features/settings/settings-icons.tsx. */
public object ArtVennSettingsIcons {
    public val Palette: ImageVector by lazy { vector("palette", GeneratedArtVennIcons.palette) }
    public val ChevronRight: ImageVector by lazy { vector("chevron-right", GeneratedArtVennIcons.chevronRight) }
    public val Check: ImageVector by lazy { vector("check", GeneratedArtVennIcons.check) }
    public val Monitor: ImageVector by lazy { vector("monitor", GeneratedArtVennIcons.monitor) }
    public val Sun: ImageVector by lazy { vector("sun", GeneratedArtVennIcons.sun) }
    public val Moon: ImageVector by lazy { vector("moon", GeneratedArtVennIcons.moon) }

    // The account rows (A2b), generated from the same Settings glyph table.

    /** 列表隐私 (`pageIcons.privacy` = lock-keyhole). */
    public val LockKeyhole: ImageVector by lazy { vector("lock-keyhole", GeneratedArtVennIcons.lockKeyhole) }

    /** 已屏蔽账户 (`pageIcons.blocks` = ban). */
    public val Ban: ImageVector by lazy { vector("ban", GeneratedArtVennIcons.ban) }

    /** 账号与安全 and the guest 登录后管理账户设置 row. */
    public val ShieldCheck: ImageVector by lazy { vector("shield-check", GeneratedArtVennIcons.shieldCheck) }

    /** 切换账号 and the 粉丝列表 privacy row. */
    public val UsersRound: ImageVector by lazy { vector("users-round", GeneratedArtVennIcons.usersRound) }

    /** 添加账号 and the 关注列表 privacy row. */
    public val UserRoundPlus: ImageVector by lazy { vector("user-round-plus", GeneratedArtVennIcons.userRoundPlus) }

    /** The 邮箱 factor row. */
    public val Mail: ImageVector by lazy { vector("mail", GeneratedArtVennIcons.mail) }

    /** The 手机号 factor row. */
    public val Smartphone: ImageVector by lazy { vector("smartphone", GeneratedArtVennIcons.smartphone) }

    /** 退出登录 and 退出所有账号. */
    public val LogOut: ImageVector by lazy { vector("log-out", GeneratedArtVennIcons.logOut) }

    /** The 收藏列表 privacy row. */
    public val Bookmark: ImageVector by lazy { vector("bookmark", GeneratedArtVennIcons.bookmark) }

    /** The 喜欢列表 privacy row. */
    public val Heart: ImageVector by lazy { vector("heart", GeneratedArtVennIcons.heart) }
}

// The mask paint; Icon(tint = ...) replaces it with the token color.
private val MaskPaint = SolidColor(Color.Black)

/** The Web outlines have different internal bounds. Give them a common visual center and stroke. */
private fun postVector(name: String, part: GeneratedIconPart, filled: Boolean = false): ImageVector {
    val nodes = addPathNodes(part.pathData)
    val bounds = nodes.toPath().getBounds()
    if (bounds.width <= 0f || bounds.height <= 0f) return vector(name, listOf(part), filled)
    val scale = minOf(16f / bounds.height, 22f / bounds.width)
    val center = bounds.center
    return ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addGroup(
            scaleX = scale, scaleY = scale,
            pivotX = center.x, pivotY = center.y,
            translationX = 12f - center.x, translationY = 12f - center.y,
        )
        addPath(
            pathData = nodes, fill = if (filled) MaskPaint else null, stroke = MaskPaint,
            strokeLineWidth = part.strokeWidth / scale,
            strokeLineCap = part.cap, strokeLineJoin = part.join,
        )
        clearGroup()
    }.build()
}

private fun vector(name: String, parts: List<GeneratedIconPart>, filled: Boolean = false): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        for (part in parts) {
            addPath(
                pathData = addPathNodes(part.pathData),
                fill = if (filled || part.filled) MaskPaint else null,
                stroke = if (part.strokeWidth > 0f) MaskPaint else null,
                strokeLineWidth = part.strokeWidth,
                strokeLineCap = part.cap,
                strokeLineJoin = part.join,
            )
        }
    }.build()

/**
 * Timeline glyph build-up (packages/ui/src/styles.css "home-timeline-v1"): part progress is
 * clamp((activation − start) / duration, 0, 1); strokes draw along their length, nodes scale
 * from their centers. Parts in GeneratedArtVennIcons.timeline order: axis, branch 1–3,
 * node 1–3.
 */
internal val TimelineSchedule: List<Pair<Float, Float>> = listOf(
    0.1f to 0.4f, // axis
    0.35f to 0.2f, // branch-1
    0.5f to 0.2f, // branch-2
    0.65f to 0.2f, // branch-3
    0.5f to 0.15f, // node-1
    0.65f to 0.15f, // node-2
    0.8f to 0.2f, // node-3
)

internal fun timelinePartProgress(activation: Float, index: Int): Float {
    val (start, duration) = TimelineSchedule[index]
    return ((activation - start) / duration).coerceIn(0f, 1f)
}

/** The timeline icon drawn at [activation] (1 = whole glyph), in the draw phase only. */
@Composable
internal fun TimelineGlyph(activation: () -> Float, color: Color, modifier: Modifier = Modifier) {
    val paths = remember { GeneratedArtVennIcons.timeline.map { addPathNodes(it.pathData).toPath() } }
    val measures = remember(paths) { paths.map { path -> PathMeasure().apply { setPath(path, false) } } }
    val segment = remember { Path() }
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val value = activation()
        scale(unit, pivot = Offset.Zero) {
            GeneratedArtVennIcons.timeline.forEachIndexed { index, part ->
                val progress = timelinePartProgress(value, index)
                if (progress <= 0f) return@forEachIndexed
                val stroke = Stroke(width = part.strokeWidth, cap = part.cap, join = part.join)
                if (part.pivotX.isNaN()) {
                    val measure = measures[index]
                    segment.reset()
                    measure.getSegment(0f, measure.length * progress, segment, true)
                    drawPath(segment, color, style = stroke)
                } else {
                    withTransform({ scale(progress, progress, Offset(part.pivotX, part.pivotY)) }) {
                        drawPath(paths[index], color, style = stroke)
                    }
                }
            }
        }
    }
}
