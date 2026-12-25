package com.artvenn.network

import com.artvenn.model.PUBLISHING_DIRECT_MAX_BYTES
import com.artvenn.model.PUBLISHING_DIRECT_MAX_PARTS
import com.artvenn.model.PUBLISHING_DIRECT_PART_BYTES
import com.artvenn.model.PUBLISHING_DIRECT_SMALL_PART_BYTES
import com.artvenn.model.PublishingSignedPart
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class PublishingDirectPartUploaderTest {
    @Test
    fun onlyAFullWriteWithMissingResponseAllowsReconciliation() = runBlocking {
        val file = File.createTempFile("part-timeout", ".image")
        try {
            file.writeBytes(ByteArray(131_072))
            val part = PublishingSignedPart("https://storage.example.invalid/part", "2026-12-06T15:00:00Z")
            var attempts = 0
            val engine = MockEngine { request ->
                val attempt = ++attempts
                if (attempt == 2) {
                    // A failed producer must close its test channel. MockEngine's
                    // byte-array collector waits for EOF when the producer fails.
                    val channel = ByteChannel(autoFlush = true)
                    try {
                        (request.body as OutgoingContent.WriteChannelContent).writeTo(channel)
                    } finally {
                        channel.cancel(null)
                    }
                } else if (attempt != 1) request.body.toByteArray()
                when (attempt) {
                    4 -> respond("", HttpStatusCode.Forbidden)
                    5 -> throw CancellationException("cancelled")
                    else -> throw SocketTimeoutException(part.url)
                }
            }
            HttpClient(engine) { configureForPublicApi() }.use { client ->
                val uploader = PublishingDirectPartUploader({ client })
                suspend fun put(progress: (Long) -> Unit = {}) {
                    kotlinx.coroutines.withTimeout(5_000) {
                        uploader.put(part, file, file.length(), 0, file.length(), PUBLISHING_DIRECT_SMALL_PART_BYTES, progress)
                    }
                }
                assertFalse(assertFailsWith<IOException> { put() } is OriginalPartReceiptTimeout)
                assertFalse(assertFailsWith<IOException> {
                    put { if (it < file.length()) throw SocketTimeoutException("incomplete") }
                } is OriginalPartReceiptTimeout)
                val lost = assertFailsWith<IOException> { put() }
                // Coroutine stack recovery can copy an exception across withTimeout.
                generateSequence<Throwable>(lost) { it.cause }.forEach {
                    assertIs<OriginalPartReceiptTimeout>(it)
                    assertFalse(it.toString().contains(part.url))
                }
                assertFalse(assertFailsWith<IOException> { put() } is OriginalPartReceiptTimeout)
                assertFailsWith<CancellationException> { put() }
                assertEquals(5, attempts)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun developmentPartCanOnlyReachTheConfiguredLoopbackListener() = runBlocking {
        val file = File.createTempFile("original-part", ".image")
        try {
            file.writeBytes(byteArrayOf(42))
            val ports = mutableListOf<Int>()
            val engine = MockEngine { request ->
                ports += request.url.port
                respond("", HttpStatusCode.NoContent)
            }
            HttpClient(engine) { configureForPublicApi() }.use { client ->
                val uploader = PublishingDirectPartUploader({ client }, "http://127.0.0.1:3001")
                val expiry = "2026-12-06T15:00:00Z"
                assertFailsWith<IOException> {
                    uploader.put(PublishingSignedPart("http://127.0.0.1:3002/photo", expiry), file, 1, 0, 1, PUBLISHING_DIRECT_PART_BYTES)
                }
                uploader.put(PublishingSignedPart("http://127.0.0.1:3001/photo", expiry), file, 1, 0, 1, PUBLISHING_DIRECT_PART_BYTES)
                assertEquals(listOf(3001), ports)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun providerReceivesOnlyTheSignedPartAndNoBackendCredentials() = runBlocking {
        val tail = byteArrayOf(85, -12, 41)
        val file = File.createTempFile("original-part", ".image")
        try {
            RandomAccessFile(file, "rw").use {
                it.seek(PUBLISHING_DIRECT_PART_BYTES)
                it.write(tail)
            }
            val requestUrls = mutableListOf<String>()
            val engine = MockEngine { request ->
                assertEquals(HttpMethod.Put, request.method)
                val timeouts = requireNotNull(request.getCapabilityOrNull(HttpTimeoutCapability))
                assertEquals(10_000L, timeouts.connectTimeoutMillis)
                assertEquals(90_000L, timeouts.socketTimeoutMillis)
                assertEquals(HttpTimeoutConfig.INFINITE_TIMEOUT_MS, timeouts.requestTimeoutMillis)
                assertNull(request.headers[HttpHeaders.Authorization])
                assertNull(request.headers[HttpHeaders.Cookie])
                assertNull(request.headers["x-author-account"])
                assertEquals(3L, request.body.contentLength)
                assertContentEquals(tail, request.body.toByteArray())
                requestUrls += request.url.toString()
                respond("", HttpStatusCode.OK)
            }
            val part = PublishingSignedPart("https://storage.example.invalid/source?partNumber=2", "2026-12-06T15:00:00Z")
            HttpClient(engine) { configureForPublicApi() }.use { client ->
                PublishingDirectPartUploader({ client }).put(
                    part, file, file.length(), PUBLISHING_DIRECT_PART_BYTES, 3, PUBLISHING_DIRECT_PART_BYTES,
                )
            }
            assertEquals(listOf(part.url), requestUrls)
            assertEquals("PublishingSignedPart", part.toString())
        } finally {
            file.delete()
        }
    }

    @Test
    fun smallPartsSendOnlyTheRequestedRangeAndRejectInvalidPlansBeforeConnecting() = runBlocking {
        val size = PUBLISHING_DIRECT_SMALL_PART_BYTES
        val file = File.createTempFile("small-original-part", ".image")
        try {
            val middle = ByteArray(size.toInt()) { (it % 251).toByte() }
            val tail = byteArrayOf(85, -12, 41)
            RandomAccessFile(file, "rw").use {
                it.seek(size)
                it.write(middle)
                it.write(tail)
            }
            var calls = 0
            val engine = MockEngine { request ->
                val expected = if (calls++ == 0) middle else tail
                assertEquals(expected.size.toLong(), request.body.contentLength)
                assertContentEquals(expected, request.body.toByteArray())
                respond("", HttpStatusCode.OK)
            }
            val part = PublishingSignedPart("https://storage.example.invalid/source", "2026-12-06T15:00:00Z")
            HttpClient(engine) { configureForPublicApi() }.use { client ->
                val uploader = PublishingDirectPartUploader({ client })
                val total = file.length()
                assertFailsWith<IllegalArgumentException> { uploader.put(part, file, total, 1, size, size) }
                assertFailsWith<IllegalArgumentException> { uploader.put(part, file, total, 0, size - 1, size) }
                assertFailsWith<IllegalArgumentException> { uploader.put(part, file, total, 2 * size, 2, size) }
                assertFailsWith<IllegalArgumentException> { uploader.put(part, file, total, 0, 2 * size, 2 * size) }
                assertFailsWith<IllegalArgumentException> {
                    uploader.put(part, file, size * PUBLISHING_DIRECT_MAX_PARTS + 1, 0, size, size)
                }
                assertFailsWith<IllegalArgumentException> {
                    uploader.put(
                        part, file, PUBLISHING_DIRECT_MAX_BYTES + 1, 0, PUBLISHING_DIRECT_PART_BYTES, PUBLISHING_DIRECT_PART_BYTES,
                    )
                }
                assertEquals(0, calls)
                uploader.put(part, file, total, size, size, size)
                uploader.put(part, file, total, 2 * size, 3, size)
                assertEquals(2, calls)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun refusesNonDevelopmentHttpAndDoesNotFollowProviderRedirects() = runBlocking {
        val file = File.createTempFile("original-part", ".image")
        try {
            file.writeBytes(byteArrayOf(42))
            var requests = 0
            val engine = MockEngine {
                requests++
                respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://other.example.invalid/source"))
            }
            HttpClient(engine) { configureForPublicApi() }.use { client ->
                val put = PublishingDirectPartUploader({ client })
                val expiry = "2026-12-06T15:00:00Z"
                assertFailsWith<IOException> {
                    put.put(PublishingSignedPart("http://127.0.0.1/photo", expiry), file, 1, 0, 1, PUBLISHING_DIRECT_PART_BYTES)
                }
                assertEquals(0, requests)
                assertFailsWith<IOException> {
                    put.put(
                        PublishingSignedPart("https://storage.example.invalid/source", expiry), file, 1, 0, 1, PUBLISHING_DIRECT_PART_BYTES,
                    )
                }
                assertEquals(1, requests)
            }
        } finally {
            file.delete()
        }
    }
}
