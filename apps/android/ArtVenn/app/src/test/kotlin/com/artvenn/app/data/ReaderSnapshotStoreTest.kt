package com.artvenn.app.data

import com.artvenn.model.CardMedia
import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogPage
import com.artvenn.model.CatalogSummary
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoveryPage
import com.artvenn.model.FeedFit
import com.artvenn.model.FeedFrame
import com.artvenn.model.RankingVersion
import com.artvenn.model.WorkCoverSource
import com.artvenn.reading.DeviceFavorites
import com.artvenn.reading.DeviceFavoritesCodec
import com.artvenn.reading.DeviceHistory
import com.artvenn.reading.DiscoverEntry
import com.artvenn.reading.DiscoverSnapshot
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Content snapshots (M28): round trip, atomic replacement, corrupt-file discard, LRU bounds, clear. */
class ReaderSnapshotStoreTest {
    private val files: File = Files.createTempDirectory("artvenn-files").toFile()
    private val root = ReaderSnapshotStore.directory(files, "guest")
    private val store = ReaderSnapshotStore({ root }, Dispatchers.Unconfined)

    @After
    fun cleanUp() {
        root.setWritable(true)
        files.deleteRecursively()
    }

    private fun card(n: Int, type: ContentTargetType = ContentTargetType.CATALOG) = ContentCard(
        target = ContentTarget(type, "card-$n"),
        title = "碑$n",
        aliases = listOf("别名$n"),
        authorId = null,
        firstPublishedAt = null,
        kind = if (n % 2 == 0) ContentKind.INSCRIPTION else ContentKind.UNKNOWN,
        media = CardMedia(
            id = "media-$n",
            src = "https://media.example.invalid/$n.webp?sig=synthetic",
            width = 1200,
            height = 1600,
            placeholderColor = "#2f2a26",
            feed = FeedFrame(FeedFit.COVER, 0.25),
        ),
        province = "陕西省",
    )

    private fun snapshot(count: Int) = DiscoverSnapshot(
        queue = "queue-1",
        entries = (1..count).map { DiscoverEntry(card(it, if (it == 3) ContentTargetType.UNKNOWN else ContentTargetType.CATALOG), it.toLong(), RankingVersion.UNKNOWN) },
    )

    private fun detail(id: String, description: String? = "简介") = CatalogDetail(
        id = id,
        kind = CatalogKind.INSCRIPTION,
        title = "石门颂",
        aliases = emptyList(),
        media = emptyList(),
        sourceCitations = emptyList(),
        description = description,
    )

    private val calligraphy = CatalogPage(
        items = listOf(CatalogSummary("c-1", CatalogKind.CALLIGRAPHY, "兰亭序", listOf("禊帖"), periodLabel = "东晋")),
        total = 1,
        page = 1,
        pageSize = 24,
        totalPages = 1,
    )

    private val inscriptions = DiscoveryPage(items = listOf(card(1), card(2)), hasMore = true, nextAfter = 2, sequence = "sequence-1")

    @Test
    fun publicDetailsSeedHistoryAcrossRestartWithoutRenewingTheConfirmationTime() = runTest {
        val catalog = ContentTarget(ContentTargetType.CATALOG, "catalog-1")
        val work = ContentTarget(ContentTargetType.WORK, workId('a'))
        val limit = 24L * 60 * 60 * 1000
        val started = System.currentTimeMillis()
        assertTrue(store.writeDetail(detail(catalog.id)))
        assertTrue(store.writeWork(userWork(work.id, "正文")))
        val fresh = ReaderSnapshotStore({ root }, Dispatchers.Unconfined)
        assertEquals("石门颂", fresh.historyCard(catalog)?.title)
        assertEquals("正文", fresh.historyCard(work)?.excerpt)
        assertNull(fresh.historyCard(work, started - 1000L))
        fresh.readWork(work.id)
        assertNull(fresh.historyCard(work, System.currentTimeMillis() + limit))
        val other = ReaderSnapshotStore({ root }, Dispatchers.Unconfined, { "other" })
        assertNull(other.historyCard(catalog))
        fresh.removeWork(work.id)
        assertNull(store.historyCard(work))
        assertFalse(store.writeWork(userWork(work.id, "仅作者").copy(canEdit = true)))
        assertNull(fresh.historyCard(work))
    }

