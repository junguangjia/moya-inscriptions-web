package com.artvenn.app.editorial

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.TimelineEntry
import com.artvenn.model.UserWork
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-mdpi")
class TimelineDeckScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun addingLoadedCardsKeepsTheVisibleCardByKey() {
        val entry = TimelineEntry(
            "android-deck-regression", "夹具碑刻", "合成时间轴条目", "唐", "year", 720, 720,
            null, false, true, "android-deck-catalog", null, null, null, null, null, null,
        )
        val catalog = DeckCard.Catalog(entry)
        val work = DeckCard.Work(syntheticWork('a', "已选择的合成作品"))
        val inserted = DeckCard.Work(syntheticWork('b', "新出现的合成作品"))
        val cards = mutableStateOf<List<DeckCard>>(listOf(catalog))
        var selected: DeckCard? = null
        var openedUpload = false
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                val visible = cards.value
                TimelineMountedDeck(
                    entry = entry,
                    cards = visible,
                    total = visible.size,
                    loading = visible.size == 1,
                    failed = false,
                    active = true,
                    retry = {},
                    onNearEnd = {},
                    onClose = {},
                    onCard = { selected = it },
                    onUpload = { openedUpload = true },
                )
            }
        }

        rule.onNodeWithText("夹具碑刻").assertExists()
        rule.onNodeWithText("查看详情").assertExists()
        val viewport = rule.onNodeWithTag("timeline-entry").getUnclippedBoundsInRoot()
        val heading = rule.onNodeWithText(entry.fullTitle).getUnclippedBoundsInRoot()
        assertEquals((viewport.left + viewport.right).value / 2, (heading.left + heading.right).value / 2, 1f)
        val upload = rule.onNodeWithContentDescription("上传")
        val uploadBounds = upload.getUnclippedBoundsInRoot()
        val uploadWidth = uploadBounds.right - uploadBounds.left
        assertEquals(56.dp, uploadWidth)
        assertEquals(uploadWidth, uploadBounds.bottom - uploadBounds.top)
        upload.performClick()
        rule.runOnIdle { assertEquals(true, openedUpload) }

        rule.runOnIdle { cards.value = listOf(catalog, work) }
        rule.onNodeWithText("1 / 2").assertExists()
        rule.onNodeWithContentDescription("下一张").performClick()
        rule.onNodeWithText("2 / 2").assertExists()

        rule.runOnIdle { cards.value = listOf(catalog, inserted, work) }
        rule.onNodeWithText("3 / 3").assertExists()
        rule.onNodeWithText("已选择的合成作品").performClick()
        rule.runOnIdle { assertEquals(work, selected) }
    }

    @Test
    fun longDragsMoveOneCardAndVisibleEdgesRemainTappable() {
        val entry = TimelineEntry(
            "android-deck-swipe", "夹具碑刻", "合成时间轴条目", "唐", "year", 720, 720,
            null, false, true, "android-deck-catalog", null, null, null, null, null, null,
        )
        val work = DeckCard.Work(syntheticWork('a', "中间作品"))
        val cards = listOf(DeckCard.Catalog(entry), work, DeckCard.Work(syntheticWork('b', "末张作品")))
        var opened: DeckCard? = null
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                TimelineMountedDeck(
                    entry, cards, cards.size, loading = false, failed = false, active = true,
                    retry = {}, onNearEnd = {}, onClose = {}, onCard = { opened = it }, onUpload = {},
                )
            }
        }
        val deck = rule.onNodeWithTag("timeline-deck")
        fun expect(position: Int) {
            rule.waitForIdle()
            rule.onNodeWithText("$position / 3").assertExists()
            rule.runOnIdle { assertEquals(null, opened) }
        }
        deck.performTouchInput { swipeLeft(startX = width * .79f, endX = width * .21f, durationMillis = 480) }
        expect(2)
        deck.performTouchInput { swipeLeft(startX = width * .95f, endX = width * .05f, durationMillis = 140) }
        expect(3)
        deck.performTouchInput { swipeRight(startX = width * .21f, endX = width * .79f, durationMillis = 480) }
        expect(2)
        deck.performTouchInput { swipeRight(startX = width * .05f, endX = width * .95f, durationMillis = 140) }
        expect(1)
        // Fast swipes from an end must not jump all the way to the other end.
        deck.performTouchInput { swipeLeft(startX = width * .95f, endX = width * .05f, durationMillis = 140) }
        expect(2)
        deck.performTouchInput { swipeLeft() }
        expect(3)
        deck.performTouchInput { swipeRight(startX = width * .05f, endX = width * .95f, durationMillis = 140) }
        expect(2)
        deck.performTouchInput { swipeRight() }
        expect(1)
        // At this viewport the card occupies 76% of the deck. Slow drags switch at 20% of the card.
        deck.performTouchInput { swipeLeft(startX = centerX, endX = centerX - width * .76f * .17f, durationMillis = 1500) }
        expect(1)
        deck.performTouchInput { swipeLeft(startX = centerX, endX = centerX - width * .76f * .25f, durationMillis = 1500) }
        expect(2)
        deck.performTouchInput { swipeRight() }
        expect(1)
        deck.performTouchInput { click(Offset(width * .94f, centerY)) }
        expect(2)
        deck.performTouchInput { click(center) }
        rule.runOnIdle { assertEquals(work, opened) }
    }

    private fun syntheticWork(id: Char, title: String) = UserWork(
        id = "work-" + id.toString().repeat(32),
        authorId = "user-" + "0".repeat(32),
        authorName = "合成作者",
        title = title,
        text = "合成正文",
        media = emptyList(),
        firstPublishedAt = null,
        version = 1,
        canEdit = false,
        available = true,
    )
}
