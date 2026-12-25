package com.artvenn.app.media

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CardMedia
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The image slot's semantics in its placeholder, failed (图像无法加载) and missing (暂无公开图像) states. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArtVennImageSemanticsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val network = FakeNetwork(failing = mutableSetOf("/broken.png"))

    private fun graph(): AppGraph {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        File(context.cacheDir, "images").deleteRecursively()
        return AppGraph(
            context,
            NetworkConfig(backendOrigin = "", allowCleartext = false, interceptors = listOf(network)),
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
        )
    }

    private fun state(value: ImageSlotState) = SemanticsMatcher.expectValue(ImageSlotStateKey, value)

    private fun image(src: String) = ImageMedia.of(CardMedia(id = "m-$src", src = src, width = 400, height = 300, placeholderColor = "#2f2a26"))

    @Test
    fun missingMediaShowsTheTruthfulMissingBox() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArtVennImage(null, 100.0, ImageFraming.Cover(), "兰亭序", Modifier.size(80.dp))
            }
        }
        rule.onNodeWithContentDescription("暂无公开图像：兰亭序")
            .assert(state(ImageSlotState.MISSING))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Image))
        // The visible text belongs to the image node; it is not a separate node.
        rule.onAllNodesWithText("暂无公开图像").assertCountEquals(0)
        assertEquals(0, network.seen.size)
    }

    @Test
    fun withoutAPipelineTheSlotShowsItsPlaceholder() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArtVennImage(image("$MEDIA/a.png"), 100.0, ImageFraming.Cover(), "石门颂", Modifier.size(80.dp))
            }
        }
        rule.onNodeWithContentDescription("石门颂")
            .assert(state(ImageSlotState.PLACEHOLDER))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Image))
    }

    @Test
    fun anUnusableSourceOrAFailedLoadShowsTheFailedBox() {
        val graph = graph()
        rule.setContent {
            CompositionLocalProvider(LocalImagePipeline provides graph.imagePipelineHandle) {
                ArtVennTheme(ArtVennAppearance.LIGHT) {
                    Column {
                        // A relay path without a configured Backend origin is unusable (D25).
                        ArtVennImage(image("/api/community/media/user-media-${"c".repeat(32)}"), 100.0, ImageFraming.Contain, "无源", Modifier.size(80.dp))
                        ArtVennImage(image("$MEDIA/broken.png"), 100.0, ImageFraming.Cover(), "坏图", Modifier.size(80.dp))
                        ArtVennImage(image("$MEDIA/fine.png"), 100.0, ImageFraming.Cover(), "好图", Modifier.size(80.dp))
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("图像无法加载：无源").assert(state(ImageSlotState.FAILED))
        rule.waitUntil(WAIT_MS) {
            rule.onAllNodes(state(ImageSlotState.FAILED)).fetchSemanticsNodes().size == 2 &&
                rule.onAllNodes(state(ImageSlotState.SHOWN)).fetchSemanticsNodes().size == 1
        }
        rule.onNodeWithContentDescription("图像无法加载：坏图")
            .assert(state(ImageSlotState.FAILED))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Image))
        rule.onNodeWithContentDescription("好图").assert(state(ImageSlotState.SHOWN))
        // The unusable source never reached the network.
        assertEquals(listOf("/broken.png", "/fine.png"), network.seen.map { it.path }.sorted())
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val MEDIA = "https://media.example.invalid"
    }
}
