package com.artvenn.app.discussion

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.MentionReference
import com.artvenn.model.PublicUserProfile
import com.artvenn.model.normalizeMentionLookupQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val DISCUSSION_MENTION_LIMIT = 20

/** Positions are UTF-16 offsets in the editor buffer until submission normalizes the body. */
internal class DiscussionMentionDraft(val text: String, val references: List<MentionReference>) {
    override fun toString(): String = "DiscussionMentionDraft"
}

internal data class EditorReplacement(val start: Int, val end: Int, val size: Int)

internal fun remapDiscussionMentions(
    references: List<MentionReference>,
    replacements: List<EditorReplacement>,
    after: String,
    requireBoundary: Boolean = true,
): List<MentionReference> = references.mapNotNull { reference ->
    val touched = replacements.any { it.start < reference.end && it.end > reference.start }
    if (touched) return@mapNotNull null
    val shift = replacements.filter { it.end <= reference.start }.sumOf { it.size - (it.end - it.start) }
    val start = reference.start + shift
    val end = reference.end + shift
    if (after.matchesMention(reference, start, end, requireBoundary)) reference.copy(start = start, end = end) else null
}

internal fun normalizeDiscussionMentions(
    raw: String, references: List<MentionReference>, requireBoundary: Boolean = true,
): List<MentionReference> {
    val normalized = raw.normalizedDiscussionBody()
    if (normalized.isEmpty()) return emptyList()
    val lines = raw.withDiscussionLineEndings()
    val trim = lines.indexOf(normalized)
    return references.mapNotNull { reference ->
        if (!raw.matchesMention(reference, reference.start, reference.end, requireBoundary)) return@mapNotNull null
        val start = raw.substring(0, reference.start).withDiscussionLineEndings().length - trim
        val end = start + reference.handle.length + 1
        if (normalized.matchesMention(reference, start, end, requireBoundary)) reference.copy(start = start, end = end) else null
    }.sortedBy(MentionReference::start).distinctBy(MentionReference::userId).take(DISCUSSION_MENTION_LIMIT)
}

private fun String.withDiscussionLineEndings(): String = replace("\r\n", "\n").replace('\r', '\n')

