package com.artvenn.app.publishing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.detail.AuthorshipCard
import com.artvenn.app.detail.WorkAuthorRow
import com.artvenn.app.detail.WorkIdentityCard
import com.artvenn.app.media.MediaDotRow
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.WorkDetailPresentation
import com.artvenn.reading.WorkDetailPresenter
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.launch

/** The detail cards need no public media URLs, publication date or interactive work target. */
internal fun PublishingJournal.previewDetail(actor: PublishingActor, identity: IdentityState): WorkDetailPresentation? {
    if (identity.publishingActor() != actor) return null
    val author = identity.profile?.takeIf { it.id == actor.id }
    val text = content.normalizedText()
    return WorkDetailPresentation(
        id = origin?.workId ?: "work-preview",
        authorId = actor.id, authorName = author?.displayName.orEmpty(), authorStudioName = author?.studioName,
        title = text.title, body = text.body.takeIf { it.isNotEmpty() },
        firstPublishedAt = null, editedAt = null, available = true,
        authorship = text.authorship?.let(WorkDetailPresenter::authorship), media = emptyList(),
    )
}

@Composable
internal fun PublishingPreviewScreen(state: PublishingViewState, model: PublishingModel, onBack: () -> Unit) {
    val journal = state.journal ?: return
    val actor = state.actor ?: return
    val identity by model.identity.collectAsStateWithLifecycle()
    val detail = journal.previewDetail(actor, identity) ?: return
    val album = journal.album
    val inset = Modifier.padding(horizontal = 16.dp)
    PublishingPhoneFrame(
        title = stringResource(R.string.publishing_web_preview),
        backLabel = stringResource(R.string.publishing_back), onBack = onBack,
        modifier = Modifier.testTag("publishing-preview"),
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 52.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (album.isNotEmpty()) PublishingPreviewCarousel(
                album, actor, model, detail.title.ifEmpty { stringResource(R.string.work_detail_untitled) },
            )
            WorkIdentityCard(detail, inset)
            if (detail.authorName.isNotEmpty()) {
                WorkAuthorRow(detail.authorId, detail.authorName, detail.authorStudioName, onOpenProfile = null, modifier = inset)
            }
            detail.authorship?.let { AuthorshipCard(it, inset.padding(top = 4.dp)) }
        }
    }
}

/** Match the normal detail carousel. Only the edit is part of the work, never its feed or cover crop. */
@Composable
private fun PublishingPreviewCarousel(
    album: List<PublishingAlbumPhoto>, actor: PublishingActor, model: PublishingModel, label: String,
) {
    val pager = rememberPagerState { album.size }
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
            val height = maxHeight
            HorizontalPager(state = pager, key = { album[it].key }, modifier = Modifier.fillMaxSize()) { index ->
                Box(Modifier.fillMaxSize().testTag("publishing-preview-slot-$index"), contentAlignment = Alignment.Center) {
                    when (val entry = album[index]) {
                        is PublishingAlbumPhoto.Retained -> PublishingRetainedStill(entry.item, actor, model, height)
                        is PublishingAlbumPhoto.Local -> {
                            val image = rememberPublishingCropBitmap(model.photoFile(actor, entry.key), entry.key, 1_280)
                            if (image != null) PublishingCropPreview(
                                image, entry.photo.sourceSize, entry.edit.rotation, entry.edit.crop, height,
                            ) else PublishingCaption(stringResource(R.string.publishing_web_photo_loading))
                        }
                    }
                }
            }
            if (album.size > 1) Text(
                stringResource(R.string.detail_carousel_counter, pager.currentPage + 1, album.size),
                color = colors.getValue("paper-light"), style = ArtVennDesign.type("metadata"),
                modifier = Modifier.align(Alignment.TopEnd).padding(space.getValue(3))
                    .background(colors.getValue("overlay")).padding(horizontal = space.getValue(2), vertical = space.getValue(1)),
            )
        }
        if (album.size > 1) {
            val scope = rememberCoroutineScope()
            val reduced = ArtVennDesign.reducedMotion
            MediaDotRow(
                count = album.size, progress = { pager.currentPage + pager.currentPageOffsetFraction.toDouble() },
                settled = pager.currentPage, rightToLeft = false, labelOf = { label },
                onSelect = { index ->
                    scope.launch { if (reduced) pager.scrollToPage(index) else pager.animateScrollToPage(index) }
                },
            )
        }
    }
}
