package com.artvenn.app.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ThemePreference
import kotlin.math.min

// 外观 (M08, M09): apps/web/features/authors/profile-settings.tsx (display page),
// apps/web/features/settings/feed-layout-preview.tsx (phone geometry) and
// apps/web/features/settings/settings-view.module.css (1 px = 1 dp). Choices: grids with an 8 px
// gap (three theme columns, two layout columns); a choice has 8 px padding and gap, a 1 px
// border-subtle border, radius lg, the surface background; checked, its border and text turn
// seal-red. The checkmark: 18 px circle 4 px from the top right, a 1 px border-default ring on the
// surface, or seal-red holding the 12 px check in the surface color. A theme preview: 88 px high,
// radius md, 1 px border-subtle, paper colours that do not follow the app theme; the window
// inset 8 px (radius sm, 1 px border, padding 4 px, opacity 0.5) holds a 12 px bar row and the
// tiles (two columns, gap 2 px, radius sm, opacity 0.2, the first spanning both rows); the icon
// is 18 px, 16 px from the top and 8 px from the right. A layout choice: min-height 56 px and
// 20 px right padding. The layout figure: 12 px above, 156 px high, the 240 x 156 drawing at most
// 280 px wide and centred. The help line: margin 12 px 0 20 px, 14 px text-secondary.
private val CheckmarkSize = 18.dp
private val CheckIcon = 12.dp
private val PreviewHeight = 88.dp
private val PreviewIcon = 18.dp
private val WindowBarRow = 12.dp
private val WindowBarHeight = 3.dp
private const val WINDOW_BAR_SHARE = 0.35f
private const val WINDOW_ALPHA = 0.5f
private const val TILE_ALPHA = 0.2f
private val LayoutChoiceMinHeight = 56.dp
private val LayoutFigureHeight = 156.dp
private val LayoutFigureMaxWidth = 280.dp
private const val LAYOUT_VIEW_WIDTH = 240f
private const val LAYOUT_VIEW_HEIGHT = 156f

/** 主题, 首页布局 with its figure, and the help line; every choice applies at once. */
@Composable
internal fun DisplaySettings(preferences: DevicePreferences, intents: SettingsIntents) {
    val gap = ArtVennDesign.spacing.getValue(3)
    SettingsGroup(stringResource(R.string.settings_theme), heading = false) {
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for (theme in ThemePreference.settingsOrder) {
                Choice(
                    selected = preferences.theme == theme,
                    onClick = { intents.setTheme(theme) },
                    modifier = Modifier.weight(1f),
                ) { color ->
                    ThemePreview(theme)
                    ChoiceLabel(stringResource(theme.label), color)
                }
            }
        }
    }
    val layout = preferences.effectiveFeedLayout
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.settings_feed_layout),
            style = groupHeadingStyle(),
            modifier = Modifier.padding(bottom = ArtVennDesign.spacing.getValue(3)),
        )
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for (value in FeedLayout.entries) {
                Choice(
                    selected = layout == value,
                    onClick = { intents.setFeedLayout(value) },
                    modifier = Modifier.weight(1f).heightIn(min = LayoutChoiceMinHeight).testTag(feedLayoutTag(value)),
                    endPadding = ArtVennDesign.spacing.getValue(6),
                    centered = true,
                ) { color -> ChoiceLabel(stringResource(value.label), color) }
            }
        }
        LayoutFigure(layout)
    }
    Text(
        text = stringResource(R.string.settings_display_help),
        color = ArtVennDesign.colors.getValue("text-secondary"),
        style = ArtVennDesign.type("body-small").copy(lineHeight = 1.6.em),
        modifier = Modifier.padding(top = ArtVennDesign.spacing.getValue(4), bottom = ArtVennDesign.spacing.getValue(6)),
    )
}

