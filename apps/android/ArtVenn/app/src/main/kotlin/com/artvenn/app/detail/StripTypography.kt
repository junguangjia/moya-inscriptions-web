package com.artvenn.app.detail

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.artvenn.app.reading.VerticalLayout
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.DetailReadingSection
import com.artvenn.reading.VerticalBlock
import com.artvenn.reading.VerticalColumn

// Web catalog-detail-reading-strip.module.css. Pitch is the column width in em, advance the
// vertical cell height. Measurements and ink share the same typeface and scaled text size.
internal enum class StripStyle(
    val token: String = "body",
    val pitch: Float = 1.95f,
    val advance: Float = 1.04f,
    val color: String = "text-primary",
    val size: TextUnit? = null,
    val weight: FontWeight? = null,
    val editorial: Boolean = true,
) {
    TITLE("section-title", 1.5f, 1.1f),
    KIND("metadata", 1.6f, 1.06f, "text-secondary"),
    KIND_STAMP(pitch = 1.15f, advance = 1.14f, color = "seal-red", size = 11.sp, weight = FontWeight.SemiBold),
    ALIASES(pitch = 1.65f, color = "text-secondary", size = 13.sp),
    ALIASES_STAMP(color = "text-tertiary", size = 10.5.sp, editorial = false),
    SUMMARY(pitch = 1.85f, color = "text-secondary", size = 14.5.sp),
    PUBLICATION("metadata", 1.6f, color = "text-tertiary"),
    FACT_HEADING("body-small", 1.45f, 1.2f, weight = FontWeight.SemiBold),
    FACT(pitch = 1.65f, size = 15.sp, weight = FontWeight.Medium),
    TERM(advance = 1.08f, color = "text-tertiary", size = 11.5.sp, editorial = false),
    HEADING(pitch = 1.5f, advance = 1.2f, size = 15.sp, weight = FontWeight.SemiBold),
    PARAGRAPH,
    TRANSCRIPTION(pitch = 1.5f, advance = 1.08f, size = 17.sp),
    AUTHORSHIP(pitch = 1.2f, advance = 1.14f, color = "seal-red", size = 13.sp, weight = FontWeight.SemiBold),
    SOURCE(weight = FontWeight.SemiBold),
    CITATION("body-small", 1.8f, color = "text-secondary"),
    LINK(pitch = 1.3f, color = "seal-red", size = 12.5.sp, editorial = false),
    SCOPE(pitch = 1.3f, advance = 1.06f, color = "seal-red", size = 11.sp, editorial = false),
    ;

    fun type(colors: Map<String, Color>) = ArtVennDesign.type(token, editorial).let {
        it.copy(fontSize = size ?: it.fontSize, color = colors.getValue(color), fontWeight = weight ?: it.fontWeight)
    }
}

internal class StripLabel(val layout: VerticalLayout, val column: VerticalColumn, val top: Dp)

internal class MeasuredBlock(
    val block: StripBlock,
    val layout: VerticalLayout,
    val label: StripLabel?,
    val pitch: Dp,
    val top: Dp,
    val columns: List<VerticalColumn>,
)

internal class StripColumnRef(
    val measured: MeasuredBlock,
    val index: Int,
    val start: Dp,
    val end: Dp,
    val gapAfter: Dp,
) {
    val block get() = measured.block
    val first get() = index == 0 && block.first
    val last get() = index == measured.columns.lastIndex && block.last
    val width get() = start + measured.pitch + end
}

