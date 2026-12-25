package com.artvenn.app.article

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.artvenn.app.R
import com.artvenn.app.publishing.PublishingCaption
import com.artvenn.app.publishing.PublishingGlyph
import com.artvenn.app.publishing.PublishingGlyphView
import com.artvenn.app.publishing.PublishingPhoneAction
import com.artvenn.app.publishing.PublishingRule
import com.artvenn.app.publishing.PublishingSheet
import com.artvenn.app.publishing.PublishingTool
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ArticleDraftSummary
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A pair is only a presentation of the same confirmed revision. Each side keeps its own identity. */
internal class ArticleLibraryEntry(
    val local: Pair<ArticleLocalDraft, ArticleCopy>?,
    val remote: ArticleDraftSummary?,
) {
    val key = local?.let { "local:${it.first.id}" } ?: "cloud:${checkNotNull(remote).id}"
    val title = (local?.second?.title ?: remote?.title).orEmpty().trim()
    val publicId = remote?.takeIf { it.publicVersion != null }?.id
    val deletableRemote = remote?.takeUnless { it.status == "pending" }
    val editedAt = remote?.let {
        runCatching { OffsetDateTime.parse(it.updatedAt).toInstant().toEpochMilli() }.getOrNull()
    } ?: local?.first?.editedAt
}

internal fun articleLibraryEntries(
    local: List<Pair<ArticleLocalDraft, ArticleCopy>>,
    remote: List<ArticleDraftSummary>,
): List<ArticleLibraryEntry> {
    val cloud = remote.associateBy { it.id }.toMutableMap()
    val rows = local.map { item ->
        val copy = item.second
        val match = copy.remote?.let { cloud[it] }?.takeIf {
            !copy.modified && copy.saving == null && !copy.awaitingPublication && copy.temporaryImages.isEmpty() &&
                copy.version == it.version && copy.fingerprint == it.fingerprint && copy.status == it.status &&
                copy.title == it.title && copy.cover == it.coverRefId && it.status != "pending"
        }
        if (match != null) cloud.remove(match.id)
        ArticleLibraryEntry(item, match)
    }
    return (rows + cloud.values.map { ArticleLibraryEntry(null, it) }).sortedByDescending { it.editedAt }
}

@Composable
internal fun ArticleLibrary(
    model: ArticleWritingModel,
    active: Boolean,
    leave: () -> Unit,
    openPublic: (String) -> Unit,
    listState: LazyListState,
    confirm: (WritingConfirmation) -> Unit,
) {
    val palette = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val rows = remember(model.local, model.remote) { articleLibraryEntries(model.local, model.remote) }
    val waiting = model.listLoading || model.busy && rows.isEmpty()
    val failure = model.listFailed || model.libraryUnavailable
    val empty = !waiting && !failure && rows.isEmpty() && model.cursor == null
    val create = {
        model.libraryFocus = "create"
        model.start()
    }
    var selected by remember(model) { mutableStateOf<ArticleLibraryEntry?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().background(palette.getValue("background-surface")).testTag("article-library")) {
        val compact = maxWidth <= 380.dp
        val gutter = space.getValue(if (compact) 5 else 6)
        val errorInset = (maxHeight * .10f).coerceIn(32.dp, 104.dp)
        val blankInset = (maxHeight * .14f).coerceIn(44.dp, 164.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            LibraryHeader(leave, model::refresh, active && !model.listLoading, model.listLoading)
            if (model.busy && rows.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            model.message?.let {
                LibraryNotice(stringResource(it))
            }
            if (model.libraryUnavailable && (rows.isNotEmpty() || model.listFailed)) {
                LibraryNotice(stringResource(R.string.article_local_unavailable))
            }
            LazyColumn(
                modifier = Modifier.widthIn(max = ArtVennDesign.containers.getValue("reading")).fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = gutter, end = gutter, top = gutter, bottom = space.getValue(8)),
            ) {
                if (empty) {
                    item("empty") {
                        LibraryBlank(blankInset, null, active, create, Modifier.returnFocus(model, "create", active))
                    }
                } else {
                    item("create") {
                        CreateArticlePanel(compact, active, create, Modifier.returnFocus(model, "create", active))
                    }
                    if (rows.isEmpty() && failure && !waiting && model.cursor == null) {
                        item("error") {
                            LibraryBlank(errorInset, if (model.listFailed) R.string.article_library_network
                                else R.string.article_local_unavailable, active, model::refresh)
                        }
                    } else {
                        item("recent") { LibraryHeading() }
                        if (rows.isEmpty() && waiting) {
                            item("loading") { LibraryLoading(compact) }
                        }
                        if (model.listFailed && !waiting) {
                            item("retry") {
                                LibraryNotice(stringResource(R.string.article_remote_failed))
                                LibraryButton(R.string.article_library_reload, PublishingGlyph.RETRY, active, model::refresh)
                            }
                        }
                        itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                            if (index > 0) PublishingRule()
                            LibraryRow(
                                row, compact, active, model, onHold = { selected = row },
                                open = {
                                    model.libraryFocus = row.key
                                    val saved = row.local
                                    if (saved != null) model.start(saved.second, saved.first)
                                    else model.openRemote(checkNotNull(row.remote).id)
                                },
                                read = { id ->
                                    if (model.source.current()) {
                                        model.libraryFocus = "public:${row.key}"
                                        openPublic(id)
                                    }
                                },
                            )
                        }
                        if (model.cursor != null) item("next") {
                            LibraryButton(R.string.article_library_more, PublishingGlyph.DOWN,
                                active && !waiting, model::more)
                        }
                    }
                }
            }
        }
    }
    selected?.let { row ->
        if (active) LibraryActions(row, model, { selected = null }, confirm)
    }
}