/** A `role=radio` choice; [content] receives the text color (seal-red when checked). */
@Composable
private fun Choice(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    endPadding: Dp = ArtVennDesign.spacing.getValue(3),
    centered: Boolean = false,
    content: @Composable (Color) -> Unit,
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val accent = colors.getValue("seal-red")
    val color = if (selected) accent else colors.getValue("text-primary")
    val inner = ArtVennDesign.spacing.getValue(3)
    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.getValue("background-surface"), shape)
            .border(1.dp, if (selected) accent else colors.getValue("border-subtle"), shape)
            .settingsNoSwipe()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .then(if (centered) Modifier.matchParentSize() else Modifier.fillMaxWidth())
                .padding(start = inner, top = inner, bottom = inner, end = endPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (centered) {
                Arrangement.spacedBy(inner, Alignment.CenterVertically)
            } else {
                Arrangement.spacedBy(inner)
            },
        ) {
            content(color)
        }
        Checkmark(selected)
    }
}

@Composable
private fun ChoiceLabel(text: String, color: Color) {
    Text(text = text, color = color, style = ArtVennDesign.type("body"), textAlign = TextAlign.Center)
}

@Composable
private fun BoxScope.Checkmark(selected: Boolean) {
    val colors = ArtVennDesign.colors
    val surface = colors.getValue("background-surface")
    val inset = ArtVennDesign.spacing.getValue(2)
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(top = inset, end = inset)
            .size(CheckmarkSize)
            .clip(CircleShape)
            .background(if (selected) colors.getValue("seal-red") else surface, CircleShape)
            .then(if (selected) Modifier else Modifier.border(1.dp, colors.getValue("border-default"), CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(ArtVennSettingsIcons.Check, contentDescription = null, tint = surface, modifier = Modifier.size(CheckIcon))
    }
}

/** The paper, outline and translucent blocks of a theme, with its icon. */
@Composable
private fun ThemePreview(theme: ThemePreference) {
    val colors = ArtVennDesign.colors
    val light = colors.getValue("paper-light")
    val dark = colors.getValue("paper-dark")
    val ink = colors.getValue("ink-black")
    val (foreground, paper) = when (theme) {
        ThemePreference.LIGHT -> ink to SolidColor(light)
        ThemePreference.DARK -> light to SolidColor(dark)
        ThemePreference.SYSTEM -> ink to Brush.horizontalGradient(0f to light, 0.5f to light, 0.5f to dark, 1f to dark)
    }
    val icon: ImageVector = when (theme) {
        ThemePreference.SYSTEM -> ArtVennSettingsIcons.Monitor
        ThemePreference.LIGHT -> ArtVennSettingsIcons.Sun
        ThemePreference.DARK -> ArtVennSettingsIcons.Moon
    }
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    val small = ArtVennDesign.radii.getValue("sm")
    val inset = ArtVennDesign.spacing.getValue(3)
    val padding = ArtVennDesign.spacing.getValue(2)
    val tileGap = ArtVennDesign.spacing.getValue(1)
    Box(
        Modifier
            .fillMaxWidth()
            .height(PreviewHeight)
            .clip(shape)
            .background(paper, shape)
            .border(1.dp, colors.getValue("border-subtle"), shape),
    ) {
        Canvas(Modifier.fillMaxSize().padding(inset)) {
            drawPreviewWindow(foreground, small.toPx(), padding.toPx(), tileGap.toPx())
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (theme == ThemePreference.SYSTEM) light else foreground,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = ArtVennDesign.spacing.getValue(5), end = inset)
                .size(PreviewIcon),
        )
    }
}

/** `.previewWindow`: the bordered window at half opacity with its bar and three tiles. */
private fun DrawScope.drawPreviewWindow(color: Color, radius: Float, padding: Float, gap: Float) {
    val window = color.copy(alpha = color.alpha * WINDOW_ALPHA)
    val stroke = 1.dp.toPx()
    drawRoundRect(
        color = window,
        topLeft = Offset(stroke / 2f, stroke / 2f),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius(radius),
        style = Stroke(stroke),
    )
    val left = stroke + padding
    val top = stroke + padding
    val width = size.width - 2f * left
    val height = size.height - 2f * top
    val barRow = WindowBarRow.toPx()
    val barHeight = WindowBarHeight.toPx()
    drawRect(window, Offset(left, top + (barRow - barHeight) / 2f), Size(width * WINDOW_BAR_SHARE, barHeight))
    val tiles = color.copy(alpha = color.alpha * WINDOW_ALPHA * TILE_ALPHA)
    val tilesTop = top + barRow + padding
    val tilesHeight = (height - barRow - padding).coerceAtLeast(0f)
    val column = (width - gap) / 2f
    val half = (tilesHeight - gap) / 2f
    val corner = CornerRadius(radius)
    drawRoundRect(tiles, Offset(left, tilesTop), Size(column, tilesHeight), corner)
    drawRoundRect(tiles, Offset(left + column + gap, tilesTop), Size(column, half), corner)
    drawRoundRect(tiles, Offset(left + column + gap, tilesTop + half + gap), Size(column, half), corner)
}

