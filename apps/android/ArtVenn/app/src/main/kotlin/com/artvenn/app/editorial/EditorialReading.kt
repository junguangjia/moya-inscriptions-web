package com.artvenn.app.editorial

import androidx.activity.compose.BackHandler
import com.artvenn.app.discussion.rememberDiscussionExit
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.detail.DetailDiscussion
import com.artvenn.app.detail.DetailDiscussionVisit
import com.artvenn.app.detail.rememberDetailDiscussionVisit
import com.artvenn.app.discussion.DiscussionPresentation
import com.artvenn.app.discussion.discussionPresentation
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.messages.LocalSupportSources
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.DiscussionJump
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ViewerOwner
import com.artvenn.app.viewer.ViewerContent
import com.artvenn.app.viewer.ViewerImage
import com.artvenn.app.viewer.ViewerResolution
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.model.ArticleManagedMedia
import com.artvenn.model.ArticlePresentation
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.PublishedArticleBlock
import com.artvenn.model.PublishedArticleBlockKind
import com.artvenn.model.PublishedArticleBlockProps
import com.artvenn.model.PublishedArticleCollectionDetail
import com.artvenn.model.PublishedArticleCollectionMember
import com.artvenn.model.PublishedArticleDetail
import com.artvenn.model.PublishedArticleResolvedReference
import com.artvenn.model.PublishedLivePhoto
import com.artvenn.model.CatalogMedia
import com.artvenn.reading.ArticlePresentationGeometry
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.ResponsiveMedia
import java.net.URI
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun EditorialDetailLayer(
    layer: ShellLayer.EditorialDetail, top: Boolean, onAction: (ShellAction) -> Unit, viewerOpen: Boolean = false,
) {
    val sources = LocalEditorialSources.current?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val close = { onAction(ShellAction.CloseLayer(layer.identity)) }
    Column(Modifier.fillMaxSize().testTag(if (layer.collection) "collection-detail" else "article-detail")) {
        if (layer.collection) {
            EditorialReaderHeader(R.string.a5_collection, close)
            val revision by sources.contentRevision.collectAsStateWithLifecycle()
            val lists = sources.articles
            val denied by lists.refusals.collectAsStateWithLifecycle()
            val result = rememberEditorialRequest(sources, reader, Triple(layer.identity, lists, revision), top) {
                sources.readPublication(reader, revision, layer.id) { client, credential ->
                    client.readPublishedArticleCollection(layer.id, credential).also { check(it.id == layer.id) }
                }.also { lists.remember(reader, revision, it) }
            }
            when (val state = result.state) {
                EditorialRead.Loading, is EditorialRead.Failed -> {
                    val failure = state as? EditorialRead.Failed
                    val intro = lists.collectionTitle(reader, revision, layer.id)
                    if (intro != null && failure?.unavailable != true) {
                        Column(Modifier.padding(ArtVennDesign.spacing.getValue(6))) { CollectionIntro(intro) }
                    }
                    if (failure == null) ReadingNotice(R.string.loading)
                    else ReadingNotice(
                        if (failure.unavailable) R.string.a5_editorial_unavailable else R.string.a5_editorial_failed,
                        retry = result::retry,
                    )
                }
                is EditorialRead.Ready -> {
                    val detail = state.value
                    val space = ArtVennDesign.spacing
                    val colors = ArtVennDesign.colors
                    LazyColumn(
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = space.getValue(6), vertical = space.getValue(7)),
                        verticalArrangement = Arrangement.spacedBy(space.getValue(5)),
                    ) {
                        item("collection-header") { CollectionIntro(detail) }
                        item("collection-index-heading") {
                            Text(stringResource(R.string.web_editorial_collection_contents), style = ArtVennDesign.type("section-title", editorial = true),
                                color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
                        }
                        if (detail.members.isEmpty()) item("empty") { ReadingNotice(R.string.a5_collection_no_members) }
                        items(detail.members) { member ->
                            when (member) {
                                is PublishedArticleCollectionMember.Article -> {
                                    val article = member.article
                                    if (article.id in denied) return@items
                                    CollectionMember(article.title, article.summary, article.byline, R.string.web_editorial_expand_reading) {
                                        lists.select(reader, revision, article)
                                        onAction(ShellAction.OpenEditorialDetail(article.id))
                                    }
                                }
                                is PublishedArticleCollectionMember.Catalog -> {
                                    val record = member.record
                                    CollectionMember(record.title, record.summary, stringResource(R.string.web_editorial_catalog_record), R.string.web_editorial_view_member) {
                                        onAction(ShellAction.OpenDetail(record.id))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            ArticleDetail(layer.id, sources, reader, top, top || viewerOpen, close, onAction, layer.jump)
        }
    }
}

@Composable
private fun ArticleDetail(
    id: String,
    sources: EditorialSources,
    reader: com.artvenn.app.discussion.DiscussionReader,
    top: Boolean,
    loadActive: Boolean,
    close: () -> Unit,
    onAction: (ShellAction) -> Unit,
    jump: DiscussionJump?,
) {
    val owner = checkNotNull(LocalViewModelStoreOwner.current)
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val lists = sources.articles
    val request = publishedArticleRequest(sources, reader, id, owner)
    LoadEditorialRequest(request, loadActive) {
        sources.readPublication(reader, revision, id) { client, credential ->
            client.readPublishedArticle(id, credential).also { check(it.id == id) }
        }.also { lists.remember(reader, revision, it) }
    }
    val summary = if (request.state is EditorialRead.Ready) null else lists.summary(reader, revision, id)
    val detail = (request.state as? EditorialRead.Ready)?.value
    val inMemory = if (detail == null) lists.text(reader, revision, id) else null
    var disk by remember(request, summary?.updatedAt) { mutableStateOf<PublishedArticleDetail?>(null) }
    LaunchedEffect(request, summary?.updatedAt, loadActive) {
        if (loadActive && inMemory == null && summary != null) {
            disk = sources.localArticle(reader, revision, id, summary.updatedAt)
        }
    }
    LaunchedEffect(request, detail) {
        if (detail != null && !request.storageAttempted) {
            request.storageAttempted = true
            sources.keepArticle(reader, revision, detail)
        }
    }
    val preview = inMemory ?: disk?.takeIf { summary != null && lists.allowed(id) && it.updatedAt == summary.updatedAt }
    val availableJump = jump.takeIf { detail != null }
    val scroll = rememberLazyListState()
    val endTolerance = with(LocalDensity.current) { 8.dp.roundToPx() }
    val target = remember(id) { DiscussionTarget(DiscussionTargetType.ARTICLE, id) }
    var inline by rememberSaveable(id) { mutableStateOf(false) }
    DetailDiscussion(
        target, top, Modifier, onAction, jump = availableJump,
    ) { openDiscussion ->
        val support = LocalSupportSources.current
        val visit = if (inline && detail != null && openDiscussion != null) rememberDetailDiscussionVisit(target) else null
        val presentation = visit?.let {
            discussionPresentation(
                it.model,
                onOpenProfile = { id -> onAction(ShellAction.OpenProfile(id, fromComment = true)) },
                onSignIn = { onAction(ShellAction.OpenSignIn()) },
                onReport = support?.let {
                    { commentId -> onAction(ShellAction.OpenReport(CommunityReportTarget(CommunityReportTargetType.COMMENT, commentId))) }
                },
                active = top,
            )
        }
        val status = visit?.model?.state?.collectAsStateWithLifecycle()?.value
        val blocking = status?.sending == true || status?.attachmentSendPending == true || status?.inputStatus?.unsaved == true
        val blocksRetreat by rememberUpdatedState(blocking)
        var confirmLeave by remember { mutableStateOf(false) }
        val leave = rememberDiscussionExit(visit?.model, top) {
            val current = visit?.model?.state?.value
            if (current?.attachmentSendPending == true && !current.sending) {
                confirmLeave = true
            } else if (current?.sending != true) {
                close()
            }
        }
        BackHandler(enabled = top && blocking, onBack = leave)
        if (top && confirmLeave) SettingsConfirmDialog(
            text = stringResource(R.string.discussion_confirm_leave_uncertain),
            onDismiss = { confirmLeave = false },
            onConfirm = {
                confirmLeave = false
                visit?.model?.abandonAttachmentRetry()
                close()
            },
        )
        LaunchedEffect(scroll, detail?.id, top, openDiscussion != null) {
            if (!top || detail == null || openDiscussion == null) return@LaunchedEffect
            var previous: ArticleScrollObservation? = null
            snapshotFlow {
                val layout = scroll.layoutInfo
                ArticleScrollObservation(
                    scroll.firstVisibleItemIndex, scroll.firstVisibleItemScrollOffset,
                    scroll.isScrollInProgress,
                    layout.totalItemsCount > 0 && !scroll.canScrollForward,
                    layout.visibleItemsInfo.firstOrNull { it.key == "reader-discussion" }
                        ?.let { it.offset >= layout.viewportEndOffset - endTolerance } == true,
                )
            }.collect { observation ->
                val before = previous
                if (!inline && observation.atEnd && (observation.item > 0 || observation.offset > endTolerance * 2)) {
                    inline = true
                } else if (inline && !blocksRetreat && before != null && observation.scrolling && observation.discussionAtBottom &&
                    (observation.item < before.item || observation.item == before.item && observation.offset < before.offset)
                ) {
                    inline = false
                }
                previous = observation
            }
        }
        Column(Modifier.fillMaxSize()) {
            val label = if ((detail?.presentation ?: preview?.presentation ?: summary?.presentation) == ArticlePresentation.ACADEMIC) R.string.web_editorial_academic
                else R.string.web_editorial_news
            EditorialReaderHeader(label, leave, if (detail != null) ({
                onAction(ShellAction.OpenReport(CommunityReportTarget(CommunityReportTargetType.ARTICLE, id)))
            }) else null)
            when (val state = request.state) {
                EditorialRead.Loading, is EditorialRead.Failed -> {
                    val failure = state as? EditorialRead.Failed
                    if (failure != null) ReadingNotice(
                        if (failure.unavailable) R.string.a5_editorial_unavailable else R.string.a5_editorial_failed,
                        retry = request::retry,
                    )
                    if (failure?.unavailable != true) when {
                        preview != null -> PublishedArticleBody(
                            preview, scroll, false, null, null, null, onCatalog = {}, onImage = { _, _ -> },
                        )
                        summary != null -> Column(
                            Modifier.fillMaxWidth().padding(ArtVennDesign.spacing.getValue(6)),
                            verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
                        ) {
                            Text(summary.title, style = ArtVennDesign.type("page-title", editorial = true),
                                modifier = Modifier.semantics { heading() })
                            BodyText(summary.byline, secondary = true)
                            summary.summary?.takeIf(String::isNotBlank)?.let { BodyText(it) }
                        }
                        failure == null -> ReadingNotice(R.string.loading)
                    }
                }
                is EditorialRead.Ready -> {
                    val content: @Composable () -> Unit = {
                        PublishedArticleBody(
                            state.value, scroll, top,
                            onRevealDiscussion = if (openDiscussion == null) null else ({ inline = true }),
                            discussion = presentation,
                            visit = visit,
                            onCatalog = { onAction(ShellAction.OpenDetail(it)) },
                            onImage = { referenceId, image ->
                                onAction(ShellAction.OpenArticleViewer(id, referenceId, image.media.id, image.alt))
                            },
                        )
                    }
                    if (openDiscussion == null) content() else EditorialReaderGesture(openDiscussion, !inline, content)
                }
            }
        }
    }
}

private data class ArticleScrollObservation(
    val item: Int,
    val offset: Int,
    val scrolling: Boolean,
    val atEnd: Boolean,
    val discussionAtBottom: Boolean,
)

@Composable
private fun EditorialReaderHeader(label: Int, onBack: () -> Unit, onReport: (() -> Unit)? = null) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(Modifier.fillMaxWidth().background(colors.getValue("background-page"))) {
        Row(
            Modifier.fillMaxWidth().height(55.dp).padding(horizontal = space.getValue(3)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) {
                Icon(ArtVennIcons.Back, stringResource(R.string.detail_back), Modifier.size(24.dp),
                    tint = colors.getValue("text-primary"))
            }
            Text(stringResource(label), Modifier.weight(1f).semantics { heading() }, textAlign = TextAlign.Center,
                style = ArtVennDesign.type("section-title", editorial = true).copy(fontWeight = FontWeight.SemiBold),
                color = colors.getValue("text-primary"))
            Box(
                Modifier.size(48.dp).then(if (onReport == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onReport)),
                contentAlignment = Alignment.Center,
            ) {
                if (onReport != null) Icon(ArtVennIcons.ProfileMore, stringResource(R.string.web_editorial_report),
                    Modifier.size(24.dp), tint = colors.getValue("text-primary"))
            }
        }
        HorizontalDivider(color = colors.getValue("border-subtle"))
    }
}

/**
 * The reader's local horizontal swipe commits to the Detail's existing
 * discussion route. The actual thread and input retain their account and
 * attachment lifecycle in DetailDiscussion.
 */
@Composable
private fun EditorialReaderGesture(onOpenDiscussion: () -> Unit, swipeEnabled: Boolean, content: @Composable () -> Unit) {
    val pager = rememberPagerState { 2 }
    LaunchedEffect(pager) {
        if (pager.currentPage != 0) pager.scrollToPage(0)
        snapshotFlow { pager.settledPage }.first { it == 1 }
        onOpenDiscussion()
    }
    HorizontalPager(pager, Modifier.fillMaxSize().testTag("editorial-reader-pager"), userScrollEnabled = swipeEnabled) { page ->
        if (page == 0) content() else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.web_editorial_go_to_comments), style = ArtVennDesign.type("section-title", editorial = true),
                color = ArtVennDesign.colors.getValue("text-secondary"))
        }
    }
}

@Composable
private fun CollectionMember(title: String, summary: String?, byline: String, action: Int, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(colors.getValue("background-elevated"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .clickable(role = Role.Button, onClick = onClick).padding(space.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(space.getValue(3)),
    ) {
        Text(title, style = ArtVennDesign.type("card-title", editorial = true), color = colors.getValue("text-primary"))
        if (!summary.isNullOrBlank()) Text(summary, style = ArtVennDesign.type("body-small").copy(lineHeight = 1.8.em),
            color = colors.getValue("text-secondary"), maxLines = 3, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(byline, style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"))
            Text(stringResource(action), style = ArtVennDesign.type("caption"), color = colors.getValue("seal-red"))
        }
    }
}

@Composable
private fun CollectionIntro(detail: PublishedArticleCollectionDetail) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(verticalArrangement = Arrangement.spacedBy(space.getValue(4))) {
        val category = listOfNotNull(detail.issue, detail.category).filter(String::isNotBlank).joinToString(" / ")
        if (category.isNotBlank()) Text(category, style = ArtVennDesign.type("caption"), color = colors.getValue("seal-red"))
        Text(detail.title, style = ArtVennDesign.type("page-title", editorial = true),
            color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
        detail.subtitle?.takeIf(String::isNotBlank)?.let { Text(it, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-tertiary")) }
        detail.cover?.let { ArticlePicture(ImageMedia.of(it), it.alt) }
        detail.summary?.takeIf(String::isNotBlank)?.let { Text(it, style = ArtVennDesign.type("body-small").copy(lineHeight = 1.9.em),
            color = colors.getValue("text-secondary")) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.web_editorial_collection_total, detail.memberTotal), style = ArtVennDesign.type("caption"),
                color = colors.getValue("text-tertiary"))
            Text(editorialDate(detail.publishedAt), style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"))
        }
    }
}

private sealed interface ReaderPart {
    data class Block(val item: DisplayBlock) : ReaderPart
    data class Paragraph(val text: String) : ReaderPart
    data class Figure(val media: CatalogMedia, val caption: String?) : ReaderPart
    data class Heading(val title: String, val chapter: Int?) : ReaderPart
}

private data class ReaderChapter(val title: String, val at: Int)
private data class ReaderProgram(val parts: List<ReaderPart>, val chapters: List<ReaderChapter>)

private fun readerProgram(article: PublishedArticleDetail, introductory: String, untitled: String, chapterTitles: List<String>): ReaderProgram {
    val academic = article.presentation == ArticlePresentation.ACADEMIC
    val parts = ArrayList<ReaderPart>()
    val chapters = ArrayList<ReaderChapter>()
    val document = article.document
    if (document != null && document.blocks.isNotEmpty()) {
        val flat = flattenBlocks(document.blocks)
        if (academic) {
            val first = flat.first()
            if (!first.isChapterHeading()) {
                chapters += ReaderChapter(introductory, 0)
                parts += ReaderPart.Heading(introductory, null)
            }
        }
        for (item in flat) {
            if (academic && item.isChapterHeading()) {
                val title = item.block.content.joinToString("") { it.text }.ifBlank { untitled }
                chapters += ReaderChapter(title, parts.size)
            }
            parts += ReaderPart.Block(item)
        }
    } else {
        article.sections.forEachIndexed { index, section ->
            val title = section.heading?.takeIf(String::isNotBlank) ?: chapterTitles[index]
            if (academic) chapters += ReaderChapter(title, parts.size)
            if (academic || section.heading != null) parts += ReaderPart.Heading(title, (index + 1).takeIf { academic })
            section.paragraphs.forEachIndexed { at, paragraph ->
                parts += ReaderPart.Paragraph(paragraph)
                if ((academic && at == 0) || (!academic && at == section.paragraphs.lastIndex)) {
                    section.image?.let { parts += ReaderPart.Figure(it, section.imageCaption) }
                }
            }
        }
    }
    return ReaderProgram(parts, chapters)
}

private fun DisplayBlock.isChapterHeading(): Boolean =
    depth == 0 && block.kind == PublishedArticleBlockKind.HEADING && block.props.level == 2

@Composable
private fun PublishedArticleBody(
    article: PublishedArticleDetail,
    scroll: LazyListState,
    active: Boolean,
    onRevealDiscussion: (() -> Unit)?,
    discussion: DiscussionPresentation?,
    visit: DetailDiscussionVisit?,
    onCatalog: (String) -> Unit,
    onImage: (String, ViewerImage) -> Unit,
) {
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val reduced = ArtVennDesign.reducedMotion
    val scope = rememberCoroutineScope()
    val academic = article.presentation == ArticlePresentation.ACADEMIC
    val introLabel = stringResource(R.string.web_editorial_body)
    val missingTitle = stringResource(R.string.web_editorial_unnamed_chapter)
    val numberedTitles = article.sections.indices.map { stringResource(R.string.web_editorial_chapter, it + 1) }
    val program = remember(article, introLabel, missingTitle, numberedTitles) { readerProgram(article, introLabel, missingTitle, numberedTitles) }
    val offsets = if (program.chapters.isEmpty()) 1 else 2
    val visible by remember(scroll) { derivedStateOf { scroll.firstVisibleItemIndex } }
    val current = program.chapters.indexOfLast { it.at + offsets <= visible }
    fun go(index: Int) {
        val item = program.chapters.getOrNull(index)?.at ?: return
        scope.launch {
            if (reduced) scroll.scrollToItem(item + offsets) else scroll.animateScrollToItem(item + offsets)
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.align(Alignment.TopCenter).widthIn(max = if (academic) 760.dp else 720.dp).fillMaxSize(),
                state = scroll,
                contentPadding = PaddingValues(
                    start = spacing.getValue(6), end = spacing.getValue(if (academic) 10 else 6),
                    top = spacing.getValue(if (academic) 9 else 7), bottom = spacing.getValue(8),
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.getValue(6)),
            ) {
                item("reader-head") { ReaderHeading(article, academic, program.parts) }
                if (program.chapters.isNotEmpty()) item("reader-contents") { ArticleContents(program.chapters, ::go) }
                itemsIndexed(program.parts, key = { at, part -> if (part is ReaderPart.Block) "block:${part.item.block.id}:$at" else "part:$at" }) { _, part ->
                    when (part) {
                        is ReaderPart.Block -> ArticleBlock(part.item, article, active, onCatalog, onImage)
                        is ReaderPart.Paragraph -> BodyText(part.text)
                        is ReaderPart.Heading -> Column(
                            Modifier.padding(top = spacing.getValue(if (academic) 7 else 5)),
                            verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
                        ) {
                            if (part.chapter != null) Text(
                                part.chapter.toString().padStart(2, '0'), color = colors.getValue("seal-red"),
                                style = ArtVennDesign.type("display", editorial = true),
                            )
                            Text(part.title, style = ArtVennDesign.type("section-title", editorial = true).copy(lineHeight = 1.6.em),
                                color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
                        }
                        is ReaderPart.Figure -> Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
                            ArticlePicture(ImageMedia.of(part.media), part.media.alt, maxHeight = if (academic) 360.dp else 350.dp)
                            part.caption?.let { Text(it, Modifier.fillMaxWidth(), style = ArtVennDesign.type("caption"),
                                color = colors.getValue("text-tertiary"), textAlign = TextAlign.Center) }
                        }
                    }
                }
                if (article.citations.isNotEmpty()) item("citations") {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(4))) {
                        if (academic) HorizontalDivider(color = colors.getValue("border-subtle"))
                        Text(stringResource(R.string.web_editorial_source), style = ArtVennDesign.type("body-small")
                            .copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.semantics { heading() },
                            color = colors.getValue("text-primary"))
                        article.citations.forEachIndexed { index, citation ->
                            Text(buildAnnotatedString {
                                if (!academic) append("${index + 1}. ")
                                val url = safeArticleUrl(citation.url)
                                if (url == null) append(citation.text)
                                else withLink(LinkAnnotation.Url(url, TextLinkStyles(style = SpanStyle(textDecoration = TextDecoration.Underline)))) {
                                    append(citation.text)
                                }
                            }, style = ArtVennDesign.type("body-small").copy(lineHeight = 1.9.em), color = colors.getValue("text-secondary"))
                        }
                    }
                }
                if (onRevealDiscussion != null) item("reader-discussion") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        HorizontalDivider(color = colors.getValue("border-subtle"))
                        if (discussion == null) SheetAction(stringResource(R.string.web_editorial_go_to_comments), onRevealDiscussion)
                    }
                }
                if (discussion != null) {
                    item("reader-discussion-heading") { discussion.header() }
                    discussion.rows(this)
                }
            }
            if (academic && current >= 0 && active) ArticleChapterRail(
                program.chapters, current, ::go, Modifier.align(Alignment.CenterEnd),
            )
        }
        val composer = discussion?.composer
        if (composer != null && visit != null) {
            CompositionLocalProvider(LocalViewModelStoreOwner provides visit.attachments) { composer() }
        }
    }
}

@Composable
private fun ReaderHeading(article: PublishedArticleDetail, academic: Boolean, parts: List<ReaderPart>) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val published = editorialDate(article.publishedAt)
    val titleStyle = ArtVennDesign.type("page-title", editorial = true).copy(
        fontWeight = FontWeight.SemiBold, lineHeight = (if (academic) 1.55 else 1.5).em,
    )
    Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(if (academic) 4 else 5))) {
        article.section?.takeIf(String::isNotBlank)?.let { section ->
            Text(section, color = colors.getValue("seal-red"), style = ArtVennDesign.type("caption"))
        }
        Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
            Text(article.title, style = titleStyle, color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
            if (academic) article.subtitle?.takeIf(String::isNotBlank)?.let { subtitle ->
                Text(subtitle, style = ArtVennDesign.type("section-title", editorial = true), color = colors.getValue("text-primary"))
            }
        }
        if (academic) {
            val length = remember(parts) {
                parts.sumOf { part ->
                    when (part) {
                        is ReaderPart.Paragraph -> part.text.length
                        is ReaderPart.Block -> part.item.block.content.sumOf { it.text.length }
                        else -> 0
                    }
                }
            }
            val time = stringResource(R.string.web_editorial_reading_minutes, (length / 400f).roundToInt().coerceAtLeast(1))
            Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
                Text(article.byline, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body-small"))
                Text(listOfNotNull(article.issue, published, time).filter(String::isNotBlank).joinToString(" · "),
                    color = colors.getValue("text-tertiary"), style = ArtVennDesign.type("caption"))
            }
        } else Text(listOf(article.byline, published).filter(String::isNotBlank).joinToString(" · "),
            color = colors.getValue("text-tertiary"), style = ArtVennDesign.type("caption"))
        val intro = article.intro?.takeIf(String::isNotBlank)
        if (!academic && intro != null) Text(intro, style = ArtVennDesign.type("card-title").copy(lineHeight = 2.em),
            color = colors.getValue("text-secondary"))
        val cover = article.managedCover?.imageMedia() ?: if (academic) null else article.cover?.let(ImageMedia::of)
        if (cover != null) ArticlePicture(cover, article.cover?.alt.orEmpty(), maxHeight = if (academic) 360.dp else 350.dp)
        if (academic && intro != null) Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
            HorizontalDivider(color = colors.getValue("border-subtle"))
            Text(stringResource(R.string.web_editorial_abstract), Modifier.padding(top = spacing.getValue(2)),
                style = ArtVennDesign.type("body-small").copy(fontWeight = FontWeight.SemiBold), color = colors.getValue("text-primary"))
            Text(intro, Modifier.padding(bottom = spacing.getValue(2)), style = ArtVennDesign.type("body-small").copy(lineHeight = 1.95.em),
                color = colors.getValue("text-secondary"))
            HorizontalDivider(color = colors.getValue("border-subtle"))
        }
    }
}

