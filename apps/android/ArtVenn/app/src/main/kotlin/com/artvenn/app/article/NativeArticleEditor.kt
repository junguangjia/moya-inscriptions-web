package com.artvenn.app.article

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.publishing.PublishingCaption
import com.artvenn.app.publishing.PublishingConfirmation
import com.artvenn.app.publishing.PublishingGlyph
import com.artvenn.app.publishing.PublishingPhoneFrame
import com.artvenn.app.publishing.PublishingTool
import com.artvenn.designsystem.ArtVennDesign

internal class WritingConfirmation(val question: Int, val accept: () -> Unit)

@Composable
internal fun NativeArticleEditor(
    entry: ArticleEditorEntry, source: ArticleSources, top: Boolean, confirmed: Boolean,
    openPublic: (String) -> Unit, onClose: () -> Unit,
) {
    val model = viewModel<ArticleWritingModel>(
        key = "writing:${source.actor.id}:${source.actor.revision}",
        factory = remember(source) { viewModelFactory { initializer { ArticleWritingModel(source, entry) } } },
    )
    val focus = LocalFocusManager.current
    val listState = rememberLazyListState()
    val active = top && confirmed && !model.busy
    var confirm by remember(model) { mutableStateOf<WritingConfirmation?>(null) }
    var imageExit by remember(model) { mutableStateOf<(() -> Unit)?>(null) }
    fun leavingEditor(action: () -> Unit) {
        if (!model.busy && model.page == WritingPage.EDIT && model.copy.temporaryImages.isNotEmpty()) {
            imageExit = action
        } else action()
    }
    val leave: () -> Unit = {
        focus.clearFocus()
        when {
            model.page != WritingPage.EDIT && model.page != WritingPage.LIBRARY -> model.leave(onClose)
            model.message == R.string.article_local_failed && !model.synced && model.page == WritingPage.EDIT ->
                confirm = WritingConfirmation(R.string.article_lose, onClose)
            model.page == WritingPage.LIBRARY || !confirmed && model.synced -> leavingEditor(onClose)
            !confirmed && !model.synced -> confirm = WritingConfirmation(R.string.article_lose, onClose)
            else -> leavingEditor { model.leave(onClose) }
        }
    }
    BackHandler(enabled = top, onBack = leave)
    Box(Modifier.fillMaxSize().imePadding().testTag("article-editor-layer")
        .background(ArtVennDesign.colors.getValue("background-page"))) {
        when (model.page) {
            WritingPage.LIBRARY -> ArticleLibrary(model, active, leave, openPublic, listState) { confirm = it }
            WritingPage.MEDIA -> ArticleMediaPicker(
                source.actor, source::media, { item, uploaded -> model.choosePhoto(item.id, uploaded) }, leave,
                galleryLimit = model.galleryLimit, uploadSlots = (60 - model.copy.refs.size).coerceAtLeast(0),
                onBatch = if (model.insertMode == ArticleInsert.IMAGE) null else ({ items, uploaded ->
                    model.chooseBatch(items.map { it.id }, uploaded)
                }),
                onCatalog = if (model.insertMode == ArticleInsert.IMAGE) null else ({
                    if (source.current() && model.writable) model.page = WritingPage.CATALOG
                }),
            )
            WritingPage.CATALOG -> ArticleCatalogPicker(model, leave)
            WritingPage.EDIT, WritingPage.PREVIEW -> {
                val preview = model.page == WritingPage.PREVIEW
                val copy = model.copy
                val draft = copy.status == "draft" || copy.status == "withdrawn" || copy.modified
                PublishingPhoneFrame(
                    title = stringResource(if (preview) R.string.article_preview else R.string.article_editor_create),
                    backLabel = stringResource(R.string.article_editor_return), onBack = leave, backEnabled = !model.busy,
                    modifier = Modifier.testTag(if (preview) "article-preview" else "article-writing"),
                    action = {
                        Row {
                            if (!preview) {
                                PublishingTool(PublishingGlyph.DRAFTS, stringResource(R.string.article_editor_drafts),
                                    { focus.clearFocus(); leavingEditor { model.library() } }, enabled = active)
                                if (!draft && copy.status in setOf("published", "pending")) {
                                    PublishingTool(PublishingGlyph.UNDO, stringResource(R.string.article_withdraw),
                                        { confirm = WritingConfirmation(R.string.article_confirm_withdraw, model::withdraw) },
                                        enabled = active)
                                } else PublishingTool(PublishingGlyph.SAVE, stringResource(R.string.publishing_save),
                                    { focus.clearFocus(); model.save() }, enabled = active && model.writable && copy.modified)
                            }
                            PublishingTool(if (preview) PublishingGlyph.EDIT else PublishingGlyph.PREVIEW,
                                stringResource(if (preview) R.string.article_editor_create else R.string.publishing_web_preview),
                                { focus.clearFocus(); model.page = if (preview) WritingPage.EDIT else WritingPage.PREVIEW },
                                enabled = !model.busy)
                            if (draft || copy.awaitingPublication) PublishingTool(
                                if (copy.awaitingPublication) PublishingGlyph.RETRY else PublishingGlyph.SEND,
                                stringResource(if (copy.awaitingPublication) R.string.article_unknown else R.string.article_submit),
                                {
                                    focus.clearFocus()
                                    confirm = WritingConfirmation(
                                        if (copy.awaitingPublication) R.string.article_unknown else R.string.article_confirm_submit,
                                        model::submit,
                                    )
                                }, primary = true, enabled = active && copy.title.isNotBlank(),
                            )
                        }
                    },
                ) {
                    WritingStatus(model)
                    ArticleCanvas(model, preview, active && model.writable, model::insert)
                }
            }
        }
    }
    model.comparison?.let { latest ->
        AlertDialog(
            onDismissRequest = model::dismissComparison,
            title = { Text(stringResource(R.string.article_compare)) },
            text = {
                androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) {
                    listOf(R.string.article_local to model.copy, R.string.article_cloud to latest).forEach { (label, value) ->
                        Text(stringResource(label) + " · " + stringResource(R.string.article_library_version, value.version))
                        Text(value.title.ifBlank { stringResource(R.string.article_library_untitled) }, maxLines = 2)
                        PublishingCaption(value.flat.firstOrNull { it.text.isNotBlank() }?.text.orEmpty().take(90))
                    }
                    PublishingCaption(stringResource(R.string.article_compare_hint))
                }
            },
            confirmButton = {
                if (model.copy.modified && latest.status != "pending" && model.copy.saving == null && !model.copy.awaitingPublication) {
                    TextButton(onClick = model::saveComparedRevision, enabled = active) {
                        Text(stringResource(R.string.article_compare_keep))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = model::useCloud, enabled = active) { Text(stringResource(R.string.article_compare_open)) }
            },
        )
    }
    imageExit?.let { next ->
        AlertDialog(
            onDismissRequest = { imageExit = null },
            text = { Text(stringResource(R.string.article_save_images)) },
            confirmButton = {
                TextButton(enabled = active, onClick = {
                    imageExit = null
                    model.save(next)
                }) { Text(stringResource(R.string.article_save_cloud)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    imageExit = null
                    next()
                }) { Text(stringResource(R.string.article_keep_local)) }
            },
        )
    }
    confirm?.let { prompt ->
        PublishingConfirmation(prompt.question, { confirm = null }) {
            confirm = null
            if ((source.current() || prompt.question == R.string.article_lose) && top && !model.busy) prompt.accept()
        }
    }
}

@Composable
private fun WritingStatus(model: ArticleWritingModel) {
    if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    model.message?.let {
        if (it == R.string.article_stale && model.copy.remote != null && model.page == WritingPage.EDIT) {
            TextButton(onClick = model::compare, enabled = !model.busy) {
                Text(stringResource(R.string.article_compare))
            }
        } else PublishingCaption(stringResource(it), Modifier.padding(horizontal = ArtVennDesign.spacing.getValue(5)))
    }
}