/** The figure of the chosen layout (`FeedLayoutPreview`, phone geometry). */
@Composable
private fun LayoutFigure(layout: FeedLayout) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    val label = stringResource(R.string.settings_layout_preview, stringResource(layout.label))
    val ink = colors.getValue("ink-black")
    Box(
        modifier = Modifier
            .padding(top = ArtVennDesign.spacing.getValue(4))
            .fillMaxWidth()
            .height(LayoutFigureHeight)
            .clip(shape)
            .background(colors.getValue("paper-light"), shape)
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .semantics {
                contentDescription = label
                role = Role.Image
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.widthIn(max = LayoutFigureMaxWidth).fillMaxSize()) {
            val unit = min(size.width / LAYOUT_VIEW_WIDTH, size.height / LAYOUT_VIEW_HEIGHT)
            translate((size.width - LAYOUT_VIEW_WIDTH * unit) / 2f, (size.height - LAYOUT_VIEW_HEIGHT * unit) / 2f) {
                scale(unit, pivot = Offset.Zero) { drawLayoutExample(layout, ink) }
            }
        }
    }
}

/** feed-layout-preview.tsx in its 240 x 156 view box. */
private fun DrawScope.drawLayoutExample(layout: FeedLayout, ink: Color) {
    fun tone(opacity: Float) = ink.copy(alpha = ink.alpha * opacity)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float, opacity: Float) =
        drawLine(tone(opacity), Offset(x1, y1), Offset(x2, y2), width)
    fun block(x: Float, y: Float, width: Float, height: Float, opacity: Float) =
        drawRoundRect(tone(opacity), Offset(x, y), Size(width, height), CornerRadius(3f))

    drawRoundRect(tone(0.5f), Offset(12.5f, 12.5f), Size(215f, 131f), CornerRadius(5f), style = Stroke(1f))
    line(24f, 25f, 54f, 25f, 3f, 0.5f)
    val clip = Path().apply { addRoundRect(RoundRect(Rect(12f, 12f, 228f, 144f), CornerRadius(5f))) }
    clipPath(clip) {
        when (layout) {
            FeedLayout.SINGLE -> {
                block(24f, 35f, 192f, 58f, 0.2f)
                line(24f, 101f, 92f, 101f, 3f, 0.4f)
                line(24f, 109f, 198f, 109f, 2f, 0.2f)
                line(24f, 115f, 174f, 115f, 2f, 0.2f)
                line(24f, 121f, 186f, 121f, 2f, 0.2f)
                for (x in listOf(26f, 37f, 48f)) drawCircle(tone(0.4f), 2.5f, Offset(x, 131f))
                val chevron = Path().apply {
                    moveTo(208f, 129f)
                    relativeLineTo(3f, 3f)
                    relativeLineTo(3f, -3f)
                }
                drawPath(chevron, tone(0.4f), style = Stroke(1.5f))
                block(24f, 140f, 192f, 58f, 0.2f)
            }
            FeedLayout.DOUBLE -> {
                block(24f, 35f, 91f, 45f, 0.2f)
                block(125f, 35f, 91f, 61f, 0.2f)
                block(24f, 95f, 91f, 61f, 0.2f)
                block(125f, 111f, 91f, 45f, 0.2f)
                line(24f, 86f, 66f, 86f, 3f, 0.4f)
                line(125f, 102f, 167f, 102f, 3f, 0.4f)
            }
        }
    }
}
