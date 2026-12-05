package com.artvenn.app.editorial

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.detail.DetailHeader
import com.artvenn.app.detail.DetailDiscussion
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.DiscussionJump
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ArticleManagedMedia
import com.artvenn.model.ArticlePresentation
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.PublishedArticleBlock
import com.artvenn.model.PublishedArticleBlockKind
import com.artvenn.model.PublishedArticleBlockProps
import com.artvenn.model.PublishedArticleCollectionMember
import com.artvenn.model.PublishedArticleDetail
import com.artvenn.model.PublishedArticleResolvedReference
import com.artvenn.reading.ArticlePresentationGeometry
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.ResponsiveMedia
import java.net.URI
import kotlinx.coroutines.CancellationException

private const val EDITORIAL_PAGE_SIZE = 12

private data class EditorialCard(
    val id: String,
    val title: String,
    val subtitle: String?,
    val summary: String?,
    val byline: String?,
    val cover: ImageMedia?,
)

private data class EditorialCardsPage(val entries: List<EditorialCard>, val page: Long, val totalPages: Long)

@Composable
internal fun EditorialIndex(collections: Boolean, active: Boolean, padding: PaddingValues, onOpen: (String, Boolean) -> Unit) {
    val sources = LocalEditorialSources.current?.takeIf { active || it.isInitialized() }?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()

    suspend fun load(page: Long): EditorialCardsPage = sources.read(reader) { client, credential ->
        if (collections) {
            val result = client.listPublishedArticleCollections(page, EDITORIAL_PAGE_SIZE, credential)
            EditorialCardsPage(result.items.map {
                EditorialCard(it.id, it.title, it.subtitle, it.summary, it.category, it.cover?.let(ImageMedia::of))
            }, result.page, result.totalPages)
        } else {
            val result = client.listPublishedArticles(page, EDITORIAL_PAGE_SIZE, ArticlePresentation.NEWS, credential)
            EditorialCardsPage(result.items.map {
                EditorialCard(it.id, it.title, it.subtitle, it.summary, it.byline, it.managedCover?.imageMedia() ?: it.cover?.let(ImageMedia::of))
            }, result.page, result.totalPages)
        }
    }

    val first = rememberEditorialRequest(sources, reader, collections, active) { load(1) }
    val initial = (first.state as? EditorialRead.Ready)?.value
    var appended by remember(reader, collections, initial) { mutableStateOf<EditorialCardsPage?>(null) }
    var requestedPage by remember(reader, collections) { mutableStateOf<Long?>(null) }
    var loadMoreFailed by remember(reader, collections) { mutableStateOf(false) }
    val current = appended ?: initial
    LaunchedEffect(sources, reader, collections, active, requestedPage) {
        val page = requestedPage ?: return@LaunchedEffect
        if (!active || current == null) return@LaunchedEffect
        try {
            val result = load(page)
            check(result.page == page)
            appended = result.copy(entries = (current.entries + result.entries).distinctBy(EditorialCard::id))
            loadMoreFailed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadMoreFailed = true
        } finally {
            requestedPage = null
        }
    }

    when (first.state) {
        EditorialRead.Loading -> ReadingNotice(R.string.loading, padding)
        is EditorialRead.Failed -> ReadingNotice(R.string.a5_editorial_failed, padding, first::retry)
        is EditorialRead.Ready -> {
            if (current == null || current.entries.isEmpty()) {
                ReadingNotice(if (collections) R.string.a5_collections_empty else R.string.a5_articles_empty, padding)
                return
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag(if (collections) "collection-index" else "article-index"),
                contentPadding = padding, verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
            ) {
                items(current.entries, key = EditorialCard::id) { card ->
                    EditorialCardRow(card, onClick = { onOpen(card.id, collections) })
                }
                if (current.page < current.totalPages) {
                    item("load-more") {
                        FooterButton(
                            stringResource(if (loadMoreFailed) R.string.retry else if (requestedPage != null) R.string.loading else R.string.a5_load_more),
                            enabled = requestedPage == null,
                            onClick = { requestedPage = current.page + 1 },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditorialDetailLayer(layer: ShellLayer.EditorialDetail, top: Boolean, onAction: (ShellAction) -> Unit) {
    val sources = LocalEditorialSources.current?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val close = { onAction(ShellAction.CloseLayer(layer.identity)) }
    Column(Modifier.fillMaxSize().testTag(if (layer.collection) "collection-detail" else "article-detail")) {
        if (layer.collection) {
            DetailHeader(close)
            val result = rememberEditorialRequest(sources, reader, layer.identity, top) {
                sources.read(reader) { client, credential -> client.readPublishedArticleCollection(layer.id, credential) }
            }
            when (val state = result.state) {
                EditorialRead.Loading -> ReadingNotice(R.string.loading)
                is EditorialRead.Failed -> ReadingNotice(
                    if (state.unavailable) R.string.a5_editorial_unavailable else R.string.a5_editorial_failed,
                    retry = result::retry,
                )
                is EditorialRead.Ready -> {
                    val detail = state.value
                    val space = ArtVennDesign.spacing
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(space.getValue(4)),
                        verticalArrangement = Arrangement.spacedBy(space.getValue(4)),
                    ) {
                        item("collection-header") {
                            EditorialHeading(detail.title, detail.subtitle, detail.summary, detail.category, detail.cover?.let(ImageMedia::of))
                        }
                        if (detail.members.isEmpty()) item("empty") { ReadingNotice(R.string.a5_collection_no_members) }
                        items(detail.members) { member ->
                            when (member) {
                                is PublishedArticleCollectionMember.Article -> {
                                    val article = member.article
                                    EditorialCardRow(
                                        EditorialCard(article.id, article.title, article.subtitle, article.summary, article.byline,
                                            article.managedCover?.imageMedia() ?: article.cover?.let(ImageMedia::of)),
                                    ) { onAction(ShellAction.OpenEditorialDetail(article.id)) }
                                }
                                is PublishedArticleCollectionMember.Catalog -> {
                                    val record = member.record
                                    EditorialCardRow(EditorialCard(record.id, record.title, record.periodLabel, record.summary, null,
                                        record.representativeMedia?.let(ImageMedia::of))) {
                                        onAction(ShellAction.OpenDetail(record.id))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            ArticleDetail(layer.id, sources, reader, top, close, onAction, layer.jump)
        }
    }
}

@Composable
private fun ArticleDetail(
    id: String,
    sources: EditorialSources,
    reader: com.artvenn.app.discussion.DiscussionReader,
    top: Boolean,
    close: () -> Unit,
    onAction: (ShellAction) -> Unit,
    jump: DiscussionJump?,
) {
    val request = rememberEditorialRequest(sources, reader, id, top) {
        sources.read(reader) { client, credential -> client.readPublishedArticle(id, credential) }
    }
    val detail = (request.state as? EditorialRead.Ready)?.value
    val availableJump = jump.takeIf { detail != null }
    DetailDiscussion(
        DiscussionTarget(DiscussionTargetType.ARTICLE, id), top, Modifier, onAction, jump = availableJump,
    ) { openDiscussion ->
        Column(Modifier.fillMaxSize()) {
            DetailHeader(onBack = close, onOpenDiscussion = openDiscussion.takeIf { detail != null })
            when (val state = request.state) {
                EditorialRead.Loading -> ReadingNotice(R.string.loading)
                is EditorialRead.Failed -> ReadingNotice(
                    if (state.unavailable) R.string.a5_editorial_unavailable else R.string.a5_editorial_failed,
                    retry = request::retry,
                )
                is EditorialRead.Ready -> PublishedArticleBody(state.value) { onAction(ShellAction.OpenDetail(it)) }
            }
        }
    }
}

@Composable
private fun EditorialCardRow(card: EditorialCard, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(colors.getValue("background-surface"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .clickable(role = Role.Button, onClick = onClick).padding(space.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(space.getValue(2)),
    ) {
        EditorialHeading(card.title, card.subtitle, card.summary, card.byline, card.cover, compact = true)
    }
}

@Composable
private fun EditorialHeading(
    title: String,
    subtitle: String?,
    description: String?,
    byline: String?,
    cover: ImageMedia?,
    compact: Boolean = false,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(verticalArrangement = Arrangement.spacedBy(space.getValue(2))) {
        if (cover != null) ArticlePicture(cover, title)
        Text(title, style = ArtVennDesign.type(if (compact) "card-title" else "page-title", editorial = true),
            color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
        if (!subtitle.isNullOrBlank()) Text(subtitle, style = ArtVennDesign.type("body"), color = colors.getValue("text-primary"))
        if (!byline.isNullOrBlank()) Text(byline, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
        if (!description.isNullOrBlank()) Text(description, style = ArtVennDesign.type("body"), color = colors.getValue("text-secondary"))
    }
}

@Composable
private fun PublishedArticleBody(article: PublishedArticleDetail, onCatalog: (String) -> Unit) {
    val spacing = ArtVennDesign.spacing
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
    ) {
        item("heading") {
            EditorialHeading(article.title, article.subtitle, null, article.byline,
                article.managedCover?.imageMedia() ?: article.cover?.let(ImageMedia::of))
        }
        article.intro?.takeIf(String::isNotBlank)?.let { intro -> item("intro") { BodyText(intro) } }
        val document = article.document
        if (document != null && document.blocks.isNotEmpty()) {
            items(flattenBlocks(document.blocks)) { entry -> ArticleBlock(entry, article, onCatalog) }
        } else {
            paragraphs(article)
        }
        if (article.citations.isNotEmpty()) {
            item("citations") {
                Text(stringResource(R.string.a5_citations), style = ArtVennDesign.type("card-title"), modifier = Modifier.semantics { heading() })
            }
            items(article.citations) { citation ->
                val color = ArtVennDesign.colors.getValue("text-primary")
                Text(buildAnnotatedString {
                    val link = safeArticleUrl(citation.url)
                    if (link == null) append(citation.text)
                    else withLink(LinkAnnotation.Url(link, TextLinkStyles(style = SpanStyle(textDecoration = TextDecoration.Underline)))) {
                        append(citation.text)
                    }
                }, style = ArtVennDesign.type("body"), color = color)
            }
        }
    }
}

private fun LazyListScope.paragraphs(article: PublishedArticleDetail) {
    items(article.sections) { section ->
        Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
            section.heading?.takeIf(String::isNotBlank)?.let {
                Text(it, style = ArtVennDesign.type("card-title", editorial = true), modifier = Modifier.semantics { heading() })
            }
            section.paragraphs.forEach { BodyText(it) }
            section.image?.let { ArticlePicture(ImageMedia.of(it), it.alt.ifBlank { article.title }) }
            section.imageCaption?.let { BodyText(it, secondary = true) }
        }
    }
}

private data class DisplayBlock(val block: PublishedArticleBlock, val depth: Int, val number: Int?)

private fun flattenBlocks(blocks: List<PublishedArticleBlock>, depth: Int = 0): List<DisplayBlock> {
    var number = 0
    return buildList {
        for (block in blocks) {
            number = if (block.kind == PublishedArticleBlockKind.NUMBERED_LIST_ITEM) block.props.start ?: number + 1 else 0
            add(DisplayBlock(block, depth.coerceAtMost(6), number.takeIf { it > 0 }))
            addAll(flattenBlocks(block.children, depth + 1))
        }
    }
}

@Composable
private fun ArticleBlock(entry: DisplayBlock, article: PublishedArticleDetail, onCatalog: (String) -> Unit) {
    val block = entry.block
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val inset = Modifier.fillMaxWidth().padding(start = space.getValue(3) * entry.depth)
    when (block.kind) {
        PublishedArticleBlockKind.DIVIDER -> HorizontalDivider(color = colors.getValue("border-subtle"))
        PublishedArticleBlockKind.MANAGED_IMAGE ->
            ReferencedArticleImage(block.props.refId, block.props.alt, block.props.caption, article, inset, block.props)
        PublishedArticleBlockKind.IMAGE_GALLERY -> {
            val refs = article.document?.galleries?.get(block.props.groupId)?.referenceIds.orEmpty()
            if (refs.isEmpty()) {
                ReadingNotice(R.string.a5_media_unavailable)
            } else {
                val pager = rememberPagerState { refs.size }
                Column(inset, horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalPager(state = pager, key = { it }, modifier = Modifier.fillMaxWidth()) { index ->
                        ReferencedArticleImage(refs[index], null, null, article)
                    }
                    if (refs.size > 1) {
                        Text("${pager.currentPage + 1} / ${refs.size}", style = ArtVennDesign.type("body-small"),
                            color = colors.getValue("text-secondary"))
                    }
                }
            }
        }
        PublishedArticleBlockKind.CATALOG_REFERENCE -> {
            val id = block.props.catalogId
            if (id == null) ReadingNotice(R.string.a5_media_unavailable)
            else FooterButton(block.props.caption?.takeIf(String::isNotBlank) ?: stringResource(R.string.a5_open_catalog),
                enabled = true, onClick = { onCatalog(id) }, modifier = inset)
        }
        PublishedArticleBlockKind.UNKNOWN -> ReadingNotice(R.string.a5_unsupported_block)
        else -> {
            val style = ArtVennDesign.type(
                ArticlePresentationGeometry.typeName(block.kind, block.props.level),
                editorial = block.kind == PublishedArticleBlockKind.HEADING,
            ).copy(
                lineHeight = (ArtVennDesign.articleLineHeight[block.props.lineSpacing]
                    ?: ArtVennDesign.articleLineHeight.getValue("normal")).em,
            )
            Text(
                buildAnnotatedString {
                    if (block.kind == PublishedArticleBlockKind.BULLET_LIST_ITEM) append("• ")
                    entry.number?.let { append("$it. ") }
                    block.content.forEach { span ->
                        val spanStyle = SpanStyle(
                            fontWeight = if (span.bold) FontWeight.Bold else null,
                            fontStyle = if (span.italic) FontStyle.Italic else null,
                            textDecoration = if (span.underline) TextDecoration.Underline else null,
                            color = articleColor(span.textColor) ?: Color.Unspecified,
                            background = articleColor(span.backgroundColor) ?: Color.Unspecified,
                        )
                        val url = safeArticleUrl(span.href)
                        withStyle(spanStyle) {
                            if (url == null) append(span.text)
                            else withLink(LinkAnnotation.Url(url, TextLinkStyles(style = SpanStyle(textDecoration = TextDecoration.Underline)))) {
                                append(span.text)
                            }
                        }
                    }
                },
                modifier = if (block.kind == PublishedArticleBlockKind.HEADING) inset.semantics { heading() } else inset,
                style = style, color = if (block.kind == PublishedArticleBlockKind.QUOTE) colors.getValue("text-secondary") else colors.getValue("text-primary"),
                textAlign = when (block.props.textAlignment) {
                    "center" -> TextAlign.Center
                    "right" -> TextAlign.End
                    "justify" -> TextAlign.Justify
                    else -> TextAlign.Start
                },
            )
        }
    }
}

@Composable
private fun ReferencedArticleImage(
    id: String?,
    alt: String?,
    caption: String?,
    article: PublishedArticleDetail,
    modifier: Modifier = Modifier,
    props: PublishedArticleBlockProps? = null,
) {
    val resolved = article.resolvedReferences[id]
    val media = when (resolved) {
        is PublishedArticleResolvedReference.Managed -> resolved.media.imageMedia()
        is PublishedArticleResolvedReference.Catalog -> ImageMedia.of(resolved.media)
        else -> null
    }
    if (media == null) {
        ReadingNotice(R.string.a5_media_unavailable)
        return
    }
    val label = alt ?: (resolved as? PublishedArticleResolvedReference.Catalog)?.media?.alt ?: article.title
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        PublishedArticlePicture(media, label, props)
        caption?.takeIf(String::isNotBlank)?.let {
            Text(
                it, style = ArtVennDesign.type("body-small"), color = ArtVennDesign.colors.getValue("text-secondary"),
                modifier = Modifier.fillMaxWidth(ArticlePresentationGeometry.imageShare(props)),
            )
        }
    }
}

private fun ArticleManagedMedia.imageMedia(): ImageMedia =
    ImageMedia(id, ResponsiveMedia(src, width.toLong(), height.toLong(),
        renditions?.map { RenditionCandidate(it.src, it.width, it.height) }), placeholderColor)

@Composable
private fun ArticlePicture(media: ImageMedia, label: String) {
    val ratio = (media.responsive.width.toFloat() / media.responsive.height.coerceAtLeast(1)).coerceIn(.33f, 4f)
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(ratio)) {
        val demand = with(LocalDensity.current) { maxWidth.toPx().toDouble() }
        ArtVennImage(media, demand, ImageFraming.Contain, label, Modifier.fillMaxSize())
    }
}

@Composable
private fun BodyText(text: String, secondary: Boolean = false) {
    Text(text, style = ArtVennDesign.type(if (secondary) "body-small" else "body"),
        color = ArtVennDesign.colors.getValue(if (secondary) "text-secondary" else "text-primary"))
}

internal fun safeArticleUrl(value: String?): String? {
    if (value == null) return null
    val parsed = runCatching { URI(value) }.getOrNull() ?: return null
    return value.takeIf {
        (parsed.scheme.equals("https", true) || parsed.scheme.equals("http", true)) &&
            !parsed.host.isNullOrEmpty() && parsed.rawUserInfo == null
    }
}

private fun articleColor(value: String?): Color? {
    if (value == null || !Regex("^#[0-9a-fA-F]{6}$").matches(value)) return null
    return Color((0xff000000L or value.substring(1).toLong(16)).toInt())
}
