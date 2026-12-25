package com.artvenn.app.publishing

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.editorial.LocalEditorialSources
import com.artvenn.model.EditablePublishedWork
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.RequestIdentity
import com.artvenn.model.TimelineEntry
import kotlinx.coroutines.CancellationException

private sealed interface WorkChange {
    data object Edit : WorkChange
    data object Delete : WorkChange
    data class Timeline(val entry: String?) : WorkChange
    data class Visibility(val visibility: PublishingVisibility) : WorkChange
}

private data class WorkChangeRequest(val change: WorkChange, val requestId: String = RequestIdentity.next())

@Composable
internal fun WorkManagementMenu(
    workId: String,
    authorId: String,
    active: Boolean,
    onEditDraft: (String) -> Unit,
    onDelete: () -> Unit,
    trigger: @Composable ((() -> Unit)?) -> Unit,
) {
    val sources = LocalPublishingSources.current?.takeIf { active || it.isInitialized() }?.value
    val management = sources?.management
    val actor = sources?.identity?.collectAsStateWithLifecycle()?.value?.publishingActor()
    if (management == null || actor == null || actor.id != authorId) {
        trigger(null)
        return
    }
    key(workId, actor) {
        OwnedWorkActions(management, actor, workId, active, onEditDraft, onDelete, trigger)
    }
}

@Composable
private fun OwnedWorkActions(
    management: PublishingManagement,
    actor: PublishingActor,
    workId: String,
    active: Boolean,
    onEditDraft: (String) -> Unit,
    onDelete: () -> Unit,
    trigger: @Composable ((() -> Unit)?) -> Unit,
) {
    var opened by remember { mutableStateOf(false) }
    var work by remember { mutableStateOf<EditablePublishedWork?>(null) }
    var linkedEntry by remember { mutableStateOf<String?>(null) }
    var timelineOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<WorkChangeRequest?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(active, opened, update, attempt) {
        if (!active || !opened) return@LaunchedEffect
        busy = true
        failed = false
        val command = update
        try {
            when (val change = command?.change) {
                WorkChange.Edit -> {
                    val draft = management.openEdit(actor, workId, command.requestId)
                    update = null
                    opened = false
                    onEditDraft(draft.id)
                }
                WorkChange.Delete -> {
                    management.delete(actor, workId, command.requestId)
                    update = null
                    opened = false
                    onDelete()
                }
                is WorkChange.Timeline -> {
                    management.timeline(actor, workId, change.entry, command.requestId)
                    update = null
                }
                is WorkChange.Visibility -> {
                    management.visibility(actor, workId, change.visibility, command.requestId)
                    update = null
                }
                null -> {
                    work = management.readWork(actor, workId)
                    linkedEntry = management.readTimeline(actor, workId)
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
    trigger(if (active) ({ opened = true }) else null)
    if (!opened || !active) return
    val dismiss = { if (!busy && update == null) opened = false }
    if (timelineOpen) {
        PublishingTimelinePicker(
            current = linkedEntry,
            onClose = { timelineOpen = false },
            onSelect = {
                timelineOpen = false
                update = WorkChangeRequest(WorkChange.Timeline(it))
            },
        )
    } else if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.publishing_delete_work_confirm)) },
            text = { Text(stringResource(R.string.publishing_delete_work_explanation)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    update = WorkChangeRequest(WorkChange.Delete)
                }) { Text(stringResource(R.string.publishing_delete_work)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.dialog_cancel)) }
            },
        )
    } else {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.publishing_manage_work)) },
            text = {
                Column {
                    val current = work
                    if (busy) Text(stringResource(R.string.loading))
                    if (failed) Text(stringResource(R.string.publishing_work_command_failed))
                    if (!busy && !failed && current != null) {
                        TextButton(onClick = { update = WorkChangeRequest(WorkChange.Edit) }) {
                            Text(stringResource(R.string.publishing_edit_work))
                        }
                        TextButton(onClick = { timelineOpen = true }) {
                            Text(stringResource(R.string.publishing_change_timeline))
                        }
                        val next = when (current.visibility) {
                            PublishingVisibility.PUBLIC -> PublishingVisibility.SELF
                            PublishingVisibility.SELF -> PublishingVisibility.PUBLIC
                            PublishingVisibility.UNKNOWN -> null
                        }
                        if (next != null) TextButton(onClick = { update = WorkChangeRequest(WorkChange.Visibility(next)) }) {
                            Text(stringResource(if (next == PublishingVisibility.PUBLIC) R.string.publishing_work_make_public
                            else R.string.publishing_work_make_private))
                        }
                        TextButton(onClick = { confirmDelete = true }) {
                            Text(stringResource(R.string.publishing_delete_work))
                        }
                    }
                }
            },
            confirmButton = {
                if (failed && !busy) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = {
                    opened = false
                    update = null
                }) { Text(stringResource(R.string.dialog_cancel)) }
            },
        )
    }
}

@Composable
internal fun PublishingTimelinePicker(
    current: String?,
    onClose: () -> Unit,
    onEntryTitle: ((String?) -> Unit)? = null,
    onSelect: (String?) -> Unit,
) {
    val sources = LocalEditorialSources.current?.value
    val identity = sources?.identity?.collectAsStateWithLifecycle()?.value
    val reader = identity?.discussionReader()
    var query by remember { mutableStateOf("") }
    var entries by remember(reader) { mutableStateOf<List<TimelineEntry>?>(null) }
    var failed by remember(reader) { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(sources, reader, attempt) {
        failed = false
        try {
            entries = checkNotNull(sources).timeline(checkNotNull(reader)).entries
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.publishing_change_timeline)) },
        text = {
            Column {
                val available = entries
                if (failed) {
                    Text(stringResource(R.string.a5_timeline_failed))
                    TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
                } else if (available == null) {
                    Text(stringResource(R.string.loading))
                } else {
                    if (current != null && available.none { it.id == current }) {
                        Text(stringResource(R.string.publishing_timeline_missing))
                    }
                    OutlinedTextField(query, { query = it.take(120) }, singleLine = true,
                        label = { Text(stringResource(R.string.publishing_search_timeline)) })
                    val matches = available.filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }
                    if (matches.isEmpty()) Text(stringResource(R.string.a5_timeline_empty))
                    LazyColumn(Modifier.heightIn(max = 250.dp)) {
                        items(matches, key = { it.id }) { entry ->
                            TextButton(onClick = {
                                onEntryTitle?.invoke(entry.title)
                                onSelect(entry.id)
                            }) { Text(entry.title) }
                        }
                    }
                }
                if (current != null) TextButton(onClick = {
                    onEntryTitle?.invoke(null)
                    onSelect(null)
                }) {
                    Text(stringResource(R.string.publishing_clear_timeline))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}