@Composable
private fun Modifier.returnFocus(model: ArticleWritingModel, key: String, active: Boolean): Modifier {
    val focus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(active, key) {
        if (active && model.libraryFocus == key) {
            model.libraryFocus = null
            if (input.inputMode == InputMode.Keyboard) focus.requestFocus()
        }
    }
    return focusRequester(focus)
}

@Composable
private fun LibraryHeader(back: () -> Unit, refresh: () -> Unit, enabled: Boolean, loading: Boolean) {
    val spin = if (loading && !ArtVennDesign.reducedMotion) {
        rememberInfiniteTransition(label = "drafts").animateFloat(0f, 360f,
            infiniteRepeatable(tween(ArtVennDesign.durationMs.getValue("loadingLogo"), easing = LinearEasing)),
            label = "refresh")
    } else null
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PublishingTool(PublishingGlyph.LEFT, stringResource(R.string.article_editor_return), back)
        Text(stringResource(R.string.article_editor_drafts), Modifier.weight(1f).semantics { heading() },
            textAlign = TextAlign.Center, color = ArtVennDesign.colors.getValue("text-primary"),
            style = ArtVennDesign.type("input").copy(fontSize = 17.6.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = .06.em))
        PublishingTool(PublishingGlyph.RETRY, stringResource(if (loading) R.string.article_library_loading
            else R.string.article_library_refresh), refresh, Modifier.graphicsLayer { rotationZ = spin?.value ?: 0f },
            enabled = enabled)
    }
    PublishingRule()
}

@Composable
private fun CreateArticlePanel(compact: Boolean, enabled: Boolean, create: () -> Unit, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Row(
        modifier.fillMaxWidth().heightIn(min = if (compact) 72.dp else 84.dp)
            .alpha(if (enabled) 1f else .57f)
            .clickable(enabled = enabled, role = Role.Button, onClick = create),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space.getValue(3)),
    ) {
        DraftAddMark(Modifier.size(if (compact) 30.dp else 34.dp))
        Text(
            stringResource(R.string.article_library_create),
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("card-title", editorial = true).copy(
                fontSize = if (compact) 17.sp else 19.sp, lineHeight = 1.4.em,
                letterSpacing = .025.em, fontWeight = FontWeight.SemiBold,
            ),
        )
        if (LocalDensity.current.fontScale <= 1.25f) {
            DraftLandscape(Modifier.weight(1f).height(if (compact) 72.dp else 84.dp))
        }
    }
}

@Composable
private fun LibraryHeading() {
    val space = ArtVennDesign.spacing
    Column(Modifier.padding(top = space.getValue(6), bottom = space.getValue(2))) {
        Text(stringResource(R.string.article_library_recent), Modifier.semantics { heading() },
            color = ArtVennDesign.colors.getValue("text-secondary"),
            style = ArtVennDesign.type("label").copy(letterSpacing = .1.em, fontWeight = FontWeight.Medium,
                lineHeight = 1.5.em))
        DraftUnderline(Modifier.size(58.dp, 6.dp))
    }
}

@Composable
private fun LibraryNotice(text: String) {
    PublishingCaption(text, Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
        .padding(horizontal = ArtVennDesign.spacing.getValue(5), vertical = ArtVennDesign.spacing.getValue(3)))
}

