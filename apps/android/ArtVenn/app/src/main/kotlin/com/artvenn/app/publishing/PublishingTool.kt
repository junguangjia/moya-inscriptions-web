package com.artvenn.app.publishing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.artvenn.designsystem.ArtVennDesign

/** Same slightly curved ink strokes as the two entry illustrations. */
internal enum class PublishingGlyph(val line: String) {
    BACK("M20 12Q12 11.7 4 12M11 5L4 12L11 19"),
    NEXT("M4 12Q12 12.3 20 12M13 5L20 12L13 19"),
    ROTATE("M8 7H3V2M3 7C8 -2 23 3 20 14M5 13H14V21H5Z"),
    CROP("M6 2L5.8 16Q6 18 8 18H22M2 6H16Q18 6 18 8L18.2 22"),
    UNDO("M9 4L3 10L9 16M3 10Q9 9.7 14 10C21 10 22 19 16 20"),
    COVER("M5 3Q12 2.7 19 3L19.2 21L12 16L5 21Z"),
    FEED("M4 4H20M4 20H20M4 8H20V16H4Z"),
    RETRY("M20 4V10H14M20 10C18 1 4 1 3.5 12C3 22 17 24 20 15"),
    TRASH("M3 6Q11 5.6 21 6M9 6V3H15V6M5 6L6 19Q6 21 8 21H16Q18 21 18 19L19 6M10 10V17M14 10V17"),
    FIRST("M20 5V19M12 6L18 12L12 18M4 6L10 12L4 18"),
    LEFT("M15 5L8 12L15 19"),
    RIGHT("M9 5L16 12L9 19"),
    STACK("M7 3H21V17H7ZM3 7V21H17"),
    PLUS("M3.5 12Q12 11.6 20.5 12M12 4L11.8 20"),
    UPLOAD("M12 16V3M6 9L12 3L18 9M3 15V19Q3 21 5 21H19Q21 21 21 19V15"),
    CHECK("M4 12L10 18Q14 13 21 6"),
    PHOTO("M5 4Q12 3.6 19 4Q21 4 21 6V18Q21 20 19 20H5Q3 20 3 18V6Q3 4 5 4ZM3 16L9 10L15 16L18 13L21 16M15 8a1 1 0 1 0 2 0a1 1 0 1 0-2 0"),
    CAMERA("M4 7H8L10 4H14L16 7H20Q22 7 22 9V18Q22 20 20 20H4Q2 20 2 18V9Q2 7 4 7ZM8 13a4 4 0 1 0 8 0a4 4 0 1 0-8 0"),
    PASTE("M8 5H4V21H20V5H16M8 3H16V7H8ZM8 12H16M8 16H13"),
    BOOK("M3 5Q8 4 12 7Q16 4 21 5V19Q16 18 12 21Q8 18 3 19ZM12 7V21"),
    SAVE("M3 5Q3 3 5 3H16L21 8V19Q21 21 19 21H5Q3 21 3 19ZM8 3V9H15V3M7 21V14H17V21"),
    PREVIEW("M2 12Q12 -3 22 12Q12 27 2 12ZM9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0"),
    SEND("M2 10L21 3L15 22L10 14ZM10 14L21 3"),
    EDIT("M3 21L4 16L16 4Q18 2 20 4Q22 6 20 8L8 20ZM14 6L18 10"),
    PAUSE("M8 5L7.8 19M16 5L16.2 19"),
    DRAFTS("M3 13L6 4H18L21 13V20H3ZM3 13H9V16H15V13H21M9 8H15"),
    LOCK("M6 10H18Q20 10 20 12V20H4V12Q4 10 6 10ZM7 10V8C7 1 17 1 17 8V10M12 14V16"),
    GLOBE("M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M3 12H21M12 3C6 7 6 17 12 21C18 17 18 7 12 3"),
    TIMELINE("M5 3V9M5 15V21M3 12a2 2 0 1 0 4 0a2 2 0 1 0-4 0M11 5H21M11 12H19M11 19H21"),
    QUOTE("M10 5Q4 7 4 14V18H10V12H5M20 5Q14 7 14 14V18H20V12H15"),
    AT("M16 8L15 14C15 19 23 15 21 9C19 1 6 1 3 10C1 18 10 24 17 20M15 10C12 4 5 13 10 16Q14 17 15 12"),
    LINK("M10 8L14 4C19 0 24 6 20 11L17 14M14 16L10 20C5 24 0 18 4 13L7 10M8 16L16 8"),
    BOLD("M7 4H13C20 4 19 12 13 12H7H14C21 12 21 20 13 20H7Z"),
    ITALIC("M11 4H19M5 20H13M9 20L15 4"),
    UNDERLINE("M6 4V11C6 19 18 19 18 11V4M5 21H19"),
    HEADING("M5 4V20M19 4V20M5 12H19"),
    LIST("M3 6H4M3 12H4M3 18H4M9 6H21M9 12H21M9 18H21"),
    NUMBERED("M3 4L5 3V9M3 15C4 12 8 14 6 17L3 21H7M10 6H21M10 17H21"),
    DIVIDER("M3 12H21M10 6H14M10 18H14"),
    CLOSE("M5 5L19 19M19 5L5 19"),
    UP("M5 15L12 8L19 15"),
    DOWN("M5 9L12 16L19 9"),
    ALIGN("M3 5H21M6 10H18M3 15H21M7 20H17"),
    SPACING("M6 3V21M3 6L6 3L9 6M3 18L6 21L9 18M13 5H21M13 12H21M13 19H21"),
}

@Composable
internal fun PublishingGlyphView(icon: PublishingGlyph, modifier: Modifier, tint: Color) {
    val path = remember(icon) { PathParser().parsePathString(icon.line).toPath() }
    Canvas(modifier) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(path, tint, style = Stroke(if (icon == PublishingGlyph.BOLD) 2.6f else 1.75f,
                cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun PublishingTool(
    icon: PublishingGlyph, label: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, selected: Boolean = false,
    inverse: Boolean = false, primary: Boolean = false, danger: Boolean = false,
) {
    val colors = ArtVennDesign.colors
    val ink = when {
        primary && enabled -> colors.getValue("paper-light")
        danger || selected && !inverse -> colors.getValue("seal-red")
        inverse -> colors.getValue("paper-light")
        else -> colors.getValue("text-primary")
    }
    val fill = when {
        primary && enabled -> colors.getValue("seal-red")
        selected && inverse -> colors.getValue("paper-light").copy(alpha = .22f)
        selected -> colors.getValue("seal-red-muted")
        primary -> ink.copy(alpha = .09f)
        else -> Color.Transparent
    }
    Box(
        modifier.size(48.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; if (selected) this.selected = true },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(if (primary) 42.dp else 38.dp).background(fill, CircleShape),
            contentAlignment = Alignment.Center) {
            PublishingGlyphView(icon, Modifier.size(23.dp), if (enabled) ink else ink.copy(alpha = .35f))
        }
    }
}
