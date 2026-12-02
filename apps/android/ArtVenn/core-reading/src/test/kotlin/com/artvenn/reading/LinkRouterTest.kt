package com.artvenn.reading

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Ported from the direct-link cases of
 * apps/web/features/product-shell/product-history.test.ts, from
 * apps/web/features/home/home-feed.test.ts and from
 * apps/web/app/catalog/[catalogId]/route.test.ts (M29).
 */
class LinkRouterTest {
    private val router = LinkRouter(appSchemes = setOf("artvenn-dev"))
    private val work = "work-" + "a".repeat(32)
    private val author = "user-" + "b".repeat(32)

    private fun route(url: String) = router.route(url)
    private fun detail(id: String) = LinkDestination(layer = LinkLayer.Detail(id))

    // product-history: reads only a bounded direct CatalogId.
    @Test
    fun readsOnlyABoundedDirectCatalogId() {
        assertEquals(detail("catalog-one"), route("https://example.test/?catalogId=catalog-one"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?catalogId=invalid+id"))
        assertEquals(LinkDestination.HOME, route("https://example.test/"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?catalogId="))
        assertEquals(LinkDestination.HOME, route("https://example.test/?catalogId=" + "c".repeat(129)))
        assertEquals(detail("c".repeat(128)), route("https://example.test/?catalogId=" + "c".repeat(128)))
        assertEquals(LinkDestination.HOME, route("https://example.test/?catalogId=a&catalogId=b"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?catalogId=a%E3%80%80b"))
    }

    // product-history: parses the Viewer layer (direct media id, one value, bounded, no whitespace).
    @Test
    fun opensTheViewerOverDetailForADirectMediaId() {
        assertEquals(
            LinkDestination(layer = LinkLayer.Viewer("catalog-one", "media-two")),
            route("https://example.test/?catalogId=catalog-one&image=media-two#viewer"),
        )
        for (image in listOf("invalid+media", "", "m".repeat(129), "media%202")) {
            assertEquals(detail("catalog-one"), route("https://example.test/?catalogId=catalog-one&image=$image#viewer"), image)
        }
        assertEquals(detail("catalog-one"), route("https://example.test/?catalogId=catalog-one&image=a&image=b"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?image=media-two#viewer"))
    }

    @Test
    fun opensDetailWhateverTheHashAsTheWebDoes() {
        assertEquals(detail("catalog-one"), route("https://example.test/?catalogId=catalog-one#detail"))
        assertEquals(detail("catalog-one"), route("https://example.test/?catalogId=catalog-one#detail-catalog-one"))
        assertEquals(detail("碑刻/001"), route("https://example.test/?catalogId=%E7%A2%91%E5%88%BB%2F001#detail"))
    }

    // route.test.ts: redirects safely into the root shell; never leaks the internal origin.
    @Test
    fun opensDetailFromTheCatalogPath() {
        assertEquals(detail("碑刻/001"), route("https://example.test/catalog/%E7%A2%91%E5%88%BB%2F001"))
        assertEquals(LinkDestination.HOME, route("http://localhost:3000/catalog/a%20b"))
        assertEquals(detail("catalog-one"), route("https://example.test/catalog/catalog-one/"))
        // The redirect drops the query, so `/catalog/<id>` never opens the Viewer or a feed.
        assertEquals(detail("catalog-one"), route("https://example.test/catalog/catalog-one?image=m&feed=calligraphy#viewer"))
        assertEquals(LinkDestination.HOME, route("https://example.test/catalog/"))
        assertEquals(LinkDestination.HOME, route("https://example.test/catalog/a/b"))
        assertEquals(LinkDestination.HOME, route("https://example.test/catalog/bad%E0"))
    }

    // home-feed.test.ts: every feed identity, `nearby`, the Web order and invalid input.
    @Test
    fun selectsTheHomeFeed() {
        assertEquals(listOf("discover", "timeline", "inscriptions", "calligraphy"), HomeFeed.entries.map { it.wireValue })
        for (feed in HomeFeed.entries) {
            assertEquals(LinkDestination(feed), route("https://example.test/?feed=${feed.wireValue}"))
            assertEquals(feed, HomeFeed.parse(feed.wireValue))
        }
        assertEquals(HomeFeed.TIMELINE, HomeFeed.parse("nearby"))
        assertEquals(LinkDestination(HomeFeed.TIMELINE), route("https://example.test/?feed=nearby"))
        for (invalid in listOf(null, "", "unknown")) assertEquals(HomeFeed.DISCOVER, HomeFeed.parse(invalid))
        assertEquals(LinkDestination.HOME, route("https://example.test/?feed=topics&feed=timeline"))
        assertEquals(
            LinkDestination(HomeFeed.CALLIGRAPHY, LinkLayer.Detail("catalog-one")),
            route("https://example.test/?feed=calligraphy&catalogId=catalog-one#detail"),
        )
    }

    @Test
    fun opensSettings() {
        assertEquals(LinkDestination(layer = LinkLayer.Settings), route("https://example.test/#settings"))
        assertEquals(LinkDestination(HomeFeed.INSCRIPTIONS, LinkLayer.Settings), route("https://example.test/?feed=inscriptions#settings"))
        assertEquals(LinkDestination.HOME, route("https://example.test/#settings-other"))
        // Direct content wins over the hash.
        assertEquals(detail("catalog-one"), route("https://example.test/?catalogId=catalog-one#settings"))
    }

    @Test
    fun laterIncrementShapesOpenHome() {
        assertEquals(LinkDestination.HOME, route("https://example.test/?workId=$work#detail"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?workId=$work&image=m#viewer"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?catalogId=catalog-one&workId=$work"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?catalogId=catalog-one&authorId=$author"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?authorId=$author#profile"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?authorId=$author#settings"))
        assertEquals(LinkDestination.HOME, route("https://example.test/#profile"))
        assertEquals(LinkDestination.HOME, route("https://example.test/#editor"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?topic=collection-1#topic-collection-1"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?notifications=comments"))
        assertEquals(LinkDestination.HOME, route("https://example.test/policies/privacy"))
        // An invalid author or work falls through to the hash, as on the Web.
        assertEquals(LinkDestination(layer = LinkLayer.Settings), route("https://example.test/?workId=work-1#settings"))
        assertEquals(LinkDestination(layer = LinkLayer.Settings), route("https://example.test/?authorId=bad#settings"))
    }

    @Test
    fun acceptsWebLinksOnAnyHostAndTheAppSchemeWithoutAHardCodedHost() {
        assertEquals(detail("x"), route("http://127.0.0.1:3000/?catalogId=x#detail"))
        assertEquals(detail("x"), route("HTTPS://Any.Example/?catalogId=x"))
        assertEquals(detail("x"), route("artvenn-dev://open/?catalogId=x#detail"))
        assertEquals(detail("x"), route("artvenn-dev:///?catalogId=x#detail"))
        assertEquals(detail("x"), route("artvenn-dev://open/catalog/x"))
        assertEquals(LinkDestination(layer = LinkLayer.Settings), route("artvenn-dev://open#settings"))
        assertEquals(LinkDestination.HOME, route("artvenn://open/?catalogId=x"))
        assertEquals(LinkDestination.HOME, LinkRouter().route("artvenn-dev://open/?catalogId=x"))
        assertEquals(LinkDestination.HOME, route("ftp://example.test/?catalogId=x"))
        assertEquals(LinkDestination.HOME, route("https:///?catalogId=x"))
        assertEquals(LinkDestination.HOME, route("not a url"))
        assertEquals(LinkDestination.HOME, route(""))
    }

    @Test
    fun decodesQueriesAsUrlSearchParams() {
        assertEquals(detail("a%zz"), route("https://example.test/?catalogId=a%zz"))
        assertEquals(detail("碑"), route("https://example.test/?catalogId=%E7%A2%91"))
        assertEquals(detail("x"), route("https://example.test/?&&catalogId=x&"))
    }
}
