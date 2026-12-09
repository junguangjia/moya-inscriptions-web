package com.artvenn.app.editorial

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.publishing.LocalPublishingSources
import com.artvenn.app.publishing.publishingActor
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.RequestIdentity
import com.artvenn.model.TimelineEntry
import com.artvenn.model.UserWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun TimelineWorkAttachment(
    entry: TimelineEntry,
    sources: EditorialSources,
    reader: DiscussionReader,
    onAttached: () -> Unit,
) {
    val actor = sources.identity.value.publishingActor()?.takeIf { it.id == reader.confirmedAccountId } ?: return
    val management = LocalPublishingSources.current?.value?.management ?: return
    val scope = rememberCoroutineScope()
    val first = rememberEditorialRequest(sources, reader, entry.id) {
        sources.read(reader) { api, credential -> api.authorWorks(actor.id, 1, credential) }
    }
    val initial = (first.state as? EditorialRead.Ready)?.value
    var page by remember(initial) { mutableStateOf(initial) }
    var loadingPage by remember(reader) { mutableStateOf(false) }
    var moreFailed by remember(reader) { mutableStateOf(false) }
    var selection by rememberSaveable(reader.revision, entry.id) { mutableStateOf<String?>(null) }
    var requestId by rememberSaveable(reader.revision, entry.id) { mutableStateOf<String?>(null) }
    var moveFrom by rememberSaveable(reader.revision, entry.id) { mutableStateOf<String?>(null) }
    var alreadyAttached by remember(entry.id, reader) { mutableStateOf(false) }
    var busy by remember(reader) { mutableStateOf(false) }
    var failed by remember(reader) { mutableStateOf(false) }
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val currentId = selection

    suspend fun save(workId: String) {
        val attachmentRequestId = requestId ?: RequestIdentity.next().also { requestId = it }
        val result = management.timeline(actor, workId, entry.id, attachmentRequestId)
        check(result.entryId == entry.id && result.workId == workId)
        requestId = null
        onAttached()
    }

    fun attach(replace: Boolean) {
        val workId = selection ?: return
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                if (replace || requestId != null) {
                    save(workId)
                } else {
                    val existing = sources.read(reader) { api, credential ->
                        api.readContentTimelineEntry(ContentTarget(ContentTargetType.WORK, workId), credential).entry
                    }
                    when {
                        existing?.id == entry.id -> alreadyAttached = true
                        existing != null -> moveFrom = existing.fullTitle
                        else -> save(workId)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = spacing.getValue(6)).padding(bottom = spacing.getValue(6))) {
        Text(stringResource(R.string.web_timeline_pick_work),
            style = ArtVennDesign.type("section-title", editorial = true), color = colors.getValue("text-primary"),
            modifier = Modifier.padding(bottom = spacing.getValue(4)).semantics { heading() })
        when (first.state) {
            EditorialRead.Loading -> Text(stringResource(R.string.web_timeline_work_loading))
            is EditorialRead.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.web_timeline_work_failed), color = colors.getValue("text-secondary"))
                SheetAction(stringResource(R.string.retry), first::retry)
            }
            is EditorialRead.Ready -> {
                val loaded = page
                val works = loaded?.items.orEmpty().filter { it.authorId == actor.id && it.available && it.canEdit }
                if (works.isEmpty()) Text(stringResource(R.string.web_timeline_no_works), color = colors.getValue("text-secondary"))
                for (work in works) {
                    TimelineWorkRow(work, selected = currentId == work.id, enabled = !busy && requestId == null) {
                        selection = work.id
                        moveFrom = null
                        alreadyAttached = false
                        failed = false
                    }
                    HorizontalDivider(color = colors.getValue("border-subtle"))
                }
                if (loaded != null && loaded.page * loaded.pageSize < loaded.total) {
                    val label = when {
                        loadingPage -> R.string.loading
                        moreFailed -> R.string.retry
                        else -> R.string.web_editorial_load_more
                    }
                    SheetAction(stringResource(label), enabled = !loadingPage, onClick = {
                        loadingPage = true
                        scope.launch {
                            try {
                                val answer = sources.read(reader) { api, credential ->
                                    api.authorWorks(actor.id, loaded.page + 1, credential)
                                }
                                check(answer.page == loaded.page + 1)
                                page = answer.copy(items = (loaded.items + answer.items).distinctBy(UserWork::id))
                                moreFailed = false
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                moreFailed = true
                            } finally {
                                loadingPage = false
                            }
                        }
                    })
                }
            }
        }
        val old = moveFrom
        if (old != null) {
            Text(stringResource(R.string.web_timeline_move_from, old), Modifier.padding(top = spacing.getValue(4)),
                style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
        }
        if (alreadyAttached || failed) Text(
            stringResource(if (alreadyAttached) R.string.web_timeline_already_attached else R.string.web_timeline_attach_failed),
            Modifier.padding(top = spacing.getValue(4)), style = ArtVennDesign.type("body-small"),
            color = colors.getValue(if (failed) "seal-red" else "text-secondary"),
        )
        if (currentId != null && !alreadyAttached) Row(
            Modifier.fillMaxWidth().padding(top = spacing.getValue(4)),
            horizontalArrangement = Arrangement.End,
        ) {
            if (old != null && requestId == null) SheetAction(stringResource(R.string.dialog_cancel), { moveFrom = null }, !busy)
            val label = when {
                busy -> R.string.loading
                failed && requestId != null -> R.string.retry
                old != null -> R.string.web_timeline_confirm_move
                else -> R.string.web_timeline_confirm_attach
            }
            SheetAction(stringResource(label), { attach(old != null) }, enabled = !busy)
        }
    }
}

@Composable
private fun TimelineWorkRow(work: UserWork, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val title = work.title.ifBlank { stringResource(R.string.a5_untitled_work) }
    val cover = work.timelineWorkCover()
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    val picture = 48.dp
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape)
            .background(colors.getValue(if (selected) "seal-red-muted" else "background-elevated"))
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = spacing.getValue(3), vertical = spacing.getValue(2)),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(picture).clip(shape).background(colors.getValue("background-muted")), contentAlignment = Alignment.Center) {
            if (cover == null) Icon(ArtVennIcons.Image, null, Modifier.size(20.dp), tint = colors.getValue("text-tertiary"))
            else ArtVennImage(cover, with(LocalDensity.current) { picture.toPx().toDouble() }, ImageFraming.Cover(), title, Modifier.fillMaxSize())
        }
        Text(title, style = ArtVennDesign.type("card-title", editorial = true), color = colors.getValue("text-primary"),
            modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (selected) Icon(ArtVennSettingsIcons.Check, null, tint = colors.getValue("seal-red"))
    }
}