    @Test
    fun articleDiskProjectionNeedsMatchingPublicationAndOmitsAllLinkedMedia() = runTest {
        val time = "2026-12-01T00:00:00Z"
        val article = com.artvenn.model.PublishedArticleDetail(
            "article-" + "a".repeat(32), com.artvenn.model.ArticlePresentation.NEWS, "合成文章",
            null, null, null, null, "署名", null, time, time, time, null,
            listOf(com.artvenn.model.PublishedArticleSection("章", listOf("合成正文"), null, null)),
            listOf(com.artvenn.model.PublishedArticleCitation("资料", "https://example.test/path")),
        )
        assertTrue(store.saveArticleText(article, "guest") { true })
        val fresh = ReaderSnapshotStore({ root }, Dispatchers.Unconfined)
        val restored = checkNotNull(fresh.articleText(article.id, time, "guest"))
        assertEquals("合成正文", restored.sections.single().paragraphs.single())
        assertTrue(restored.citations.isEmpty())
        assertNull(fresh.articleText(article.id, time, "other"))
        assertNull(fresh.articleText(article.id, "different-version", "guest"))
        assertFalse(fresh.saveArticleText(article, "guest") { false })
        fresh.removeArticleText(article.id)
        assertNull(store.articleText(article.id, time, "guest"))
    }

    @Test
    fun aRefusedDiscoverRewriteEvictsThePreviousAuthorSnapshot() = runTest {
        val author = authorId('a')
        val page = snapshot(1)
        val row = page.entries.single()
        store.writeDiscover(page.copy(entries = listOf(row.copy(card = row.card.copy(authorId = author)))))
        val noSpace = ReaderSnapshotStore({ root }, Dispatchers.Unconfined, { "other" })
        noSpace.forgetAuthor(author)
        assertNull(store.readDiscover())
    }

    @Test
    fun everySnapshotRoundTrips() = runTest {
        assertNull(store.readDiscover())
        assertTrue(store.writeDiscover(snapshot(5)))
        assertEquals(snapshot(5), store.readDiscover())
        assertTrue(store.writeInscriptionsFirstPage(inscriptions))
        assertEquals(inscriptions, store.readInscriptionsFirstPage())
        assertTrue(store.writeCalligraphyFirstPage(calligraphy))
        assertEquals(calligraphy, store.readCalligraphyFirstPage())
        assertTrue(store.writeDetail(detail("catalog/one two")))
        assertEquals(detail("catalog/one two"), store.readDetail("catalog/one two"))
        assertNull(store.readDetail("catalog-other"))
        assertTrue(store.writeDiscover(null))
        assertNull(store.readDiscover())
    }

    @Test
    fun aWriteReplacesTheFileAtomicallyAndLeavesNoTemporaryFile() = runTest {
        store.writeDiscover(snapshot(2))
        store.writeDiscover(snapshot(4))
        assertEquals(snapshot(4), store.readDiscover())
        assertEquals(listOf(ReaderSnapshotStore.DISCOVER_FILE), root.list()!!.toList())

        // A write the device refuses never leaves a partial file: the old snapshot stays whole.
        root.setWritable(false)
        assertFalse(store.writeDiscover(snapshot(6)))
        root.setWritable(true)
        assertEquals(snapshot(4), store.readDiscover())
        assertEquals(listOf(ReaderSnapshotStore.DISCOVER_FILE), root.list()!!.toList())
    }

