package com.artvenn.reading

import com.artvenn.model.CatalogCitation
import com.artvenn.model.CatalogContributor
import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogDetailMedia
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogMedia
import com.artvenn.model.CatalogRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.CitationScope
import com.artvenn.model.ContributorAttribution
import com.artvenn.model.ContributorRole
import com.artvenn.model.MediaKind
import com.artvenn.model.MediaZoom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Catalog Detail Content V1 (M23, M24): ported from
 * apps/web/features/detail/catalog-detail-presentation.test.ts. The Catalog cases are ported in
 * full (T1 to T4, T7, T10); the Development rendition relay (T8) does not exist on Android, and
 * the work helpers (T5, T6, T9) are not ported because works open no Detail in A1. Labels are
 * enum values here; DetailScreenTest checks the visible copy. The read rules port
 * lib/public-api/catalog-detail-client.test.ts.
 */
class CatalogDetailPresentationTest {
    private val detailMedia = CatalogDetailMedia(
        id = "media-detail",
        kind = MediaKind.IMAGE,
        src = "https://example.test/detail.jpg",
        alt = "详情图像",
        width = 400,
        height = 600,
    )

    private val completeDetail = CatalogDetail(
        id = "catalog-complete",
        kind = CatalogKind.INSCRIPTION,
        title = "完整详情",
        aliases = listOf("别名"),
        media = listOf(detailMedia),
        sourceCitations = listOf(
            CatalogCitation(label = "旧来源"),
            CatalogCitation(
                label = "分区来源",
                citation = "多范围引文",
                url = "https://example.test/source",
                appliesTo = listOf(CitationScope.TRANSCRIPTION, CitationScope.HISTORICAL_CONTEXT),
            ),
        ),
        contributors = listOf(
            CatalogContributor("第二位撰文者", ContributorRole.TEXT_AUTHOR),
            CatalogContributor("书者", ContributorRole.CALLIGRAPHER),
            CatalogContributor("第一位撰文者", ContributorRole.TEXT_AUTHOR),
        ),
        county = "县",
        currentCustodian = "现藏单位",
        currentLocation = "现址",
        dateText = "某年",
        description = "简介正文",
        dynasty = "某朝",
        historicalContext = "历史背景正文",
        periodLabel = "时期",
        prefecture = "府",
        province = "省",
        scholarlyResearch = "学术研究正文",
        scriptStyle = "碑额篆书，正文楷书",
        summary = "摘要",
        transcription = "第一行释文\n第二行释文",
    )

    @Test
    fun mapsContentV1InFixedOrderWithoutRepeatingPeriodChronology() {
        val presentation = CatalogDetailPresenter.present(completeDetail)
        assertEquals(
            listOf(
                DetailFact(DetailFactLabel.TEXT_AUTHOR, "第二位撰文者"),
                DetailFact(DetailFactLabel.CALLIGRAPHER, "书者"),
                DetailFact(DetailFactLabel.TEXT_AUTHOR, "第一位撰文者"),
                DetailFact(DetailFactLabel.SCRIPT_STYLE, "碑额篆书，正文楷书"),
                DetailFact(DetailFactLabel.REGION, "省 · 府 · 县"),
                DetailFact(DetailFactLabel.CURRENT_LOCATION, "现址"),
                DetailFact(DetailFactLabel.CURRENT_CUSTODIAN, "现藏单位"),
            ),
            presentation.facts,
        )
        assertEquals(
            listOf(
                DetailSection(DetailSectionKey.DESCRIPTION, "简介正文"),
                DetailSection(DetailSectionKey.TRANSCRIPTION, "第一行释文\n第二行释文"),
                DetailSection(DetailSectionKey.HISTORICAL_CONTEXT, "历史背景正文"),
                DetailSection(DetailSectionKey.SCHOLARLY_RESEARCH, "学术研究正文"),
            ),
            presentation.sections,
        )
        assertEquals(
            listOf(
                DetailCitation("旧来源", null, null, listOf(CitationScope.RECORD)),
                DetailCitation(
                    "分区来源",
                    "多范围引文",
                    "https://example.test/source",
                    listOf(CitationScope.TRANSCRIPTION, CitationScope.HISTORICAL_CONTEXT),
                ),
            ),
            presentation.sourceCitations,
        )
        assertEquals("摘要", presentation.summary)
        assertEquals("时期", presentation.periodLabel)
        assertEquals("别名", presentation.aliasesText)
        assertTrue(presentation.hasReadingFlow)
        // The input is not changed: the first citation still names no scope.
        assertNull(completeDetail.sourceCitations[0].appliesTo)
    }