@Composable
private fun LibraryRow(
    row: ArticleLibraryEntry, compact: Boolean, active: Boolean, model: ArticleWritingModel,
    onHold: () -> Unit, open: () -> Unit, read: (String) -> Unit,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val title = row.title.ifEmpty { stringResource(R.string.article_library_untitled) }
    val stacked = row.publicId != null && LocalDensity.current.fontScale > 1.3f
    val local = row.local?.second
    val (status, tint) = when {
        local?.awaitingPublication == true -> R.string.article_library_unconfirmed to "warning"
        row.remote == null && local?.remote != null && !local.modified -> R.string.article_library_copy to "info"
        row.remote == null -> R.string.article_library_local to "info"
        row.remote.status == "published" -> R.string.article_library_published to "success"
        row.remote.status == "pending" -> R.string.article_pending to "warning"
        row.remote.status == "withdrawn" -> R.string.article_withdrawn to "text-secondary"
        else -> R.string.article_draft to "info"
    }
    val tag = stringResource(status)
    val time = libraryTime(row)
    val inset = if (compact) 6.dp else space.getValue(3)
    val font = when {
        !compact -> 17.6.sp
        row.publicId != null -> 16.sp
        else -> 16.5.sp
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 78.dp).returnFocus(model, row.key, active)
                    .combinedClickable(enabled = active, role = Role.Button, onClick = open, onLongClick = onHold,
                        onLongClickLabel = stringResource(R.string.article_library_actions))
                    .padding(end = if (row.publicId == null || stacked) 0.dp else inset)
                    .padding(vertical = space.getValue(5)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(space.getValue(if (compact) 4 else 5)),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(space.getValue(3))) {
                    Text(title, color = colors.getValue("text-primary"), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = ArtVennDesign.type("card-title", editorial = true).copy(
                            fontSize = font, lineHeight = 1.48.em, fontWeight = FontWeight.SemiBold,
                            lineBreak = androidx.compose.ui.text.style.LineBreak.Heading, letterSpacing = .018.em))
                    val detail = buildAnnotatedString {
                        withStyle(SpanStyle(color = colors.getValue(tint), fontWeight = FontWeight.Medium)) { append(tag) }
                        if (time.isNotBlank()) {
                            append(if (compact && row.publicId != null) " · " else "  ·  ")
                            append(time)
                        }
                    }
                    Text(detail, Modifier.heightIn(min = 20.dp), color = colors.getValue("text-secondary"),
                        style = ArtVennDesign.type("caption").copy(lineHeight = 1.65.em))
                }
                if (row.publicId == null) {
                    PublishingGlyphView(PublishingGlyph.RIGHT, Modifier.size(16.dp), colors.getValue("text-secondary"))
                }
            }
            if (!stacked && row.publicId != null) {
                LibraryPublicLink(title, inset, active, { read(row.publicId) },
                    Modifier.returnFocus(model, "public:${row.key}", active))
            }
        }
        if (stacked) {
            LibraryPublicLink(title, 0.dp, active, { read(row.publicId) },
                Modifier.returnFocus(model, "public:${row.key}", active))
        }
    }
}

@Composable
private fun LibraryPublicLink(title: String, inset: Dp, active: Boolean, read: () -> Unit, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    val accent = colors.getValue("seal-red-hover")
    val label = stringResource(R.string.article_library_read, title)
    Row(modifier.heightIn(min = 48.dp).clickable(enabled = active, role = Role.Button, onClick = read)
        .semantics { contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
        if (inset > 0.dp) {
            Spacer(Modifier.size(1.dp, 22.dp).background(colors.getValue("border-subtle")))
            Spacer(Modifier.width(inset))
        }
        Text(stringResource(R.string.article_library_public), color = accent,
            style = ArtVennDesign.type("label").copy(fontWeight = FontWeight.Normal, letterSpacing = 0.em))
        Spacer(Modifier.width(2.dp))
        ArticleLibraryMark(Modifier.size(14.dp), accent)
    }
}

private val shelfDate = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.SIMPLIFIED_CHINESE)
private val shelfTime = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm", Locale.SIMPLIFIED_CHINESE)

@Composable
private fun libraryTime(row: ArticleLibraryEntry, absolute: Boolean = false): String {
    val edited = row.editedAt ?: return row.remote?.updatedAt.orEmpty().take(10)
    val minutes = (System.currentTimeMillis() - edited) / 60_000
    return when {
        absolute -> shelfTime.format(Instant.ofEpochMilli(edited).atZone(ZoneId.systemDefault()))
        minutes < 1 -> stringResource(R.string.article_library_now)
        minutes < 60 -> stringResource(R.string.article_library_minutes, minutes)
        minutes < 1440 -> stringResource(R.string.article_library_hours, minutes / 60)
        minutes < 7 * 1440 -> stringResource(R.string.article_library_days, minutes / 1440)
        else -> shelfDate.format(Instant.ofEpochMilli(edited).atZone(ZoneId.systemDefault()))
    }
}

