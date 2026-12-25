package com.artvenn.app.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.article.DraftLandscape
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennSettingsIcons

/** A local illustration, never a preview of an author's unpublished text or images. */
@Composable
internal fun ArticleDraftsCard(onOpen: () -> Unit) {
    val colors = ArtVennDesign.colors
    val ink = colors.getValue("text-secondary")
    Column(
        Modifier.fillMaxWidth().testTag("article-drafts-entry")
            .clickable(role = Role.Button, onClick = onOpen),
    ) {
        DraftLandscape(
            Modifier.fillMaxWidth().aspectRatio(1.6f)
                .padding(horizontal = ArtVennDesign.spacing.getValue(4)),
        )
        Row(
            Modifier.fillMaxWidth().padding(ArtVennCardDefaults.BodyPadding),
            horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.article_editor_drafts),
                style = ArtVennDesign.type("body", editorial = true).copy(fontWeight = FontWeight.SemiBold),
                color = colors.getValue("text-primary"),
                modifier = Modifier.weight(1f),
            )
            Icon(ArtVennSettingsIcons.ChevronRight, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
        }
    }
}
