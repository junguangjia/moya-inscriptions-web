package com.artvenn.app.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.actions.DetailContentActions
import com.artvenn.app.actions.rememberDetailDoubleTap
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.app.authors.PostAvatar
import com.artvenn.app.authors.StudioPlaque
import com.artvenn.app.data.LocalPostReads
import com.artvenn.app.data.PostAuthor
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.PostImageStage
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.WorkAuthorshipKind
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.PostImage
import com.artvenn.reading.WorkAuthorshipPresentation
import com.artvenn.reading.WorkDetailPresentation
import com.artvenn.reading.WorkHeading
import com.artvenn.reading.WorkReferenceLabel
import java.time.ZoneId
import kotlinx.coroutines.launch

// The work Detail compositions (N06, N07, r6 ruling 8): apps/web/features/detail/
// calligraphy-detail-layout.tsx and catalog-detail-screen.tsx (hero) with the work parts of
// apps/web/features/authors/work-detail.tsx (`DetailActions` for a guest: the author row and the
// non-owner notice) and catalog-detail.module.css (1 px = 1 dp). 书法模式: the stage (only with
// images), the actions slot (.calligraphyActions, padding-inline --yoyi-space-5), the 详情与评论
// navigation without 评论, then the strip: title, body, publication and 作品性质. 正常模式 (Hero):
// the Carousel (only with images), the identity card (title, .workBody, .publication), the author
// row, then the 作品性质 card. A text-only Hero is one centred column of at most 820 px. The actions
// slot ends with the guest's content actions while the work is available (N13). Absent here: 评论,
// 收录于 (A5), 作品管理, 喜欢 and 更多操作, Live playback (A4).
private val ReadingWidth = 760.dp
private val TextOnlyWidth = 820.dp
private val ContentInline = 16.dp
private val ContentBottom = 52.dp
private val HeroGap = 20.dp
private val ReadingTop = 24.dp
private val PublicationTop = 4.dp
private val FactGap = 11.dp
private val FactColumnGap = 16.dp
private val FactLabelMin = 88.dp
private const val FACT_LABEL_SHARE = 0.34f / 1.34f

// .workAuthor: min-height 44 px (a 48 dp touch target here), gap --yoyi-space-3; the identity
// (user-identity.module.css): inline-flex wrap, gap 2 px 4 px. .workAuthorRow: gap --yoyi-space-2.
private val AuthorTarget = 48.dp
private val IdentityRowGap = 2.dp
private val IdentityColumnGap = 4.dp

// The visually hidden heading (.visuallyHidden: 1 x 1 px, clipped).
private val HiddenHeading = 1.dp

const val CALLIGRAPHY_WORK_DETAIL_TAG: String = "work-detail-calligraphy"
const val HERO_WORK_DETAIL_TAG: String = "work-detail-hero"

/** The test tag of a work Detail's author row (the button opening the author's profile). */
const val WORK_AUTHOR_TAG: String = "work-author"

/** The work's label: its title, or 未命名作品 (each image's alt and the Viewer's label). */
@Composable
private fun workLabel(detail: WorkDetailPresentation): String =
    if (detail.untitled) stringResource(R.string.card_untitled_work) else detail.title

