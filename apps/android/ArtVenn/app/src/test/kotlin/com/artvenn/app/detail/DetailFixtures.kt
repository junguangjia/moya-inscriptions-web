package com.artvenn.app.detail

import com.artvenn.app.data.DetailSources
import com.artvenn.model.CatalogCitation
import com.artvenn.model.CatalogContributor
import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogDetailMedia
import com.artvenn.model.CatalogKind
import com.artvenn.model.CitationScope
import com.artvenn.model.ContributorAttribution
import com.artvenn.model.ContributorRole
import com.artvenn.model.MediaKind
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

// Synthetic Detail fixtures; no real records, media or network.

internal const val MEDIA_ORIGIN = "https://media.example.invalid"

internal fun detailMedia(id: String, alt: String = "合成图像$id", src: String = "$MEDIA_ORIGIN/$id.png") = CatalogDetailMedia(
    id = id,
    kind = MediaKind.IMAGE,
    src = src,
    alt = alt,
    width = 600,
    height = 800,
)

/** The Web test's complete record (catalog-detail-presentation.test.ts), with a 传 contributor. */
internal fun completeDetail(id: String = "catalog-complete", media: List<CatalogDetailMedia> = listOf(detailMedia("media-1"))) = CatalogDetail(
    id = id,
    kind = CatalogKind.INSCRIPTION,
    title = "完整详情",
    aliases = listOf("别名甲", "别名乙"),
    media = media,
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
        CatalogContributor("合成撰文者", ContributorRole.TEXT_AUTHOR),
        CatalogContributor("合成书者", ContributorRole.CALLIGRAPHER, ContributorAttribution.TRADITIONAL),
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
    scriptStyle = "碑额篆书",
    summary = "摘要",
    transcription = "第一行释文\n第二行释文",
)

/** A record with nothing optional: no media, sections, facts or sources. */
internal fun sparseDetail(id: String = "catalog-sparse") = CatalogDetail(
    id = id,
    kind = CatalogKind.CALLIGRAPHY,
    title = "稀疏详情",
    aliases = emptyList(),
    media = emptyList(),
    sourceCitations = emptyList(),
)

/** A scripted answer of the fake Detail read. */
internal sealed interface DetailAnswer {
    data class Value(val detail: CatalogDetail) : DetailAnswer

    data class Failure(val failure: ReadingFailure, val status: Int? = null) : DetailAnswer
}

internal class FakeDetailSources(
    var storedDetail: CatalogDetail? = null,
    layout: FeedLayout = FeedLayout.SINGLE,
) : DetailSources {
    val answers = ArrayDeque<DetailAnswer>()
    val reads = CopyOnWriteArrayList<String>()
    val writes = CopyOnWriteArrayList<CatalogDetail>()
    val forgotten = CopyOnWriteArrayList<String>()
    val layouts = MutableStateFlow(layout)

    /** When set, a read waits for it, so a test can look at the state before the answer. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun read(catalogId: String): CatalogDetail {
        reads += catalogId
        gate?.await()
        return when (val answer = answers.removeFirstOrNull() ?: DetailAnswer.Failure(ReadingFailure.NETWORK)) {
            is DetailAnswer.Value -> answer.detail
            is DetailAnswer.Failure -> throw ReadingRequestException(answer.failure, answer.status)
        }
    }

    override suspend fun stored(catalogId: String): CatalogDetail? = storedDetail

    override suspend fun store(detail: CatalogDetail) {
        writes += detail
        storedDetail = detail
    }

    override suspend fun forget(catalogId: String) {
        forgotten += catalogId
        storedDetail = null
    }

    /** The records the device history kept. */
    val recorded = CopyOnWriteArrayList<String>()

    /** Every history write asked for, kept or refused. */
    val recordAttempts = CopyOnWriteArrayList<String>()

    /** When true, the device refuses every history write. */
    var refuseHistory = false

    override suspend fun recordOpened(catalogId: String): Boolean {
        recordAttempts += catalogId
        if (refuseHistory) return false
        recorded += catalogId
        return true
    }

    override val currentFeedLayout: FeedLayout get() = layouts.value

    override val feedLayout = layouts
}
