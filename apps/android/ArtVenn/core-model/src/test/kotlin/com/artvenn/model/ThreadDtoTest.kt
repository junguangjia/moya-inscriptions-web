package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertFailsWith

class ThreadDtoTest {
    @Test
    fun proposalTextUsesTheWebUtf16BoundsAndNormalizedLineRules() {
        val key = RequestIdentity.next()
        val emoji = "𠀀"
        ProposeThreadCommand(key, "  ${emoji.repeat(60)}  ", "正文\r\n次行")
        for (rejected in listOf(emoji.repeat(61), "标题\r\n次行", "\u200c\u200d", "标题\u202e", "标题\ud800")) {
            assertFailsWith<IllegalArgumentException> { ProposeThreadCommand(key, rejected) }
        }
        assertFailsWith<IllegalArgumentException> { ProposeThreadCommand(key, "标题", "正文\u0000") }
    }
}
