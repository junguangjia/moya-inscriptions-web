package com.artvenn.app.media

import androidx.compose.runtime.staticCompositionLocalOf
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.artvenn.app.data.SessionTransport
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import okio.buffer
import okio.source

data class OwnerWorkImageReader(val accountId: String, val revision: Long, val mediaIds: Set<String>)

internal val LocalOwnerWorkImageReader = staticCompositionLocalOf<OwnerWorkImageReader?> { null }

/** Coil gets a route and its expected owner. Only the Public API client receives the credential. */
data class OwnerWorkImage internal constructor(
    val source: String,
    val mediaId: String,
    val accountId: String,
    val revision: Long,
) {
    override fun toString(): String = "OwnerWorkImage"
}

class OwnerWorkImageFetcherFactory(private val cacheDir: File, private val transport: () -> SessionTransport) : Fetcher.Factory<OwnerWorkImage> {
    override fun create(data: OwnerWorkImage, options: Options, imageLoader: ImageLoader): Fetcher = object : Fetcher {
        override suspend fun fetch(): FetchResult {
            val session = transport()
            fun isCurrent(): Boolean = session.identity.value.let { it.accountId == data.accountId && it.revision == data.revision }
            check(isCurrent())
            if (session.identity.value.confirmedAccountId != data.accountId) session.checkIdentity().await()
            val entry = File.createTempFile("owner-work-", ".still", cacheDir)
            var opened: RandomAccessFile? = null
            var handedOff = false
            try {
                val file = RandomAccessFile(entry, "rw").also { opened = it }
                // Unlink before any bytes arrive, so cancellation and process death leave no image file.
                check(entry.delete())
                val output = object : OutputStream() {
                    override fun write(value: Int) = file.write(value)
                    override fun write(bytes: ByteArray, offset: Int, length: Int) = file.write(bytes, offset, length)
                }
                val mimeType = session.authorized { client, credential, account ->
                    check(account == data.accountId && isCurrent())
                    client.readOwnerWorkStill(data.source, data.mediaId, credential, output)
                }
                check(isCurrent())
                file.seek(0)
                val input = object : InputStream() {
                    override fun read(): Int = file.read()
                    override fun read(bytes: ByteArray, offset: Int, length: Int): Int = file.read(bytes, offset, length)
                    override fun close() = file.close()
                }
                val result = SourceFetchResult(ImageSource(input.source().buffer(), options.fileSystem), mimeType, DataSource.NETWORK)
                handedOff = true
                return result
            } finally {
                if (!handedOff) opened?.close()
                entry.delete()
            }
        }
    }
}
