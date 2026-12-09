package com.artvenn.app.editorial

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import com.artvenn.app.media.ImageMedia
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.ResponsiveMedia
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PublishedArticlePictureTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun tappingTheArticleFigureOpensItsWholeImage() {
        var opened = 0
        val media = ImageMedia("article-image", ResponsiveMedia("https://media.example.invalid/still.webp", 960, 1200, renditions = null), null)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                PublishedArticlePicture(media, "碑刻插图", props = null, active = true, livePhoto = null) { opened++ }
            }
        }

        rule.onNodeWithContentDescription("查看图像：碑刻插图").performTouchInput { click() }
        rule.runOnIdle { assertEquals(1, opened) }
    }
}
