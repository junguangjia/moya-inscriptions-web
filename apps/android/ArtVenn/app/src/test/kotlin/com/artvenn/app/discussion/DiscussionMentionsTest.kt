package com.artvenn.app.discussion

import com.artvenn.model.MentionReference
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class DiscussionMentionsTest {
    private val user = "user-" + "a".repeat(32)
    private val mention = MentionReference(user, "alice", 0, 6)

    @Test
    fun usesUtf16AfterNormalizingLeadingWhitespaceAndCrLf() {
        val raw = " \uFEFF💬\r\n@alice\r "
        val offset = raw.indexOf('@')
        assertEquals(
            listOf(mention.copy(start = 3, end = 9)),
            normalizeDiscussionMentions(raw, listOf(mention.copy(start = offset, end = offset + 6))),
        )
    }

    @Test
    fun movesAnUntouchedSelectedTokenAndDropsAReplacedToken() {
        assertEquals(
            listOf(mention.copy(start = 2, end = 8)),
            remapDiscussionMentions(listOf(mention), listOf(EditorReplacement(0, 0, 2)), "💬@alice"),
        )
        assertTrue(remapDiscussionMentions(listOf(mention), listOf(EditorReplacement(0, 6, 6)), "@alice").isEmpty())
        assertTrue(remapDiscussionMentions(listOf(mention), listOf(EditorReplacement(3, 3, 1)), "@alxice").isEmpty())
    }

    @Test
    fun dropsMergedHandleAndNeverInterpretsPlainTextAsASelection() {
        assertTrue(remapDiscussionMentions(listOf(mention), listOf(EditorReplacement(6, 6, 1)), "@alice2").isEmpty())
        assertTrue(normalizeDiscussionMentions("💬 @alice", emptyList()).isEmpty())
    }
}