@Composable
internal fun CalligraphyWorkDetail(
    detail: WorkDetailPresentation,
    viewerMediaId: String?,
    onOpenViewer: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    liveActive: Boolean = true,
    colophon: (@Composable (Boolean) -> CalligraphyColophonPresentation)? = null,
    openColophon: Boolean = false,
) {
    val list = rememberLazyListState()
    val strip = rememberLazyListState()
    var approached by rememberSaveable(detail.id) { mutableStateOf(openColophon) }
    val folio = colophon?.invoke(approached)
    val ids = remember(detail.media) { detail.media.map { it.id } }
    val pager = stagePager(ids, viewerMediaId)
    val label = workLabel(detail)
    val blocks = workStripBlocks(detail)
    val hasMedia = detail.media.isNotEmpty()
    // The navigation's index in the list: after the media (when present) and the actions slot.
    val navigationItem = if (hasMedia) 2 else 1
    val navigation = rememberCalligraphyReadingNavigation(list, strip, navigationItem, folio, openColophon) { approached = true }
    val sectionGap = ArtVennDesign.spacing.getValue(4)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(bottom = ContentBottom),
            modifier = Modifier.widthIn(max = ReadingWidth).fillMaxSize().testTag(CALLIGRAPHY_WORK_DETAIL_TAG),
        ) {
            if (hasMedia) {
                item(key = "media", contentType = "media") {
                    val images = remember(detail.media) { detail.media.map { PostImage(it.id, it.responsive, it.placeholderColor, feed = null) } }
                    Column {
                        PostImageStage(
                            images = images,
                            pager = pager,
                            // imageFit="contain": a Detail image is always shown whole.
                            framingOf = { _, _ -> ImageFraming.Contain },
                            labelOf = { label },
                            onOpenViewer = { _, mediaId -> onOpenViewer(mediaId) },
                            live = detail.media.first().live,
                            livePhotos = { detail.media[it].livePhoto },
                            liveActive = liveActive,
                            // The stage's double tap likes while the work has its actions (B23).
                            doubleTap = rememberDetailDoubleTap(
                                remember(detail.id) { ContentTarget(ContentTargetType.WORK, detail.id) },
                                likeable = detail.available,
                            ),
                            viewerOpen = viewerMediaId != null,
                        )
                        Spacer(Modifier.height(sectionGap))
                    }
                }
            }
            item(key = "actions", contentType = "actions") {
                Column {
                    WorkActions(detail, label, FeedLayout.SINGLE, onOpenProfile,
                        Modifier.padding(horizontal = ArtVennDesign.spacing.getValue(5)), onComment = navigation.onComments)
                    Spacer(Modifier.height(sectionGap))
                }
            }
            stickyHeader(key = "navigation", contentType = "navigation") {
                ReadingNavigation(navigation.onInformation, navigation.onComments, navigation.commentsSelected)
            }
            item(key = "strip", contentType = "strip") {
                Box {
                    if (detail.heading == WorkHeading.Untitled) UntitledHeading()
                    VerticalReadingStrip(blocks, strip, colophon = folio,
                        onColophonAnchor = navigation.onAnchor, onColophonApproached = { approached = true })
                }
            }
        }
    }
}

@Composable
internal fun HeroWorkDetail(
    detail: WorkDetailPresentation,
    viewerMediaId: String?,
    onOpenViewer: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    liveActive: Boolean = true,
) {
    val ids = remember(detail.media) { detail.media.map { it.id } }
    val pager = stagePager(ids, viewerMediaId)
    val label = workLabel(detail)
    val textOnly = detail.media.isEmpty()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = rememberLazyListState(),
            contentPadding = PaddingValues(bottom = ContentBottom),
            modifier = Modifier
                .then(if (textOnly) Modifier.widthIn(max = TextOnlyWidth) else Modifier)
                .fillMaxSize()
                .testTag(HERO_WORK_DETAIL_TAG),
        ) {
            if (!textOnly) {
                item(key = "media", contentType = "media") {
                    val images = remember(detail.media, label) { detail.media.map { DetailImage(it.id, it.responsive, it.placeholderColor, label, it.livePhoto) } }
                    DetailCarousel(images, pager, onOpenViewer, liveActive = liveActive)
                }
            }
            item(key = "identity", contentType = "identity") {
                WorkIdentityCard(detail, Modifier.padding(start = ContentInline, top = if (textOnly) 0.dp else HeroGap, end = ContentInline))
            }
            item(key = "actions", contentType = "actions") {
                WorkActions(detail, label, FeedLayout.DOUBLE, onOpenProfile, Modifier.padding(start = ContentInline, top = HeroGap, end = ContentInline))
            }
            detail.authorship?.let { authorship ->
                item(key = "authorship", contentType = "authorship") {
                    AuthorshipCard(authorship, Modifier.padding(start = ContentInline, top = ReadingTop, end = ContentInline))
                }
            }
        }
    }
}

/** A heading node named 未命名作品 for assistive technology only; nothing visible is invented. */
@Composable
private fun UntitledHeading() {
    val name = stringResource(R.string.work_detail_untitled)
    Box(
        Modifier
            .size(HiddenHeading)
            .clearAndSetSemantics {
                heading()
                contentDescription = name
            },
    )
}

@Composable
private fun bodyStyle(): TextStyle = ArtVennDesign.type("body").copy(lineHeight = 1.8.em)

