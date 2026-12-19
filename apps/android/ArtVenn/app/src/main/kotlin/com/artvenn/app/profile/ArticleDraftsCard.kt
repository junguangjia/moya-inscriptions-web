package com.artvenn.app.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.designsystem.ArtVennCardFrame
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennSettingsIcons

/** A local illustration, never a preview of an author's unpublished text or images. */
@Composable
internal fun ArticleDraftsCard(onOpen: () -> Unit) {
    val colors = ArtVennDesign.colors
    val paper = colors.getValue("background-elevated")
    val edge = colors.getValue("border-default")
    val ink = colors.getValue("text-secondary")
    val seal = colors.getValue("seal-red")
    ArtVennCardFrame {
        Column(
            Modifier.fillMaxWidth().testTag("article-drafts-entry")
                .clickable(role = Role.Button, onClick = onOpen),
        ) {
            Canvas(Modifier.fillMaxWidth().aspectRatio(1.6f).background(colors.getValue("background-muted"))) {
                val h = size.height * .66f
                val w = h * .79f
                val corner = CornerRadius(h * .045f)
                val sheet = Size(w, h)
                val top = center - Offset(w / 2, h / 2)
                for (tilt in listOf(-14f, 10f, 0f)) {
                    rotate(tilt) {
                        drawRoundRect(paper, top, sheet, corner)
                        drawRoundRect(edge, top, sheet, corner, style = Stroke(1.dp.toPx()))
                    }
                }
                // Right-to-left manuscript columns with a small seal in the open corner.
                for (i in 0..4) {
                    val start = top + Offset(w * (.81f - i * .155f), h * .16f)
                    val length = if (i < 3) .64f - i * .06f else .39f - (i - 3) * .15f
                    drawLine(ink.copy(alpha = .55f), start, start + Offset(0f, h * length), h * .025f, StrokeCap.Round)
                }
                drawRoundRect(seal, top + Offset(.15f * w, .68f * h), Size(.15f * h, .15f * h), CornerRadius(.02f * h))
            }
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
}
