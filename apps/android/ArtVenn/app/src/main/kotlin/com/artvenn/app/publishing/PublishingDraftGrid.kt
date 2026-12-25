package com.artvenn.app.publishing

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.model.PublishingDraftSummary
import java.time.OffsetDateTime

/** The browser presents private drafts as an image-first card grid. */
@Composable
internal fun PublishingDraftGrid(state: PublishingViewState, model: PublishingModel, scroll: LazyGridState) {
    val space = ArtVennDesign.spacing
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = if (maxWidth < 360.dp) 1 else 2
        LazyVerticalGrid(
            modifier = Modifier.fillMaxSize().testTag("publishing-draft-grid"),
            state = scroll, columns = GridCells.Fixed(columns), contentPadding = PaddingValues(space.getValue(5)),
            horizontalArrangement = Arrangement.spacedBy(space.getValue(3)),
            verticalArrangement = Arrangement.spacedBy(space.getValue(3)),
        ) {
            item(key = "intro", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    PublishingCaption(stringResource(R.string.publishing_web_drafts_intro))
                    PublishingStatus(state)
                }
            }
            val drafts = state.drafts
            if (drafts == null && !state.busy) {
                item(key = "retry", span = { GridItemSpan(maxLineSpan) }) {
                    PublishingPhoneAction(stringResource(R.string.retry), { model.drafts() })
                }
            } else if (drafts?.isEmpty() == true) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    PublishingCaption(stringResource(R.string.publishing_no_drafts), Modifier.padding(vertical = space.getValue(6)))
                }
            }
            val actor = state.actor
            if (actor != null && drafts != null) {
                items(drafts, key = PublishingDraftSummary::id) { draft ->
                    PublishingDraftGridCard(draft, enabled = !state.busy,
                        active = state.journal?.origin?.id == draft.id,
                        onOpen = { model.selectDraft(actor, draft.id) })
                }
            }
            if (state.nextDraftPage != null) {
                item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                    PublishingPhoneAction(stringResource(R.string.publishing_more_drafts),
                        { model.drafts(append = true) }, enabled = !state.busy)
                }
            }
        }
    }
}

@Composable
private fun PublishingDraftGridCard(draft: PublishingDraftSummary, enabled: Boolean, active: Boolean, onOpen: () -> Unit) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val updated = remember(draft.updatedAt) {
        val timestamp = runCatching { OffsetDateTime.parse(draft.updatedAt).toInstant().toEpochMilli() }.getOrNull()
        if (timestamp == null) draft.updatedAt.take(10) else DateUtils.getRelativeTimeSpanString(
            timestamp, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
        ).toString()
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .background(colors.getValue("background-surface"))
            .clickable(enabled = enabled, role = Role.Button, onClick = onOpen),
    ) {
        if (draft.itemCount > 0) {
            Box(Modifier.fillMaxWidth().aspectRatio(4f / 3).background(colors.getValue("background-muted")), contentAlignment = Alignment.Center) {
                Icon(ArtVennIcons.Image, null, Modifier.size(24.dp), tint = colors.getValue("text-tertiary"))
            }
        }
        Column(Modifier.fillMaxWidth().heightIn(min = 180.dp).padding(space.getValue(4))) {
            Text(
                draft.title.trim().ifEmpty { stringResource(R.string.publishing_untitled_draft) },
                Modifier.semantics { heading() }, style = ArtVennDesign.type("card-title"),
                color = colors.getValue("text-primary"), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (draft.excerpt.isNotBlank()) Text(
                draft.excerpt, Modifier.padding(top = space.getValue(2)), style = ArtVennDesign.type("body"),
                color = colors.getValue("text-secondary"), maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth().padding(top = space.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
                PublishingCaption(stringResource(R.string.publishing_web_draft_update, updated), Modifier.weight(1f))
                if (draft.itemCount > 0) PublishingCaption(stringResource(R.string.publishing_draft_photo_count, draft.itemCount))
            }
            if (active) PublishingCaption(stringResource(R.string.publishing_web_draft_current))
        }
    }
}
