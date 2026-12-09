package com.artvenn.network

import com.artvenn.model.PUBLISHING_DIRECT_PART_BYTES
import com.artvenn.model.PublishingSignedPart
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class PublishingDirectPartUploaderTest {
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
                    uploader.put(PublishingSignedPart("http://127.0.0.1:3002/photo", expiry), file, 1, 0, 1)
                }
                uploader.put(PublishingSignedPart("http://127.0.0.1:3001/photo", expiry), file, 1, 0, 1)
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
                PublishingDirectPartUploader({ client }).put(part, file, file.length(), PUBLISHING_DIRECT_PART_BYTES, 3)
            }
            assertEquals(listOf(part.url), requestUrls)
            assertEquals("PublishingSignedPart", part.toString())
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
                    put.put(PublishingSignedPart("http://127.0.0.1/photo", expiry), file, 1, 0, 1)
                }
                assertEquals(0, requests)
                assertFailsWith<IOException> {
                    put.put(PublishingSignedPart("https://storage.example.invalid/source", expiry), file, 1, 0, 1)
                }
                assertEquals(1, requests)
            }
        } finally {
            file.delete()
        }
    }
}
