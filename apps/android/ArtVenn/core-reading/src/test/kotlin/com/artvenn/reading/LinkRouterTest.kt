package com.artvenn.reading

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Ported from the direct-link cases of
 * apps/web/features/product-shell/product-history.test.ts, from
 * apps/web/features/home/home-feed.test.ts and from
 * apps/web/app/catalog/[catalogId]/route.test.ts (M29); the work and author shapes (N14) from
 * `directContentFromLocation` / `directAuthorFromLocation` in product-history.ts and the link
 * cases of apps/web/features/product-shell/product-shell.test.tsx ("restores explicit
 * same-document links…", "opens a work's Detail, not its editor, from a work editor link on
 * load", the `?authorId=` load without `#profile`).
 */
class LinkRouterTest {
    private val router = LinkRouter(appSchemes = setOf("artvenn-dev"))
    private val work = "work-" + "a".repeat(32)
    private val author = "user-" + "b".repeat(32)

    private fun route(url: String) = router.route(url)
    private fun detail(id: String) = LinkDestination(layer = LinkLayer.Detail(id))
    private fun workDetail(id: String = work) = LinkDestination(layer = LinkLayer.WorkDetail(id))
    private fun profile(id: String = author) = LinkDestination(layer = LinkLayer.Profile(id))

    @Test
    fun publishedEditorialRoutesAndSignedTimelineAnchorsStayDistinct() {
        val article = "article-" + "3".repeat(32)
        val collection = "collection-" + "4".repeat(32)
        assertEquals(LinkLayer.Editorial(article, false), route("https://example.test/?articleId=$article").layer)
        assertEquals(LinkLayer.Editorial(collection, true), route("https://example.test/?collectionId=$collection").layer)
        assertEquals(LinkLayer.None, route("https://example.test/?articleId=$article&collectionId=$collection").layer)
        assertEquals(detail("catalog-one"), route("https://example.test/?articleId=$article&catalogId=catalog-one"))
        assertEquals(-1150, route("https://example.test/?feed=timeline&year=-1150").timelineYear)
        assertEquals(null, route("https://example.test/?feed=timeline&year=-0").timelineYear)
        assertEquals(null, route("https://example.test/?feed=timeline&year=3001").timelineYear)
        assertEquals(null, route("https://example.test/?feed=discover&year=2026").timelineYear)
    }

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

    // N14: `?workId=<id>#detail` opens the work's Detail (any hash, as for Catalog links).
    @Test
    fun opensAWorksDetail() {
        assertEquals(workDetail(), route("https://example.test/?workId=$work#detail"))
        assertEquals(workDetail(), route("https://example.test/?workId=$work"))
        assertEquals(workDetail(), route("https://example.test/?workId=$work#settings"))
        assertEquals(LinkDestination(HomeFeed.TIMELINE, LinkLayer.WorkDetail(work)), route("https://example.test/?feed=nearby&workId=$work#detail"))
        assertEquals(workDetail(), route("artvenn-dev://open/?workId=$work#detail"))
        val viewer = LinkDestination(layer = LinkLayer.WorkDetail(work, "image+one"))
        assertEquals(viewer, route("https://example.test/?workId=$work&image=image%2Bone#viewer"))
        assertEquals(viewer, route("artvenn-dev://open/?workId=$work&image=image%2Bone"))
        for (value in listOf("", "a+b", "a&image=b", "x".repeat(129))) {
            assertEquals(workDetail(), route("https://example.test/?workId=$work&image=$value#viewer"))
        }
        // Without an editor to offer, a work editor link opens the work's Detail, as the Web does then.
        assertEquals(workDetail(), route("https://example.test/?workId=$work#editor"))
    }

    // parseTarget: a work id is `^work-[0-9a-f]{32}$`, one value, never with a Catalog id or an author.
    @Test
    fun readsOnlyAValidSingleWorkId() {
        for (id in listOf("work-1", "work-" + "A".repeat(32), "work-" + "a".repeat(31), "work-" + "a".repeat(33), "", "work-%20")) {
            assertEquals(LinkDestination.HOME, route("https://example.test/?workId=$id#detail"), id)
        }
        assertEquals(LinkDestination.HOME, route("https://example.test/?workId=$work&workId=$work#detail"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?catalogId=catalog-one&workId=$work"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?catalogId=catalog-one&authorId=$author"))
        // An invalid work falls through to the hash, as on the Web.
        assertEquals(LinkDestination(layer = LinkLayer.Settings), route("https://example.test/?workId=work-1#settings"))
    }

    // N14: `?authorId=<id>#profile` (or without the hash) opens the profile and wins over the hash.
    @Test
    fun opensAnAuthorsProfile() {
        assertEquals(profile(), route("https://example.test/?authorId=$author#profile"))
        assertEquals(profile(), route("https://example.test/?authorId=$author"))
        assertEquals(profile(), route("https://example.test/?authorId=$author#settings"))
        assertEquals(LinkDestination(HomeFeed.TIMELINE, LinkLayer.Profile(author)), route("https://example.test/?feed=nearby&authorId=$author#profile"))
        assertEquals(profile(), route("artvenn-dev://open/?authorId=$author#profile"))
        // An image does not change a profile link.
        assertEquals(profile(), route("https://example.test/?authorId=$author&image=m#viewer"))
    }

    // directAuthorFromLocation: one valid `user-` id, never with content.
    @Test
    fun readsOnlyAValidSingleAuthorId() {
        for (id in listOf("user-1", "user-" + "B".repeat(32), "user-" + "b".repeat(31), "bad")) {
            assertEquals(LinkDestination.HOME, route("https://example.test/?authorId=$id#profile"), id)
        }
        assertEquals(LinkDestination.HOME, route("https://example.test/?authorId=$author&authorId=$author#profile"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?authorId=$author&workId=$work#profile"))
        // An invalid author falls through to the hash, as on the Web.
        assertEquals(LinkDestination(layer = LinkLayer.Settings), route("https://example.test/?authorId=bad#settings"))
    }

    @Test
    fun laterIncrementShapesOpenHome() {
        // The own profile (the 用户 guest page) is not a link target in A2a.
        assertEquals(LinkDestination.HOME, route("https://example.test/#profile"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?authorId=#profile"))
        assertEquals(LinkDestination(HomeFeed.TIMELINE), route("https://example.test/?feed=nearby#profile"))
        assertEquals(LinkDestination.HOME, route("https://example.test/#editor"))
        assertEquals(LinkDestination.HOME, route("https://example.test/#article-editor"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?topic=collection-1#topic-collection-1"))
        assertEquals(LinkDestination.HOME, route("https://example.test/?notifications=comments"))
        assertEquals(LinkDestination.HOME, route("https://example.test/policies/privacy"))
        assertEquals(LinkDestination.HOME, route("https://example.test/works/$work"))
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
