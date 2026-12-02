package com.artvenn.designsystem

import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

// apps/web/features/authors/author-styles.css: .phase4-load footer (min-height 60 px,
// centered) and .phase4-button (min-height 40 px, padding 8 px 12 px, 1 px border-subtle,
// radius 12 px, surface background). The button's touch target grows to 48 dp.
private val StatusLineMinHeight = 60.dp
private val RetryMinHeight = 40.dp
private val RetryTarget = 48.dp
private val RetryPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
private val ParagraphMaxWidth = 544.dp // .yoyi-state p max-width 34rem

/** The loading status line (正在加载…), announced politely. */
@Composable
public fun ArtVennLoadingLine(text: String, modifier: Modifier = Modifier) {
    StatusLine(text, modifier)
}

/** The empty status line (for example 没有符合条件的内容), announced politely. */
@Composable
public fun ArtVennEmptyLine(text: String, modifier: Modifier = Modifier) {
    StatusLine(text, modifier)
}

@Composable
private fun StatusLine(text: String, modifier: Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = StatusLineMinHeight),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = ArtVennDesign.colors.getValue("text-primary"),
            style = ArtVennDesign.type("body"),
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** The error line with its retry button (重试), announced assertively as an alert. */
@Composable
public fun ArtVennErrorLine(
    message: String,
    retryLabel: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = StatusLineMinHeight),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        Text(
            text = message,
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("body"),
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        )
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = RetryTarget, minHeight = RetryTarget)
                .clickable(role = Role.Button, onClick = onRetry),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = RetryMinHeight)
                    .background(colors.getValue("background-surface"), shape)
                    .border(1.dp, colors.getValue("border-subtle"), shape)
                    .padding(RetryPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = retryLabel, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
            }
        }
    }
}

/**
 * The interim state of a later-increment destination (r5 ruling 1): title 尚未开放 and text
 * 这部分内容将在后续版本中提供。, laid out like the Web's .yoyi-state (packages/ui/src/styles.css:
 * gap 8, padding 48 / 20, centered, section-title heading, secondary text with line height
 * 1.65) and appearing with yoyi-appear (opacity and a 4 dp rise, slow + standard).
 */
@Composable
public fun ArtVennInterimState(title: String, text: String, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val reducedMotion = ArtVennDesign.reducedMotion
    val appear = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        appear.animateTo(1f, ArtVennMotion.spec(MotionDuration.SLOW, MotionEasing.STANDARD, reducedMotion))
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = appear.value
                translationY = (1f - appear.value) * AppearRise.toPx()
            }
            .padding(
                horizontal = ArtVennDesign.spacing.getValue(6),
                vertical = ArtVennDesign.spacing.getValue(10),
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        Text(
            text = title,
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("section-title"),
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = text,
            color = colors.getValue("text-secondary"),
            style = ArtVennDesign.type("body").copy(lineHeight = 1.65.em),
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = ParagraphMaxWidth),
        )
    }
}

private val AppearRise = 4.dp // yoyi-appear translateY(4px) -> 0
