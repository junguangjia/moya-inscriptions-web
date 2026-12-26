package com.artvenn.app.discussion

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.artvenn.app.R
import com.artvenn.app.waitWithMainLooper
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CommentImage
import com.artvenn.model.DiscussionImageIdentity
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiscussionPhotosCoverageTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun coveredRowsKeepTheirSizeWithoutReadsOrClicksAndAnotherReaderCannotReuseTheThumbnail() {
        val comment = "comment-" + "a".repeat(32)
        val media = "media-item-" + "b".repeat(32)
        val base = "/api/community/discussion/images/$comment/$media"
        val photo = CommentImage(media, 1, 80, 120, "$base/thumb", "$base/display")
        val original = IdentityState("user-" + "1".repeat(32), null, IdentityStatus.CONFIRMED, 1, 1)
        val other = IdentityState("user-" + "2".repeat(32), null, IdentityStatus.CONFIRMED, 2, 2)
        val delegates = FakeDiscussionSources().apply { identity.value = original }
        val readers = mutableListOf<DiscussionReader>()
        val bytes = ByteArrayOutputStream().also {
            Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val sources = lazy {
            object : DiscussionSources by delegates {
                override suspend fun readPhoto(reader: DiscussionReader, image: DiscussionImageIdentity): ByteArray {
                    readers += reader
                    return bytes.copyOf()
                }
            }
        }
        val active = mutableStateOf(true)
        val reader = mutableStateOf(original.discussionReader())
        val label = rule.activity.getString(R.string.discussion_view_photo)
        rule.setContent {
            ArtVennTheme {
                CompositionLocalProvider(LocalDiscussionSources provides sources) {
                    DiscussionBodyWithPhotos(comment, "甲乙", listOf(photo), reader.value, active.value,
                        tapThumbnail = true) { Text(it) }
                }
            }
        }
        fun awaitThumbnail() = rule.waitWithMainLooper {
            rule.onAllNodesWithContentDescription(label).fetchSemanticsNodes().size == 1
        }
        awaitThumbnail()
        val before = rule.onNodeWithText("乙").getUnclippedBoundsInRoot().top
        rule.onNodeWithContentDescription(label).assert(hasClickAction())
        rule.runOnIdle { active.value = false }
        assertEquals(before, rule.onNodeWithText("乙").getUnclippedBoundsInRoot().top)
        rule.onNodeWithContentDescription(label).assert(hasClickAction().not())
        rule.onNodeWithText(label).assertIsNotEnabled()
        rule.runOnIdle { active.value = true }
        awaitThumbnail()
        assertEquals(before, rule.onNodeWithText("乙").getUnclippedBoundsInRoot().top)
        rule.runOnIdle {
            active.value = false
            delegates.identity.value = other
            reader.value = other.discussionReader()
        }
        rule.onAllNodesWithContentDescription(label).assertCountEquals(0)
        assertEquals(listOf(original.discussionReader()), readers)
        rule.runOnIdle { active.value = true }
        awaitThumbnail()
        assertEquals(listOf(original.discussionReader(), other.discussionReader()), readers)
    }
}