/** DetailIdentity for a work: the title (or the hidden heading), the body and the publication line. */
@Composable
internal fun WorkIdentityCard(detail: WorkDetailPresentation, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val primary = colors.getValue("text-primary")
    DetailCard(modifier) {
        when (val heading = detail.heading) {
            is WorkHeading.Titled -> Text(
                text = heading.title,
                color = primary,
                style = ArtVennDesign.type("section-title").copy(lineHeight = 1.35.em, letterSpacing = 0.02.em),
                modifier = Modifier.semantics { heading() },
            )
            WorkHeading.Untitled -> UntitledHeading()
        }
        detail.body?.let {
            Text(
                text = it,
                color = primary,
                style = bodyStyle(),
                modifier = Modifier.padding(vertical = ArtVennDesign.spacing.getValue(3)),
            )
        }
        WorkPublicationLine(detail)
    }
}

/** `WorkPublication`: 编辑于 and the last valid edit day, falling back to the first publication day. */
@Composable
private fun WorkPublicationLine(detail: WorkDetailPresentation) {
    val publication = remember(detail.firstPublishedAt, detail.editedAt) { detail.publication(ZoneId.systemDefault()) } ?: return
    val style = ArtVennDesign.type("metadata").copy(lineHeight = 1.5.em)
    val secondary = ArtVennDesign.colors.getValue("text-secondary")
    Row(
        modifier = Modifier.padding(top = PublicationTop),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        if (publication.edited) Text(stringResource(R.string.work_edited_on), color = secondary, style = style)
        Text(publicationDay(publication.day.year ?: 0, publication.day.month, publication.day.day), color = secondary, style = style)
    }
}

@Composable
private fun publicationDay(year: Int, month: Int, day: Int): String = stringResource(R.string.work_detail_publication, year, month, day)

@Composable
private fun authorshipLabel(kind: WorkAuthorshipKind): String? = when (kind) {
    WorkAuthorshipKind.ORIGINAL -> stringResource(R.string.work_authorship_original)
    WorkAuthorshipKind.COPY_PRACTICE -> stringResource(R.string.work_authorship_copy_practice)
    WorkAuthorshipKind.MATERIAL_SHARING -> stringResource(R.string.work_authorship_material_sharing)
    WorkAuthorshipKind.UNKNOWN -> null
}

@Composable
private fun referenceLabel(label: WorkReferenceLabel): String = stringResource(
    when (label) {
        WorkReferenceLabel.REFERENCE_TITLE -> R.string.work_reference_title
        WorkReferenceLabel.ORIGINAL_AUTHOR -> R.string.work_reference_original_author
        WorkReferenceLabel.SOURCE -> R.string.work_reference_source
    },
)

