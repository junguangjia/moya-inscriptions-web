package com.artvenn.reading

import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Device favorites and history (r6 rulings 5 and 6, N10, N12). The Web has no unit test of
 * apps/web/features/authors/local-library.ts; these cases follow its code (`validTarget`,
 * `targets`, `setGuestFavorite`, `pendingGuestBatch`, `acknowledgeGuestBatch`,
 * `forgetLocalLibraryAccount`, `readLocalHistory`, `recordLocalHistory`), the guest branch of
 * `favorite` and its undo in author-context.tsx, and the history case of
 * work-detail.test.tsx ("records no history while the work is provisional, and exactly once
 * after its read confirms it").
 */
class DeviceLibraryTest {
    private val work = ContentTarget(ContentTargetType.WORK, "work-" + "a".repeat(32))
    private fun catalog(id: String) = ContentTarget(ContentTargetType.CATALOG, id)

    /** Synthetic revisions: `rev-0`, `rev-1`, ... */
    private class Revisions {
        var next = 0
        operator fun invoke(): String = "rev-${next++}"
    }

    // validTarget: a Catalog id of 1 to 128 units (whitespace allowed, as the Web's local rule), or a work id.
    @Test
    fun acceptsOnlyTheWebsTargets() {
        assertTrue(DeviceContentTargets.isValid(catalog("c")))
        assertTrue(DeviceContentTargets.isValid(catalog("c".repeat(128))))
        assertTrue(DeviceContentTargets.isValid(catalog("碑刻 001")))
        assertTrue(DeviceContentTargets.isValid(work))
        assertFalse(DeviceContentTargets.isValid(catalog("")))
        assertFalse(DeviceContentTargets.isValid(catalog("c".repeat(129))))
        assertFalse(DeviceContentTargets.isValid(ContentTarget(ContentTargetType.WORK, "work-1")))
        assertFalse(DeviceContentTargets.isValid(ContentTarget(ContentTargetType.WORK, "work-" + "A".repeat(32))))
        assertFalse(DeviceContentTargets.isValid(ContentTarget(ContentTargetType.UNKNOWN, "x")))
    }

    // setGuestFavorite: newest first, unique by type:id, an existing favorite keeps its place.
    @Test
    fun addsNewestFirstWithoutDuplicates() {
        val revisions = Revisions()
        val favorites = DeviceFavorites.EMPTY
            .with(catalog("a"), true, revisions::invoke)
            .with(work, true, revisions::invoke)
            .with(catalog("a"), true, revisions::invoke)
        assertEquals(listOf(work, catalog("a")), favorites.targets)
        assertEquals(listOf("rev-1", "rev-0"), favorites.items.map { it.revision })
        assertTrue(catalog("a") in favorites)
        // A Catalog and a work with the same id are different favorites.
        val same = favorites.with(ContentTarget(ContentTargetType.CATALOG, work.id), true, revisions::invoke)
        assertEquals(3, same.items.size)
    }

    @Test
    fun removesAFavoriteAndIgnoresAnAbsentOne() {
        val favorites = DeviceFavorites.EMPTY.with(catalog("a"), true) { "r1" }.with(catalog("b"), true) { "r2" }
        assertEquals(listOf(catalog("b")), favorites.with(catalog("a"), false).targets)
        assertEquals(favorites, favorites.with(catalog("z"), false))
    }

    // The cap of 500 silently drops the oldest.
    @Test
    fun keepsAtMostFiveHundredDroppingTheOldest() {
        var favorites = DeviceFavorites.EMPTY
        val revisions = Revisions()
        for (n in 0 until 501) favorites = favorites.with(catalog("c-$n"), true, revisions::invoke)
        assertEquals(500, favorites.items.size)
        assertEquals(catalog("c-500"), favorites.targets.first())
        assertEquals(catalog("c-1"), favorites.targets.last())
        assertFalse(catalog("c-0") in favorites)
    }

    @Test
    fun neverWritesATargetTheReadRuleRefuses() {
        val favorites = DeviceFavorites.EMPTY.with(ContentTarget(ContentTargetType.WORK, "work-1"), true) { "r" }
        assertSame(DeviceFavorites.EMPTY, favorites)
    }

    // favorite (guest): the toasts and the 6 s 撤销取消收藏 that favorites the target again.
    @Test
    fun togglesWithTheGuestToastsAndASixSecondUndo() {
        val revisions = Revisions()
        val saved = DeviceFavoriteToggle.set(DeviceFavorites.EMPTY, catalog("a"), true, nowMillis = 1_000, revision = revisions::invoke)
        assertEquals(DeviceFavoriteNotice.SAVED, saved.notice)
        assertNull(saved.undo)
        val other = saved.favorites.with(catalog("b"), true, revisions::invoke)

        val removed = DeviceFavoriteToggle.set(other, catalog("a"), false, nowMillis = 2_000)
        assertEquals(DeviceFavoriteNotice.REMOVED, removed.notice)
        assertEquals(DeviceFavoriteUndo(catalog("a"), 8_000), removed.undo)
        assertEquals(listOf(catalog("b")), removed.favorites.targets)

        val offer = removed.undo!!
        assertTrue(offer.isOpen(7_999))
        assertFalse(offer.isOpen(8_000))
        assertNull(DeviceFavoriteToggle.undo(removed.favorites, offer, nowMillis = 8_000))
        val restored = DeviceFavoriteToggle.undo(removed.favorites, offer, nowMillis = 7_999, revision = revisions::invoke)!!
        assertEquals(DeviceFavoriteNotice.RESTORED, restored.notice)
        assertNull(restored.undo)
        // Restored as a new addition: it goes first.
        assertEquals(listOf(catalog("a"), catalog("b")), restored.favorites.targets)
        assertEquals(6_000L, DeviceFavoriteToggle.UNDO_MILLIS)
        assertEquals(6_000L, DeviceFavoriteToggle.NOTICE_MILLIS)
    }

    // A removal of a target that was not kept still offers the undo, as the Web does.
    @Test
    fun offersTheUndoAfterEveryRemoval() {
        val change = DeviceFavoriteToggle.set(DeviceFavorites.EMPTY, catalog("a"), false, nowMillis = 0)
        assertEquals(DeviceFavoriteUndo(catalog("a"), 6_000), change.undo)
    }

    @Test
    fun roundTripsTheStoredState() {
        val revisions = Revisions()
        val favorites = DeviceFavorites.EMPTY.with(catalog("碑刻/001"), true, revisions::invoke).with(work, true, revisions::invoke)
        val reserved = favorites.pendingBatch("user-" + "1".repeat(32)) { "req-1" }.favorites
        val text = DeviceFavoritesCodec.encode(reserved)
        assertEquals(
            """{"items":[{"target":{"type":"work","id":"${work.id}"},"revision":"rev-1"},""" +
                """{"target":{"type":"catalog","id":"碑刻/001"},"revision":"rev-0"}],""" +
                """"batches":[{"accountId":"user-${"1".repeat(32)}","requestId":"req-1","entries":""" +
                """[{"target":{"type":"work","id":"${work.id}"},"revision":"rev-1"},""" +
                """{"target":{"type":"catalog","id":"碑刻/001"},"revision":"rev-0"}]}]}""",
            text,
        )
        assertEquals(reserved, DeviceFavoritesCodec.decode(text))
    }

    // Tolerant reads: any stored garbage is the empty store or loses only the bad entries.
    @Test
    fun readsStoredTextTolerantly() {
        for (raw in listOf(null, "", "not json", "[]", "\"text\"", "42", "null")) {
            assertEquals(DeviceFavorites.EMPTY, DeviceFavoritesCodec.decode(raw), raw.toString())
        }
        val raw = """{"items":[
            {"target":{"type":"catalog","id":"a"},"revision":"r1"},
            {"target":{"type":"catalog","id":"a"},"revision":"r2"},
            {"target":{"type":"work","id":"work-1"},"revision":"r3"},
            {"target":{"type":"topic","id":"t"},"revision":"r4"},
            {"target":{"type":"catalog","id":""},"revision":"r5"},
            {"target":{"type":"catalog","id":"b"}},
            {"target":{"type":"catalog","id":"c"},"revision":""},
            {"target":{"type":"catalog","id":"d"},"revision":7},
            {"target":"catalog:e","revision":"r6"},
            7,
            {"target":{"type":"catalog","id":"f","extra":true},"revision":"r7","extra":1}
        ],"batches":"broken","unknown":true}"""
        val favorites = DeviceFavoritesCodec.decode(raw)
        assertEquals(listOf(catalog("a"), catalog("f")), favorites.targets)
        assertEquals(listOf("r1", "r7"), favorites.items.map { it.revision })
        assertEquals(emptyList(), favorites.batches)
        // At most 500 are read back.
        val many = (0 until 600).joinToString(",", "{\"items\":[", "]}") {
            """{"target":{"type":"catalog","id":"c-$it"},"revision":"r$it"}"""
        }
        assertEquals(500, DeviceFavoritesCodec.decode(many).items.size)
    }

    // GuestState: the earlier single `batch` envelope becomes `batches`; bad batches are dropped.
    @Test
    fun upgradesTheEarlierSingleBatchAndDropsUnreadableBatches() {
        val entry = """{"target":{"type":"catalog","id":"a"},"revision":"r1"}"""
        val legacy = DeviceFavoritesCodec.decode("""{"items":[$entry],"batch":{"accountId":"u1","requestId":"q1","entries":[$entry]}}""")
        assertEquals(listOf(DeviceFavoriteBatch("u1", "q1", listOf(DeviceFavoriteEntry(catalog("a"), "r1")))), legacy.batches)
        assertEquals(legacy, DeviceFavoritesCodec.decode("""{"items":[$entry],"batches":null,"batch":{"accountId":"u1","requestId":"q1","entries":[$entry]}}"""))
        val present = DeviceFavoritesCodec.decode("""{"items":[$entry],"batches":[],"batch":{"accountId":"u1","requestId":"q1","entries":[$entry]}}""")
        assertEquals(emptyList(), present.batches)
        val bad = DeviceFavoritesCodec.decode(
            """{"items":[],"batches":[{"accountId":"","requestId":"q","entries":[$entry]},""" +
                """{"accountId":"u","entries":[$entry]},{"accountId":"u","requestId":"q","entries":[]},""" +
                """{"accountId":"u2","requestId":"q2","entries":[$entry]}]}""",
        )
        assertEquals(listOf("u2"), bad.batches.map { it.accountId })
    }

    // pendingGuestBatch / acknowledgeGuestBatch / hasOtherGuestBatch / forgetLocalLibraryAccount (the A2b merge shape).
    @Test
    fun reservesAcknowledgesAndForgetsMergeBatches() {
        var favorites = DeviceFavorites.EMPTY
        val revisions = Revisions()
        for (n in 0 until 105) favorites = favorites.with(catalog("c-$n"), true, revisions::invoke)
        val first = favorites.pendingBatch("u1") { "q1" }
        val batch = first.batch!!
        assertEquals(100, batch.entries.size)
        assertEquals(catalog("c-104"), batch.items.first())
        // The same account replays its batch; another account reserves only the rest.
        assertSame(batch, first.favorites.pendingBatch("u1") { "unused" }.batch)
        val second = first.favorites.pendingBatch("u2") { "q2" }
        assertEquals(listOf("c-4", "c-3", "c-2", "c-1", "c-0"), second.batch!!.items.map { it.id })
        assertTrue(second.favorites.hasOtherBatch("u1"))
        assertFalse(first.favorites.hasOtherBatch("u1"))
        assertNull(second.favorites.pendingBatch("u3") { "q3" }.batch)

        // A partial acknowledgment removes the merged favorites and re-keys the rest.
        val merged = batch.items.take(60)
        val acknowledged = second.favorites.acknowledge(batch, merged) { "q1b" }
        assertEquals(45, acknowledged.items.size)
        val rest = acknowledged.batches.single { it.accountId == "u1" }
        assertEquals("q1b", rest.requestId)
        assertEquals(40, rest.entries.size)
        // An unknown (already re-keyed) batch changes nothing.
        assertSame(acknowledged, acknowledged.acknowledge(batch, merged))
        // A full acknowledgment removes the batch.
        val done = acknowledged.acknowledge(rest, rest.items)
        assertEquals(listOf("u2"), done.batches.map { it.accountId })
        assertEquals(5, done.items.size)
        // Forgetting an account keeps its reserved favorites with the guest.
        val forgotten = done.forgetAccount("u2")
        assertEquals(emptyList(), forgotten.batches)
        assertEquals(5, forgotten.items.size)
    }

    // readLocalHistory: arrays only, valid targets, first occurrence, at most 500; a parse error is empty.
    @Test
    fun readsHistoryTolerantly() {
        for (raw in listOf(null, "", "{", "{}", "\"x\"", "null")) assertEquals(emptyList(), DeviceHistory.decode(raw), raw.toString())
        val history = DeviceHistory.decode(
            """[{"type":"work","id":"${work.id}"},{"type":"catalog","id":"a"},{"type":"catalog","id":"a"},""" +
                """{"type":"work","id":"work-1"},{"type":"catalog"},{"type":"author","id":"u"},"x",""" +
                """{"type":"catalog","id":"${"c".repeat(129)}"},{"type":"catalog","id":"b","extra":1}]""",
        )
        assertEquals(listOf(work, catalog("a"), catalog("b")), history)
        val many = (0 until 600).joinToString(",", "[", "]") { """{"type":"catalog","id":"c-$it"}""" }
        assertEquals(500, DeviceHistory.decode(many).size)
    }

    // recordLocalHistory: first, no earlier copy, at most 200 written; the guest key.
    @Test
    fun recordsHistoryNewestFirstUpToTwoHundred() {
        var history = emptyList<ContentTarget>()
        for (n in 0 until 201) history = DeviceHistory.record(history, catalog("c-$n"))
        assertEquals(200, history.size)
        assertEquals(catalog("c-200"), history.first())
        assertEquals(catalog("c-1"), history.last())
        history = DeviceHistory.record(history, catalog("c-100"))
        assertEquals(catalog("c-100"), history.first())
        assertEquals(200, history.size)
        assertEquals(1, history.count { it == catalog("c-100") })
        assertSame(history, DeviceHistory.record(history, ContentTarget(ContentTargetType.WORK, "work-1")))
        assertEquals(history, DeviceHistory.decode(DeviceHistory.encode(history)))
        assertEquals("""[{"type":"work","id":"${work.id}"}]""", DeviceHistory.encode(listOf(work)))
        assertEquals("artvenn.phase4.history.guest.v1", DeviceHistory.key(null))
    }

    // work-detail.test.tsx: no history while provisional; recorded once confirmed. A work others cannot read is not recorded.
    @Test
    fun recordsOnlyConfirmedDetails() {
        assertFalse(DeviceHistory.recordable(ContentTargetType.WORK, provisional = true, available = true))
        assertTrue(DeviceHistory.recordable(ContentTargetType.WORK, provisional = false, available = true))
        assertFalse(DeviceHistory.recordable(ContentTargetType.WORK, provisional = false, available = false))
        assertTrue(DeviceHistory.recordable(ContentTargetType.CATALOG, provisional = false))
        assertFalse(DeviceHistory.recordable(ContentTargetType.CATALOG, provisional = true))
        assertFalse(DeviceHistory.recordable(ContentTargetType.UNKNOWN, provisional = false))
    }
}
