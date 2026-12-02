package com.artvenn.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * GLASS: the header search trigger (apps/web/features/search/search.module.css .trigger with
 * yoyi-functional-glass). TINTED: the 用户 header buttons (apps/web/features/user/
 * user-presentation.module.css: page color at 72 %, no border).
 */
public enum class HeaderIconButtonStyle { GLASS, TINTED }

// 44 px visual (search.module.css, styles.css .yoyi-icon-button), 24 px icon; the touch
// target grows to 48 dp.
private val HeaderButtonVisual = 44.dp
private val HeaderButtonTarget = 48.dp
private val HeaderButtonIcon = 24.dp
private const val TINTED_PAGE_ALPHA = 0.72f // color-mix(page 72%, transparent)

/**
 * A header icon button: 44 dp visual, 48 dp target, the accessible name from
 * [contentDescription] (打开搜索 for search, 设置 for settings, from resources).
 *
 * The glass button sits on the opaque header, so its backdrop is the flat page: it paints
 * the regular glass tint without sampling a blur (the result is the same, and A1 keeps real
 * blur to the bottom bar). Fallback and high-contrast modes paint their opaque tokens.
 */
@Composable
public fun ArtVennHeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: HeaderIconButtonStyle = HeaderIconButtonStyle.GLASS,
    glassMode: GlassMode = rememberGlassMode(),
) {
    val colors = ArtVennDesign.colors
    Box(
        modifier = modifier
            .size(HeaderButtonTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        val face = when (style) {
            HeaderIconButtonStyle.GLASS -> {
                val base = glassLook(glassMode, border = colors.getValue("border-subtle"))
                val look = GlassLook(base.background, base.border, base.highlight, base.shadow, blur = false)
                Modifier
                    .cssShadow(look.shadow, FullPill)
                    .glassBody(look, FullPill, backdrop = null, blurRadius = 0.dp)
            }
            HeaderIconButtonStyle.TINTED -> Modifier.background(
                colors.getValue("background-page").copy(alpha = TINTED_PAGE_ALPHA),
                CircleShape,
            )
        }
        Box(Modifier.size(HeaderButtonVisual).then(face), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.getValue("text-primary"),
                modifier = Modifier.size(HeaderButtonIcon),
            )
        }
    }
}