/** 作品性质 as a Hero card: the heading, the kind, then the references as label and value rows. */
@Composable
internal fun AuthorshipCard(authorship: WorkAuthorshipPresentation, modifier: Modifier = Modifier) {
    val label = authorshipLabel(authorship.kind) ?: return
    val colors = ArtVennDesign.colors
    val primary = colors.getValue("text-primary")
    val secondary = colors.getValue("text-secondary")
    DetailCard(modifier) {
        SectionHeading(stringResource(R.string.work_detail_authorship))
        Text(label, color = primary, style = sectionTextStyle())
        if (authorship.references.isNotEmpty()) {
            DetailGroup {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val labelWidth = max(FactLabelMin, (maxWidth - FactColumnGap) * FACT_LABEL_SHARE)
                    Column(verticalArrangement = Arrangement.spacedBy(FactGap)) {
                        for (reference in authorship.references) {
                            Row(horizontalArrangement = Arrangement.spacedBy(FactColumnGap)) {
                                Text(referenceLabel(reference.label), color = secondary, style = ArtVennDesign.type("body"), modifier = Modifier.width(labelWidth))
                                Text(reference.value, color = primary, style = ArtVennDesign.type("body"), modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The guest's actions slot (`DetailActions`): the author row with the notice 此作品当前不可公开访问。
 * when the work is not available (.workAuthorRow), then the content actions of [layout] (收藏 and
 * 分享, N13) while it is available (`interactive`), labelled [label] for the share sheet.
 */
@Composable
private fun WorkActions(
    detail: WorkDetailPresentation,
    label: String,
    layout: FeedLayout,
    onOpenProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
    onComment: (() -> Unit)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        WorkAuthorRow(detail.authorId, detail.authorName, detail.authorStudioName, onOpenProfile = { onOpenProfile(detail.authorId) })
        if (!detail.available) {
            Text(
                text = stringResource(R.string.work_detail_not_public),
                color = ArtVennDesign.colors.getValue("text-secondary"),
                style = ArtVennDesign.type("metadata"),
            )
        } else {
            val target = remember(detail.id) { ContentTarget(ContentTargetType.WORK, detail.id) }
            DetailContentActions(target, label, layout, onComment = onComment)
        }
    }
}

/**
 * `WorkAuthor`: one button with the 36 dp avatar (the author's avatar thumbnail, read once per
 * author through the post reads, else the name's first character) and the name with the studio
 * plaque, opening the author's profile (N02). The name and plaque come from the work; the avatar's
 * initial is decoration and is not read out.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkAuthorRow(
    authorId: String, name: String, studioName: String?, onOpenProfile: (() -> Unit)?, modifier: Modifier = Modifier,
) {
    val handle = LocalPostReads.current
    val avatar: ImageMedia? = if (handle == null) {
        null
    } else {
        val reads = handle.value
        LaunchedEffect(reads, authorId) { reads.readAuthor(authorId) }
        val flow = remember(reads, authorId) { reads.author(authorId) }
        (flow.collectAsStateWithLifecycle(reads.authorNow(authorId)).value as? PostAuthor.Known)?.avatar
    }
    Row(
        modifier = modifier
            .testTag(WORK_AUTHOR_TAG)
            .heightIn(min = AuthorTarget)
            .then(if (onOpenProfile == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpenProfile))
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        PostAvatar(avatar, name, Modifier.clearAndSetSemantics { })
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(IdentityColumnGap),
            verticalArrangement = Arrangement.spacedBy(IdentityRowGap),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (name.isNotEmpty()) {
                Text(text = name, color = ArtVennDesign.colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
            }
            StudioPlaque(studioName)
        }
    }
}

/**
 * The strip blocks of a work (DetailIdentity and DetailReadingFlow, vertical): the title, the body,
 * the publication line (the same short month/day groups as in the body), then 作品性质 with its kind and
 * references (values through VerticalText). Gaps follow the strip's rules: headings
 * --yoyi-space-3, paragraphs and sections --yoyi-space-6, reference rows --yoyi-space-3.
 */
@Composable
private fun workStripBlocks(detail: WorkDetailPresentation): List<StripBlock> {
    val paragraphGap = ArtVennDesign.spacing.getValue(6)
    val headingGap = ArtVennDesign.spacing.getValue(3)
    val publication = remember(detail.firstPublishedAt, detail.editedAt) { detail.publication(ZoneId.systemDefault()) }
    val day = publication?.let { publicationDay(it.day.year ?: 0, it.day.month, it.day.day) }
    val edited = stringResource(R.string.work_edited_on).takeIf { publication?.edited == true }
    val authorship = detail.authorship
    val authorshipTitle = stringResource(R.string.work_detail_authorship)
    val authorshipKind = authorship?.let { authorshipLabel(it.kind) }
    val references = authorship?.references.orEmpty().map { referenceLabel(it.label) to it.value }
    return remember(detail, day, edited, authorshipTitle, authorshipKind, references, paragraphGap, headingGap) {
        buildList {
            fun block(key: String, style: StripStyle, gap: Dp, build: BlockBuilder.() -> Unit) {
                add(BlockBuilder().apply(build).build(key, style, gap))
            }
            (detail.heading as? WorkHeading.Titled)?.let { block("title", StripStyle.TITLE, headingGap) { run(it.title, vertical = true) } }
            detail.body?.let { block("body", StripStyle.PARAGRAPH, paragraphGap) { run(it, vertical = true) } }
            if (day != null) {
                block("publication", StripStyle.KIND, paragraphGap) {
                    if (edited != null) run(edited, vertical = false)
                    run(day, vertical = true)
                }
            }
            if (authorshipKind != null) {
                block("authorship", StripStyle.HEADING, headingGap) { run(authorshipTitle, vertical = false) }
                block("authorship-kind", StripStyle.PARAGRAPH, paragraphGap) { run(authorshipKind, vertical = false) }
                references.forEachIndexed { index, (label, value) ->
                    block("authorship-$index-label", StripStyle.TERM, 0.dp) { run(label, vertical = false) }
                    block("authorship-$index", StripStyle.PARAGRAPH, if (index == references.lastIndex) paragraphGap else headingGap) {
                        run(value, vertical = true)
                    }
                }
            }
        }
    }
}
