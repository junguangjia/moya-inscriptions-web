package com.artvenn.app.publishing

import com.artvenn.model.PublishingContentItem
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingItemKind
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaState
import com.artvenn.model.PublishingQuality
import com.artvenn.model.PublishingStillSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PublishingRetainedStillTest {
    private val actor = PublishingActor("user-${"a".repeat(32)}", 7)
    private val id = "media-item-${"b".repeat(32)}"
    private val relay = "/api/community/publishing/media/$id"
    private val entry = PublishingContentItem("retained-key", id, PublishingItemKind.STATIC,
        PublishingQuality.STANDARD, PublishingEdit(0, null))
    private val media = PublishingMediaItem(id, PublishingItemKind.STATIC, PublishingQuality.STANDARD,
        PublishingMediaState.READY, null, emptyList(), PublishingStillSources("$relay/thumb/base", "$relay/display/base"))

    @Test fun publishesOnlyTheRequestedReadyOwnerStill() {
        val request = checkNotNull(retainedStillSource(actor, entry, media, thumbnail = true))
        assertEquals("$relay/thumb/base", request.source)
        assertEquals(id, request.mediaId)
        assertEquals(actor.id, request.accountId)
        assertEquals(actor.revision, request.revision)
        assertNull(retainedStillSource(actor, entry.copy(itemId = "media-item-${"c".repeat(32)}"), media, thumbnail = true))
        assertNull(retainedStillSource(actor, entry, media.copy(state = PublishingMediaState.PROCESSING), thumbnail = true))
        assertNull(retainedStillSource(actor, entry, media.copy(kind = PublishingItemKind.LIVE), thumbnail = false))
        assertNull(retainedStillSource(actor, entry, media.copy(qualityMode = PublishingQuality.ORIGINAL), thumbnail = false))
    }

    @Test fun rejectsExternalUrlsAndMismatchedRoles() {
        val unsafe = listOf("https://example.invalid/preview", "$relay/display/base", "$relay/thumb/base?synthetic")
        for (path in unsafe) {
            val metadata = media.copy(media = PublishingStillSources(path, "$relay/display/base"))
            assertNull(retainedStillSource(actor, entry, metadata, thumbnail = true))
        }
    }

    @Test fun legacyStillUsesOwnerRelayIdentityInsteadOfPublishingItemIdentity() {
        val legacy = "user-media-${"d".repeat(32)}"
        val path = "/api/community/media/$legacy"
        val metadata = media.copy(qualityMode = PublishingQuality.LEGACY, media = PublishingStillSources(path, path))
        assertEquals(legacy, retainedStillSource(actor, entry.copy(qualityMode = PublishingQuality.LEGACY), metadata,
            thumbnail = false)?.mediaId)
        assertNull(retainedStillSource(actor, entry, media.copy(media = PublishingStillSources(path, path)), thumbnail = false))
    }
}
