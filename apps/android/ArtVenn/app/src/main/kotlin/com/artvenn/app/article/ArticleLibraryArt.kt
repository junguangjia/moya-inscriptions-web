package com.artvenn.app.article

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import com.artvenn.designsystem.ArtVennDesign

// One pen drawing at the entry, the new-article action and the empty state.
// It never stands in for the contents of a draft.
private fun outline(data: String) = PathParser().parsePathString(data).toPath()
private fun pen(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

private object DraftStrokes {
    val sun = outline("M128 14C128 8 133 4 139 5C145 5 148 9 148 14C149 19 145 24 139 24C132 25 127 20 128 14Z")
    val far = outline("M6 61Q18 60 29 52L34 53L48 42L53 43L63 34L72 41L77 40L88 49M73 46Q83 39 86 39L92 33L98 34L106 29L110 30L121 19L126 21L132 28L137 27Q145 36 157 40L162 39L176 47L195 51")
    val farHatch = outline("M36 56L46 50L49 46M52 48L57 43M59 45L64 36L65 39M67 39L70 44M80 47L91 40M97 40L107 31L106 35M110 35L118 26L116 31M122 23L125 27L125 25L131 33M134 31L141 38M143 37L146 39M156 44L166 48")
    val near = outline("M2 70Q19 68 33 61L38 62L42 59L48 60L62 52L65 53L72 47L78 48L80 45L85 47L92 44L98 46L102 44Q117 52 125 53L132 56M28 71L42 69L48 70L70 68M101 65L130 63L145 60L153 56L158 57L169 51L173 52L181 46L189 47L192 45L204 47")
    val ridge = outline("M20 66L32 63L27 66M34 65L44 61M44 64L53 60M56 60L62 55M64 57L73 50L70 55M77 53L80 48M82 49L85 53M91 48L97 50M102 48L110 52M121 54L125 55M174 55L185 49L182 53L192 49L191 51L201 48")
    val bank = outline("M4 74C31 72 39 74 74 72M59 76L84 76M125 72C146 69 166 71 201 68M135 75L151 74M161 73L180 72M49 82Q75 80 96 82M72 87L91 86M113 87L143 86M60 91L74 91M98 94L119 93")
    val boat = outline("M85 77Q99 81 123 76L116 81Q96 85 89 80ZM103 76L102 55L104 52L104 76Z")
    val sail = outline("M101 56Q99 66 90 76L101 74ZM105 60Q107 68 113 74L105 74M76 84L105 84M110 83L128 82")
    val trees = outline("M155 64L154 42L151 37M154 48L149 43M154 52L160 46M162 61L164 49M163 55L160 53M169 60L169 54M66 68L66 61M71 67L72 58")
    val pine = outline("M144 45Q150 41 155 43L148 44M148 41L152 38L157 40M154 48Q161 44 164 47L158 47M146 50Q149 47 154 49L147 51M158 53L163 50L168 52L161 53M165 57L172 55L174 57M62 62L67 60L68 62M68 60L73 57L76 59M66 65L74 63")
    val birds = outline("M38 26Q44 25 47 29Q48 25 53 23M56 24Q59 23 61 25L65 21M27 35Q30 34 32 36L35 33")
    val loop = outline("M26 5C13 -1 3 7 3 18C2 30 13 35 23 32C32 30 36 18 31 10C27 3 17 2 12 5M6 26Q3 20 5 15")
    val plus = outline("M11 18Q17 17 25 17M18 10Q17 19 18 25")
    val mark = outline("M1 4Q21 1 45 3T78 2Q63 5 43 5L28 4L12 5ZM9 6L51 5L39 6Z")
    val external = outline("M5 19Q10 13 18 6M6 6Q12 5 18 6L17.5 17")
    val offline = outline("M3 3l18 18M2 9q1.4 -1.3 3 -2M9 5.4Q16 4 22 9M5.5 12.5q1.6 -1.3 3.2 -1.8M13.7 10.3q2.5 .3 4.8 2.2M9 16a5 5 0 0 1 6 0M12 19.5h.01")
}

@Composable
internal fun DraftLandscape(modifier: Modifier) {
    val ink = ArtVennDesign.colors.getValue("text-primary")
    val red = ArtVennDesign.colors.getValue("seal-red")
    Canvas(modifier) {
        val factor = minOf(size.width / 206f, size.height / 100f)
        translate((size.width - factor * 206f) / 2f, (size.height - factor * 100f) / 2f) {
            scale(factor, Offset.Zero) {
                drawPath(DraftStrokes.sun, red, alpha = 0.9f)
                drawPath(DraftStrokes.far, ink, alpha = 0.52f, style = pen(1.15f))
                drawPath(DraftStrokes.farHatch, ink, alpha = 0.37f, style = pen(0.9f))
                drawPath(DraftStrokes.near, ink, alpha = 0.83f, style = pen(1.35f))
                drawPath(DraftStrokes.ridge, ink, alpha = 0.57f, style = pen(1.05f))
                drawPath(DraftStrokes.bank, ink, alpha = 0.54f, style = pen(0.95f))
                drawPath(DraftStrokes.boat, ink, alpha = 0.9f)
                drawPath(DraftStrokes.sail, ink, alpha = 0.85f, style = pen(1.25f))
                drawPath(DraftStrokes.trees, ink, alpha = 0.92f, style = pen(1.5f))
                drawPath(DraftStrokes.pine, ink, alpha = 0.78f, style = pen(1.8f))
                drawPath(DraftStrokes.birds, ink, alpha = 0.94f, style = pen(1.4f))
            }
        }
    }
}

@Composable
internal fun DraftAddMark(modifier: Modifier) {
    val red = ArtVennDesign.colors.getValue("seal-red")
    Canvas(modifier) {
        scale(size.minDimension / 36f, Offset.Zero) {
            drawPath(DraftStrokes.loop, red, style = pen(1.65f))
            drawPath(DraftStrokes.plus, red, style = pen(2.2f))
        }
    }
}

@Composable
internal fun DraftUnderline(modifier: Modifier) {
    val red = ArtVennDesign.colors.getValue("seal-red")
    Canvas(modifier) {
        scale(size.width / 80f, size.height / 8f, Offset.Zero) {
            drawPath(DraftStrokes.mark, red, alpha = .74f)
        }
    }
}

@Composable
internal fun ArticleLibraryMark(modifier: Modifier, tint: Color, offline: Boolean = false) {
    Canvas(modifier) {
        scale(size.minDimension / 24f, Offset.Zero) {
            drawPath(if (offline) DraftStrokes.offline else DraftStrokes.external, tint, style = pen(1.8f))
        }
    }
}
