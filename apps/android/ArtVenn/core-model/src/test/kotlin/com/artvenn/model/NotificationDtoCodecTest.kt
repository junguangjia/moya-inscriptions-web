package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationDtoCodecTest {
    private val codec = PublicApiDtoCodec

    @Test
    fun privatePageReadsThreeTargetKindsAndUnavailableItems() {
        val page = codec.decodeNotificationPage(
            page(
                item("catalog", "catalog-1"), item("work", "work-" + "0".repeat(32)),
                item("article", "article-" + "0".repeat(32)), item(null, "", "future_reason"),
            ),
        )
        assertEquals(
            listOf(DiscussionTargetType.CATALOG, DiscussionTargetType.WORK, DiscussionTargetType.ARTICLE, null),
            page.items.map { it.target?.type },
        )
        assertEquals(NotificationReason.UNKNOWN, page.items.last().reason)
        assertFalse(page.items.last().available)
        assertEquals(1L, page.unread.total)
        assertEquals("synthetic-cursor", page.nextCursor?.value)
        assertEquals("synthetic-page-observation", page.observation.value)
        assertEquals("synthetic-item-observation", page.items.first().observation.value)
        assertFalse(page.toString().contains("synthetic"))
        assertFalse(page.items.first().toString().contains("synthetic"))
        assertFalse(page.observation.toString().contains("synthetic"))
        assertFalse(page.nextCursor.toString().contains("synthetic"))
        assertNull(codec.decodeNotificationPage(page().replace("\"synthetic-cursor\"", "null")).nextCursor)
    }

    @Test
    fun futureTargetsAreNotOfferedAsNavigation() {
        val page = codec.decodeNotificationPage(page(item("future_target", "future-1")))
        assertTrue(page.items.isEmpty())
        assertEquals(1L, page.unread.total)
    }

    @Test
    fun malformedBodiesAreSanitizedAndReadReceiptsRequireTrue() {
        assertFailsWith<InvalidPublicApiPayload> {
            codec.decodeNotificationPage(page(item(null, "").replace("2026-12-04T12:10:00Z", "not-a-date")))
        }
        assertFailsWith<InvalidPublicApiPayload> {
            codec.decodeNotificationPage(page().replace("synthetic-page-observation", ""))
        }
        assertFailsWith<InvalidPublicApiPayload> { codec.decodeNotificationPage(page(*Array(51) { item(null, "") })) }
        assertFailsWith<InvalidPublicApiPayload> { codec.decodeNotificationReadResult("""{"read":false}""") }
        assertTrue(codec.decodeNotificationReadResult("""{"read":true}""").read)
    }

    @Test
    fun readBodyContainsOnlyTheViewedObservationAndStaysWithinTheByteBound() {
        val request = NotificationReadCommand(NotificationObservation("synthetic-viewed-observation"))
        assertEquals("""{"observation":"synthetic-viewed-observation"}""", codec.encodeNotificationRead(request))
        assertFalse(request.toString().contains("synthetic"))
        val larger = NotificationReadCommand(NotificationObservation("墨".repeat(1_500)))
        assertFailsWith<IllegalArgumentException> { codec.encodeNotificationRead(larger) }
    }

    private fun page(vararg items: String): String = """
        {
          "items":[${items.joinToString()}],"nextCursor":"synthetic-cursor",
          "observation":"synthetic-page-observation","unread":{"total":1,"likes":0,"comments":1,"mentions":0}
        }
    """.trimIndent()

    private fun item(type: String?, id: String, reason: String = "reply"): String {
        val target = if (type == null) "null" else """{"type":"$type","id":"$id"}"""
        return """
            {
              "id":"notification-${"0".repeat(32)}","reason":"$reason","available":${type != null},
              "target":$target,"commentId":null,"actors":[],"actorCount":0,
              "text":"synthetic excerpt","createdAt":"2026-12-04T12:10:00Z","unread":true,
              "observation":"synthetic-item-observation"
            }
        """.trimIndent()
    }
}
