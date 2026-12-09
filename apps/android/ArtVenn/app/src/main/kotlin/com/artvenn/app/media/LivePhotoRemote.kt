package com.artvenn.app.media

import com.artvenn.app.data.SessionTransport
import com.artvenn.model.PublishedLivePhoto
import com.artvenn.model.PublishedMotionSource
import io.ktor.client.HttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import java.io.File
import java.io.FileDescriptor
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Both clients reuse the graph's existing no-redirect Public API connection pool. */
class LivePhotoRemote(
    private val anonymousHttp: () -> HttpClient,
    private val transport: () -> SessionTransport,
    private val io: CoroutineDispatcher,
    private val expectedAccountId: String?,
    private val readerIsCurrent: () -> Boolean,
) {
    internal suspend fun prepare(
        directory: File,
        photo: PublishedLivePhoto,
        consume: suspend (FileDescriptor) -> Unit,
    ) = withContext(io) {
        check(readerIsCurrent())
        val entry = File.createTempFile("live-", ".mp4", directory)
        try {
            RandomAccessFile(entry, "rw").use { file ->
                // Android can read the open inode by fd. Unlink it before downloading so that
                // even process death leaves no playable file behind in the app's cache.
                check(entry.delete())
                val write: suspend (Long?, ByteReadChannel) -> Unit = { length, channel ->
                    file.writeMotion(length, channel)
                }
                when (val source = photo.source) {
                    is PublishedMotionSource.Relay -> {
                        val session = transport()
                        session.read { api, credential ->
                            check(readerIsCurrent() && session.identity.value.accountId == expectedAccountId)
                            api.readPublishedWorkMotion(source, credential, write)
                            check(session.identity.value.accountId == expectedAccountId)
                        }
                    }
                    is PublishedMotionSource.UnsignedUrl -> anonymousHttp().prepareGet(source.url) {
                        accept(MP4)
                    }.execute { response ->
                        check(response.status == HttpStatusCode.OK && response.contentType()?.withoutParameters() == MP4)
                        val length = response.headers[HttpHeaders.ContentLength]?.let { checkNotNull(it.toLongOrNull()) }
                        write(length, response.bodyAsChannel())
                    }
                }
                check(readerIsCurrent())
                consume(file.fd)
            }
        } finally {
            entry.delete()
        }
    }

    private suspend fun RandomAccessFile.writeMotion(length: Long?, channel: ByteReadChannel) {
        check(length == null || length in 1..MAX_MOTION_BYTES)
        setLength(0)
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = channel.readAvailable(buffer, 0, buffer.size)
            if (count == -1) break
            total += count
            check(total <= MAX_MOTION_BYTES && (length == null || total <= length))
            write(buffer, 0, count)
        }
        check(total > 0 && (length == null || total == length))
    }

    private companion object {
        val MP4 = ContentType("video", "mp4")

        // Published motion is capped by the renderer at 30 seconds and a 1920px long edge.
        // Bound the temporary file even when a response omits or misstates its Content-Length.
        const val MAX_MOTION_BYTES = 256L * 1024 * 1024
    }
}