/** All offsets are logical: start is the physical right edge of the RTL row. */
internal class MeasuredStrip(
    blocks: List<StripBlock>,
    height: Dp,
    density: Density,
    resolver: FontFamily.Resolver,
    colors: Map<String, Color>,
) {
    val columns = ArrayList<StripColumnRef>()
    val anchors = linkedMapOf<DetailReadingSection, Int>()
    var width = 0.dp
        private set

    init {
        with(density) {
            val types = StripStyle.entries.associateWith { it.type(colors) }
            // Labels share one baseline, including wrapped values and the work reference grid.
            val divider = 10.dp + types.getValue(StripStyle.PARAGRAPH).fontSize.toDp() * 5.2f
            for (block in blocks) {
                if (block.section !in anchors) anchors[block.section] = columns.size
                val style = block.style
                val type = types.getValue(style)
                val layout = VerticalLayout(block.text, type, density, resolver)
                val label = block.label?.let { text ->
                    val labelStyle = when (style) {
                        StripStyle.KIND -> StripStyle.KIND_STAMP
                        StripStyle.ALIASES -> StripStyle.ALIASES_STAMP
                        else -> StripStyle.TERM
                    }
                    val ink = VerticalLayout(VerticalBlock(text), types.getValue(labelStyle), density, resolver)
                    val column = ink.columns(height.toPx(), labelStyle.advance).first()
                    val top = when (style) {
                        StripStyle.FACT -> divider - 8.dp - column.height.toDp()
                        StripStyle.ALIASES -> 18.dp
                        else -> 0.dp
                    }
                    StripLabel(ink, column, top.coerceAtLeast(0.dp))
                }
                val labelHeight = label?.column?.height?.toDp() ?: 0.dp
                val top = when (style) {
                    StripStyle.KIND -> labelHeight + 10.dp + 8.dp
                    StripStyle.ALIASES -> 18.dp + labelHeight + 6.dp + 8.dp
                    StripStyle.PUBLICATION, StripStyle.HEADING -> 18.dp
                    StripStyle.SUMMARY -> 12.dp
                    StripStyle.FACT_HEADING -> 28.dp
                    StripStyle.FACT -> divider + 10.dp
                    StripStyle.TRANSCRIPTION -> 17.dp
                    StripStyle.SOURCE, StripStyle.CITATION, StripStyle.LINK, StripStyle.SCOPE -> 14.dp
                    else -> 0.dp
                }
                val bottom = when (style) {
                    StripStyle.TRANSCRIPTION -> 17.dp
                    StripStyle.FACT, StripStyle.FACT_HEADING -> 10.dp
                    StripStyle.SCOPE -> 23.dp
                    StripStyle.SOURCE, StripStyle.CITATION, StripStyle.LINK -> 13.dp
                    StripStyle.AUTHORSHIP -> 12.dp
                    else -> 0.dp
                }
                val scaled = type.fontSize.toDp() * style.pitch
                val pitch = when (style) {
                    StripStyle.TRANSCRIPTION -> maxOf(36.dp, scaled)
                    StripStyle.LINK -> maxOf(48.dp, scaled)
                    StripStyle.AUTHORSHIP, StripStyle.SCOPE -> scaled + 6.dp
                    StripStyle.KIND, StripStyle.ALIASES -> maxOf(20.dp, scaled)
                    else -> scaled
                }
                val list = layout.columns((height - top - bottom).toPx(), spacing = style.advance)
                val measured = MeasuredBlock(block, layout, label, pitch, top, list)
                for (index in list.indices) {
                    val leading = index == 0
                    val trailing = index == list.lastIndex
                    val start = when (style) {
                        StripStyle.HEADING -> if (leading) 15.dp else 0.dp
                        StripStyle.SUMMARY -> if (leading) 11.5.dp else 0.dp
                        StripStyle.FACT_HEADING -> 12.dp
                        StripStyle.FACT -> if (leading) (if (block.first) 16.dp else 6.dp) else 0.dp
                        StripStyle.SOURCE -> if (leading) 12.dp else 0.dp
                        else -> 0.dp
                    }
                    val end = when (style) {
                        StripStyle.FACT_HEADING -> 20.dp
                        StripStyle.FACT -> if (trailing) (if (block.last) 16.dp else 6.dp) else 0.dp
                        StripStyle.SOURCE, StripStyle.CITATION, StripStyle.LINK, StripStyle.SCOPE ->
                            if (trailing) (if (block.last) 12.dp else block.gapAfter) else 0.dp
                        else -> 0.dp
                    }
                    // Space between parts of one citation belongs inside its border.
                    val gap = if (trailing && block.last) block.gapAfter else 0.dp
                    val ref = StripColumnRef(measured, index, start, end, gap)
                    width += ref.width + gap
                    columns.add(ref)
                }
            }
        }
    }
}
