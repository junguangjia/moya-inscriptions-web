package com.artvenn.app.editorial

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.model.ArticlePresentation
import com.artvenn.model.PublishedArticleSummary
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private enum class IndexLoad { IDLE, REFRESH, MORE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorialIndex(academic: Boolean, active: Boolean, padding: PaddingValues, onOpen: (String) -> Unit) {
    val sources = LocalEditorialSources.current?.takeIf { active || it.isInitialized() }?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val presentation = if (academic) ArticlePresentation.ACADEMIC else ArticlePresentation.NEWS
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val lists = sources.articles
    val refused by lists.refusals.collectAsStateWithLifecycle()
    val state = rememberLazyListState()
    var page by remember(lists, reader, revision, presentation, active) { mutableStateOf(lists.peek(reader, revision, presentation)) }
    var load by remember(lists, reader, revision, active) { mutableStateOf(IndexLoad.IDLE) }
    var failed by remember(lists, reader, revision, active) { mutableStateOf(IndexLoad.IDLE) }
    var attempt by remember(lists, reader, revision, active) { mutableIntStateOf(0) }
    fun request(kind: IndexLoad) {
        if (active && load == IndexLoad.IDLE) {
            load = kind
            attempt++
        }
    }
    LaunchedEffect(lists, reader, revision, presentation, active, attempt) {
        if (!active) return@LaunchedEffect
        val operation = if (load == IndexLoad.MORE) IndexLoad.MORE else IndexLoad.REFRESH
        val shown = page
        load = operation
        failed = IndexLoad.IDLE
        try {
            val result = if (operation == IndexLoad.MORE && shown != null) {
                lists.more(reader, revision, presentation, shown)
            } else {
                lists.first(reader, revision, presentation, force = attempt != 0)
            }
            currentCoroutineContext().ensureActive()
            page = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (lists.peek(reader, revision, presentation) == null) page = null
            failed = operation
        } finally {
            load = IndexLoad.IDLE
        }
    }
    val error = if (academic) R.string.web_topics_unavailable else R.string.web_news_unavailable
    PullToRefreshBox(
        isRefreshing = load == IndexLoad.REFRESH && attempt > 0,
        onRefresh = { request(IndexLoad.REFRESH) },
        modifier = Modifier.fillMaxSize(),
    ) {
        val shown = page
        val rows = remember(shown, refused) { shown?.items.orEmpty().filterNot { it.id in refused } }
        if (shown == null || rows.isEmpty()) {
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                when {
                    failed != IndexLoad.IDLE -> EditorialFeedState(error, padding) { request(IndexLoad.REFRESH) }
                    shown == null -> EditorialFeedState(R.string.loading, padding)
                    else -> EditorialFeedState(if (academic) R.string.a5_collections_empty else R.string.a5_articles_empty, padding)
                }
            }
        } else Column(Modifier.fillMaxSize()) {
            if (failed == IndexLoad.REFRESH) ArtVennErrorLine(
                message = stringResource(error),
                retryLabel = stringResource(R.string.retry),
                onRetry = { request(IndexLoad.REFRESH) },
            )
            val space = ArtVennDesign.spacing
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag(if (academic) "academic-index" else "article-index"),
                contentPadding = padding, state = state,
                verticalArrangement = Arrangement.spacedBy(space.getValue(4)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                itemsIndexed(rows, key = { _, article -> article.id }, contentType = { at, _ -> if (academic) -1 else at % 3 == 0 }) { at, article ->
                    val open = {
                        lists.select(reader, revision, article)
                        onOpen(article.id)
                    }
                    if (academic) AcademicEditorialCard(article, open)
                    else NewsEditorialCard(article, at % 3 == 0, open)
                }
                if (shown.page < shown.totalPages) {
                    item("load") {
                        val label = when {
                            load == IndexLoad.MORE -> R.string.loading
                            failed == IndexLoad.MORE -> R.string.retry
                            else -> R.string.web_editorial_load_more
                        }
                        SheetAction(stringResource(label), { request(IndexLoad.MORE) }, load == IndexLoad.IDLE)
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorialFeedState(label: Int, padding: PaddingValues, retry: (() -> Unit)? = null) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(
        Modifier.fillMaxWidth().padding(top = padding.calculateTopPadding()).heightIn(min = 240.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(space.getValue(3), Alignment.CenterVertically),
    ) {
        Text(stringResource(label), color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("section-title").copy(fontWeight = FontWeight.SemiBold))
        if (retry != null) {
            val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("xs"))
            Text(
                stringResource(R.string.retry), color = colors.getValue("text-primary"), style = ArtVennDesign.type("caption"),
                modifier = Modifier.clip(shape).background(colors.getValue("background-muted"))
                    .border(1.dp, colors.getValue("border-default"), shape)
                    .clickable(role = Role.Button, onClick = retry).padding(horizontal = space.getValue(2), vertical = space.getValue(1)),
            )
        }
    }
}

@Composable
private fun NewsEditorialCard(article: PublishedArticleSummary, large: Boolean, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    BoxWithConstraints(
        Modifier.widthIn(max = 760.dp).fillMaxWidth().shadow(1.dp, shape).clip(shape)
            .background(colors.getValue("background-elevated")).clickable(role = Role.Button, onClick = onClick),
    ) {
        if (large) {
            val cardWidth = maxWidth
            Column {
                EditorialCover(article, Modifier.fillMaxWidth().aspectRatio(16f / 10), cardWidth)
                NewsCardCopy(article, true, Modifier.padding(space.getValue(6)))
            }
        } else {
            val thumbnail = when {
                maxWidth < 340.dp -> 76.dp
                maxWidth >= 740.dp -> 180.dp
                else -> 100.dp
            }
            Row(
                Modifier.fillMaxWidth().padding(space.getValue(4)),
                horizontalArrangement = Arrangement.spacedBy(space.getValue(4)),
            ) {
                NewsCardCopy(article, false, Modifier.weight(1f))
                EditorialCover(article, Modifier.width(thumbnail).aspectRatio(1f)
                    .clip(RoundedCornerShape(ArtVennDesign.radii.getValue("md"))), thumbnail)
            }
        }
    }
}

@Composable
private fun NewsCardCopy(article: PublishedArticleSummary, large: Boolean, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val span = space.getValue(if (large) 3 else 2)
    val published = editorialDate(article.publishedAt)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(span)) {
        article.section?.takeIf(String::isNotBlank)?.let { category ->
            Text(category, color = colors.getValue("seal-red"),
                style = ArtVennDesign.type("caption").copy(fontWeight = FontWeight.SemiBold, letterSpacing = .08.em))
        }
        Text(article.title,
            style = ArtVennDesign.type(if (large) "section-title" else "card-title", editorial = true)
                .copy(fontWeight = FontWeight.SemiBold, lineHeight = (if (large) 1.5 else 1.6).em),
            color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
        article.summary?.takeIf(String::isNotBlank)?.let { summary ->
            Text(summary, style = ArtVennDesign.type("body-small").copy(lineHeight = 1.65.em),
                color = colors.getValue("text-secondary"), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = space.getValue(2)),
            horizontalArrangement = Arrangement.spacedBy(space.getValue(3)),
        ) {
            Text(article.byline, Modifier.weight(1f), style = ArtVennDesign.type("caption"),
                color = colors.getValue("text-tertiary"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (published.isNotBlank()) Text(published, style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"))
        }
    }
}

@Composable
private fun AcademicEditorialCard(article: PublishedArticleSummary, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val ink = colors.getValue("ink-black")
    val paper = colors.getValue("paper-light")
    BoxWithConstraints(
        Modifier.widthIn(max = 760.dp).fillMaxWidth().heightIn(min = 410.dp)
            .clip(shape).background(ink).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.BottomStart,
    ) {
        EditorialCover(article, Modifier.matchParentSize(), maxWidth, ink)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Transparent, .18f to Color.Transparent, .38f to ink.copy(alpha = .24f),
            .70f to ink.copy(alpha = .78f), 1f to ink.copy(alpha = .94f),
        )))
        val specialInset = space.getValue(if (maxWidth < 345.dp) 6 else 7)
        Column(
            Modifier.fillMaxWidth().padding(specialInset),
            verticalArrangement = Arrangement.spacedBy(space.getValue(3)),
        ) {
            val category = listOfNotNull(article.issue, article.section).filter(String::isNotBlank).joinToString(" / ")
            if (category.isNotEmpty()) Text(category, style = ArtVennDesign.type("caption")
                .copy(letterSpacing = .12.em, lineHeight = 1.8.em), color = paper)
            Text(article.title, style = ArtVennDesign.type("page-title", editorial = true)
                .copy(fontWeight = FontWeight.SemiBold, lineHeight = 1.4.em, letterSpacing = .08.em), color = paper,
                modifier = Modifier.semantics { heading() })
            article.subtitle?.takeIf(String::isNotBlank)?.let {
                Text(it, style = ArtVennDesign.type("card-title", editorial = true).copy(lineHeight = 1.6.em, letterSpacing = .04.em),
                    color = paper)
            }
            article.summary?.takeIf(String::isNotBlank)?.let {
                Text(it, style = ArtVennDesign.type("body-small").copy(lineHeight = 1.9.em), color = paper,
                    maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = space.getValue(2)))
            }
        }
    }
}

@Composable
private fun EditorialCover(article: PublishedArticleSummary, modifier: Modifier, desired: androidx.compose.ui.unit.Dp, fallback: Color? = null) {
    val cover = article.managedCover?.imageMedia() ?: article.cover?.let(ImageMedia::of)
    if (cover == null) {
        Box(modifier.background(fallback ?: ArtVennDesign.colors.getValue("background-muted")))
    } else {
        val px = with(LocalDensity.current) { desired.toPx().toDouble() }
        val label = article.cover?.alt.orEmpty()
        ArtVennImage(cover, px, ImageFraming.Cover(), label, modifier)
    }
}

@Composable
internal fun editorialDate(iso: String): String {
    val date = remember(iso) {
        runCatching { OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
    } ?: return ""
    return when (val days = ChronoUnit.DAYS.between(date, LocalDate.now())) {
        in Long.MIN_VALUE..0 -> stringResource(R.string.web_editorial_today)
        1L -> stringResource(R.string.web_editorial_yesterday)
        in 2L..6L -> stringResource(R.string.web_editorial_days_ago, days)
        else -> stringResource(R.string.web_editorial_full_date, date.year, date.monthValue, date.dayOfMonth)
    }
}
