package com.artvenn.app.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import com.artvenn.app.R
import com.artvenn.app.actions.DetailContentActions
import com.artvenn.app.actions.hasDetailActions
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.CatalogDetailPresentation
import com.artvenn.reading.DetailCitation
import com.artvenn.reading.DetailSectionKey
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingChunks

// The Hero composition of 正常模式 (the Web's phone composition without comments, M23):
// apps/web/features/detail/catalog-detail-screen.tsx (hero: media, DetailIdentity, then
// DetailReadingFlow) with catalog-detail.module.css: content padding 16 px 16 px 52 px (phone
// padding-top 0), hero gap 20 px; the identity card and each reading section padding 24 px,
// radius 16 px, background-surface; the reading flow 24 px below the hero, gap 20 px; h1 22 px /
// 600 / 1.35 / 0.02em; the kind line metadata / 1.5, secondary, 8 px below; the summary 14 px
// below at 1.7; 又名 and 基本资料 20 px below a 1 px border-subtle rule with 18 px above their
// content; labels and h2 16 px / 650 / 1.45 with 10 px below; the facts rows minmax(5.5rem,
// 0.34fr) 1fr with gap 16 px, 11 px apart; section text 1rem / 1.8; sources 14 px apart, their
// parts 6 px apart. The cards' dialog shadow is a design-system token not exposed to the app.
private val ContentInline = 16.dp
private val ContentBottom = 52.dp
private val HeroGap = 20.dp
private val ReadingTop = 24.dp
private val ReadingGap = 20.dp
private val CardPadding = 24.dp
private val CardRadius = 16.dp
private val KindTop = 8.dp
private val SummaryTop = 14.dp
private val GroupTop = 20.dp
private val GroupInner = 18.dp
private val GroupLabelBottom = 10.dp
private val FactGap = 11.dp
private val FactColumnGap = 16.dp
private val FactLabelMin = 88.dp
private const val FACT_LABEL_SHARE = 0.34f / 1.34f
private val SourceGap = 14.dp
private val SourcePartGap = 6.dp
private val LinkTarget = 48.dp
private val Rule = 1.dp

const val HERO_DETAIL_TAG: String = "detail-hero"

@Composable
internal fun HeroDetail(detail: CatalogDetailPresentation, viewerMediaId: String?, onOpenViewer: (String) -> Unit) {
    val pager = stagePager(detail.media.map { it.id }, viewerMediaId)
    val chunks = remember(detail.sections) { detail.sections.map { it.key to ReadingChunks.split(it.text) } }
    val titles = detail.sections.associate { it.key to sectionTitle(it.key) }
    val sourcesTitle = stringResource(R.string.detail_sources)
    val target = remember(detail.id) { ContentTarget(ContentTargetType.CATALOG, detail.id) }
    val actions = hasDetailActions(target)
    val list = rememberLazyListState()
    DetailViewport(pager, list) { bounds ->
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(bottom = ContentBottom),
            modifier = Modifier.fillMaxSize().testTag(HERO_DETAIL_TAG),
        ) {
            item(key = "media", contentType = "media") {
                DetailCarousel(detail, pager, bounds, onOpenViewer)
            }
            item(key = "identity", contentType = "identity") {
                IdentityCard(detail, Modifier.padding(start = ContentInline, top = HeroGap, end = ContentInline))
            }
            // The actions slot after the identity (N13): 收藏 and 分享 with the favorite total.
            if (actions) {
                item(key = "actions", contentType = "actions") {
                    DetailContentActions(target, detail.title, FeedLayout.DOUBLE, Modifier.padding(start = ContentInline, top = HeroGap, end = ContentInline))
                }
            }
            if (detail.hasReadingFlow) {
                chunks.forEachIndexed { index, (key, parts) ->
                    section(key, titles.getValue(key), parts, top = if (index == 0) ReadingTop else ReadingGap)
                }
                if (detail.sourceCitations.isNotEmpty()) {
                    item(key = "sources", contentType = "sources") {
                        SourcesCard(
                            title = sourcesTitle,
                            citations = detail.sourceCitations,
                            modifier = Modifier.padding(start = ContentInline, top = if (chunks.isEmpty()) ReadingTop else ReadingGap, end = ContentInline),
                        )
                    }
                }
            }
        }
    }
}

/**
 * A reading section as lazy items: its heading, then its text in chunks (paragraphs, long ones
 * split at sentence ends), all drawn as one card, so a long transcription lays out only near the
 * screen (P2).
 */