    @Test
    fun usesDynastyAndDateTextOnlyWhenPeriodLabelIsAbsent() {
        val presentation = CatalogDetailPresenter.present(
            CatalogDetail(
                id = "catalog-partial",
                kind = CatalogKind.CALLIGRAPHY,
                title = "部分详情",
                aliases = emptyList(),
                media = emptyList(),
                sourceCitations = emptyList(),
                dateText = "某年",
                dynasty = "某朝",
                representativeMedia = CatalogMedia(
                    id = detailMedia.id,
                    kind = detailMedia.kind,
                    src = detailMedia.src,
                    alt = detailMedia.alt,
                    width = detailMedia.width,
                    height = detailMedia.height,
                ),
            ),
        )
        // The representative image stands in for the absent media.
        assertEquals(listOf(DetailMedia("media-detail", MediaKind.IMAGE, "https://example.test/detail.jpg", "详情图像", 400, 600)), presentation.media)
        assertEquals(
            listOf(DetailFact(DetailFactLabel.DYNASTY, "某朝"), DetailFact(DetailFactLabel.DATE, "某年")),
            presentation.facts,
        )
        assertEquals(emptyList(), presentation.sections)
        assertEquals(emptyList(), presentation.sourceCitations)
        assertNull(presentation.aliasesText)
        assertFalse(presentation.hasReadingFlow)
    }

    @Test
    fun omitsEveryAbsentOptionalFactAndContentSection() {
        val presentation = CatalogDetailPresenter.present(
            CatalogDetail(
                id = "catalog-sparse",
                kind = CatalogKind.INSCRIPTION,
                title = "稀疏详情",
                aliases = emptyList(),
                media = emptyList(),
                sourceCitations = listOf(CatalogCitation(label = "缺失正文仍保留的来源", appliesTo = listOf(CitationScope.HISTORICAL_CONTEXT))),
            ),
        )
        assertEquals(emptyList(), presentation.facts)
        assertEquals(emptyList(), presentation.sections)
        assertEquals(emptyList(), presentation.media)
        assertEquals(listOf(DetailCitation("缺失正文仍保留的来源", null, null, listOf(CitationScope.HISTORICAL_CONTEXT))), presentation.sourceCitations)
        // A source alone still makes a reading flow.
        assertTrue(presentation.hasReadingFlow)
    }

    @Test
    fun carriesAnImagesBlockFrameWithItsRecordAndNothingForOtherImages() {
        val display = "https://example.test/display.webp"
        val presentation = CatalogDetailPresenter.present(
            completeDetail.copy(
                media = listOf(
                    detailMedia.copy(
                        src = display,
                        width = 2048,
                        height = 1365,
                        renditions = listOf(CatalogRendition(display, 2048, 1365, CatalogRenditionType.WEBP)),
                        zoom = MediaZoom(8192, 5461),
                    ),
                    detailMedia.copy(id = "media-plain"),
                ),
            ),
        )
        assertEquals(DeepZoomFrame(8192, 5461, "catalog-complete"), presentation.media[0].deepZoom)
        assertNull(presentation.media[1].deepZoom)
    }

    @Test
    fun passesEveryCandidateZoomLevelsIncludedAndTheColourThrough() {
        fun remote(hex: String) = "https://media.example.invalid/$hex.webp"
        val renditions = listOf(
            CatalogRendition(remote("a"), 480, 270, CatalogRenditionType.WEBP),
            CatalogRendition(remote("b"), 1600, 900, CatalogRenditionType.WEBP),
            CatalogRendition(remote("c"), 3200, 1800, CatalogRenditionType.WEBP),
        )
        val media = detailMedia.copy(src = remote("b"), width = 1600, height = 900, placeholderColor = "#8b735f", renditions = renditions)
        val presented = CatalogDetailPresenter.present(completeDetail.copy(media = listOf(media))).media.single()
        assertEquals(
            DetailMedia(media.id, media.kind, media.src, media.alt, media.width, media.height, "#8b735f", renditions),
            presented,
        )
        assertEquals(
            listOf(RenditionCandidate(remote("a"), 480, 270), RenditionCandidate(remote("b"), 1600, 900), RenditionCandidate(remote("c"), 3200, 1800)),
            presented.responsive.renditions,
        )
    }

    @Test
    fun showsChuanBeforeATraditionallyAttributedNameAndNothingElseChanges() {
        val presentation = CatalogDetailPresenter.present(
            completeDetail.copy(
                contributors = listOf(
                    CatalogContributor("合成书者", ContributorRole.CALLIGRAPHER, ContributorAttribution.TRADITIONAL),
                    CatalogContributor("合成撰文者", ContributorRole.TEXT_AUTHOR),
                ),
            ),
        )
        assertEquals(
            listOf(
                DetailFact(DetailFactLabel.CALLIGRAPHER, "合成书者", traditional = true),
                DetailFact(DetailFactLabel.TEXT_AUTHOR, "合成撰文者"),
            ),
            presentation.facts.take(2),
        )
    }

