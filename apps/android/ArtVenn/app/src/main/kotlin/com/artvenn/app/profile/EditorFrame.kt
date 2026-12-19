package com.artvenn.app.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.ImageVector.Builder
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons

// The frame of the profile media editors (the Web's AuthorDialog, full screen on a phone:
// apps/web/features/authors/author-dialog.tsx with settings-view.module.css; 1 px = 1 dp): the
// header with the 44 px round 返回 (48 dp target) and the centred title, a 1 px border-subtle rule
// below, and the body padded 24 px top and 16 px at the sides, at most 560 px wide. The buttons are
// the publishing dialog's (`.secondaryButton`, `.primaryButton`: 44 px, radius full) and the notes
// `.dialogNote` (body-small in text-secondary), `.errorText` in seal red.
private val HeaderMinHeight = 60.dp
private val BackTarget = 48.dp
private val BackIcon = 24.dp
private val Rule = 1.dp
private val BodyMaxWidth = 560.dp
private val ButtonMinHeight = 44.dp
private val ButtonTarget = 48.dp
private const val DISABLED_ALPHA = 0.5f

/** A full-screen editor: the header ([title], 返回 unless [backEnabled] is false) over a scrolling [content]. */
@Composable
internal fun EditorFrame(
    title: String,
    onBack: () -> Unit,
    backEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ArtVennDesign.colors
    val rule = colors.getValue("border-subtle")
    val backLabel = stringResource(R.string.settings_back)
    Column(Modifier.fillMaxSize().background(colors.getValue("background-page"))) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = HeaderMinHeight)
                .background(colors.getValue("background-surface"))
                .drawBehind {
                    val y = size.height - Rule.toPx() / 2f
                    drawLine(rule, Offset(0f, y), Offset(size.width, y), Rule.toPx())
                }
                .padding(horizontal = ArtVennDesign.spacing.getValue(4), vertical = ArtVennDesign.spacing.getValue(3)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(BackTarget)
                    .clip(CircleShape)
                    .clickable(enabled = backEnabled, role = Role.Button, onClick = onBack)
                    .semantics { contentDescription = backLabel }
                    .testTag(EDITOR_BACK_TAG),
                contentAlignment = Alignment.Center,
            ) {
                Icon(ArtVennIcons.Back, contentDescription = null, tint = colors.getValue("text-primary"), modifier = Modifier.size(BackIcon))
            }
            Text(
                text = title,
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("section-title"),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = BackTarget)
                    .semantics { heading() },
            )
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = ArtVennDesign.spacing.getValue(5),
                    end = ArtVennDesign.spacing.getValue(5),
                    top = ArtVennDesign.spacing.getValue(7),
                    bottom = ArtVennDesign.spacing.getValue(8),
                ),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = BodyMaxWidth).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
                content = content,
            )
        }
    }
}

/** `.dialogActions`: the buttons, side by side, 8 px apart. */
@Composable
internal fun EditorActions(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3), Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** `.secondaryButton` / `.primaryButton`. */
@Composable
internal fun EditorButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    primary: Boolean,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        modifier
            .defaultMinSize(minWidth = ButtonTarget, minHeight = ButtonTarget)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .defaultMinSize(minHeight = ButtonMinHeight)
                .alpha(if (enabled) 1f else DISABLED_ALPHA)
                .background(colors.getValue(if (primary) "seal-red" else "background-surface"), shape)
                .then(if (primary) Modifier else Modifier.border(1.dp, colors.getValue("border-default"), shape))
                .padding(horizontal = ArtVennDesign.spacing.getValue(5), vertical = ArtVennDesign.spacing.getValue(3)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = colors.getValue(if (primary) "text-inverse" else "text-primary"),
                style = ArtVennDesign.type("body"),
            )
        }
    }
}

/** `.dialogNote` (`role=status` when [status]). */
@Composable
internal fun EditorNote(text: String, modifier: Modifier = Modifier, status: Boolean = false) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-secondary"),
        style = ArtVennDesign.type("body-small").copy(lineHeight = 1.6.em),
        modifier = modifier
            .fillMaxWidth()
            .then(if (status) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
    )
}

/** `.errorText` (`role=alert`). */
@Composable
internal fun EditorError(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("seal-red"),
        style = ArtVennDesign.type("body-small").copy(lineHeight = 1.6.em),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Assertive },
    )
}

/**
 * The editors' two icons, which design-system does not carry: packages/ui/src/assets/icons/edit.svg
 * (the 编辑主页背景 pencil, stroke 1.7) and the Lucide `user-round-pen` of
 * apps/web/features/settings/settings-icons.tsx (the 编辑信息 row, stroke 1.75; Lucide, ISC
 * License, Copyright (c) 2026 Lucide Icons and Contributors; geometry unchanged).
 */
internal object ProfileMediaIcons {
    private val EDIT = listOf("m14.5 4.5 5 5M4 20l4.8-1 11-11a2.1 2.1 0 0 0 0-3l-.8-.8a2.1 2.1 0 0 0-3 0l-11 11L4 20ZM13 20h7")
    private val USER_ROUND_PEN = listOf(
        "M2 21a8 8 0 0 1 10.821-7.487",
        "M21.378 16.626a1 1 0 0 0-3.004-3.004l-4.01 4.012a2 2 0 0 0-.506.854l-.837 2.87a.5.5 0 0 0 .62.62l2.87-.837a2 2 0 0 0 .854-.506z",
        "M5 8a5 5 0 1 0 10 0a5 5 0 1 0 -10 0Z",
    )
    private val ARTICLE_DRAFTS = listOf(
        "M19 7V4.75A1.75 1.75 0 0 0 17.25 3H5.75A1.75 1.75 0 0 0 4 4.75v14.5A1.75 1.75 0 0 0 5.75 21H10",
        "M8 7.5h7M8 11.5h4",
        "m13 17.7 6.35-6.35a1.6 1.6 0 0 1 2.26 2.26L15.26 20 12 21Z",
    )
    private const val EDIT_STROKE = 1.7f
    private const val SETTINGS_STROKE = 1.75f

    @Composable
    fun articleDrafts(): ImageVector = rememberIcon("article-drafts", ARTICLE_DRAFTS, SETTINGS_STROKE)

    @Composable
    fun edit(): ImageVector = rememberIcon("edit", EDIT, EDIT_STROKE)

    @Composable
    fun userRoundPen(): ImageVector = rememberIcon("user-round-pen", USER_ROUND_PEN, SETTINGS_STROKE)

    /** The stroke takes a token color as its mask; Icon(tint = ...) replaces it. */
    @Composable
    private fun rememberIcon(name: String, paths: List<String>, stroke: Float): ImageVector {
        val mask = ArtVennDesign.colors.getValue("text-primary")
        return remember(name, mask) {
            Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
                for (path in paths) {
                    addPath(
                        pathData = addPathNodes(path),
                        fill = null,
                        stroke = SolidColor(mask),
                        strokeLineWidth = stroke,
                        strokeLineCap = StrokeCap.Round,
                        strokeLineJoin = StrokeJoin.Round,
                    )
                }
            }.build()
        }
    }
}

internal const val EDITOR_BACK_TAG = "editor-back"
