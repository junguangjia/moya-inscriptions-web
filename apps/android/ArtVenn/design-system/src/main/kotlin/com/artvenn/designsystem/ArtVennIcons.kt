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
 * ArtVenn icons as tintable Compose vectors. Shared Web assets are generated from
 * packages/ui/src/assets/icons. The post action set has its own optical grid.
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

    public val PostLike: ImageVector by lazy { postActionVector("post-like", LikeContour) }
    public val PostLikeSelected: ImageVector by lazy { postActionVector("post-like-selected", LikeContour, fillOpacity = SelectedFillOpacity) }
    public val PostLikeFilled: ImageVector by lazy { postActionVector("post-like-filled", LikeContour, fillOpacity = 1f) }

    /** The Web colophon’s 删除正文 glyph. */
    public val ColophonDelete: ImageVector by lazy {
        vector("colophon-delete", listOf(GeneratedIconPart(
            "M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7M14 10v7",
            false, 1.7f, StrokeCap.Round, StrokeJoin.Round,
        )))
    }

    public val PostComment: ImageVector by lazy { postActionVector("post-comment", CommentContour) }

    public val PostShare: ImageVector by lazy {
        postActionVector("post-share", ShareContour, join = StrokeJoin.Miter)
    }

    public val PostFavorite: ImageVector by lazy { postActionVector("post-favorite", FavoriteContour) }
    public val PostFavoriteSelected: ImageVector by lazy { postActionVector("post-favorite-selected", FavoriteContour, fillOpacity = SelectedFillOpacity) }
    public val PostFavoriteFilled: ImageVector by lazy { postActionVector("post-favorite-filled", FavoriteContour, fillOpacity = 1f) }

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

// Drawn on the same grid with stroke clearance. The silhouettes optically center the ink.
private const val PostActionStroke = 1.8f
private const val SelectedFillOpacity = 0.16f
private const val LikeContour =
    "M12 20.4 C10.85 19.42 5.68 15.25 4.38 12.7 C2.36 8.7 4.74 4.95 8.05 4.95 C9.79 4.95 11.11 5.87 12 7.27 C12.89 5.87 14.21 4.95 15.95 4.95 C19.26 4.95 21.64 8.7 19.62 12.7 C18.32 15.25 13.15 19.42 12 20.4 Z"
private const val CommentContour =
    "M7.45 4.75 H16.55 C18.73 4.75 20.5 6.52 20.5 8.7 V12.45 C20.5 14.63 18.73 16.4 16.55 16.4 H10.2 L5.15 19.95 V15.6 C4.13 14.88 3.5 13.78 3.5 12.45 V8.7 C3.5 6.52 5.27 4.75 7.45 4.75 Z"
// The two diagonals meet at x=20.25. The shoulders and the sweeping tail turn on curves.
private const val ShareContour =
    "M20.25 11.4 L14.2 4.35 Q13.65 3.75 13.65 4.6 V7.8 C8.18 8.15 4.45 12.25 3.8 18.7 Q3.76 19.25 4.13 18.82 C6.65 15.8 9.8 14.2 13.65 14.15 V18.15 Q13.65 19 14.2 18.4 Z"
private const val FavoriteContour =
    "M12 3.7 L14.62 8.88 L20.35 9.72 L16.24 13.76 L17.19 19.4 L12 16.73 L6.81 19.4 L7.76 13.76 L3.65 9.72 L9.38 8.88 Z"

private fun postActionVector(
    name: String,
    contour: String,
    fillOpacity: Float = 0f,
    join: StrokeJoin = StrokeJoin.Round,
): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
    addPath(
        pathData = addPathNodes(contour),
        fill = if (fillOpacity > 0f) MaskPaint else null,
        fillAlpha = fillOpacity,
        stroke = MaskPaint,
        strokeLineWidth = PostActionStroke,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = join,
        strokeLineMiter = 2f,
    )
}.build()

private fun vector(name: String, parts: List<GeneratedIconPart>): ImageVector =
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
                fill = if (part.filled) MaskPaint else null,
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
