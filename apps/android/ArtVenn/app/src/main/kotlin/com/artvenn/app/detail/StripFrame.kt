package com.artvenn.app.detail

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp

/** A frame spans all columns in a group. Only the first and last columns draw outside edges. */
internal fun DrawScope.stripFrame(ref: StripColumnRef, colors: Map<String, Color>) {
    val style = ref.block.style
    val line = 1.dp.toPx()
    val w = size.width
    val h = size.height
    val center = w - ref.start.toPx() - ref.measured.pitch.toPx() / 2f
    val rule = colors.getValue("border-default")
    val subtle = colors.getValue("border-subtle")
    val surface = colors.getValue("background-surface")

    fun horizontal(y: Float, color: Color, thickness: Float = line) {
        drawLine(color, Offset(0f, y), Offset(w, y), thickness)
    }
    fun vertical(x: Float, color: Color, thickness: Float = line) {
        drawLine(color, Offset(x, 0f), Offset(x, h), thickness)
    }
    fun frameEdges(color: Color) {
        if (ref.first) vertical(w - line / 2f, color)
        if (ref.last) vertical(line / 2f, color)
    }
    fun marker(top: Float) {
        val width = 2.5.dp.toPx()
        drawRoundRect(colors.getValue("seal-red"), Offset(center - width / 2f, top),
            Size(width, 11.dp.toPx()), CornerRadius(width / 2f))
    }
    when (style) {
        StripStyle.SUMMARY -> if (ref.first) vertical(w - 0.75.dp.toPx(), subtle, 1.5.dp.toPx())
        StripStyle.HEADING -> if (ref.first) {
            vertical(w - line / 2f, rule)
            marker(0f)
        }
        StripStyle.FACT_HEADING, StripStyle.FACT -> {
            drawRect(surface)
            val weight = 1.5.dp.toPx()
            horizontal(weight / 2f, rule, weight)
            horizontal(h - weight / 2f, rule, weight)
            frameEdges(subtle)
            if (style == StripStyle.FACT_HEADING) {
                marker(10.dp.toPx())
                vertical(10.dp.toPx(), subtle)
            } else {
                // Reserve the same header band for each continuation of a long value.
                horizontal((ref.measured.top - 10.dp).toPx(), subtle)
                if (!ref.last && ref.index == ref.measured.columns.lastIndex) {
                    val margin = 10.dp.toPx()
                    val dash = 3.dp.toPx()
                    drawLine(subtle, Offset(line / 2f, margin), Offset(line / 2f, h - margin), line,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)))
                }
            }
        }
        StripStyle.TRANSCRIPTION -> {
            drawRect(surface)
            val strong = colors.getValue("border-strong")
            for (y in listOf(0.5.dp.toPx(), 2.5.dp.toPx())) {
                horizontal(y, strong)
                horizontal(h - y, strong)
            }
            if (!ref.last) vertical(line / 2f, rule.copy(alpha = rule.alpha * 0.52f))
            frameEdges(rule)
        }
        StripStyle.SOURCE, StripStyle.CITATION, StripStyle.LINK, StripStyle.SCOPE -> {
            drawRect(surface)
            horizontal(line, rule, line * 2)
            horizontal(h - line / 2f, subtle)
            frameEdges(subtle)
        }
        else -> Unit
    }
}