    @Test
    fun aCorruptSnapshotIsDiscardedSilently() = runTest {
        store.writeDiscover(snapshot(2))
        val file = File(root, ReaderSnapshotStore.DISCOVER_FILE)
        for (garbage in listOf("{not json", "", "[]", """{"queue":1,"entries":[]}""", file.readText().dropLast(5))) {
            file.writeText(garbage)
            assertNull(garbage, store.readDiscover())
            assertFalse(garbage, file.exists())
        }
        store.writeCalligraphyFirstPage(calligraphy)
        File(root, ReaderSnapshotStore.CALLIGRAPHY_FILE).writeText("""{"items":"no"}""")
        assertNull(store.readCalligraphyFirstPage())

        store.writeDetail(detail("d-1"))
        File(root, ReaderSnapshotStore.DETAILS_DIRECTORY).listFiles()!!.single().writeText("\u0000")
        assertNull(store.readDetail("d-1"))
        assertTrue(File(root, ReaderSnapshotStore.DETAILS_DIRECTORY).listFiles()!!.isEmpty())
    }

    @Test
    fun theDetailsKeepTheMostRecentlyUsedWithinTheirBounds() = runTest {
        val max = ReaderSnapshotStore.MAX_DETAILS
        for (n in 1..max) store.writeDetail(detail("d-$n"))
        // Reading d-1 makes it the most recently used, so d-2 is the first out.
        assertEquals(detail("d-1"), store.readDetail("d-1"))
        store.writeDetail(detail("d-${max + 1}"))
        assertEquals(max, File(root, ReaderSnapshotStore.DETAILS_DIRECTORY).list()!!.size)
        assertNull(store.readDetail("d-2"))
        assertEquals(detail("d-1"), store.readDetail("d-1"))
        assertEquals(detail("d-${max + 1}"), store.readDetail("d-${max + 1}"))

        // A new store (a new process) finds the same files and keeps the bound.
        val again = ReaderSnapshotStore({ root }, Dispatchers.Unconfined)
        again.writeDetail(detail("d-${max + 2}"))
        assertEquals(max, File(root, ReaderSnapshotStore.DETAILS_DIRECTORY).list()!!.size)
    }

    @Test
    fun theDetailsKeepTheirByteBound() = runTest {
        val large = "碑".repeat(100_000) // about 300 KB of UTF-8
        repeat(30) { store.writeDetail(detail("big-$it", large)) }
        val sizes = File(root, ReaderSnapshotStore.DETAILS_DIRECTORY).listFiles()!!.map { it.length() }
        assertTrue(sizes.sum() <= ReaderSnapshotStore.MAX_DETAILS_TOTAL_BYTES)
        assertEquals(detail("big-29", large), store.readDetail("big-29"))
        assertNull(store.readDetail("big-0"))
        // A single Detail above its own bound is not stored.
        assertFalse(store.writeDetail(detail("huge", "碑".repeat(200_000))))
        assertNull(store.readDetail("huge"))
    }

    @Test
    fun aRemovedDetailIsGoneAndTheOthersStay() = runTest {
        assertTrue(store.writeDetail(detail("catalog-a")))
        assertTrue(store.writeDetail(detail("catalog-b")))
        assertTrue(store.removeDetail("catalog-a"))
        assertNull(store.readDetail("catalog-a"))
        assertEquals("catalog-b", store.readDetail("catalog-b")?.id)
        // Removing an absent Detail is not a failure.
        assertTrue(store.removeDetail("catalog-never"))
    }

    // Work Details (N05) share the Details' least-recently-used set and bounds.

    @Test
    fun aWorkDetailRoundTripsApartFromCatalogDetails() = runTest {
        val id = workId('a')
        val work = userWork(id, "正文").copy(editedAt = "2026-09-12T08:00:00.000Z", coverSrc = WorkCoverSource.None)
        assertNull(store.readWork(id))
        assertTrue(store.writeWork(work))
        assertEquals(work, store.readWork(id))
        // A Catalog record named like the work is another file.
        assertNull(store.readDetail(id))
        store.writeDetail(detail(id))
        assertEquals(work, store.readWork(id))
        assertEquals(2, File(root, ReaderSnapshotStore.DETAILS_DIRECTORY).list()!!.size)
        assertTrue(store.removeWork(id))
        assertNull(store.readWork(id))
        assertEquals(detail(id), store.readDetail(id))
    }

