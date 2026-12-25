package com.artvenn.app.storage

import com.artvenn.app.data.ReaderCaches
import com.artvenn.app.data.ReaderSnapshotStore
import coil3.network.NetworkClient
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import java.io.File
import okio.Buffer
import okio.BufferedSink
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageSafetyTest {
    @get:Rule val tmp = TemporaryFolder()

    private val roots by lazy { StorageFiles(tmp.newFolder("files"), tmp.newFolder("cache"), tmp.newFolder("private")) }
    private fun write(root: File, name: String, bytes: Int = 8) = File(root, name).also {
        it.parentFile!!.mkdirs()
        it.writeBytes(ByteArray(bytes))
    }

    @Test
    fun manualCleanupPreservesListsDraftFilesRecoveryMarkersAndUnknownData() = runTest {
        val io = Dispatchers.Unconfined
        val active = ReaderSnapshotStore({ File(roots.readers, "guest") }, io)
        val reader = ReaderCaches({ roots.files }, { roots.cache }, { active.takeIf { _ -> it == "guest" } }, { null }, io)
        val keep = listOf(
            write(roots.directory, "timeline-text.v1.json", 0),
            write(roots.readers, "guest/history.v1.json"), write(roots.readers, "user-a/favorites.v1.json"),
            write(roots.readers, "user-a/unrecognized"), write(roots.privateFiles, "standard-photo-cache/user-a/unique.image"),
            write(roots.privateFiles, "standard-publishing/recovery"), write(roots.files, "avatar-save/pending"),
            write(roots.privateFiles, "local-drafts/text"), write(roots.cache, "publishing-camera/current.jpg"),
            write(roots.inbox, "inbox.db"), write(roots.inbox, "inbox.db-journal"),
        )
        val remove = listOf(
            write(roots.readers, "guest/discover.v1.json"),
            write(roots.readers, "user-a/details.v1/" + "a".repeat(64) + ".json"),
            write(roots.images, "guest/journal"), write(roots.images, "user-a/journal"),
        )
        assertTrue(roots.creation(Meter()) >= 40L)
        assertTrue(roots.reading(Meter()) >= 16L)
        assertTrue(reader.clearDownloaded("guest"))
        assertTrue(remove.none { it.exists() })
        assertTrue(keep.all { it.exists() })
        assertEquals(0L, roots.reading(Meter()))
        assertTrue(reader.clearDownloaded("guest"))
    }

    @Test
    fun noFollowingLinksOrCountingOverTheTraversalLimit() = runTest {
        val protected = write(roots.privateFiles, "local-drafts/journal")
        roots.images.mkdirs()
        Files.createSymbolicLink(File(roots.images, "guest").toPath(), protected.parentFile!!.toPath())
        val reader = ReaderCaches({ roots.files }, { roots.cache }, { null }, { null }, Dispatchers.Unconfined)
        assertFalse(reader.clearDownloaded("guest"))
        assertTrue(protected.exists())
        val meter = Meter(1)
        meter.bytes(roots.privateFiles)
        assertFalse(meter.complete)
        assertTrue(meter.exhausted)
        // A link stops the walk before its budget runs out: trimming cannot complete it, so no shrink.
        repeat(3) { write(roots.images, "other/$it") }
        val linked = Meter(3)
        linked.bytes(File(roots.images, "guest"))
        linked.bytes(File(roots.images, "other"))
        assertFalse(linked.complete)
        assertFalse(linked.exhausted)
    }

    private suspend fun <T> response(
        length: Long?, body: NetworkResponseBody? = null, block: suspend (NetworkResponse) -> T,
    ): T {
        val headers = NetworkHeaders.Builder().apply {
            if (length != null) set("Content-Length", length.toString())
        }.build()
        val client = object : NetworkClient {
            override suspend fun <V> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> V): V =
                block(NetworkResponse(headers = headers, body = body))
        }
        return SizedImageClient(client).executeRequest(NetworkRequest("https://example.invalid/photo"), block)
    }

    @Test
    fun missingRequestAndInvalidLengthsBypassDiskAndMisstatedLengthCannotOverrun() = runTest {
        val cache = ImageDisks.attach(File(roots.images, "guest")) { "guest" }
        val body = object : NetworkResponseBody {
            override suspend fun writeTo(sink: BufferedSink) { sink.writeUtf8("image") }
            override suspend fun writeTo(fileSystem: FileSystem, path: Path) = error("No direct disk write")
            override fun close() = Unit
        }
        try {
            assertNull(cache.openEditor("direct"))
            for (length in listOf(0L, -1L, IMAGE_BYTES + 1)) response(length, body) { answer ->
                assertNull(cache.openEditor("unknown"))
                val buffer = Buffer()
                requireNotNull(answer.body).writeTo(buffer)
                assertEquals("image", buffer.readUtf8())
            }
            response(2L, body) { answer ->
                val edit = requireNotNull(cache.openEditor("longer"))
                val failure = runCatching { requireNotNull(answer.body).writeTo(FileSystem.SYSTEM, edit.data) }.exceptionOrNull()
                assertTrue(failure is java.io.IOException)
                assertTrue(edit.data.toFile().length() <= 2L)
                edit.abort()
            }
            assertNull(cache.openSnapshot("longer"))
        } finally {
            cache.shutdown()
        }
    }

    @Test
    fun unknownSizesCacheSmallImagesAndDeliverOverflowOnceWithoutWritingPastTheReservation() = runTest {
        val cache = ImageDisks.attach(File(roots.images, "guest")) { "guest" }
        try {
            for (count in listOf(1, 17)) {
                val chunk = ByteArray(65_536) { 73 }
                var reads = 0
                val body = object : NetworkResponseBody {
                    override suspend fun writeTo(sink: BufferedSink) {
                        reads++
                        repeat(count) { sink.write(chunk) }
                    }
                    override suspend fun writeTo(fileSystem: FileSystem, path: Path) = error("Use the bounded sink")
                    override fun close() = Unit
                }
                response(null, body) { answer ->
                    val edit = requireNotNull(cache.openEditor("unknown-$count"))
                    edit.metadata.toFile().writeText("m")
                    val guarded = requireNotNull(answer.body)
                    guarded.writeTo(FileSystem.SYSTEM, edit.data)
                    assertTrue(edit.data.toFile().length() <= MIB)
                    val result = edit.commitAndOpenSnapshot()
                    if (count == 1) {
                        requireNotNull(result).use { assertEquals(chunk.size.toLong(), it.data.toFile().length()) }
                    } else {
                        assertNull(result)
                        assertNull(cache.openSnapshot("unknown-$count"))
                        val decoded = Buffer()
                        guarded.writeTo(decoded)
                        assertEquals(chunk.size.toLong() * count, decoded.size)
                        assertTrue(decoded.readByteArray().all { it == 73.toByte() })
                    }
                    assertEquals(1, reads)
                }
            }
        } finally {
            cache.shutdown()
        }
    }

    @Test
    fun concurrentEditorsAndRevalidationShareReservationsAndReleaseOnAbort() = runTest {
        val cache = ImageDisks.attach(File(roots.images, "guest")) { "guest" }
        try {
            response(1L) {
                val seed = requireNotNull(cache.openEditor("seed"))
                seed.metadata.toFile().writeText("m")
                seed.data.toFile().writeText("x")
                seed.commit()
            }
            val first = response(80 * MIB) { requireNotNull(cache.openEditor("first")) }
            response(80 * MIB) {
                assertNull(cache.openEditor("second"))
                assertNull(requireNotNull(cache.openSnapshot("seed")).closeAndOpenEditor())
            }
            first.abort()
            response(80 * MIB) { requireNotNull(cache.openEditor("second")).abort() }
            response(1L) {
                val tooLarge = requireNotNull(cache.openEditor("bad"))
                tooLarge.data.toFile().writeBytes(ByteArray(70_000))
                tooLarge.commit()
                assertNull(cache.openSnapshot("bad"))
            }
        } finally {
            cache.shutdown()
        }
    }

    @Test
    fun lateImageCommitCannotReturnAfterIdentityRotationOrManualClear() = runTest {
        val guest = File(roots.images, "guest")
        roots.images.mkdirs()
        var current = "guest"
        val cache = ImageDisks.attach(guest) { current }
        try {
            val old = response(9L) { requireNotNull(cache.openEditor("test")) }
            old.data.toFile().writeText("synthetic")
            current = "user-b"
            response(9L) { assertNull(cache.openEditor("blocked")) }
            old.commit()
            current = "guest"
            assertNull(cache.openSnapshot("test"))
            val pending = response(9L) { requireNotNull(cache.openEditor("second")) }
            cache.clear()
            pending.commit()
            assertNull(cache.openSnapshot("second"))
        } finally {
            cache.shutdown()
        }
    }

    @Test
    fun eighteenRoundsHandOffOneImagePoolWithSparseFilesAndProtectTheOtherBudgets() = runTest {
        roots.images.mkdirs()
        val identities = listOf("guest", "user-a", "user-b", "user-c")
        var current = ""
        var logical = 0L
        repeat(18) { round ->
            current = identities[round % identities.size]
            val disk = ImageDisks.attach(File(roots.images, current)) { current }
            try {
                repeat(6) { index ->
                    val edit = response(19 * MIB) { requireNotNull(disk.openEditor("entry-$index")) }
                    edit.metadata.toFile().writeBytes(byteArrayOf(1))
                    java.io.RandomAccessFile(edit.data.toFile(), "rw").use { it.setLength(19 * MIB) }
                    edit.commit()
                    logical += 19 * MIB
                }
                assertTrue(Meter().bytes(roots.images) <= IMAGE_BYTES)
            } finally {
                disk.shutdown()
            }
        }
        assertEquals(192 * MIB, CACHE_BYTES)
        assertTrue(logical > 10 * CACHE_BYTES)
    }

    private fun sparse(root: File, name: String, size: Long): File = write(root, name, 0).also {
        java.io.RandomAccessFile(it, "rw").use { file -> file.setLength(size) }
    }

    private suspend fun putImage(cache: coil3.disk.DiskCache, key: String, size: Long) {
        response(size) {
            val editor = requireNotNull(cache.openEditor(key))
            editor.metadata.toFile().writeText("m")
            java.io.RandomAccessFile(editor.data.toFile(), "rw").use { file -> file.setLength(size) }
            editor.commit()
        }
    }

    private fun disposable(): Long {
        val meter = Meter()
        val result = meter.bytes(roots.images) + roots.reading(meter) +
            meter.bytes(roots.inbox) + meter.bytes(roots.directory)
        assertTrue(meter.complete)
        return result
    }

    @Test
    fun aggregatePressureTrimsThroughCoilAndKeepsTheMostRecentlyUsedAfterRestart() = runTest {
        val home = File(roots.images, "guest")
        val old = ImageDisks.attach(home) { "guest" }
        try {
            repeat(6) { putImage(old, "entry-$it", 20 * MIB) }
            requireNotNull(old.openSnapshot("entry-0")).close()
        } finally {
            old.shutdown()
        }
        for (id in listOf("guest", "other")) {
            repeat(16) { index ->
                sparse(roots.readers, "$id/details.v1/" + index.toString().padStart(64, '0') + ".json", MIB / 2)
            }
        }
        sparse(roots.readers, "guest/discover.v1.json", 2 * MIB)
        sparse(roots.readers, "guest/inscriptions-first-page.v1.json", MIB)
        sparse(roots.readers, "guest/calligraphy-first-page.v1.json", MIB)
        sparse(roots.directory, "timeline-text.v1.json", MIB)
        sparse(roots.inbox, "reading.db", 14 * MIB)
        sparse(roots.inbox, "reading.db-journal", 14 * MIB)
        sparse(roots.inbox, "summaries/page", 2 * MIB)
        assertTrue(disposable() in 171 * MIB until RECLAIM_AT)
        var checks = 0
        val budget = CachePressure(this, { checks++; roots }, { "guest" }, { error("Image trim is enough") },
            { error("Keep the inbox") })
        val cache = ImageDisks.attach(home, budget) { "guest" }
        try {
            assertEquals(0, checks)
            budget.start()
            assertFalse(budget.reserve(MIB))
            assertFalse(budget.canStorePrivate())
            testScheduler.advanceUntilIdle()
            assertTrue(budget.canStorePrivate())
            assertEquals(1, checks)
            putImage(cache, "latest", 6 * MIB)
            assertTrue(disposable() >= RECLAIM_AT)
            testScheduler.advanceUntilIdle()
            assertTrue(disposable() <= RECLAIM_TO)
            assertTrue(cache.size > 80 * MIB)
            assertEquals(IMAGE_BYTES, cache.maxSize)
            assertNull(cache.openSnapshot("entry-1"))
            requireNotNull(cache.openSnapshot("entry-0")).close()
            requireNotNull(cache.openSnapshot("latest")).close()
            putImage(cache, "continued", MIB)
            testScheduler.advanceUntilIdle()
            assertEquals(2, checks)
        } finally {
            cache.shutdown()
        }
    }

    @Test
    fun idleTrimNeverReopensALiveSnapshotOrEditorAndUnderstandsColdJournals() = runTest {
        val home = File(roots.images, "guest")
        val cache = ImageDisks.attach(home) { "guest" }
        try {
            repeat(4) { putImage(cache, "row-$it", 8 * MIB) }
            requireNotNull(cache.openSnapshot("row-0")).use { lease ->
                assertEquals(0L, ImageDisks.trim(home, MIB))
                assertEquals(8 * MIB, lease.data.toFile().length())
            }
            val edit = response(MIB) { requireNotNull(cache.openEditor("next")) }
            assertEquals(0L, ImageDisks.trim(home, MIB))
            edit.abort()
        } finally {
            cache.shutdown()
        }
        assertTrue(ImageDisks.trim(home, MIB) >= MIB)
        val reopened = ImageDisks.attach(home) { "guest" }
        try {
            assertNull(reopened.openSnapshot("row-1"))
            requireNotNull(reopened.openSnapshot("row-0")).close()
        } finally {
            reopened.shutdown()
        }
    }

    @Test
    fun exactThresholdAccountsForSummariesAndReclaimsPublicFilesThenOnlyViaDatabaseOwner() = runTest {
        val keep = listOf(
            sparse(roots.images, "guest/unrecognized", 127 * MIB),
            sparse(roots.inbox, "summaries/preview", 2 * MIB),
            write(roots.directory, "timeline-text.v1.json", 0),
            write(roots.inbox, "revoked", 0),
            write(roots.readers, "guest/history.v1.json"), write(roots.readers, "other/favorites.v1.json"),
            write(roots.privateFiles, "local-drafts/unsent"), write(roots.privateFiles, "standard-publishing/recovery"),
            write(roots.files, "avatar-save/pending"), write(roots.readers, "other/profile-display.v1.json1.tmp", 0),
            sparse(roots.readers, "guest/discover.v1.json", 2 * MIB),
            sparse(roots.readers, "guest/inscriptions-first-page.v1.json", MIB),
        )
        val database = sparse(roots.inbox, "reading.db", 24 * MIB)
        for (id in listOf("guest", "other")) {
            repeat(16) { index ->
                sparse(roots.readers, "$id/details.v1/" + index.toString().padStart(64, '0') + ".json", MIB / 2)
            }
        }
        val cold = listOf(
            sparse(roots.readers, "other/discover.v1.json", 2 * MIB),
            sparse(roots.readers, "other/inscriptions-first-page.v1.json", MIB),
            sparse(roots.readers, "other/calligraphy-first-page.v1.json", MIB),
        )
        val stores = mutableMapOf<String, ReaderSnapshotStore>()
        var calls = 0
        val budget = CachePressure(this, { roots }, { "guest" }, { id ->
            stores.getOrPut(id) { ReaderSnapshotStore({ File(roots.readers, id) }, Dispatchers.Unconfined) }
        }, {
            calls++
            java.io.RandomAccessFile(database, "rw").use { it.setLength(18 * MIB) }
            true
        })
        assertEquals(RECLAIM_AT, disposable())
        budget.start()
        testScheduler.advanceUntilIdle()
        assertEquals(1, calls)
        assertTrue(cold.none { it.exists() })
        assertTrue(keep.all { it.exists() })
        assertEquals(1, File(roots.readers, "guest/details.v1").listFiles()!!.size)
        assertTrue(disposable() <= RECLAIM_TO)
    }

    @Test
    fun noGrowthOnFailureNoSpinAndConcurrentReservationsUseOneCeiling() = runTest {
        val file = sparse(roots.inbox, "reading.db", CACHE_BYTES)
        var now = 0L
        var attempts = 0
        val budget = CachePressure(this, { roots }, { "guest" }, { error("No snapshots") },
            { attempts++; false }, { now })
        budget.start()
        testScheduler.advanceUntilIdle()
        repeat(40) {
            assertFalse(budget.reserve(MIB))
            budget.privateWrite()
        }
        testScheduler.advanceUntilIdle()
        assertEquals(1, attempts)
        assertTrue(file.delete())
        now += 16_000_000_000L
        assertFalse(budget.reserve(MIB))
        testScheduler.advanceUntilIdle()
        assertTrue(budget.reserve(100 * MIB))
        assertFalse(budget.reserve(100 * MIB))
        budget.finish(100 * MIB, 0)
        assertTrue(budget.reserve(100 * MIB))
        budget.finish(100 * MIB, 0)
        testScheduler.advanceUntilIdle()
        assertEquals(1, attempts)
    }

    @Test
    fun moreSmallImagesThanOneWalkMayVisitAreTrimmedThroughCoilAndWritesResume() = runTest {
        val home = File(roots.images, "guest")
        val plain = coil3.disk.DiskCache.Builder().directory(home.toOkioPath()).maxSizeBytes(IMAGE_BYTES).build()
        try {
            repeat(8_400) { index ->
                val editor = requireNotNull(plain.openEditor("small-$index"))
                editor.metadata.toFile().writeText("m")
                editor.data.toFile().writeText("x")
                editor.commit()
            }
        } finally {
            plain.shutdown()
        }
        val walk = Meter()
        walk.bytes(roots.images)
        assertTrue(walk.exhausted)
        var checks = 0
        val budget = CachePressure(this, { checks++; roots }, { "guest" },
            { error("Image trim is enough") }, { error("Keep the inbox") })
        budget.start()
        testScheduler.advanceUntilIdle()
        assertEquals(1, checks)
        assertTrue(budget.reserve(MIB))
        assertTrue(budget.canStorePrivate())
        val after = Meter()
        after.bytes(roots.images)
        assertTrue(after.complete)
    }

    @Test
    fun incompleteTraversalRefusesNewReservationsWithoutFollowingLinks() = runTest {
        val held = sparse(roots.privateFiles, "local-drafts/journal", 8)
        roots.images.mkdirs()
        Files.createSymbolicLink(File(roots.images, "guest").toPath(), held.parentFile!!.toPath())
        var calls = 0
        val budget = CachePressure(this, { calls++; roots }, { "guest" },
            { error("Must not scan reader stores") }, { error("Must not touch database") })
        budget.start()
        testScheduler.advanceUntilIdle()
        repeat(10) { assertFalse(budget.reserve(1)) }
        testScheduler.advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(8L, held.length())
    }
}
