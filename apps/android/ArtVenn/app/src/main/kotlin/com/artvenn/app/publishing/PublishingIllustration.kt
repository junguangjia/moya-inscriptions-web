package com.artvenn.app.publishing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.designsystem.ArtVennDesign

internal enum class PublishingPrint(val outline: String, val accent: String) {
    PHOTOS(
        "M23 23Q55 20 96 21Q105 21 105 30L106 88Q106 97 98 97Q60 96 23 99Q14 99 14 90L15 32Q15 24 23 23ZM15 78Q30 64 43 51Q46 48 49 52L66 71L77 61Q79 59 82 62L105 81",
        "M72 43C72 31 90 31 90 43C90 55 72 55 72 43Z",
    ),
    CAMERA(
        "M22 35L38 34Q42 33 46 24Q47 21 51 21L70 20Q74 20 76 24L82 33L99 34Q110 34 110 45L109 85Q109 96 98 96L23 97Q11 97 11 86L10 46Q10 35 22 35ZM81 64C81 93 39 92 39 65C39 37 80 36 81 64Z",
        "M89 47C89 40 100 40 100 47C100 55 89 55 89 47Z",
    ),
    THREAD(
        "M29 21Q60 18 92 20Q106 21 106 37L105 68Q105 83 91 83L58 84L32 101L35 84Q14 85 14 68L15 38Q15 22 29 21Z",
        "M36 53a5 5 0 1 0 10 0a5 5 0 1 0-10 0M55 52a5 5 0 1 0 10 0a5 5 0 1 0-10 0M74 52a5 5 0 1 0 10 0a5 5 0 1 0-10 0",
    ),
    ARTICLE(
        "M15 27Q38 22 60 33Q80 21 105 25L106 92Q81 88 60 99Q41 89 15 94Q13 60 15 27ZM60 33Q59 70 60 98",
        "M79 24L92 22L92 61L85 55L78 62Z",
    ),
    WRITE(
        "M21 82L80 20Q85 15 90 20L100 30Q104 34 100 39L40 98L15 104ZM71 30L90 49",
        "M17 100L21 85L34 97Z",
    ),
    TIMELINE(
        "M19 26L18 98M38 26Q79 24 102 26M38 62L82 61M38 97L97 96",
        "M10 62a9 9 0 1 0 18 0a9 9 0 1 0-18 0",
    ),
    PASTE(
        "M73 23H88Q96 23 96 31L95 95Q95 103 88 103L29 104Q22 104 22 95V30Q22 23 29 23H44M38 56L75 55M38 75L64 74",
        "M40 17L51 16Q53 4 60 5Q69 5 69 16H78V32L40 33Z",
    ),
    DRAFTS(
        "M16 61L28 25Q29 21 34 21L86 20Q91 20 93 25L105 61V90Q105 100 95 100L24 101Q15 101 15 91ZM16 61H42L47 73H73L78 61H105",
        "M39 40L80 39L80 46L39 47Z",
    ),
}

@Composable
internal fun IllustratedChoice(
    print: PublishingPrint,
    title: String,
    modifier: Modifier,
    onClick: () -> Unit,
    label: String = title,
    enabled: Boolean = true,
    compact: Boolean = false,
    caption: String? = null,
    large: Boolean = false,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val width = when {
        !large -> 44.dp
        compact -> 68.dp
        else -> 88.dp
    }
    Column(
        modifier.clip(shape)
            .background(colors.getValue(if (caption != null) "seal-red-muted" else "background-surface"))
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = space.getValue(if (large) 4 else 2), vertical = space.getValue(if (compact || !large) 4 else 8)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(space.getValue(if (compact || !large) 3 else 5), Alignment.CenterVertically),
    ) {
        PublishingIllustration(print, Modifier.widthIn(max = width).fillMaxWidth().aspectRatio(1f), enabled)
        Text(
            title, Modifier.clearAndSetSemantics { },
            color = colors.getValue(if (enabled) "text-primary" else "text-disabled"),
            style = ArtVennDesign.type(if (large) "card-title" else "button", editorial = true).copy(
                fontWeight = FontWeight.SemiBold, letterSpacing = 0.12.em,
            ),
        )
        if (caption != null) Text(
            caption, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("caption"),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Same 120-unit two-colour prints as the phone Web chooser. */
@Composable
internal fun PublishingIllustration(print: PublishingPrint, modifier: Modifier, enabled: Boolean = true) {
    val colors = ArtVennDesign.colors
    val ink = colors.getValue(if (enabled) "text-primary" else "text-disabled")
    val accent = colors.getValue(if (enabled) "seal-red" else "text-disabled")
    val outline = remember(print) { PathParser().parsePathString(print.outline).toPath() }
    val detail = remember(print) { PathParser().parsePathString(print.accent).toPath() }
    val stroke = remember { Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round) }
    Canvas(modifier) {
        scale(size.width / 120f, pivot = Offset.Zero) {
            drawPath(outline, ink, style = stroke)
            drawPath(detail, accent)
        }
    }
}
