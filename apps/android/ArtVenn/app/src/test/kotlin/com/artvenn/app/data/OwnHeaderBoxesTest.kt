package com.artvenn.app.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The own cover on screen (A2b B32): the background editor waits for it to show the new picture. */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnHeaderBoxesTest {
    private val owner = "user-" + "a".repeat(32)
    private val other = "user-" + "b".repeat(32)
    private val fresh = "user-media-" + "2".repeat(32)

    @Test
    fun theWaitEndsOnlyWhenThisAccountsCoverShowsThePicture() = runTest {
        val boxes = OwnHeaderBoxes()
        boxes.showed(owner, "user-media-" + "1".repeat(32))
        val wait = async(start = CoroutineStart.UNDISPATCHED) { boxes.awaitShown(owner, fresh) }
        runCurrent()
        assertFalse("the old picture is not the new one", wait.isCompleted)
        boxes.showed(other, fresh)
        runCurrent()
        assertFalse("another account's cover does not count", wait.isCompleted)
        boxes.showed(owner, fresh)
        runCurrent()
        assertTrue(wait.isCompleted)
        // A cover that showed it before the wait began still counts (the layer and the page may race).
        boxes.awaitShown(owner, fresh)
    }
}
