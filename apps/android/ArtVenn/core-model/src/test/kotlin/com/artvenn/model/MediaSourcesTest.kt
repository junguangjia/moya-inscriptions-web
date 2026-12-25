package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MediaSourcesTest {
    private val backend = "http://127.0.0.1:3001"
    private val item = "media-item-" + "0123456789abcdef".repeat(2)

    @Test
    fun relayPathsMapToThePublishedOperationOnTheBackendOrigin() {
        val resolved = MediaSources.resolve("/api/community/publishing/media/$item/viewer/base", backend, allowCleartext = true)
        assertEquals("$backend/v1/community/publishing/media/$item/viewer/base", resolved?.url)
        assertEquals(PublicApiOperation.READ_PUBLISHING_MEDIA, resolved?.operation)
        assertEquals(
            PublicApiOperation.READ_ELIGIBLE_OWNED_MEDIA,
            MediaSources.resolve("/api/community/media/abc", "$backend/", allowCleartext = true)?.operation,
        )
    }

    @Test
    fun profileRenditionRelayPathsMapToTheProfileImageRead() {
        val media = "user-media-" + "a".repeat(32)
        for (rendition in listOf("avatar-128", "avatar-512", "background-960", "background-1600")) {
            val resolved = MediaSources.resolve("/api/community/media/$media/$rendition", backend, allowCleartext = true)
            assertEquals("$backend/v1/community/media/$media/$rendition", resolved?.url)
            assertEquals(PublicApiOperation.READ_PROFILE_MEDIA_RENDITION, resolved?.operation)
        }
        assertEquals(
            PublicApiOperation.READ_ELIGIBLE_OWNED_MEDIA,
            MediaSources.resolve("/api/community/media/$media", backend, allowCleartext = true)?.operation,
        )
        for (unmapped in listOf("/api/community/media/$media/avatar-64", "/api/community/media/$media/avatar-128/x")) {
            assertNull(MediaSources.resolve(unmapped, backend, allowCleartext = true)?.operation, unmapped)
        }
        assertNull(MediaSources.resolve("/api/community/media/$media/avatar-128?x=1", backend, allowCleartext = true))
        assertNull(MediaSources.resolve("/api/community/media/$media/avatar-128", backend, allowCleartext = false))
    }

    @Test
    fun absoluteUrlsAreFetchedExactlyAsReturned() {
        val signed = "https://media.example.test/a.webp?sig=1"
        assertEquals(ResolvedMediaSource(signed, null), MediaSources.resolve(signed, backend, allowCleartext = false))
        val loopback = "http://127.0.0.1:3002/media/a.webp"
        assertEquals(loopback, MediaSources.resolve(loopback, backend, allowCleartext = true)?.url)
    }

    @Test
    fun nothingElseIsRewrittenOrFetched() {
        val rejected = listOf(
            "/api/other/x",
            "/v1/community/media/x",
            "/api/community/../admin",
            "/api/community/media/a?x=1",
            "/api/community/media//a",
            "/api/community/",
            "//media.example.test/a",
            "ftp://media.example.test/a",
            "javascript:alert(1)",
            "https://user@media.example.test/a",
            "relative/path",
        )
        for (raw in rejected) assertNull(MediaSources.resolve(raw, backend, allowCleartext = true), raw)
        assertNull(MediaSources.resolve("http://media.example.test/a", backend, allowCleartext = false))
        assertNull(MediaSources.resolve("/api/community/media/a", null, allowCleartext = true))
        assertNull(MediaSources.resolve("/api/community/media/a", backend, allowCleartext = false))
        assertNull(MediaSources.resolve("/api/community/media/a", "$backend/base", allowCleartext = true))
    }

    @Test
    fun percentEncodedDotSegmentsAreRejectedInAnyCase() {
        val rejected = listOf(
            "/api/community/%2e%2e/%2e%2e/admin/x",
            "/api/community/%2E%2E/admin",
            "/api/community/media/%2e",
            "/api/community/media/%2E",
            "/api/community/.%2e/admin",
            "/api/community/%2e./admin",
            "/api/community/.%2E/admin",
            "/api/community/%2e%2E/admin",
            "/api/community/media/./a",
        )
        for (raw in rejected) assertNull(MediaSources.resolve(raw, backend, allowCleartext = true), raw)
        // An encoded dot inside a longer segment is no dot segment; it is passed through unchanged.
        assertEquals(
            "$backend/v1/community/media/a%2eb",
            MediaSources.resolve("/api/community/media/a%2eb", backend, allowCleartext = true)?.url,
        )
    }

    @Test
    fun cacheIdentityDropsVolatileQueriesAndFragments() {
        assertEquals("https://m.test/a.webp", MediaSources.cacheIdentity("https://m.test/a.webp?sig=2#x"))
        assertEquals(MediaSources.cacheIdentity("https://m.test/a?s=1"), MediaSources.cacheIdentity("https://m.test/a?s=2"))
    }
}
