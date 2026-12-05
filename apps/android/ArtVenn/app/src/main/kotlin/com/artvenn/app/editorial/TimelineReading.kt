package com.artvenn.app.editorial

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.detail.DetailHeader
import com.artvenn.app.discussion.discussionReader
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ContentTarget
import com.artvenn.model.TimelineEntry

@Composable
internal fun TimelinePanel(active: Boolean, padding: PaddingValues, linkedYear: Int?, onOpen: (String) -> Unit) {
    val sources = LocalEditorialSources.current?.takeIf { active || it.isInitialized() }?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val timeline = rememberEditorialRequest(sources, reader, Unit, active) { sources.timeline(reader) }
    // A card can open before the viewer-specific counts arrive.
    val postCounts = rememberEditorialRequest(sources, reader, revision, active && timeline.state is EditorialRead.Ready) {
        sources.read(reader) { api, credential -> api.readTimelinePostCounts(credential).counts }
    }
    when (val state = timeline.state) {
        EditorialRead.Loading -> Column(Modifier.fillMaxSize()) {
            TimelinePositionBar(stringResource(R.string.web_timeline_loading), null)
        }
        is EditorialRead.Failed -> TimelineUnavailable(padding, onRetry = timeline::retry)
        is EditorialRead.Ready -> {
            if (state.value.entries.isEmpty()) TimelineUnavailable(padding)
            else TimelinePhoneSurface(
                state.value.entries, (postCounts.state as? EditorialRead.Ready)?.value.orEmpty(),
                active, linkedYear, padding, onOpen,
            )
        }
    }
}

@Composable
private fun TimelineUnavailable(padding: PaddingValues, onRetry: (() -> Unit)? = null) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(Modifier.fillMaxSize().testTag("timeline-unavailable")) {
        TimelinePositionBar(stringResource(R.string.web_timeline_title), null)
        val spine = colors.getValue("border-default")
        BoxWithConstraints(
            Modifier.fillMaxSize().drawBehind {
                val x = (space.getValue(5) + 53.dp).toPx()
                val bottom = (size.height - padding.calculateBottomPadding().toPx()).coerceAtLeast(0f)
                drawLine(spine, Offset(x, 0f), Offset(x, bottom), 1.dp.toPx())
            },
        ) {
            val stateY = ((maxHeight + 36.dp) * .40f - 36.dp).coerceAtLeast(0.dp)
            Column(
                Modifier.fillMaxWidth().offset(y = stateY).padding(horizontal = space.getValue(5)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(space.getValue(3)),
            ) {
                Text("!", color = colors.getValue("text-tertiary"), style = ArtVennDesign.type("page-title", editorial = true))
                Text(stringResource(R.string.web_timeline_unavailable), color = colors.getValue("text-primary"),
                    style = ArtVennDesign.type("list-title"))
                Text(stringResource(R.string.web_timeline_try_later), color = colors.getValue("text-secondary"),
                    style = ArtVennDesign.type("body-small"))
                if (onRetry != null) SheetAction(stringResource(R.string.retry), onRetry)
            }
        }
    }
}

internal fun timelineEntryDate(entry: TimelineEntry): String? {
    val year = if (entry.precision != "dynasty") timelineYearRange(entry.startYear, entry.endYear)
        else entry.polity.takeIf { entry.dateLabel == null }
    return listOfNotNull(year, entry.dateLabel).joinToString(" · ").ifEmpty { null }
}

@Composable
internal fun TimelineLayer(
    entryId: String,
    top: Boolean,
    onBack: () -> Unit,
    onCatalog: (String) -> Unit,
    onWork: (String) -> Unit,
    onPublish: () -> Unit,
) {
    val sources = LocalEditorialSources.current?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val result = rememberEditorialRequest(sources, reader, entryId, top) {
        sources.timeline(reader).entries.firstOrNull { it.id == entryId }
    }
    when (val state = result.state) {
        is EditorialRead.Ready -> {
            val entry = state.value
            if (entry != null) {
                TimelineEntryExperience(entry, sources, reader, top, onBack, onCatalog, onWork, onPublish)
            } else Column(Modifier.fillMaxSize().testTag("timeline-entry")) {
                DetailHeader(onBack)
                ReadingNotice(R.string.a5_entry_unavailable)
            }
        }
        else -> Column(Modifier.fillMaxSize().testTag("timeline-entry")) {
            DetailHeader(onBack)
            if (state is EditorialRead.Failed) ReadingNotice(R.string.web_timeline_unavailable, retry = result::retry)
            else ReadingNotice(R.string.web_timeline_loading)
        }
    }
}

@Composable
internal fun TimelineRelation(target: ContentTarget, active: Boolean, onOpen: (String) -> Unit) {
    val sources = LocalEditorialSources.current?.takeIf { active || it.isInitialized() }?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val result = rememberEditorialRequest(sources, reader, target to revision, active) {
        sources.read(reader) { api, credential -> api.readContentTimelineEntry(target, credential).entry }
    }
    val entry = (result.state as? EditorialRead.Ready)?.value ?: return
    FooterButton(stringResource(R.string.a5_timeline_relation, entry.title), true, { onOpen(entry.id) })
}

@Composable
internal fun ReadingNotice(label: Int, padding: PaddingValues = PaddingValues(), retry: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(padding).padding(ArtVennDesign.spacing.getValue(4)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
    ) {
        Text(stringResource(label), style = ArtVennDesign.type("body"), color = ArtVennDesign.colors.getValue("text-secondary"))
        if (retry != null) FooterButton(stringResource(R.string.retry), enabled = true, onClick = retry)
    }
}
