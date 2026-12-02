package com.artvenn.app.links

import com.artvenn.reading.HomeFeed
import com.artvenn.reading.LinkDestination
import com.artvenn.reading.LinkLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Link intake (M29, A1 ruling 7): the Development scheme only, and nothing in release. */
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
    fun theReleaseBuildRoutesNothing() {
        val release = ShellLinks("")
        assertNull(release.route(view, "artvenn-dev://open/?catalogId=catalog-one"))
        assertNull(release.route(view, "https://example.test/?catalogId=catalog-one"))
    }
}
