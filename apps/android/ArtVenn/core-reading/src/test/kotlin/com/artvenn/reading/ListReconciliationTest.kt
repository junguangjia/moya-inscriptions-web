package com.artvenn.reading

import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A1 rulings 5 and 6 and M20 (no duplicate records, server order unchanged). */
class ListReconciliationTest {
    private data class Row(val id: String, val version: Int = 0)

    @Test
    fun appendsInServerOrderWithoutDuplicates() {
        val merged = ListReconciliation.append(listOf(Row("a"), Row("b")), listOf(Row("b", 1), Row("c"), Row("c", 2)), Row::id)
        assertEquals(listOf(Row("a"), Row("b"), Row("c")), merged)
        val refreshed = ListReconciliation.append(listOf(Row("a"), Row("b")), listOf(Row("b", 1), Row("c")), Row::id, refreshExisting = true)
        assertEquals(listOf(Row("a"), Row("b", 1), Row("c")), refreshed)
    }

    @Test
    fun reconcilesByIdentityKeepingPositions() {
        val visible = listOf(Row("a"), Row("b"), Row("c"))
        val fresh = listOf(Row("c", 1), Row("d"), Row("a", 1))
        assertEquals(listOf(Row("a", 1), Row("c", 1), Row("d")), ListReconciliation.byIdentity(visible, fresh, Row::id))
        assertEquals(
            listOf(Row("a", 1), Row("b"), Row("c", 1), Row("d")),
            ListReconciliation.byIdentity(visible, fresh, Row::id) { it.id == "b" },
        )
    }

    @Test
    fun replacesOnlyWhileUntouchedAtTheTop() {
        val visible = listOf(Row("a"), Row("b"))
        val fresh = listOf(Row("c"), Row("b", 1))
        assertEquals(fresh, ListReconciliation.refresh(visible, fresh, untouchedAtTop = true, key = Row::id))
        assertEquals(listOf(Row("b", 1), Row("c")), ListReconciliation.refresh(visible, fresh, untouchedAtTop = false, key = Row::id))
    }

    @Test
    fun keysCardsByTypeAndId() {
        assertEquals("catalog:a", ContentTarget(ContentTargetType.CATALOG, "a").identityKey)
        assertEquals("work:a", ContentTarget(ContentTargetType.WORK, "a").identityKey)
    }

    @Test
    fun validatesPlatformIdentitiesWithTheWebWhitespace() {
        assertTrue(PlatformIdentity.isValid("catalog-one"))
        assertFalse(PlatformIdentity.isValid(null))
        assertFalse(PlatformIdentity.isValid(""))
        assertFalse(PlatformIdentity.isValid("a".repeat(129)))
        for (space in listOf(' ', '\t', ' ', ' ', '　', '﻿', ' ')) {
            assertFalse(PlatformIdentity.isValid("a${space}b"), space.code.toString(16))
        }
        // U+001C is whitespace to Kotlin but not to JavaScript.
        assertTrue(PlatformIdentity.isValid("a\u001Cb"))
        assertEquals(ReadingFailure.UNAVAILABLE, ReadingFailure.fromStatus(403))
        assertEquals(ReadingFailure.NOT_FOUND, ReadingFailure.fromStatus(404))
        assertEquals(ReadingFailure.CONFLICT, ReadingRequestException(409).failure)
        assertEquals(ReadingFailure.UNEXPECTED, ReadingFailure.fromStatus(422))
    }
}
