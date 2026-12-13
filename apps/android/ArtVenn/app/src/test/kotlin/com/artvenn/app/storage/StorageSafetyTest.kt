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
}
