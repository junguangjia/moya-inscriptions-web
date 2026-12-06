package com.artvenn.app.qa

import com.artvenn.app.catalog.CalligraphyContent
import com.artvenn.app.catalog.classifiedCalligraphy
import com.artvenn.app.data.CalligraphyClass
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogMatchKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.PagingRequestState
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.ScopedDiscoverQuery
import coil3.toUri
import java.io.File
import java.net.URI
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The generated QA fixtures and the in-process QA source (M32), with the cases of the Web's
 * home-catalog-scenarios.test.ts, detail-catalog-scenarios.test.ts and
 * calligraphy-category-scenarios.test.ts that hold for the fixtures, and the source's paging against
 * the states the Web QA page derives (the fixtures' oracle).
 */
class QaSourcesTest {
    private fun asset(name: String) = File("src/debug/assets/qa/$name").readText()

    private val fixtures = QaFixtures.decode(asset("scenarios.json"), asset("details.json"), asset("search.json"))

    private fun sources(scenario: QaCatalogScenario) = QaSources(fixtures, scenario, { null }, { emptyFlow() })

    private suspend fun failureOf(block: suspend () -> Unit): ReadingFailure? = try {
        block()
        null
    } catch (error: ReadingRequestException) {
        error.failure
    }

    @Test
    fun `the scenarios and their names follow the Web harness`() {
        assertEquals(QaCatalogScenario.entries.map { it.wireName }, fixtures.scenarios.scenarioNames)
        assertEquals(QaSearchScenarioName.entries.map { it.wireName }, fixtures.search.scenarioNames)
        assertEquals(QaMedia.HOST, URI(fixtures.scenarios.mediaOrigin).host)
        assertEquals("https", URI(fixtures.details.mediaOrigin).scheme)
    }

    @Test
    fun `the Visual scenario stays bounded, typed and obviously synthetic`() {
        val items = fixtures.catalog(QaCatalogScenario.VISUAL).records
        assertEquals(24, items.size)
        assertEquals(List(12) { listOf(CatalogKind.INSCRIPTION, CatalogKind.CALLIGRAPHY) }.flatten(), items.map { it.kind })
        assertTrue(items.all { it.id.startsWith("qa-visual-") })
        assertEquals(items.size, items.map { it.id }.toSet().size)
        val media = items.mapNotNull { it.representativeMedia }
        assertTrue(media.all { it.id.startsWith("qa-visual-") })
        val broken = media.filter { it.src.endsWith("/qa-visual-intentionally-missing.svg") }
        assertEquals(1, broken.size)
        assertEquals(17, media.size - broken.size)
        assertEquals(6, items.count { it.representativeMedia == null })
        // Every successful medium is a checked-in demo file under the QA origin.
        for (item in media - broken.toSet()) {
            val uri = URI(item.src)
            assertEquals(QaMedia.HOST, uri.host)
            assertTrue(uri.path.matches(Regex("^/docs/design-system/assets/demo/[^/]+\\.svg$")))
            assertTrue(File("src/debug/assets/qa/media/${uri.path.substringAfterLast('/')}").isFile)
            assertTrue(item.width > 0 && item.height > 0)
        }
        assertFalse(File("src/debug/assets/qa/media/qa-visual-intentionally-missing.svg").exists())
    }

    @Test
    fun `the in-process source pages the records as the Web QA page derives them`() = runTest {
        for (scenario in listOf(QaCatalogScenario.VISUAL, QaCatalogScenario.SMALL_POPULATED, QaCatalogScenario.EMPTY)) {
            val data = fixtures.catalog(scenario)
            val qa = sources(scenario)
            assertEquals(data.inscriptions.page, qa.list.catalog.list(CatalogKind.INSCRIPTION, 1, 24))
            assertEquals(data.calligraphy.categories.getValue("all").page, qa.list.catalog.list(CatalogKind.CALLIGRAPHY, 1, 24))
        }
        // { kind: "inscription", page: "2", pageSize: "5" } of the Visual source.
        val second = sources(QaCatalogScenario.VISUAL).list.catalog.list(CatalogKind.INSCRIPTION, 2, 5)
        assertEquals(listOf(2L, 12L, 3L), listOf(second.page, second.total, second.totalPages))
        assertEquals(5, second.items.size)
        assertTrue(second.items.all { it.kind == CatalogKind.INSCRIPTION })
    }

    @Test
    fun `碑刻 reads the scenario's inscriptions as Catalog cards in pages`() = runTest {
        val list = sources(QaCatalogScenario.VISUAL).list
        val first = list.discover.discover(ScopedDiscoverQuery(sequence = null, after = 0))
        assertEquals(12, first.items.size)
        assertFalse(first.hasMore)
        assertEquals(12L, first.nextAfter)
        val card = first.items.first()
        assertEquals(ContentTarget(ContentTargetType.CATALOG, "qa-visual-inscription-01"), card.target)
        assertEquals("甲刻（视觉 QA 合成）", card.title)
        assertEquals(600L, card.media?.width)
        val paged = list.discover.discover(ScopedDiscoverQuery(sequence = first.sequence, after = 5, pageSize = 5))
        assertEquals(listOf("qa-visual-inscription-06", "qa-visual-inscription-10"), listOf(paged.items.first().target.id, paged.items.last().target.id))
        assertTrue(paged.hasMore)
        assertEquals(card, list.cards.card(card.target))
        assertEquals(ReadingFailure.NOT_FOUND, failureOf { list.cards.card(ContentTarget(ContentTargetType.CATALOG, "runtime-record")) })

        val empty = sources(QaCatalogScenario.EMPTY).list.discover.discover(ScopedDiscoverQuery(sequence = null, after = 0))
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        // QA lists are never stored in the runtime snapshot store.
        assertNull(list.storedInscriptions())
        assertNull(list.storedCalligraphy())
    }

    @Test
    fun `unavailable and unexpected-error scenarios fail every read as the Web states`() = runTest {
        for ((scenario, failure) in listOf(
            QaCatalogScenario.UNAVAILABLE to ReadingFailure.UNAVAILABLE,
            QaCatalogScenario.UNEXPECTED_ERROR to ReadingFailure.UNEXPECTED,
        )) {
            val qa = sources(scenario)
            assertEquals(failure, failureOf { qa.list.discover.discover(ScopedDiscoverQuery(sequence = null, after = 0)) })
            assertEquals(failure, failureOf { qa.list.catalog.list(CatalogKind.CALLIGRAPHY, 1, 24) })
            assertEquals(failure, failureOf { qa.search.search("甲", 1, 20) })
            val categories = fixtures.catalog(scenario).calligraphy.categories
            assertEquals(setOf(scenario.wireName), categories.values.map { it.state }.toSet())
        }
    }

    @Test
    fun `Detail keeps one record per Visual summary with no, one, several and failing media`() = runTest {
        val details = fixtures.details.details
        val summaries = fixtures.catalog(QaCatalogScenario.VISUAL).records
        assertEquals(summaries.map { Triple(it.id, it.kind, it.title) }, details.map { Triple(it.id, it.kind, it.title) })
        assertEquals(6, details.count { it.media.isEmpty() })
        assertEquals(3, details.single { it.id == "qa-visual-inscription-02" }.media.size)
        assertTrue(details.single { it.id == "qa-visual-inscription-12" }.media.single().src.endsWith("qa-visual-intentionally-missing.svg"))
        val complete = details.single { it.id == "qa-visual-inscription-01" }
        assertEquals(listOf("QA 合成撰文者", "QA 合成书者"), complete.contributors?.map { it.name })
        assertEquals("QA 合成书体说明，不代表真实书体判断", complete.scriptStyle)
        assertEquals(listOf("QA 合成旧来源", "QA 合成分区来源"), complete.sourceCitations.map { it.label })
        assertTrue(complete.transcription!!.contains("第三行：不得进入 Production。"))

        val detail = sources(QaCatalogScenario.EMPTY).detail
        assertEquals(complete, detail.read("qa-visual-inscription-01"))
        // The Small populated records have no Detail record: they open the not-found state.
        assertEquals(ReadingFailure.NOT_FOUND, failureOf { detail.read("qa-scenario-inscription-with-media") })
        assertNull(detail.stored("qa-visual-inscription-01"))
    }

    @Test
    fun `墨迹 and 拓本 use only the explicit QA map and propagate the transport truth`() {
        val classification = sources(QaCatalogScenario.VISUAL).list.calligraphyClassification!!
        assertEquals(CalligraphyClass.INK, classification.categoryOf("qa-visual-calligraphy-01"))
        assertEquals(CalligraphyClass.RUBBING, classification.categoryOf("qa-visual-calligraphy-07"))
        assertNull(classification.categoryOf("qa-unclassified-synthetic-calligraphy"))
        assertNull(classification.categoryOf("qa-visual-inscription-01"))

        val all = fixtures.catalog(QaCatalogScenario.VISUAL).calligraphy.categories
        val records = CalligraphyContent.Records(all.getValue("all").page!!.items, PagingRequestState.COMPLETE)
        for ((category, name) in listOf(CalligraphyClass.INK to "ink", CalligraphyClass.RUBBING to "rubbing")) {
            val expected = all.getValue(name).page!!.items
            assertEquals(CalligraphyContent.Records(expected, PagingRequestState.COMPLETE), classifiedCalligraphy(records, classification, category))
        }
        val small = fixtures.catalog(QaCatalogScenario.SMALL_POPULATED).calligraphy.categories
        val smallRecords = CalligraphyContent.Records(small.getValue("all").page!!.items, PagingRequestState.COMPLETE)
        assertEquals("empty", small.getValue("rubbing").state)
        assertEquals(CalligraphyContent.Empty, classifiedCalligraphy(smallRecords, classification, CalligraphyClass.RUBBING))
        for (state in listOf(CalligraphyContent.Unavailable, CalligraphyContent.UnexpectedError, CalligraphyContent.Empty, CalligraphyContent.Loading)) {
            assertEquals(state, classifiedCalligraphy(state, classification, CalligraphyClass.INK))
        }
    }

    @Test
    fun `Search answers from the scenario's records and the Search scenarios keep the Web values`() = runTest {
        val search = sources(QaCatalogScenario.VISUAL).search
        assertEquals(0L, search.search("未收录题刻", 1, 20).total)
        val exact = search.search("甲刻（视觉 QA 合成）", 1, 20)
        assertEquals(listOf("qa-visual-inscription-01"), exact.items.map { it.id })
        assertEquals(CatalogMatchKind.TITLE_EXACT, exact.items.single().matchKind)
        val alias = search.search("QA synthetic broken media", 1, 20).items.single()
        assertEquals(CatalogMatchKind.ALIAS_EXACT, alias.matchKind)
        val partial = search.search("合成", 1, 20)
        assertEquals(24L, partial.total)
        assertEquals(20, partial.items.size)
        assertEquals(2L, partial.totalPages)
        assertTrue(partial.items.all { it.matchKind == CatalogMatchKind.TITLE_ALIAS_PARTIAL })
        assertEquals(4, search.search("合成", 2, 20).items.size)
        assertEquals(0L, sources(QaCatalogScenario.EMPTY).search.search("甲", 1, 20).total)

        val empty = fixtures.search(QaSearchScenarioName.EMPTY)
        assertEquals(QaSearchScenario("未收录题刻", initialOpen = true, showEmptyState = true, showRecentSearches = false), empty)
        assertEquals("龙门", fixtures.search(QaSearchScenarioName.TYPING).initialKeyword)
        assertFalse(fixtures.search(QaSearchScenarioName.DEFAULT).initialOpen)
        assertEquals(listOf("龙门石窟", "魏碑", "颜真卿", "兰亭序"), fixtures.search.recentSearches)
    }

    @Test
    fun `QA media URLs map to their debug assets and nothing else`() {
        assertEquals("qa/media/cliff-gate.svg", QaMedia.assetOf("https://qa.localhost/docs/design-system/assets/demo/cliff-gate.svg".toUri()))
        assertNull(QaMedia.assetOf("https://media.example.test/docs/design-system/assets/demo/cliff-gate.svg".toUri()))
        assertNull(QaMedia.assetOf("http://qa.localhost/docs/design-system/assets/demo/cliff-gate.svg".toUri()))
        assertNull(QaMedia.assetOf("https://qa.localhost/".toUri()))
        try {
            QaFixtures.decode("{}", asset("details.json"), asset("search.json"))
            fail("An unreadable fixture must not decode")
        } catch (_: IllegalArgumentException) {
        }
    }
}
