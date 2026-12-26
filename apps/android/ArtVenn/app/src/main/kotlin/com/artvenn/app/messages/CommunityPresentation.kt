package com.artvenn.app.messages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.data.LocalPostReads
import com.artvenn.app.data.PostAuthor
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.profile.AvatarCircle
import com.artvenn.app.profile.firstLetter
import com.artvenn.designsystem.ArtVennDesign

/** Shared native equivalent of the Web comment composer textarea. */
@Composable
internal fun CommunityComposerField(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    Box(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(colors.getValue("background-page"), shape)
            .border(1.dp, colors.getValue("border-default"), shape)
            .padding(horizontal = spacing.getValue(4), vertical = spacing.getValue(2)),
        contentAlignment = Alignment.CenterStart,
    ) { content() }
}

/** Shared comments and chat send control, using the same pill and idle styling. */
@Composable
internal fun CommunityComposerButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        modifier.defaultMinSize(minWidth = 64.dp, minHeight = 48.dp).clip(shape)
            .background(colors.getValue(if (enabled) "seal-red" else "background-muted"))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = ArtVennDesign.spacing.getValue(5)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ArtVennDesign.type("button"),
            color = colors.getValue(if (enabled) "text-inverse" else "text-disabled"), maxLines = 1)
    }
}

@Composable
internal fun Modifier.communityProfile(name: String, id: String?, open: (String) -> Unit): Modifier {
    if (id == null) return this
    val label = stringResource(R.string.community_open_profile, name)
    return clickable(role = Role.Button) { open(id) }.semantics { contentDescription = label }
}

@Composable
internal fun CommunityPersonAvatar(
    name: String,
    authorId: String? = null,
    avatar: ImageMedia? = null,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    size: Dp = if (compact) 32.dp else 48.dp,
    renditionSize: Dp = size,
) {
    val palette = ArtVennDesign.colors
    val reads = LocalPostReads.current
    val resolved = if (avatar == null && authorId != null && reads != null) {
        val cached = reads.value
        LaunchedEffect(cached, authorId) { cached.readAuthor(authorId) }
        val stream = remember(cached, authorId) { cached.author(authorId) }
        (stream.collectAsStateWithLifecycle(cached.authorNow(authorId)).value as? PostAuthor.Known)?.avatar
    } else avatar
    AvatarCircle(
        media = resolved,
        letter = firstLetter(name),
        size = size,
        renditionSize = renditionSize,
        background = palette.getValue("background-muted"),
        letterStyle = ArtVennDesign.type(if (compact) "body-small" else "section-title", editorial = true)
            .copy(color = palette.getValue("text-secondary")),
        modifier = modifier,
    )
}
