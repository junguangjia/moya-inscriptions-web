package com.artvenn.reading

import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Share links (r6 ruling 4, N09), from `safeContentUrl` in
 * apps/web/features/authors/author-context.tsx (the Web has no unit test of it) and the share
 * URL of post-author-share-actions.md §4. Synthetic origins only.
 */
class ShareLinksTest {
    private val work = "work-" + "c".repeat(32)
    private fun catalog(id: String) = ContentTarget(ContentTargetType.CATALOG, id)

    @Test
    fun buildsTheWebDetailLinkOfARecord() {
        assertEquals(
            "https://web.example.test/?catalogId=catalog-one#detail",
            ShareLinks.content("https://web.example.test", catalog("catalog-one")),
        )
        assertEquals(
            "https://web.example.test/?workId=$work#detail",
            ShareLinks.content("https://web.example.test/", ContentTarget(ContentTargetType.WORK, work)),
        )
        assertEquals(
            "http://127.0.0.1:3000/?catalogId=x#detail",
            ShareLinks.content("http://127.0.0.1:3000", catalog("x")),
        )
    }

    // URLSearchParams encoding of the id.
    @Test
    fun encodesTheIdAsUrlSearchParams() {
        assertEquals(
            "https://web.example.test/?catalogId=%E7%A2%91%E5%88%BB%2F001#detail",
            ShareLinks.content("https://web.example.test", catalog("碑刻/001")),
        )
        assertEquals("a*-._%7E%21%27%28%29%26%3D%2B%23%3F%25", ShareLinks.formEncode("a*-._~!'()&=+#?%"))
        assertEquals("a+b", ShareLinks.formEncode("a b"))
        // The link round-trips through the router.
        val link = ShareLinks.content("https://web.example.test", catalog("碑刻/001"))!!
        assertEquals(LinkDestination(layer = LinkLayer.Detail("碑刻/001")), LinkRouter().route(link))
        val workLink = ShareLinks.content("https://web.example.test", ContentTarget(ContentTargetType.WORK, work))!!
        assertEquals(LinkDestination(layer = LinkLayer.WorkDetail(work)), LinkRouter().route(workLink))
    }

    // No share action without a usable configured origin.
    @Test
    fun hasNoLinkWithoutAWebOrigin() {
        for (origin in listOf(null, "", "  ", "web.example.test", "ftp://web.example.test", "https://", "https://web.example.test/path",
            "https://web.example.test?x=1", "https://web.example.test#x", "https://user@web.example.test", "javascript:alert(1)")) {
            assertNull(ShareLinks.content(origin, catalog("x")), origin.toString())
        }
    }

    @Test
    fun normalizesTheOriginAsTheUrlStandardDoes() {
        assertEquals("https://web.example.test", ShareLinks.origin("HTTPS://Web.Example.Test/"))
        assertEquals("https://web.example.test", ShareLinks.origin("https://web.example.test:443"))
        assertEquals("http://web.example.test", ShareLinks.origin("http://web.example.test:80"))
        assertEquals("https://web.example.test:8443", ShareLinks.origin("https://web.example.test:8443"))
    }

    @Test
    fun hasNoLinkForAnIdThatCannotNameARecord() {
        assertNull(ShareLinks.content("https://web.example.test", ContentTarget(ContentTargetType.WORK, "work-1")))
        assertNull(ShareLinks.content("https://web.example.test", catalog("a b")))
        assertNull(ShareLinks.content("https://web.example.test", catalog("")))
        assertNull(ShareLinks.content("https://web.example.test", ContentTarget(ContentTargetType.UNKNOWN, "x")))
    }
}
