package com.artvenn.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CssShadowTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun shadowOpacityRedrawsWithoutRebuildingGeometryAndGeometryChangesStillInvalidateIt() {
        val opacity = mutableFloatStateOf(1f)
        val offset = mutableFloatStateOf(0f)
        val reads = AtomicInteger()
        val shape = GlassGeometry { size, _ ->
            reads.incrementAndGet()
            val top = offset.floatValue
            RoundRect(0f, top, size.width, size.height + top, CornerRadius(0f))
        }
        val shadow = AndroidShadowToken(0.dp, 8.dp, 0.dp, Color.Black)
        rule.setContent {
            Box(Modifier.size(64.dp).background(Color.White).testTag("shadow"), contentAlignment = Alignment.Center) {
                Box(Modifier.size(24.dp).cssShadow(shadow, shape) { opacity.floatValue }.background(Color.White))
            }
        }

        fun pixel(y: Int) = rule.onNodeWithTag("shadow").captureToImage().toPixelMap()[32, y]

        assertEquals(Color.Black, pixel(48))
        assertEquals(Color.White, pixel(55))
        val initialReads = reads.get()
        rule.runOnIdle { opacity.floatValue = 0f }
        assertEquals(Color.White, pixel(48))
        rule.runOnIdle { opacity.floatValue = 1f }
        assertEquals(Color.Black, pixel(48))
        assertEquals(initialReads, reads.get())

        rule.runOnIdle { offset.floatValue = 5f }
        assertEquals(Color.Black, pixel(55))
        assertTrue(reads.get() > initialReads)
    }
}