    // A2b B26 / UI-02: blocking an author removes the work Details and 发现 cards stored for them,
    // also those a previous process stored (a fresh store instance over the same files); Catalog
    // Details, other authors' works and their cards stay.
    @Test
    fun forgettingAnAuthorRemovesTheirStoredWorksAndCardsAcrossAFreshStore() = runTest {
        val blocked = authorId('b')
        val other = authorId('c')
        store.writeWork(userWork(workId('1'), "甲", authorId = blocked))
        store.writeWork(userWork(workId('2'), "乙", authorId = other))
        store.writeWork(userWork(workId('3'), "丙", authorId = blocked))
        store.writeDetail(detail("d-1"))
        val cards = listOf(card(1).copy(authorId = blocked), card(2).copy(authorId = other), card(4))
        store.writeDiscover(DiscoverSnapshot("queue-1", cards.mapIndexed { index, it -> DiscoverEntry(it, index.toLong() + 1, RankingVersion.UNKNOWN) }))

        // A new process: nothing of these works is held in memory.
        val fresh = ReaderSnapshotStore({ root }, Dispatchers.Unconfined)
        assertEquals(setOf(workId('1'), workId('3')), fresh.forgetAuthor(blocked).toSet())
        assertNull(fresh.readWork(workId('1')))
        assertNull(fresh.readWork(workId('3')))
        assertEquals("乙", fresh.readWork(workId('2'))?.text)
        assertEquals(detail("d-1"), fresh.readDetail("d-1"))
        assertEquals(listOf(other, null), fresh.readDiscover()!!.entries.map { it.card.authorId })
        // Still gone for the next process, and a second block finds nothing.
        val next = ReaderSnapshotStore({ root }, Dispatchers.Unconfined)
        assertNull(next.readWork(workId('1')))
        assertEquals(emptyList<String>(), next.forgetAuthor(blocked))
    }

    // A Detail whose file cannot be deleted stays in this process's index (as it stays on disk),
    // so a later block in the same process removes it once the delete works.
    @Test
    fun aWorkThatCouldNotBeDeletedIsForgottenOnTheNextBlock() = runTest {
        val blocked = authorId('b')
        store.writeWork(userWork(workId('1'), "甲", authorId = blocked))
        val details = File(root, ReaderSnapshotStore.DETAILS_DIRECTORY)
        org.junit.Assume.assumeTrue(details.setWritable(false))
        try {
            org.junit.Assume.assumeFalse(details.canWrite())
            assertEquals(emptyList<String>(), store.forgetAuthor(blocked))
        } finally {
            details.setWritable(true)
        }
        assertEquals(listOf(workId('1')), store.forgetAuthor(blocked))
        assertNull(store.readWork(workId('1')))
        assertEquals(0, details.list()!!.size)
    }

    @Test
    fun workAndCatalogDetailsKeepOneBound() = runTest {
        val max = ReaderSnapshotStore.MAX_DETAILS
        store.writeWork(userWork(workId('0'), "最早"))
        for (n in 1 until max) store.writeDetail(detail("d-$n"))
        store.writeWork(userWork(workId('1'), "新"))
        assertEquals(max, File(root, ReaderSnapshotStore.DETAILS_DIRECTORY).list()!!.size)
        assertNull(store.readWork(workId('0')))
        assertEquals("新", store.readWork(workId('1'))?.text)
    }

    // The device history (N12).

    private fun work(n: Int) = ContentTarget(ContentTargetType.WORK, "work-" + n.toString(16).padStart(32, '0'))

