package com.artvenn.app.reading

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.isSpecified
import com.artvenn.reading.VerticalBlock
import com.artvenn.reading.VerticalColumn

/**
 * Measure and draw with the same native font, weight and pixel size. Only visible columns paint.
 * A single column canvas avoids a composable per character and inline placeholders whose minimum
 * line height can push the final run out of the strip.
 */
internal class VerticalLayout(
    val block: VerticalBlock,
    typeStyle: TextStyle,
    density: Density,
    resolver: FontFamily.Resolver,
    spans: List<AnnotatedString.Range<SpanStyle>> = emptyList(),
) {
    private val em = with(density) { typeStyle.fontSize.toPx() }

    private class Ink(val horizontal: Paint) {
        val upright = Paint(horizontal).apply { fontFeatureSettings = "'vert' 1, 'vrt2' 1" }
    }

    private val base: Ink
    private val styled: List<Pair<AnnotatedString.Range<SpanStyle>, Ink>>

    init {
        fun ink(span: SpanStyle): Ink {
            val weight = span.fontWeight ?: typeStyle.fontWeight ?: FontWeight.Normal
            val face = resolver.resolve(typeStyle.fontFamily, weight).value as Typeface
            return Ink(Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = face
                textSize = if (span.fontSize.isSpecified) with(density) { span.fontSize.toPx() } else em
                color = span.color.takeOrElse { typeStyle.color }.toArgb()
                textAlign = Paint.Align.CENTER
            })
        }
        base = ink(SpanStyle())
        styled = spans.map { it to ink(it.item) }
    }

    private fun ink(offset: Int): Ink =
        styled.firstOrNull { (range, _) -> offset >= range.start && offset < range.end }?.second ?: base

    fun columns(
        heightPx: Float,
        spacing: Float = 1f,
        maxColumns: Int = Int.MAX_VALUE,
        keepTogether: Map<Int, Int> = emptyMap(),
    ): List<VerticalColumn> {
        val breaks = styled.flatMap { (range, _) -> listOf(range.start, range.end) }.toSet()
        return block.columns(heightPx, em * spacing, breaks, maxColumns, keepTogether) { start, end ->
            val paint = ink(start).horizontal
            // Breathing room for the first/last glyph's side bearings at the two ends of a word.
            paint.measureText(block.text, start, end) + paint.textSize * 0.12f
        }
    }

    fun draw(canvas: android.graphics.Canvas, column: VerticalColumn, width: Float) {
        var top = 0f
        for (cell in column.cells) {
            val ink = ink(cell.start)
            val combined = block.isCombined(cell.start)
            val paint = if (cell.sideways || combined) ink.horizontal else ink.upright
            val x = width / 2f
            val y = top + cell.advance / 2f
            // Most CJK cells can be painted directly. Isolate the canvas matrix only for
            // a rotated word or a digit group wider than its column.
            val digits = if (combined) paint.measureText(block.text, cell.start, cell.end) else 0f
            val transform = cell.sideways || digits > width
            val saved = if (transform) canvas.save() else 0
            if (cell.sideways) canvas.rotate(90f, x, y)
            else if (digits > width) canvas.scale(width / digits, 1f, x, y)
            canvas.drawText(block.text, cell.start, cell.end, x, y - (paint.ascent() + paint.descent()) / 2f, paint)
            if (transform) canvas.restoreToCount(saved)
            top += cell.advance
        }
    }
}

@Composable
internal fun VerticalInkColumn(layout: VerticalLayout, column: VerticalColumn, modifier: Modifier) {
    val height = with(LocalDensity.current) { column.height.toDp() }
    Canvas(modifier.height(height)) {
        layout.draw(drawContext.canvas.nativeCanvas, column, size.width)
    }
}
