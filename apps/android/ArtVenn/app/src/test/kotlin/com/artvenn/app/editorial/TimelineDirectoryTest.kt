package com.artvenn.app.editorial

import com.artvenn.app.data.ReaderSnapshotStore
import com.artvenn.app.data.TimelineDirectory
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.app.storage.CachePressure
import com.artvenn.app.storage.StorageFiles
import com.artvenn.model.CatalogMedia
import com.artvenn.model.MediaKind
import com.artvenn.model.Timeline
import com.artvenn.model.TimelineEntry
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TimelineDirectoryTest {
    @get:Rule val directory = TemporaryFolder()

    private fun entry(id: String) = TimelineEntry(
        id, id, id, "商", "year", -1200, -1200, null, false, true, null, null, null, null, null, null, null,
    )

    @Test
    fun directoryDoesNotPersistMediaAndKeepsSameYearOrderAndShape() = runTest {
        val store = ReaderSnapshotStore({ directory.root }, StandardTestDispatcher(testScheduler))
        val image = CatalogMedia("media", MediaKind.IMAGE, "https://example.invalid/display", "合成插图", 200, 400)
        val live = Timeline(listOf(entry("plain"), entry("pictured").copy(media = image)))
        val projected = TimelineDirectory.from(live, 1_000)
        store.saveTimelineDirectory(projected) { true }
        val text = directory.root.listFiles().orEmpty().single().readText()
        assertFalse("example.invalid" in text)
        assertFalse("合成插图" in text)
        assertFalse("counts" in text)
        val disk = checkNotNull(store.readTimelineDirectory())
        assertTrue(disk.timeline.entries.all { it.media == null })
        val shown = TimelineIndex(disk.timeline, disk.portraits)
        assertEquals(TimelineIndex(live).folded.map { it.key }, shown.folded.map { it.key })
        val first = shown.folded.filterIsInstance<TimelineRow.Entry>().first()
        assertEquals("pictured", first.entry.id)
        assertEquals(true, first.projectedPortrait)
        val reader = DiscussionReader(null, 0, null)
        val preview = TimelineSnapshot(reader, 0, shown, 1_000)
        assertFalse(preview.isFresh(1_000))
        assertTrue(preview.canShow(reader, 0, 1_000 + 300_000L))
        assertTrue(preview.canShow(reader, 0, 1_000 + 90L * 86_400_000))
        assertFalse(preview.canShow(reader.copy(revision = 1), 0, 1_000))
        assertFalse(preview.canShow(reader, 1, 1_000))
    }

    @Test
    fun invalidationAndCorruptionProtectTheOtherReadersAndOtherSnapshotFiles() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val one = ReaderSnapshotStore({ File(directory.root, "one") }, io)
        val two = ReaderSnapshotStore({ File(directory.root, "two") }, io)
        val first = TimelineDirectory.from(Timeline(listOf(entry("first"))), 1_000)
        one.saveTimelineDirectory(first) { false }
        assertNull(one.readTimelineDirectory())
        one.saveTimelineDirectory(first) { true }
        assertNull(two.readTimelineDirectory())
        val file = File(directory.root, "one").listFiles().orEmpty().single()
        file.writeText("broken")
        assertNull(one.readTimelineDirectory())
        file.writeBytes(ByteArray(ReaderSnapshotStore.MAX_LIST_BYTES + 1))
        assertNull(one.readTimelineDirectory())
        // A corrupt replacement must still block the older asset.
        assertTrue(file.exists())
        one.saveTimelineDirectory(first) { true }
        one.saveTimelineDirectory(null) { true }
        assertNull(one.readTimelineDirectory())
    }

    @Test
    fun aRowWithdrawnWhileTheSharedBudgetRefusesIsGoneFromDisk() = runTest {
        val store = ReaderSnapshotStore({ File(directory.root, "one") }, Dispatchers.Unconfined)
        val first = TimelineDirectory.from(Timeline(listOf(entry("first"), entry("withdrawn"))), 1_000)
        val second = TimelineDirectory.from(Timeline(listOf(entry("first"))), 2_000)
        assertTrue(store.saveTimelineDirectory(first) { true })
        val roots = StorageFiles(directory.newFolder("files"), directory.newFolder("cache"), directory.newFolder("private"))
        val pool = CachePressure(backgroundScope, { roots }, { "guest" }, { error("No reader stores") }, { error("No inbox") })
        store.pressure = pool
        // Until the first scan completes, the shared budget refuses every reservation.
        pool.start()
        assertFalse(pool.reserve(1))
        assertTrue(store.saveTimelineDirectory(second) { true })
        // A cold start reads only the disk: the withdrawn row must not come back.
        val cold = ReaderSnapshotStore({ File(directory.root, "one") }, Dispatchers.Unconfined)
        assertEquals(listOf("first"), checkNotNull(cold.readTimelineDirectory()).timeline.entries.map { it.id })
    }

    @Test
    fun largeDirectorySurvivesRestartAndRejectedReplacement() = runTest {
        val store = ReaderSnapshotStore({ directory.root }, Dispatchers.Unconfined)
        val rows = List(5_001) { entry("entry-$it") }
        val large = TimelineDirectory.from(Timeline(rows), 1L)
        assertTrue(store.saveTimelineDirectory(large) { true })
        assertTrue(directory.root.listFiles().orEmpty().single().length() > 1024 * 1024)
        val invalid = TimelineDirectory.from(Timeline(listOf(entry("x").copy(title = "https://example.invalid"))), 2L)
        assertFalse(store.saveTimelineDirectory(invalid) { true })
        val cold = ReaderSnapshotStore({ directory.root }, Dispatchers.Unconfined)
        assertEquals(rows, cold.readTimelineDirectory()?.timeline?.entries)
        val counts = com.artvenn.model.TimelinePostCounts(rows.associate { it.id to 1L })
        assertEquals(rows.size, counts.counts.size)
    }
}