    @Test
    fun theHistoryPutsTheLatestFirstWithoutDuplicatesAndSurvivesANewProcess() = runTest {
        assertEquals(emptyList<ContentTarget>(), store.readHistory())
        val catalog = ContentTarget(ContentTargetType.CATALOG, "catalog-one")
        assertTrue(store.recordHistory(work(1)))
        assertTrue(store.recordHistory(catalog))
        assertTrue(store.recordHistory(work(1)))
        assertEquals(listOf(work(1), catalog), store.history.first())
        // An invalid target changes nothing.
        assertTrue(store.recordHistory(ContentTarget(ContentTargetType.WORK, "work-1")))
        val again = ReaderSnapshotStore({ root }, Dispatchers.Unconfined)
        assertEquals(listOf(work(1), catalog), again.readHistory())
        assertEquals(
            DeviceHistory.encode(listOf(work(1), catalog)),
            File(root, ReaderSnapshotStore.HISTORY_FILE).readText(),
        )
    }

    @Test
    fun theHistoryKeepsTwoHundredAndIsClearedWithTheIdentity() = runTest {
        for (n in 0..DeviceHistory.MAX_WRITTEN) store.recordHistory(work(n))
        val history = store.readHistory()
        assertEquals(DeviceHistory.MAX_WRITTEN, history.size)
        assertEquals(work(DeviceHistory.MAX_WRITTEN), history.first())
        assertFalse(work(0) in history)
        assertTrue(store.clear())
        assertEquals(emptyList<ContentTarget>(), store.history.first())
        assertEquals(emptyList<ContentTarget>(), ReaderSnapshotStore({ root }, Dispatchers.Unconfined).readHistory())
    }

    @Test
    fun anUnreadableHistoryIsEmptyAndARefusedWriteKeepsTheHistory() = runTest {
        File(root, ReaderSnapshotStore.HISTORY_FILE).apply { parentFile!!.mkdirs(); writeText("{not json") }
        assertEquals(emptyList<ContentTarget>(), store.readHistory())
        assertTrue(store.recordHistory(work(1)))
        root.setWritable(false)
        assertFalse(store.recordHistory(work(2)))
        root.setWritable(true)
        assertEquals(listOf(work(1)), store.history.first())
    }

    // The device favorites (N10, N11).

    @Test
    fun theFavoritesPutTheLatestFirstAndSurviveANewProcess() = runTest {
        val favorites = SnapshotDeviceFavoritesStore { store }
        val catalog = ContentTarget(ContentTargetType.CATALOG, "catalog-one")
        assertEquals(emptyList<ContentTarget>(), favorites.targets())
        assertTrue(favorites.set(work(1), true))
        assertTrue(favorites.set(catalog, true))
        // Favoriting a kept target again keeps its place.
        assertTrue(favorites.set(work(1), true))
        assertEquals(listOf(catalog, work(1)), favorites.favorites.first().targets)
        assertTrue(favorites.set(catalog, false))
        assertEquals(listOf(work(1)), favorites.targets())
        // An invalid target is not written.
        assertTrue(favorites.set(ContentTarget(ContentTargetType.WORK, "work-1"), true))
        val again = SnapshotDeviceFavoritesStore { ReaderSnapshotStore({ root }, Dispatchers.Unconfined) }
        assertEquals(listOf(work(1)), again.targets())
        val stored = DeviceFavoritesCodec.decode(File(root, ReaderSnapshotStore.FAVORITES_FILE).readText())
        assertEquals(listOf(work(1)), stored.targets)
    }