    @Test
    fun unfamiliarRolesAttributionsAndScopesAreNotPresented() {
        val presentation = CatalogDetailPresenter.present(
            completeDetail.copy(
                contributors = listOf(
                    CatalogContributor("未知角色", ContributorRole.UNKNOWN),
                    CatalogContributor("未知标记", ContributorRole.CALLIGRAPHER, ContributorAttribution.UNKNOWN),
                ),
                sourceCitations = listOf(
                    CatalogCitation(label = "混合范围", appliesTo = listOf(CitationScope.UNKNOWN, CitationScope.DESCRIPTION)),
                    CatalogCitation(label = "仅未知范围", appliesTo = listOf(CitationScope.UNKNOWN)),
                ),
            ),
        )
        assertEquals(DetailFact(DetailFactLabel.CALLIGRAPHER, "未知标记"), presentation.facts.first())
        assertTrue(presentation.facts.none { it.value == "未知角色" })
        assertEquals(listOf(CitationScope.DESCRIPTION), presentation.sourceCitations[0].scopes)
        assertEquals(emptyList(), presentation.sourceCitations[1].scopes)
    }

    @Test
    fun theRegionJoinsWhatIsPresentAndAliasesJoinWithTheMiddleDot() {
        val base = completeDetail.copy(province = null, prefecture = null, county = null)
        assertNull(CatalogDetailPresenter.region(base))
        assertEquals("省 · 县", CatalogDetailPresenter.region(base.copy(province = "省", county = "县")))
        assertEquals("府", CatalogDetailPresenter.region(base.copy(prefecture = "府")))
        assertTrue(CatalogDetailPresenter.present(base).facts.none { it.label == DetailFactLabel.REGION })
        assertEquals("甲 · 乙", CatalogDetailPresenter.present(completeDetail.copy(aliases = listOf("甲", "乙"))).aliasesText)
    }

    @Test
    fun onlyHttpSourcesOpen() {
        assertTrue(CitationLinks.isOpenable("https://example.test/source"))
        assertTrue(CitationLinks.isOpenable("http://example.test/source"))
        assertFalse(CitationLinks.isOpenable("mailto:archive@example.test"))
        assertFalse(CitationLinks.isOpenable("javascript:alert(1)"))
        assertFalse(CitationLinks.isOpenable("https:///no-host"))
        assertFalse(CitationLinks.isOpenable("not a url"))
        assertNull(DetailCitation("来源", null, "ftp://example.test/a", emptyList()).openableUrl)
    }

    @Test
    fun theReadRulesFollowTheWebClient() {
        // 404 -> not found, 503 (and under A1 ruling 8, 401 and 403) -> unavailable, any other
        // status, an invalid payload or no answer -> the unexpected error.
        assertEquals(DetailFailure.NOT_FOUND, CatalogDetailReading.failureOf(ReadingFailure.fromStatus(404)))
        for (status in listOf(503, 401, 403)) {
            assertEquals(DetailFailure.UNAVAILABLE, CatalogDetailReading.failureOf(ReadingFailure.fromStatus(status)))
        }
        for (status in listOf(500, 502, 409, 400)) {
            assertEquals(DetailFailure.UNEXPECTED_ERROR, CatalogDetailReading.failureOf(ReadingFailure.fromStatus(status)))
        }
        assertEquals(DetailFailure.UNEXPECTED_ERROR, CatalogDetailReading.failureOf(ReadingFailure.INVALID_RESPONSE))
        assertEquals(DetailFailure.UNEXPECTED_ERROR, CatalogDetailReading.failureOf(ReadingFailure.NETWORK))
        // A 200 for another record is not this record.
        assertTrue(CatalogDetailReading.answers("catalog-complete", completeDetail))
        assertFalse(CatalogDetailReading.answers("catalog-other", completeDetail))
        // Ids are checked before any request.
        assertTrue(CatalogDetailReading.isValidId("catalog-one"))
        assertFalse(CatalogDetailReading.isValidId(""))
        assertFalse(CatalogDetailReading.isValidId("catalog one"))
        assertFalse(CatalogDetailReading.isValidId("x".repeat(129)))
        // Only a 404 replaces a cached Detail.
        assertTrue(CatalogDetailReading.replacesCached(DetailFailure.NOT_FOUND))
        assertFalse(CatalogDetailReading.replacesCached(DetailFailure.UNAVAILABLE))
        assertFalse(CatalogDetailReading.replacesCached(DetailFailure.UNEXPECTED_ERROR))
    }
}
