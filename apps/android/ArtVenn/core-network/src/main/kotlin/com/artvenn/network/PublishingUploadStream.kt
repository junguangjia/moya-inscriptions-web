package com.artvenn.network

import io.ktor.http.ContentType
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The source is reopened only for the caller's selected, complete upload attempt. */
internal class PublishingUploadStream(
    override val contentLength: Long,
    private val open: () -> InputStream,
    private val bytesSent: (Long) -> Unit,
) : OutgoingContent.WriteChannelContent() {
    override val contentType: ContentType get() = ContentType.Application.OctetStream

    override suspend fun writeTo(channel: ByteWriteChannel): Unit = withContext(Dispatchers.IO) {
        open().use { source ->
            val buffer = ByteArray(64 * 1024)
            var sent = 0L
            while (sent < contentLength) {
                val count = source.read(buffer, 0, minOf(buffer.size.toLong(), contentLength - sent).toInt())
                if (count <= 0) throw IOException("The prepared publishing component changed")
                channel.writeFully(buffer, 0, count)
                sent += count
                bytesSent(sent)
            }
            if (source.read() != -1) throw IOException("The prepared publishing component changed")
        }
    }
}