private fun String.matchesMention(reference: MentionReference, start: Int, end: Int, requireBoundary: Boolean = true): Boolean =
    start >= 0 && end in (start + 1)..length && substring(start, end) == "@${reference.handle}" &&
        (!requireBoundary || getOrNull(end)?.let { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' } != true)

/** Use the input transaction's exact original ranges. Ordinary pasted or typed text gets no ID. */
internal class DiscussionMentionEditor(
    text: String,
    references: List<MentionReference>,
    private val maxLength: Int = DISCUSSION_BODY_LIMIT,
    private val normalizeOnInsert: Boolean = false,
    private val requireBoundary: Boolean = true,
) : InputTransformation {
    private val mutable = MutableStateFlow(DiscussionMentionDraft(text, references))
    val draft = mutable.asStateFlow()

    override fun TextFieldBuffer.transformInput() {
        if (length > maxLength) {
            revertAllChanges()
            return
        }
        if (changes.changeCount == 0) return
        val original = originalText.toString()
        val before = mutable.value
        val after = asCharSequence().toString()
        val exact = List(changes.changeCount) { index ->
            val old = changes.getOriginalRange(index)
            EditorReplacement(old.min, old.max, changes.getRange(index).length)
        }
        val refs = before.references.takeIf { before.text == original }.orEmpty()
        mutable.value = DiscussionMentionDraft(after, remapDiscussionMentions(refs, exact, after, requireBoundary))
    }

    fun add(field: TextFieldState, person: PublicUserProfile): Boolean {
        val raw = field.text.toString()
        val text = if (normalizeOnInsert) raw.normalizedDiscussionBody() else raw
        val refs = if (normalizeOnInsert) normalizeDiscussionMentions(raw, referencesAt(raw), requireBoundary)
        else referencesAt(raw)
        if (refs.size >= DISCUSSION_MENTION_LIMIT || refs.any { it.userId == person.id }) return false
        val separator = if (text.isEmpty() || text.last().isWhitespace()) "" else " "
        val start = text.length + separator.length
        val next = text + separator + "@${person.handle}"
        if (next.length > maxLength) return false
        val reference = runCatching { MentionReference(person.id, person.handle, start, next.length) }.getOrNull() ?: return false
        field.edit {
            if (normalizeOnInsert) replace(0, length, next) else append(separator + "@${person.handle}")
            placeCursorAtEnd()
        }
        mutable.value = DiscussionMentionDraft(next, refs + reference)
        return true
    }

    fun referencesAt(text: String): List<MentionReference> =
        mutable.value.takeIf { it.text == text }?.references.orEmpty()
}

@Composable
internal fun DiscussionMentionButton(
    reader: DiscussionReader,
    revision: Long,
    field: TextFieldState,
    tracking: DiscussionMentionEditor,
    lookup: suspend (DiscussionReader, Long, String) -> List<PublicUserProfile>,
    enabled: Boolean,
    trigger: (@Composable (Boolean, () -> Unit) -> Unit)? = null,
) {
    val draft by tracking.draft.collectAsStateWithLifecycle()
    var open by remember(reader, revision) { mutableStateOf(false) }
    val available = enabled && draft.references.size < DISCUSSION_MENTION_LIMIT
    if (trigger != null) {
        trigger(available) { open = true }
    } else {
        val label = stringResource(R.string.discussion_mention)
        val colors = ArtVennDesign.colors
        Box(
            Modifier.size(44.dp).testTag("discussion-mention").clickable(enabled = available, role = Role.Button) { open = true }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Text("@", style = ArtVennDesign.type("button"),
                color = colors.getValue(if (open) "seal-red" else if (available) "text-secondary" else "text-disabled"))
        }
    }
    if (open && enabled) {
        MentionPicker(
            onDismiss = { open = false },
            lookup = { lookup(reader, revision, it) },
            selected = draft.references.mapTo(HashSet(), MentionReference::userId),
            onChoose = { tracking.add(field, it) },
        )
    }
}

@Composable
private fun MentionPicker(
    onDismiss: () -> Unit,
    lookup: suspend (String) -> List<PublicUserProfile>,
    selected: Set<String>,
    onChoose: (PublicUserProfile) -> Boolean,
) {
    var query by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var people by remember(query, retry) { mutableStateOf<List<PublicUserProfile>?>(null) }
    var failed by remember(query, retry) { mutableStateOf(false) }
    var rejected by remember(query, retry) { mutableStateOf(false) }
    val search = runCatching { normalizeMentionLookupQuery(query) }.getOrNull()
    LaunchedEffect(query, retry) {
        if (search != null) {
            delay(250)
            try {
                people = lookup(search)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.discussion_mention_search)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { if (it.length <= 80) query = it },
                    label = { Text(stringResource(R.string.discussion_mention_query)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("discussion-mention-search"),
                )
                if (rejected) Text(stringResource(R.string.discussion_mention_no_room))
                when {
                    search == null -> Unit
                    failed -> FooterButton(stringResource(R.string.retry), true, onClick = { retry++ })
                    people == null -> Text(stringResource(R.string.loading))
                    people.isNullOrEmpty() -> Text(stringResource(R.string.discussion_mention_empty))
                    else -> Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                        people.orEmpty().distinctBy(PublicUserProfile::id).forEach { person ->
                            FooterButton(
                                stringResource(R.string.discussion_mention_option, person.displayName, person.handle),
                                enabled = person.id !in selected,
                                onClick = { if (onChoose(person)) onDismiss() else rejected = true },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { FooterButton(stringResource(R.string.dialog_cancel), enabled = true, onClick = onDismiss) },
    )
}
