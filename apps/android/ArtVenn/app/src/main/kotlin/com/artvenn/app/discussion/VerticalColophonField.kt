package com.artvenn.app.discussion

import android.icu.text.BreakIterator
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.artvenn.designsystem.ArtVennDesign

internal const val COLOPHON_EDITOR_TAG = "colophon-editor"
internal val ColophonColumnPitch = 24.sp

/**
 * A single native text field. Its text axis runs down the page and wrapped rows become columns to
 * the left. We paint the glyphs over the transparent text so ideographs stay upright. The field
 * still owns selection, cursor, clipboard, transformation, scroll, and its IME connection.
 */
@Composable
internal fun VerticalColophonField(
    field: TextFieldState,
    transformation: InputTransformation,
    hint: String,
    label: String,
    enabled: Boolean,
    onLineCount: (Int) -> Unit,
    modifier: Modifier = Modifier,
    autoFocus: Boolean = true,
) {
    val colors = ArtVennDesign.colors
    val cursor = colors.getValue("seal-red")
    val ink = colors.getValue("text-primary")
    val type = ArtVennDesign.type("input", editorial = true).copy(
        lineHeight = ColophonColumnPitch,
        textDirection = TextDirection.Ltr,
    )
    val uprightType = type.copy(fontFeatureSettings = "vert")
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val scroll = rememberScrollState()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val text = field.text.toString()
    val glyphs = remember(text) { editorGlyphs(text) }
    var getTextLayout by remember { mutableStateOf<(() -> TextLayoutResult?)?>(null) }
    LaunchedEffect(focus) {
        if (autoFocus && enabled && focus.requestFocus()) keyboard?.show()
    }

    Box(modifier.clipToBounds()) {
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                BasicTextField(
                    state = field,
                    inputTransformation = transformation,
                    enabled = enabled,
                    lineLimits = TextFieldLineLimits.MultiLine(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    textStyle = type.copy(color = Color.Transparent),
                    cursorBrush = SolidColor(cursor),
                    scrollState = scroll,
                    onTextLayout = { getLayout ->
                        getTextLayout = getLayout
                        getLayout()?.let { onLineCount(it.lineCount) }
                    },
                    modifier = Modifier.fillMaxSize().focusRequester(focus)
                        .testTag(COLOPHON_EDITOR_TAG).semantics { contentDescription = label },
                    decorator = { inner ->
                        Box(
                            Modifier.fillMaxSize().drawWithContent {
                                drawContent()
                                val layout = getTextLayout?.invoke() ?: return@drawWithContent
                                if (layout.layoutInput.text.text != text || text.isEmpty()) return@drawWithContent
                                val start = scroll.value.toFloat()
                                val first = layout.getLineStart(layout.getLineForVerticalPosition(start))
                                val last = layout.getLineEnd(layout.getLineForVerticalPosition(start + size.height))
                                for (glyph in glyphs) {
                                    if (glyph.start < first) continue
                                    if (glyph.start >= last) break
                                    val firstBox = layout.getBoundingBox(glyph.start)
                                    val lastBox = layout.getBoundingBox(glyph.end - 1)
                                    val center = Offset((firstBox.left + lastBox.right) / 2, firstBox.center.y - start)
                                    val glyphLayout = measurer.measure(
                                        glyph.text, if (glyph.upright) uprightType else type,
                                        softWrap = false,
                                        maxLines = 1,
                                    )
                                    val topLeft = center - Offset(glyphLayout.size.width / 2f, glyphLayout.size.height / 2f)
                                    if (glyph.upright) {
                                        rotate(-90f, center) { drawText(glyphLayout, color = ink, topLeft = topLeft) }
                                    } else {
                                        drawText(glyphLayout, color = ink, topLeft = topLeft)
                                    }
                                    val composing = field.composition
                                    if (composing != null && glyph.start < composing.max && glyph.end > composing.min) {
                                        val bottom = firstBox.bottom - start - 1.dp.toPx()
                                        drawLine(ink, Offset(firstBox.left, bottom), Offset(lastBox.right, bottom), 1.dp.toPx())
                                    }
                                }
                            },
                            propagateMinConstraints = true,
                        ) { inner() }
                    },
                )
            },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val editor = measurables.single().measure(Constraints.fixed(height, width))
            layout(width, height) {
                editor.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    rotationZ = 90f
                    translationX = width.toFloat()
                }
            }
        }
        if (text.isEmpty()) {
            Text(
                hint.toCharArray().joinToString("\n"),
                color = colors.getValue("text-tertiary"),
                style = uprightType,
                modifier = Modifier.align(Alignment.TopEnd).clearAndSetSemantics { },
            )
        }
    }
}

private data class EditorGlyph(val start: Int, val end: Int, val text: String, val upright: Boolean)

private fun editorGlyphs(text: String): List<EditorGlyph> = buildList {
    val clusters = BreakIterator.getCharacterInstance().apply { setText(text) }
    var start = clusters.first()
    var end = clusters.next()
    while (end != BreakIterator.DONE) {
        val cluster = text.substring(start, end)
        if (!cluster.isBlank()) {
            val codePoint = cluster.codePointAt(0)
            val upright = codePoint >= 0x2e80 || codePoint in 0x2000..0x206f
            add(EditorGlyph(start, end, cluster, upright))
        }
        start = end
        end = clusters.next()
    }
}
