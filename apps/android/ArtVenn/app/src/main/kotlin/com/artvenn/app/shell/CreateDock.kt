package com.artvenn.app.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennMotion
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing

/** The Web's phone create control shares the dock's animated geometry and safe-area inset. */
@Composable
internal fun CreateDockAction(
    discussion: Boolean,
    onOpenWork: () -> Unit,
    onOpenTopic: () -> Unit,
    onSignIn: () -> Unit,
    signedIn: Boolean,
    enabled: Boolean,
    onOpenArticle: (() -> Unit)? = null,
) {
    val colors = ArtVennDesign.colors
    val label = stringResource(if (discussion) R.string.discussion_create else R.string.publishing_title)
    var menu by remember(discussion, signedIn, enabled) { mutableStateOf(false) }
    Box {
        Box(
            Modifier.fillMaxSize().background(colors.getValue("seal-red"), CircleShape)
                .testTag("publishing-entry").semantics { contentDescription = label }
                .clickable(enabled = enabled, role = Role.Button) {
                    when {
                        !signedIn -> onSignIn()
                        discussion -> menu = !menu
                        else -> onOpenWork()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            CreateDockGlyph(discussion)
        }
        if (menu) {
            val spacing = ArtVennDesign.spacing
            val gap = with(LocalDensity.current) { spacing.getValue(3).roundToPx() }
            val position = remember(gap) { CreateMenuPosition(gap) }
            val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
            Popup(position, onDismissRequest = { menu = false }, properties = PopupProperties(focusable = true)) {
                Column(
                    Modifier.width(200.dp).shadow(spacing.getValue(3), shape)
                        .background(colors.getValue("background-elevated"), shape)
                        .border(1.dp, colors.getValue("border-subtle"), shape)
                        .padding(vertical = spacing.getValue(2)),
                ) {
                    Box(
                        Modifier.width(200.dp).heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { menu = false; onOpenTopic() }
                            .padding(horizontal = spacing.getValue(6)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(stringResource(R.string.thread_proposal_action), style = ArtVennDesign.type("body"),
                            color = colors.getValue("text-primary"))
                    }
                    if (onOpenArticle != null) Box(
                        Modifier.width(200.dp).heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { menu = false; onOpenArticle() }
                            .padding(horizontal = spacing.getValue(6)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(stringResource(R.string.article_editor_create), style = ArtVennDesign.type("body"),
                            color = colors.getValue("text-primary"))
                    }
                }
            }
        }
    }
}

private class CreateMenuPosition(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val start = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width else anchorBounds.left
        return IntOffset(
            start.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            (anchorBounds.top - popupContentSize.height - gap).coerceAtLeast(0),
        )
    }
}

@Composable
private fun CreateDockGlyph(discussion: Boolean) {
    val reduced = ArtVennDesign.reducedMotion
    val tint = ArtVennDesign.colors.getValue("paper-light")
    val morph = animateFloatAsState(
        if (discussion) 1f else 0f,
        ArtVennMotion.spec(MotionDuration.NORMAL, MotionEasing.EMPHASIZED, reduced),
        label = "discussionCreateGlyph",
    )
    val outline = remember {
        val path = PathParser().parsePathString(
            "M11.5 16.5H17a3 3 0 0 0 3-3v-6a3 3 0 0 0-3-3H7a3 3 0 0 0-3 3v6a3 3 0 0 0 3 3h.5V20Z",
        ).toPath()
        PathMeasure().apply { setPath(path, false) }
    }
    val revealed = remember { Path() }
    Canvas(Modifier.size(27.dp)) {
        val progress = morph.value
        val arm = 7f + (2.5f - 7f) * (progress / .65f).coerceIn(0f, 1f)
        val y = 12f - 1.5f * progress
        val portion = ((progress - .27f) / .73f).coerceIn(0f, 1f)
        scale(size.width / 24f, pivot = Offset.Zero) {
            if (portion > 0f) {
                revealed.reset()
                outline.getSegment(0f, outline.length * portion, revealed, true)
                drawPath(revealed, tint, style = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            drawLine(tint, Offset(12f, y - arm), Offset(12f, y + arm), 1.8f, StrokeCap.Round)
            drawLine(tint, Offset(12f - arm, y), Offset(12f + arm, y), 1.8f, StrokeCap.Round)
        }
    }
}
