package com.artvenn.designsystem

import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PostActionIconsTest {
    @Test
    fun theFourIconsShareTheirVisualCenterHeightAndStroke() {
        for (icon in listOf(ArtVennIcons.PostLike, ArtVennIcons.PostComment, ArtVennIcons.PostShare, ArtVennIcons.PostFavorite)) {
            val group = icon.root.filterIsInstance<VectorGroup>().single()
            val part = group.filterIsInstance<VectorPath>().single()
            val bounds = part.pathData.toPath().getBounds()
            assertEquals(icon.name, 12f, bounds.center.y + group.translationY, .01f)
            assertEquals(icon.name, 16f, bounds.height * group.scaleY, .2f)
            assertEquals(icon.name, 1.75f, part.strokeLineWidth * group.scaleY, .01f)
            assertTrue(icon.name, bounds.width * group.scaleX + part.strokeLineWidth * group.scaleX < 24f)
        }
        val share = ArtVennIcons.PostShare.root.filterIsInstance<VectorGroup>().single().filterIsInstance<VectorPath>().single()
        assertEquals(PathNode.Close, share.pathData.last())
    }
}
