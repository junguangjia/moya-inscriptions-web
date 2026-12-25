package com.artvenn.app.links

import com.artvenn.reading.HomeFeed
import com.artvenn.reading.LinkDestination
import com.artvenn.reading.LinkLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Development scheme and formal Web link intake are independently configured. */
class ShellLinksTest {
    private val view = "android.intent.action.VIEW"
    private val development = ShellLinks("artvenn-dev")

    @Test
    fun routesDevelopmentSchemeLinks() {
        assertEquals(
            LinkDestination(layer = LinkLayer.Detail("catalog-one")),
            development.route(view, "artvenn-dev://open/?catalogId=catalog-one#detail"),
        )
        assertEquals(
            LinkDestination(layer = LinkLayer.Viewer("catalog-one", "media-1")),
            development.route(view, "artvenn-dev://open/?catalogId=catalog-one&image=media-1#viewer"),
        )
        assertEquals(LinkDestination(HomeFeed.TIMELINE), development.route(view, "artvenn-dev://open/?feed=nearby"))
        assertEquals(LinkDestination(layer = LinkLayer.Settings), development.route(view, "artvenn-dev://open/#settings"))
        assertEquals(LinkDestination.HOME, development.route(view, "artvenn-dev://open/?topic=topic-one"))
    }

    @Test
    fun ignoresWhatIsNotADevelopmentLink() {
        assertNull(development.route("android.intent.action.MAIN", null))
        assertNull(development.route(view, null))
        assertNull(development.route(view, ""))
        assertNull(development.route(view, "https://example.test/?catalogId=catalog-one"))
        assertNull(development.route("android.intent.action.SEND", "artvenn-dev://open/?catalogId=catalog-one"))
    }

    @Test
    fun aReleaseWithoutAppLinksRoutesNothing() {
        val release = ShellLinks("")
        assertNull(release.route(view, "artvenn-dev://open/?catalogId=catalog-one"))
        assertNull(release.route(view, "https://example.test/?catalogId=catalog-one"))
    }

    @Test
    fun theFormalOriginAcceptsBothSchemesAndPreservesWebRouteData() {
        val release = ShellLinks("", "https://archive.example")
        val work = "work-" + "a".repeat(32)
        val article = "article-" + "b".repeat(32)
        val thread = "thread-" + "c".repeat(32)
        assertEquals(
            LinkDestination(layer = LinkLayer.Viewer("catalog-one", "media+1")),
            release.route(view, "http://archive.example/?catalogId=catalog-one&image=media%2B1#viewer"),
        )
        assertEquals(
            LinkDestination(layer = LinkLayer.Detail("碑刻")),
            release.route(view, "https://archive.example/catalog/%E7%A2%91%E5%88%BB/?catalogId=ignored"),
        )
        assertEquals(LinkDestination(layer = LinkLayer.WorkDetail(work)), release.route(view, "https://archive.example/?workId=$work"))
        assertEquals(
            LinkDestination(layer = LinkLayer.Editorial(article, false)),
            release.route(view, "https://archive.example/?topic=$article"),
        )
        assertEquals(LinkDestination(layer = LinkLayer.Thread(thread)), release.route(view, "https://archive.example/?topic=$thread"))
        assertEquals(
            LinkDestination(layer = LinkLayer.Detail("catalog-one")),
            release.route(view, "https://archive.example/?topic=$thread&catalogId=catalog-one"),
        )
        assertEquals(
            LinkDestination(HomeFeed.TIMELINE, timelineYear = -200),
            release.route(view, "https://archive.example/?feed=timeline&year=-200"),
        )
    }

    @Test
    fun theFormalOriginRejectsWrongAuthoritiesAndUnsupportedPaths() {
        val release = ShellLinks("", "https://archive.example")
        val webScheme = "https://"
        listOf(
            "https://www.archive.example/",
            "https://archive.example.evil.invalid/",
            webScheme + "archive.example./",
            "https://archive.example:443/",
            "http://archive.example:80/",
            "https://user@archive.example/",
            "https://archive.example@evil.invalid/",
            webScheme + "archive%2eexample/",
            "https://archive.example/catalog/",
            "https://archive.example/catalog/item/another",
            "https://archive.example/login",
            "https://archive.example/?catalogId=%",
            "file://archive.example/catalog/item",
            "artvenn-dev://open/?catalogId=item",
        ).forEach { assertNull(it, release.route(view, it)) }
        assertNull(release.route("android.intent.action.SEND", "https://archive.example/"))
        assertNull(ShellLinks("", "http://archive.example").route(view, "https://archive.example/"))
        assertNull(ShellLinks("", "https://archive.example:443").route(view, "https://archive.example/"))
    }
}
