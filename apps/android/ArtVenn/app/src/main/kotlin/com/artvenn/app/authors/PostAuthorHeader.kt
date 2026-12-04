package com.artvenn.app.authors

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.artvenn.app.R
import com.artvenn.app.data.LocalPostReads
import com.artvenn.app.data.PostAuthor
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.designsystem.ArtVennDesign

// The header of a single-column work post (N01): apps/web/features/authors/feed-post-author.tsx
// with home-screen.module.css (1 px = 1 dp): .postHeader min-height 56, gap and padding from
// --yoyi-space-3 / --yoyi-space-2 --yoyi-space-4; .postAuthor min-height 44 (48 dp touch target
// here), gap --yoyi-space-3; .postAvatar 36 px circle on background-muted, its letter in
// text-secondary at the metadata size; the studio plaque under the name, 2 px apart. A signed-out
// reader has no follow button (A2b).
private val HeaderMinHeight = 56.dp
private val AuthorMinTarget = 48.dp
private val AvatarSize = 36.dp
private val NameGap = 2.dp

/** The test tag of a post's author header. */
internal const val POST_AUTHOR_TAG = "post-author"

/** The 36 dp avatar circle of a post header or a work Detail's author row (tests measure it). */
internal const val POST_AVATAR_TAG = "post-avatar"

/**
 * The author header of a work post by [authorId]: one button with the avatar (the profile-media
 * rendition, else the name's first character) and the name above the studio plaque, named
 * `查看 {name} 的主页`, or `查看作者` while the name is unknown. It opens the author's profile
 * ([onOpenProfile]). The author is read when the header is first composed, once per author for
 * every post; while that read is pending the header keeps its height with an empty avatar.
 */
@Composable
internal fun PostAuthorHeader(authorId: String, onOpenProfile: () -> Unit, modifier: Modifier = Modifier) {
    val handle = LocalPostReads.current
    val author = if (handle == null) {
        PostAuthor.Pending
    } else {
        val reads = handle.value
        LaunchedEffect(reads, authorId) { reads.readAuthor(authorId) }
        val flow = remember(reads, authorId) { reads.author(authorId) }
        flow.collectAsStateWithLifecycle(reads.authorNow(authorId)).value
    }
    PostAuthorHeaderContent(author, onOpenProfile, modifier)
}

/** The stateless header for [author]. */
@Composable
internal fun PostAuthorHeaderContent(author: PostAuthor, onOpenProfile: () -> Unit, modifier: Modifier = Modifier) {
    val known = author as? PostAuthor.Known
    val name = known?.name.orEmpty()
    val label = if (name.isEmpty()) stringResource(R.string.post_author_open_unknown) else stringResource(R.string.post_author_open, name)
    val spacing = ArtVennDesign.spacing
    Row(
        modifier = modifier
            .testTag(POST_AUTHOR_TAG)
            .fillMaxWidth()
            .heightIn(min = HeaderMinHeight)
            .padding(horizontal = spacing.getValue(4), vertical = spacing.getValue(2)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = AuthorMinTarget)
                // The button's name replaces its content's, as the Web's aria-label does.
                .clearAndSetSemantics {
                    contentDescription = label
                    role = Role.Button
                    onClick { onOpenProfile(); true }
                }
                .clickable(role = Role.Button, onClick = onOpenProfile),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        ) {
            PostAvatar(known?.avatar, name)
            if (name.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(NameGap)) {
                    Text(
                        text = name,
                        color = ArtVennDesign.colors.getValue("text-primary"),
                        style = ArtVennDesign.type("body").copy(lineHeight = TextUnit.Unspecified),
                    )
                    StudioPlaque(known?.studioName)
                }
            }
        }
    }
}

/**
 * The 36 dp avatar of a post header or a work Detail's author row: the avatar thumbnail through the
 * image pipeline (a failed load leaves the circle empty, as the Web's `alt=""` image), else the
 * first code point of [name], else empty.
 */
@Composable
internal fun PostAvatar(avatar: ImageMedia?, name: String, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    Box(
        // The tag sits outside [modifier], which may clear the avatar's semantics (the author row).
        Modifier
            .testTag(POST_AVATAR_TAG)
            .then(modifier)
            .size(AvatarSize)
            .clip(CircleShape)
            .background(colors.getValue("background-muted")),
        contentAlignment = Alignment.Center,
    ) {
        val pipeline = LocalImagePipeline.current?.value
        val demandPx = with(LocalDensity.current) { AvatarSize.toPx().toDouble() }
        val source = if (avatar == null || pipeline == null) null else remember(pipeline, avatar, demandPx) { pipeline.inlineSource(avatar, demandPx) }
        if (avatar != null) {
            if (pipeline != null && source != null) {
                var failed by remember(source.cacheIdentity) { mutableStateOf(false) }
                if (!failed) {
                    val request = remember(pipeline, source) { pipeline.request(source) }
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        imageLoader = pipeline.imageLoader,
                        contentScale = ContentScale.Crop,
                        onState = { if (it is AsyncImagePainter.State.Error) failed = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        } else if (name.isNotEmpty()) {
            val first = name.substring(0, name.offsetByCodePoints(0, 1))
            Text(
                text = first,
                color = colors.getValue("text-secondary"),
                style = ArtVennDesign.type("metadata"),
            )
        }
    }
}