@Composable
private fun ArticleContents(chapters: List<ReaderChapter>, onSelect: (Int) -> Unit) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(Modifier.fillMaxWidth().padding(bottom = space.getValue(5))) {
        Text(stringResource(R.string.web_editorial_contents), Modifier.padding(bottom = space.getValue(3)).semantics { heading() },
            color = colors.getValue("text-primary"), style = ArtVennDesign.type("body-small").copy(fontWeight = FontWeight.SemiBold))
        chapters.forEachIndexed { index, chapter ->
            if (index > 0) HorizontalDivider(color = colors.getValue("border-subtle"))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button) { onSelect(index) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space.getValue(4)),
            ) {
                Text((index + 1).toString().padStart(2, '0'), style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"))
                Text(chapter.title, style = ArtVennDesign.type("body-small", editorial = true).copy(lineHeight = 1.7.em),
                    color = colors.getValue("text-secondary"))
            }
        }
    }
}

@Composable
private fun ArticleChapterRail(chapters: List<ReaderChapter>, current: Int, onSelect: (Int) -> Unit, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val name = stringResource(R.string.web_editorial_chapter_navigation)
    val radius = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    val start = (current - 4).coerceIn(0, (chapters.size - 9).coerceAtLeast(0))
    val visible = start until minOf(chapters.size, start + 9)
    var preview by remember { mutableStateOf<Int?>(null) }
    var y by remember { mutableStateOf(0f) }
    val active = preview ?: current
    val height = space.getValue(7)
    Box(modifier.semantics { contentDescription = name }) {
        Column(
            Modifier.width(44.dp).pointerInput(start, chapters.size) {
                val spacing = height.toPx()
                fun chapterAt(location: Float): Int = (start + (location / spacing).toInt()).coerceIn(visible.first, visible.last)
                detectVerticalDragGestures(
                    onDragStart = {
                        y = it.y
                        preview = chapterAt(y)
                    },
                    onDragEnd = {
                        preview?.let(onSelect)
                        preview = null
                    },
                    onDragCancel = { preview = null },
                ) { change, distance ->
                    y += distance
                    preview = chapterAt(y)
                    change.consume()
                }
            },
        ) {
            visible.forEach { index ->
                val chosen = index == active
                val label = stringResource(R.string.web_editorial_chapter_label, index + 1, chapters[index].title)
                Box(
                    Modifier.fillMaxWidth().height(height).clickable(role = Role.Button) { onSelect(index) }
                        .semantics(mergeDescendants = true) { contentDescription = label; selected = chosen },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(if (chosen) 8.dp else space.getValue(2))
                        .background(colors.getValue(if (chosen) "seal-red" else "text-tertiary"), radius))
                }
            }
        }
        val indicated = preview
        if (indicated != null) Text(
            stringResource(R.string.web_editorial_chapter_label, indicated + 1, chapters[indicated].title),
            Modifier.align(Alignment.TopEnd).offset(x = -44.dp, y = height * (indicated - start))
                .widthIn(max = 260.dp).background(colors.getValue("background-page"), RoundedCornerShape(ArtVennDesign.radii.getValue("sm")))
                .padding(horizontal = space.getValue(3), vertical = space.getValue(2)),
            color = colors.getValue("text-primary"), style = ArtVennDesign.type("body-small", editorial = true),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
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
private fun ArticleBlock(
    entry: DisplayBlock,
    article: PublishedArticleDetail,
    active: Boolean,
    onCatalog: (String) -> Unit,
    onImage: (String, ViewerImage) -> Unit,
) {
    val block = entry.block
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val inset = Modifier.fillMaxWidth().padding(start = space.getValue(3) * entry.depth)
    when (block.kind) {
        PublishedArticleBlockKind.DIVIDER -> HorizontalDivider(color = colors.getValue("border-subtle"))
        PublishedArticleBlockKind.MANAGED_IMAGE ->
            ReferencedArticleImage(block.props.refId, block.props.alt, block.props.caption, article, active, onImage, inset, block.props)
        PublishedArticleBlockKind.IMAGE_GALLERY -> {
            val refs = article.document?.galleries?.get(block.props.groupId)?.referenceIds.orEmpty()
            if (refs.isEmpty()) {
                ReadingNotice(R.string.a5_media_unavailable)
            } else {
                val pager = rememberPagerState { refs.size }
                Column(inset, horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalPager(state = pager, key = { it }, modifier = Modifier.fillMaxWidth()) { index ->
                        ReferencedArticleImage(refs[index], null, null, article, active && pager.settledPage == index, onImage)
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
            val kind = block.kind
            val style = ArtVennDesign.type(
                ArticlePresentationGeometry.typeName(kind, block.props.level),
                editorial = kind == PublishedArticleBlockKind.HEADING || kind == PublishedArticleBlockKind.QUOTE,
            ).copy(
                lineHeight = (ArtVennDesign.articleLineHeight[block.props.lineSpacing]
                    ?: ArtVennDesign.articleLineHeight.getValue("normal")).em,
            )
            val quoteRule = colors.getValue("border-strong")
            val blockModifier = when (kind) {
                PublishedArticleBlockKind.HEADING -> inset.semantics { heading() }
                PublishedArticleBlockKind.QUOTE -> inset.drawBehind {
                    val ruleWidth = 2.dp.toPx()
                    val x = ruleWidth / 2
                    drawLine(quoteRule, Offset(x, 0f), Offset(x, size.height), ruleWidth)
                }.padding(start = space.getValue(6))
                else -> inset
            }
            Text(
                buildAnnotatedString {
                    if (kind == PublishedArticleBlockKind.BULLET_LIST_ITEM) append("• ")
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
                modifier = blockModifier,
                style = style, color = colors.getValue("text-primary"),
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
    active: Boolean,
    onImage: (String, ViewerImage) -> Unit,
    modifier: Modifier = Modifier,
    props: PublishedArticleBlockProps? = null,
) {
    val image = id?.let { article.viewerImage(it, alt) }
    if (id == null || image == null) {
        ReadingNotice(R.string.a5_media_unavailable)
        return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        PublishedArticlePicture(image.media, image.alt, props, active, image.livePhoto) { onImage(id, image) }
        caption?.takeIf(String::isNotBlank)?.let {
            Text(
                it, style = ArtVennDesign.type("body-small"), color = ArtVennDesign.colors.getValue("text-secondary"),
                modifier = Modifier.fillMaxWidth(ArticlePresentationGeometry.imageShare(props)),
            )
        }
    }
}

@Composable
internal fun articleViewerResolution(owner: ViewerOwner.EditorialArticle, store: ViewModelStoreOwner): ViewerResolution {
    val sources = LocalEditorialSources.current?.value ?: return ViewerResolution.Unavailable
    val identity by sources.identity.collectAsStateWithLifecycle()
    val request = publishedArticleRequest(sources, identity.discussionReader(), owner.articleId, store)
    return when (val state = request.state) {
        EditorialRead.Loading -> ViewerResolution.Pending
        is EditorialRead.Failed -> ViewerResolution.Unavailable
        is EditorialRead.Ready -> state.value.viewerImage(owner.referenceId, owner.alt)?.let { image ->
            ViewerResolution.Ready(ViewerContent(listOf(image), rightToLeft = false))
        } ?: ViewerResolution.Unavailable
    }
}

private fun PublishedArticleDetail.viewerImage(referenceId: String, alt: String?): ViewerImage? =
    when (val resolved = resolvedReferences[referenceId]) {
        is PublishedArticleResolvedReference.Managed -> ViewerImage(
            resolved.media.imageMedia(), alt?.takeIf(String::isNotBlank) ?: title,
            livePhoto = PublishedLivePhoto.of(resolved.media),
        )
        is PublishedArticleResolvedReference.Catalog -> ViewerImage(
            ImageMedia.of(resolved.media), alt?.takeIf(String::isNotBlank) ?: resolved.media.alt,
        )
        else -> null
    }

internal fun ArticleManagedMedia.imageMedia(): ImageMedia =
    ImageMedia(id, ResponsiveMedia(src, width.toLong(), height.toLong(),
        renditions?.map { RenditionCandidate(it.src, it.width, it.height) }), placeholderColor)

@Composable
private fun ArticlePicture(media: ImageMedia, label: String, maxHeight: androidx.compose.ui.unit.Dp = 350.dp) {
    val ratio = (media.responsive.width.toFloat() / media.responsive.height.coerceAtLeast(1)).coerceIn(.33f, 4f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val demand = with(LocalDensity.current) { maxWidth.toPx().toDouble() }
        val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("sm"))
        ArtVennImage(media, demand, ImageFraming.Contain, label,
            Modifier.fillMaxWidth().height((maxWidth / ratio).coerceAtMost(maxHeight))
                .clip(shape).background(ArtVennDesign.colors.getValue("background-muted")))
    }
}

@Composable
private fun BodyText(text: String, secondary: Boolean = false) {
    Text(text, style = ArtVennDesign.type(if (secondary) "body-small" else "body").copy(lineHeight = 2.em),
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
