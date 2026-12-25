package com.artvenn.app.authors

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign

// The horizontal studio plaque (斋号): apps/web/features/authors/user-identity.tsx `StudioName`
// with user-identity.module.css `.studio` (font size caption × 0.8). The SVG is drawn on a
// canvas in the plaque's own units, one unit being the plaque's font size: width
// (characters + 1.25) units, height 1.5 units, a pill of wood gradient with a faint grain, and the
// name in the editorial face at the label weight in wood ink. The engraved filter is approximated
// by a recess-highlight copy under the ink offset down and right.

/** `.studio` font size: caption × 0.8. */
private const val PLAQUE_SCALE = 0.8f

/** `.prominent` (the profile header's plaque): caption × 0.9. */
private const val PROMINENT_SCALE = 0.9f

/**
 * The studio name as a wooden plaque, an image named `斋号：{value}`; nothing for an empty
 * value. It is decoration only: it never stands in for the name. [prominent] is the profile
 * header's larger plaque.
 */
@Composable
internal fun StudioPlaque(value: String?, modifier: Modifier = Modifier, prominent: Boolean = false) {
    if (value.isNullOrEmpty()) return
    val scale = if (prominent) PROMINENT_SCALE else PLAQUE_SCALE
    val colors = ArtVennDesign.colors
    val caption = ArtVennDesign.type("caption")
    val label = ArtVennDesign.type("label")
    val density = LocalDensity.current
    val unitDp = with(density) { (caption.fontSize * scale).toDp() }
    val characters = remember(value) { value.codePointCount(0, value.length) }
    val widthUnits = characters + 1.25f
    val heightUnits = 1.5f
    val measurer = rememberTextMeasurer()
    val style = TextStyle(
        color = colors.getValue("studio-wood-ink"),
        fontSize = caption.fontSize * scale,
        fontFamily = ArtVennDesign.type("body", editorial = true).fontFamily,
        fontWeight = label.fontWeight,
        textAlign = TextAlign.Center,
    )
    val name = stringResource(R.string.studio_name_label, value)
    val light = colors.getValue("studio-wood-light")
    val base = colors.getValue("studio-wood-base")
    val grain = colors.getValue("studio-wood-grain")
    val highlight = colors.getValue("brand-recess-highlight")
    Canvas(
        modifier
            .size(unitDp * widthUnits, unitDp * heightUnits)
            .clearAndSetSemantics {
                contentDescription = name
                role = Role.Image
            },
    ) {
        val unit = size.height / heightUnits
        val pill = Path().apply {
            addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.height / 2f)))
        }
        clipPath(pill) {
            // linearGradient x1 0 y1 0 x2 0.2 y2 1 (bounding box): light, base, light.
            drawRect(
                Brush.linearGradient(
                    0f to light,
                    0.5f to base,
                    1f to light,
                    start = Offset.Zero,
                    end = Offset(size.width * 0.2f, size.height),
                ),
            )
            // The grain: two waves per 80 SVG units (16 per unit), stroke 0.6, opacity 0.1.
            val svg = unit / 16f
            val wave = Path()
            var x = -10f
            while (x * svg < size.width) {
                wave.moveTo(x * svg, 7f * svg)
                wave.quadraticTo((x + 30f) * svg, 2f * svg, (x + 60f) * svg, 7f * svg)
                wave.moveTo(x * svg, 19f * svg)
                wave.quadraticTo((x + 35f) * svg, 13f * svg, (x + 65f) * svg, 19f * svg)
                x += 80f
            }
            drawPath(wave, grain, alpha = 0.1f, style = Stroke(width = 0.6f * svg))
            val measured = measurer.measure(value, style, constraints = Constraints.fixedWidth(size.width.toInt().coerceAtLeast(1)))
            val top = (size.height - measured.size.height) / 2f
            translate(0.35f * svg, top + 0.5f * svg) {
                drawText(measured, color = highlight, alpha = 0.45f)
            }
            translate(0f, top) { drawText(measured) }
        }
    }
}