private fun LazyListScope.section(key: DetailSectionKey, title: String, parts: List<String>, top: androidx.compose.ui.unit.Dp) {
    item(key = "section-${key.name}", contentType = "section-head") {
        val surface = ArtVennDesign.colors.getValue("background-surface")
        Box(Modifier.padding(start = ContentInline, top = top, end = ContentInline)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(surface, RoundedCornerShape(topStart = CardRadius, topEnd = CardRadius))
                    .padding(start = CardPadding, top = CardPadding, end = CardPadding),
            ) {
                SectionHeading(title)
            }
        }
    }
    items(count = parts.size, key = { "section-${key.name}-$it" }, contentType = { "section-text" }) { index ->
        val last = index == parts.lastIndex
        val surface = ArtVennDesign.colors.getValue("background-surface")
        val shape = if (last) RoundedCornerShape(bottomStart = CardRadius, bottomEnd = CardRadius) else RoundedCornerShape(0.dp)
        Box(Modifier.padding(horizontal = ContentInline)) {
            Text(
                text = parts[index],
                color = ArtVennDesign.colors.getValue("text-primary"),
                style = sectionTextStyle(),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surface, shape)
                    .padding(start = CardPadding, end = CardPadding, bottom = if (last) CardPadding else 0.dp),
            )
        }
    }
}

@Composable
internal fun sectionTextStyle(): TextStyle = ArtVennDesign.type("body").copy(lineHeight = 1.8.em)

@Composable
internal fun SectionHeading(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        color = ArtVennDesign.colors.getValue("text-primary"),
        style = headingStyle(),
        modifier = modifier.padding(bottom = GroupLabelBottom).semantics { heading() },
    )
}

@Composable
internal fun headingStyle(): TextStyle = ArtVennDesign.type("card-title").copy(fontWeight = FontWeight(650))

/** A Hero card: padding 24 dp, radius 16 dp, background-surface. */
@Composable
internal fun DetailCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .background(ArtVennDesign.colors.getValue("background-surface"), RoundedCornerShape(CardRadius))
            .padding(CardPadding),
        content = content,
    )
}

/** DetailIdentity: title, kind/period line, summary, 又名 and 基本资料, each only when present. */
@Composable
private fun IdentityCard(detail: CatalogDetailPresentation, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val primary = colors.getValue("text-primary")
    val secondary = colors.getValue("text-secondary")
    DetailCard(modifier) {
        Text(
            text = detail.title,
            color = primary,
            style = ArtVennDesign.type("section-title").copy(lineHeight = 1.35.em, letterSpacing = 0.02.em),
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = kindLine(detail),
            color = secondary,
            style = ArtVennDesign.type("metadata"),
            modifier = Modifier.padding(top = KindTop),
        )
        detail.summary?.let {
            Text(it, color = primary, style = ArtVennDesign.type("body").copy(lineHeight = 1.7.em), modifier = Modifier.padding(top = SummaryTop))
        }
        detail.aliasesText?.let {
            DetailGroup {
                Text(stringResource(R.string.detail_aliases), color = primary, style = headingStyle(), modifier = Modifier.padding(bottom = GroupLabelBottom))
                Text(it, color = primary, style = ArtVennDesign.type("body"))
            }
        }
        if (detail.facts.isNotEmpty()) {
            DetailGroup {
                SectionHeading(stringResource(R.string.detail_facts))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val labelWidth = max(FactLabelMin, (maxWidth - FactColumnGap) * FACT_LABEL_SHARE)
                    Column(verticalArrangement = Arrangement.spacedBy(FactGap)) {
                        for (fact in detail.facts) {
                            Row(horizontalArrangement = Arrangement.spacedBy(FactColumnGap)) {
                                Text(factLabel(fact.label), color = secondary, style = ArtVennDesign.type("body"), modifier = Modifier.width(labelWidth))
                                Text(factValue(fact), color = primary, style = ArtVennDesign.type("body"), modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A separated group of the identity card (又名, 基本资料): 20 dp below a rule, 18 dp inside it. */
@Composable
internal fun DetailGroup(content: @Composable ColumnScope.() -> Unit) {
    val rule = ArtVennDesign.colors.getValue("border-subtle")
    Column(
        Modifier
            .padding(top = GroupTop)
            .fillMaxWidth()
            .drawBehind { drawLine(rule, Offset(0f, Rule.toPx() / 2f), Offset(size.width, Rule.toPx() / 2f), Rule.toPx()) }
            .padding(top = GroupInner),
        content = content,
    )
}

/** 资料来源: each source's label, citation, 查看来源 (HTTP(S) only, in the browser) and 适用于 line. */
@Composable
private fun SourcesCard(title: String, citations: List<DetailCitation>, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val primary = colors.getValue("text-primary")
    val uriHandler = LocalUriHandler.current
    DetailCard(modifier) {
        SectionHeading(title)
        Column(verticalArrangement = Arrangement.spacedBy(SourceGap)) {
            for (citation in citations) {
                Column(verticalArrangement = Arrangement.spacedBy(SourcePartGap)) {
                    Text(citation.label, color = primary, style = sectionTextStyle().copy(fontWeight = FontWeight.Bold))
                    citation.citation?.let { Text(it, color = primary, style = sectionTextStyle()) }
                    citation.openableUrl?.let { url ->
                        Box(
                            Modifier
                                .heightIn(min = LinkTarget)
                                .widthIn(min = LinkTarget)
                                .clickable(role = Role.Button) { uriHandler.openUri(url) },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(stringResource(R.string.detail_source_link), color = colors.getValue("seal-red"), style = sectionTextStyle())
                        }
                    }
                    scopeLine(citation)?.let {
                        Text(it, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("metadata"))
                    }
                }
            }
        }
    }
}
