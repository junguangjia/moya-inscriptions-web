package com.artvenn.app.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
    var choosing by remember(discussion, signedIn, enabled) { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().background(colors.getValue("seal-red"), CircleShape)
            .testTag("publishing-entry").semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button) {
                when {
                    !signedIn -> onSignIn()
                    discussion -> choosing = true
                    else -> onOpenWork()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        CreateDockGlyph(discussion)
    }
    if (choosing) {
        fun choose(open: () -> Unit) {
            if (!choosing) return
            choosing = false
            open()
        }
        DiscussionCreateScreen(
            onBack = { choosing = false },
            onTopic = { choose(onOpenTopic) },
            onArticle = onOpenArticle?.let { open -> { choose(open) } },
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
