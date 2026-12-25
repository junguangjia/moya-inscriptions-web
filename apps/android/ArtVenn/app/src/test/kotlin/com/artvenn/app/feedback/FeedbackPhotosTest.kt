package com.artvenn.app.feedback

import com.artvenn.app.publishing.PreparedPublishingPhoto
import com.artvenn.model.PublishingMediaPurpose
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedbackPhotosTest {
    private val local = PreparedPublishingPhoto(
        "00000000-0000-4000-8000-000000000001", 128, 128, 100, StandardStillType.JPEG,
        StandardStillOutcome.OPTIMIZED, "1".repeat(64),
    )
    private val item = "media-item-" + "a".repeat(32)

    @Test
    fun registersPreparedStillForFeedbackOnlyAndRetriesTheSameInput() {
        val photo = FeedbackPhoto(local)
        val session = "publishing-session-" + "b".repeat(32)
        val first = photo.registerForAttachment(session)
        val again = photo.copy(stage = FeedbackPhotoStage.RETRY).registerForAttachment(session)
        assertEquals(PublishingMediaPurpose.FEEDBACK, first.purpose)
        assertEquals(session, first.holder.sessionId)
        assertNull(first.holder.draftId)
        assertEquals(local.length, first.byteSize)
        assertEquals(first, again)
        val comment = photo.registerForAttachment(session, StandardAttachmentUse.COMMENT)
        assertEquals(PublishingMediaPurpose.COMMENT, comment.purpose)
        assertEquals(6, StandardAttachmentUse.COMMENT.limit)
        assertEquals(3, StandardAttachmentUse.FEEDBACK.limit)
    }

    @Test
    fun sendsOnlyWhenAllImageIdsAreReadyOnAnActiveLease() {
        val photo = FeedbackPhoto(local, remoteId = item, stage = FeedbackPhotoStage.READY)
        val state = FeedbackPhotoState(items = listOf(photo))
        assertEquals(listOf(item), state.readyIds())
        assertEquals(emptyList<String>(), FeedbackPhotoState().readyIds())
        assertNull(state.copy(busy = true).readyIds())
        assertNull(state.copy(leaseProblem = true).readyIds())
        assertNull(state.copy(items = listOf(photo.copy(stage = FeedbackPhotoStage.TRANSFERRING))).readyIds())
        assertNull(state.copy(items = listOf(photo.copy(cancel = photo.registerId))).readyIds())
    }

    @Test
    fun renewsAtHalfThePublishedLeaseAndCapsTheInterval() {
        val now = Instant.parse("2026-12-04T00:00:00Z")
        assertEquals(15_000L, feedbackHeartbeatDelayMillis("2026-12-04T00:00:30Z", now))
        assertEquals(600_000L, feedbackHeartbeatDelayMillis("2026-12-04T02:00:00Z", now))
        assertEquals(250L, feedbackHeartbeatDelayMillis("2026-12-04T00:00:00.100Z", now))
    }
}