@Composable
private fun LibraryActions(
    row: ArticleLibraryEntry, model: ArticleWritingModel, close: () -> Unit, confirm: (WritingConfirmation) -> Unit,
) {
    val origin = when {
        row.local == null -> R.string.article_cloud
        row.remote == null -> R.string.article_local
        else -> R.string.article_library_both
    }
    val version = row.remote?.version ?: row.local?.second?.version ?: 0
    PublishingSheet(row.title.ifEmpty { stringResource(R.string.article_library_untitled) }, close) {
        val revision = if (version > 0) stringResource(R.string.article_library_version, version) else ""
        PublishingCaption(listOf(stringResource(origin), revision, libraryTime(row, absolute = true))
            .filter { it.isNotEmpty() }.joinToString(" · "), Modifier.padding(ArtVennDesign.spacing.getValue(3)))
        row.local?.first?.let { file ->
            PublishingPhoneAction(stringResource(R.string.article_library_delete_local), {
                close()
                confirm(WritingConfirmation(R.string.article_confirm_delete_local) { model.removeLocal(file) })
            }, Modifier.fillMaxWidth())
        }
        row.deletableRemote?.let { draft ->
            PublishingPhoneAction(stringResource(R.string.article_library_delete_cloud), {
                close()
                confirm(WritingConfirmation(R.string.article_confirm_delete_cloud) {
                    model.deleteRemote(draft.id, draft.version)
                })
            }, Modifier.fillMaxWidth(), enabled = !model.listLoading && draft in model.remote)
        }
    }
}

@Composable
private fun LibraryLoading(compact: Boolean) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val muted = colors.getValue("background-muted")
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("sm"))
    val loading = stringResource(R.string.article_library_loading)
    Column(Modifier.semantics { contentDescription = loading }) {
        repeat(5) { index ->
            if (index > 0) PublishingRule()
            Row(Modifier.fillMaxWidth().height(78.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(space.getValue(if (compact) 4 else 5))) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Spacer(Modifier.fillMaxWidth(if (index % 2 == 0) .82f else .68f).height(15.dp).background(muted, shape))
                    Spacer(Modifier.fillMaxWidth(.38f).height(10.dp).background(muted, shape))
                }
            }
        }
    }
}

@Composable
private fun LibraryBlank(
    inset: Dp, error: Int?, active: Boolean, action: () -> Unit, modifier: Modifier = Modifier,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(Modifier.fillMaxWidth().padding(top = inset), horizontalAlignment = Alignment.CenterHorizontally) {
        if (error == null) {
            DraftLandscape(Modifier.size(210.dp, 106.dp))
            Spacer(Modifier.height(space.getValue(7)))
        } else {
            Box(Modifier.size(68.dp).background(colors.getValue("background-muted"), CircleShape),
                contentAlignment = Alignment.Center) {
                ArticleLibraryMark(Modifier.size(32.dp), colors.getValue("text-secondary"), offline = true)
            }
            Spacer(Modifier.height(space.getValue(6)))
        }
        Text(stringResource(if (error == null) R.string.article_library_empty else R.string.article_library_failed),
            Modifier.semantics { heading() }, textAlign = TextAlign.Center, color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("section-title", editorial = true).copy(fontWeight = FontWeight.Bold,
                lineHeight = 1.5.em))
        Text(stringResource(error ?: R.string.article_library_intro),
            Modifier.padding(top = space.getValue(3), bottom = space.getValue(7))
                .semantics { liveRegion = LiveRegionMode.Polite },
            textAlign = TextAlign.Center, color = colors.getValue("text-secondary"),
            style = ArtVennDesign.type("body-small").copy(lineHeight = 1.5.em))
        if (error == null) {
            LibraryButton(R.string.article_library_create, PublishingGlyph.PLUS, active, action, modifier)
        } else {
            LibraryButton(R.string.article_library_reload, PublishingGlyph.RETRY, active, action)
        }
    }
}

@Composable
private fun LibraryButton(
    text: Int, glyph: PublishingGlyph, active: Boolean, action: () -> Unit, modifier: Modifier = Modifier,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val accent = colors.getValue("seal-red-hover")
    val ink = when (glyph) {
        PublishingGlyph.PLUS -> colors.getValue("background-elevated")
        PublishingGlyph.RETRY -> colors.getValue("text-primary")
        else -> accent
    }
    val fill = when (glyph) {
        PublishingGlyph.PLUS -> Modifier.background(accent)
        PublishingGlyph.RETRY -> Modifier.border(1.dp, colors.getValue("border-default"), shape)
        else -> Modifier
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(modifier.heightIn(min = 48.dp).clip(shape).then(fill).alpha(if (active) 1f else .57f)
            .clickable(enabled = active, role = Role.Button, onClick = action).padding(horizontal = space.getValue(6)),
            horizontalArrangement = Arrangement.spacedBy(space.getValue(3)),
            verticalAlignment = Alignment.CenterVertically) {
            if (glyph != PublishingGlyph.DOWN) PublishingGlyphView(glyph, Modifier.size(18.dp), ink)
            Text(stringResource(text), color = ink, style = ArtVennDesign.type("button"))
            if (glyph == PublishingGlyph.DOWN) PublishingGlyphView(glyph, Modifier.size(17.dp), ink)
        }
    }
}
