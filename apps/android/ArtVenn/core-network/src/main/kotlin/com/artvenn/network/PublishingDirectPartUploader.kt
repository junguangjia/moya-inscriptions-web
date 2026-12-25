package com.artvenn.network

import com.artvenn.model.PUBLISHING_DIRECT_MAX_BYTES
import com.artvenn.model.PUBLISHING_DIRECT_MAX_PARTS
import com.artvenn.model.PUBLISHING_DIRECT_PART_BYTES
import com.artvenn.model.PUBLISHING_DIRECT_SMALL_PART_BYTES
import com.artvenn.model.PublishingSignedPart
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** All source bytes reached the request channel, but storage has not acknowledged the part. */
public class OriginalPartReceiptTimeout : IOException("Original photo part receipt timed out")

/** A dedicated credential-free client; no Backend identity or observer reaches storage. */
public class PublishingDirectPartUploader(
    private val client: () -> HttpClient,
    developmentBackendOrigin: String? = null,
) {
    private val developmentOrigin = developmentBackendOrigin
        ?.let { runCatching { URI(it) }.getOrNull() }
        ?.takeIf { it.scheme == "http" && it.rawUserInfo == null }
        ?.takeIf { it.host == InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)).hostAddress }

    public suspend fun put(
        part: PublishingSignedPart, file: File, sourceLength: Long, offset: Long, length: Long,
        partBytes: Long, bytesSent: (Long) -> Unit = {},
    ) {
        require(sourceLength in 1..PUBLISHING_DIRECT_MAX_BYTES)
        require(partBytes == PUBLISHING_DIRECT_PART_BYTES || partBytes == PUBLISHING_DIRECT_SMALL_PART_BYTES)
        require(sourceLength <= partBytes * PUBLISHING_DIRECT_MAX_PARTS)
        require(length in 1..partBytes && offset in 0..(sourceLength - length))
        require(offset % partBytes == 0L && length == minOf(partBytes, sourceLength - offset))
        validateDestination(part.url)
        val partBody = OriginalPartBody(file, sourceLength, offset, length, bytesSent)
        var receivedResponse = false
        try {
            val response = client().request(part.url) {
                method = HttpMethod.Put
                timeout {
                    connectTimeoutMillis = 10_000
                    socketTimeoutMillis = 90_000
                    // Keep connection and socket inactivity limits while a slow part is still flowing.
                    requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                }
                setBody(partBody)
            }
            receivedResponse = true
            val accepted = response.status.isSuccess()
            response.bodyAsChannel().cancel(null)
            if (!accepted) throw IOException("Original photo part was refused")
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            // Provider clients can embed an authorizing URL or provider error in exceptions.
            if (!receivedResponse && partBody.written && failure !is ConnectTimeoutException && failure is SocketTimeoutException) {
                throw OriginalPartReceiptTimeout()
            }
            throw IOException("Original photo part upload failed")
        }
    }

    private fun validateDestination(url: String) {
        val destination = try {
            URI(url)
        } catch (_: Exception) {
            throw IOException("Invalid original photo upload destination")
        }
        val host = destination.host?.lowercase()
        val allowedScheme = destination.scheme == "https" ||
            destination.scheme == "http" && developmentOrigin?.let {
                host == it.host && destination.effectiveHttpPort() == it.effectiveHttpPort()
            } == true
        if (!allowedScheme || host == null || destination.rawUserInfo != null ||
            destination.rawFragment != null || destination.rawPath.isNullOrEmpty()
        ) throw IOException("Invalid original photo upload destination")
    }

    private fun URI.effectiveHttpPort(): Int = port.takeUnless { it == -1 } ?: 80
}

private class OriginalPartBody(
    private val file: File,
    private val sourceLength: Long,
    private val offset: Long,
    override val contentLength: Long,
    private val bytesSent: (Long) -> Unit,
) : OutgoingContent.WriteChannelContent() {
    override val contentType: ContentType get() = ContentType.Application.OctetStream
    @Volatile var written: Boolean = false
        private set

    override suspend fun writeTo(channel: ByteWriteChannel): Unit = withContext(Dispatchers.IO) {
        RandomAccessFile(file, "r").use { source ->
            if (source.length() != sourceLength) throw IOException("Original photo source changed")
            source.seek(offset)
            val buffer = ByteArray(64 * 1024)
            var sent = 0L
            while (sent < contentLength) {
                val count = source.read(buffer, 0, minOf(buffer.size.toLong(), contentLength - sent).toInt())
                if (count < 1) throw IOException("Original photo source changed")
                channel.writeFully(buffer, 0, count)
                sent += count
                bytesSent(sent)
            }
        }
        written = true
    }
}
