package com.artvenn.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

// The feedback region of apps/web/features/authors/author-styles.css (.phase4-feedback, 1 px =
// 1 dp): max-width min(90vw, 600 px), background-elevated, radius 12 px, the subtle shadow, padding
// 8 px 16 px, 14 px text (body-small). Its action button (撤销取消收藏) keeps a 48 dp target here.
private val ToastRadius = 12.dp
private val ToastMaxWidth = 600.dp
private const val TOAST_MAX_SHARE = 0.9f
private val ToastPaddingInline = 16.dp
private val ToastPaddingBlock = 8.dp
private val ActionTarget = 48.dp

private val ToastGeometry = GlassGeometry { size, density ->
    val radius = with(density) { ToastRadius.toPx() }
    RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius))
}

/**
 * A polite status toast ([message]) with an optional inline action ([actionLabel], [onAction]).
 * The caller places it (the Web fixes it 88 px above the viewport bottom, centred) and decides
 * how long it stays.
 */
@Composable
public fun ArtVennToast(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = ArtVennDesign.colors
    val primary = colors.getValue("text-primary")
    val style = ArtVennDesign.type("body-small")
    Row(
        modifier = modifier
            .layout { measurable, constraints ->
                val limit = minOf(ToastMaxWidth.roundToPx(), (constraints.maxWidth * TOAST_MAX_SHARE).toInt())
                val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = limit.coerceAtLeast(0)))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .cssShadow(ArtVennDesign.shadows["shadow-subtle"], ToastGeometry)
            .clip(RoundedCornerShape(ToastRadius))
            .background(colors.getValue("background-elevated"))
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = ToastPaddingInline, vertical = ToastPaddingBlock),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        Text(text = message, color = primary, style = style, modifier = Modifier.weight(1f, fill = false))
        if (actionLabel != null && onAction != null) {
            Box(
                modifier = Modifier
                    .heightIn(min = ActionTarget)
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = ArtVennDesign.spacing.getValue(2)),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = actionLabel, color = primary, style = style.copy(textDecoration = TextDecoration.Underline))
            }
        }
    }
}