    @Test
    fun theFavoritesKeepFiveHundredAndAreClearedWithTheIdentity() = runTest {
        val favorites = SnapshotDeviceFavoritesStore { store }
        assertNotNull(
            favorites.update { start ->
                (0..DeviceFavorites.MAX_ITEMS).fold(start) { kept, n -> kept.with(work(n), true) }
            },
        )
        val targets = favorites.targets()
        assertEquals(DeviceFavorites.MAX_ITEMS, targets.size)
        assertEquals(work(DeviceFavorites.MAX_ITEMS), targets.first())
        assertFalse(work(0) in targets)
        assertTrue(File(root, ReaderSnapshotStore.FAVORITES_FILE).length() <= ReaderSnapshotStore.MAX_FAVORITES_BYTES)

        // The reader identity's clear operation (with the store open) removes them.
        val cache = Files.createTempDirectory("artvenn-cache").toFile()
        try {
            val caches = ReaderCaches({ files }, { cache }, { store.takeIf { _ -> it == "guest" } }, { null }, Dispatchers.Unconfined)
            assertTrue(caches.clear("guest"))
        } finally {
            cache.deleteRecursively()
        }
        assertEquals(DeviceFavorites.EMPTY, favorites.favorites.first())
        assertFalse(File(root, ReaderSnapshotStore.FAVORITES_FILE).exists())
        assertEquals(emptyList<ContentTarget>(), SnapshotDeviceFavoritesStore { ReaderSnapshotStore({ root }, Dispatchers.Unconfined) }.targets())
    }

    @Test
    fun unreadableFavoritesAreEmptyAndARefusedWriteKeepsThem() = runTest {
        val favorites = SnapshotDeviceFavoritesStore { store }
        File(root, ReaderSnapshotStore.FAVORITES_FILE).apply { parentFile!!.mkdirs(); writeText("[not an object") }
        assertEquals(DeviceFavorites.EMPTY, store.readFavorites())
        assertTrue(favorites.set(work(1), true))
        root.setWritable(false)
        assertFalse(favorites.set(work(2), true))
        assertNull(favorites.update { it.with(work(3), true) })
        root.setWritable(true)
        assertEquals(listOf(work(1)), favorites.favorites.first().targets)
    }

    @Test
    fun theHistorySeamReadsWhatDetailsRecorded() = runTest {
        val history = SnapshotDeviceHistoryStore { store }
        assertTrue(history.record(work(1)))
        assertTrue(history.record(work(2)))
        assertEquals(listOf(work(2), work(1)), history.read())
    }

    @Test
    fun theDiscoverSnapshotKeepsItsEntryBound() = runTest {
        store.writeDiscover(snapshot(ReaderSnapshotStore.MAX_DISCOVER_ENTRIES + 10))
        val stored = store.readDiscover()!!
        assertEquals(ReaderSnapshotStore.MAX_DISCOVER_ENTRIES, stored.entries.size)
        assertEquals(1L, stored.entries.first().ordinal)
    }

    @Test
    fun clearRemovesEverySnapshotOfTheIdentity() = runTest {
        store.writeDiscover(snapshot(2))
        store.writeCalligraphyFirstPage(calligraphy)
        store.writeDetail(detail("d-1"))
        assertTrue(store.clear())
        assertFalse(root.exists())
        assertNull(store.readDiscover())
        assertNull(store.readDetail("d-1"))
        // The store keeps working after a clear.
        store.writeDetail(detail("d-2"))
        assertEquals(detail("d-2"), store.readDetail("d-2"))
    }

    @Test
    fun theClearOperationRemovesAnotherIdentitysContentAndImages() = runTest {
        val cache = Files.createTempDirectory("artvenn-cache").toFile()
        try {
            val other = ReaderSnapshotStore.directory(files, "reader-2")
            File(other, "discover.v1.json").apply { parentFile!!.mkdirs(); writeText("{}") }
            File(cache, "images/reader-2/journal").apply { parentFile!!.mkdirs(); writeText("x") }
            File(cache, "images/guest/journal").apply { parentFile!!.mkdirs(); writeText("x") }
            val caches = ReaderCaches({ files }, { cache }, { null }, { null }, Dispatchers.Unconfined)
            assertTrue(caches.clear("reader-2"))
            assertFalse(other.exists())
            assertFalse(File(cache, "images/reader-2").exists())
            assertTrue(File(cache, "images/guest/journal").exists())
            try {
                caches.clear("../guest")
                throw AssertionError("a path is not an identity")
            } catch (_: IllegalArgumentException) {
            }
        } finally {
            cache.deleteRecursively()
        }
    }
}
