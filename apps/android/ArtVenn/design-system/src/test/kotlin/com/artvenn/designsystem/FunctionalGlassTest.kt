package com.artvenn.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The public functional-glass surface resolves its tokens per glass mode (M30, ADR 0007). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FunctionalGlassTest {
    @get:Rule
    val rule = createComposeRule()

    private val custom = Color(0xFF123456)

    @Test
    fun eachModeTakesItsTokensAndOnlyHighContrastKeepsTheStrongBorder() {
        val looks = HashMap<String, FunctionalGlass>()
        lateinit var expected: Map<String, Color>
        lateinit var dialog: Any
        lateinit var regular: Any
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                val glass = ArtVennDesign.glassColors
                expected = mapOf(
                    "blur" to glass.getValue("regular-background"),
                    "fallback" to glass.getValue("fallback-background").compositeOver(ArtVennDesign.surfaces.getValue("content")),
                    "elevated" to ArtVennDesign.surfaces.getValue("elevated"),
                    "strong" to glass.getValue("border-strong"),
                )
                dialog = ArtVennDesign.shadows.getValue("shadow-dialog")
                regular = checkNotNull(ArtVennDesign.glass.shadow)
                looks["blur"] = functionalGlass(GlassMode.BLUR, border = custom)
                looks["fallback"] = functionalGlass(GlassMode.FALLBACK, border = custom, shadow = GlassShadow.DIALOG)
                looks["contrast"] = functionalGlass(GlassMode.HIGH_CONTRAST, border = custom)
                Box(Modifier.size(56.dp).functionalGlassPill(looks.getValue("blur")))
            }
        }
        rule.waitForIdle()
        val blur = looks.getValue("blur").look
        assertEquals(expected["blur"], blur.background)
        assertEquals(custom, blur.border)
        assertNotNull(blur.highlight)
        assertEquals(regular, blur.shadow)
        assertFalse("controls over the opaque page sample no backdrop", blur.blur)

        val fallback = looks.getValue("fallback").look
        assertEquals(expected["fallback"], fallback.background)
        assertEquals(dialog, fallback.shadow)

        val contrast = looks.getValue("contrast").look
        assertEquals(expected["elevated"], contrast.background)
        assertEquals(expected["strong"], contrast.border)
        assertNull(contrast.highlight)
    }
}
