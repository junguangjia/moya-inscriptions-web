package com.artvenn.app.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.artvenn.app.R
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.app.authors.StudioPlaque
import com.artvenn.app.catalog.inscriptionsFailureMessage
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.data.DisplayProfile
import com.artvenn.reading.account.AccountProfile
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ListPrivacy
import com.artvenn.reading.ProfileCover
import com.artvenn.reading.ProfileMediaChoice

// The identity panel of apps/web/features/authors/author-profile.tsx with
// apps/web/features/user/user-presentation.module.css (1 px = 1 dp): .profileIdentity.coverIdentity
// padded 96 dp (--yoyi-space-10 × 2) above a photo's identity, else --yoyi-space-4, sides
// --yoyi-space-5, below --yoyi-space-9 with a photo, else --yoyi-space-5, rows --yoyi-space-3 apart;
// .coverHead: the 80 dp avatar and the names --yoyi-space-4 apart; .avatar: seal-red with a 3 dp ring
// in the page color (the photo's shade and a shadow over a photo), its letter in the editorial face
// at 2.25rem / 650; .identity h1 editorial clamp(1.5rem, 5vw, 2rem) / 1.2 (24 sp on a phone);
// .coverMeta gaps --yoyi-space-1 / --yoyi-space-3; .coverBio body-small / 1.6 in text-secondary;
// .coverBar gaps --yoyi-space-2 / --yoyi-space-4; .coverCounts --yoyi-space-5 apart; .coverCount
// label size, 44 dp (48 dp target), its number 650 in seal-red; .collectionEntry seal-red
// body-small, 44 dp tall, padded --yoyi-space-3.
private val AvatarSize = 80.dp
private val AvatarRing = 3.dp
private val AvatarShadow = 10.dp
private val AvatarLetterSize = 36.sp
private val NameSize = 24.sp
private val CountMinSize = 48.dp
private val EntryMinHeight = 48.dp
private val PillHeight = 34.dp
private val PillMinWidth = 68.dp
private val PillShadow = 6.dp
private const val PILL_SHADOW_ALPHA = 0.28f
private const val SECONDARY_SURFACE_ALPHA = 0.88f
private val MoreGlyph = 18.dp

/** The identity panel's top padding with and without a photo (the avatar row's offset in it). */
internal val PanelTopPhoto = 96.dp

/** The Web cover identity reserves the primary dock below its standard paper foot gap. */
@Composable
internal fun profileIdentityBottomPadding(photo: Boolean, coverBottomInset: Dp): Dp =
    if (photo) ArtVennDesign.spacing.getValue(9) + coverBottomInset else ArtVennDesign.spacing.getValue(5)

/** The test tag of the profile's identity panel. */
internal const val PROFILE_IDENTITY_TAG = "profile-identity"

/** The shade stops of `.coverIdentity` (a 176 px ease from the photo into its dark tone): offset in dp, share. */
private val ShadeStops = listOf(0 to 0f, 22 to 0.03f, 44 to 0.11f, 66 to 0.25f, 88 to 0.43f, 110 to 0.62f, 132 to 0.79f, 154 to 0.92f, 176 to 1f)

/**
 * The identity: avatar, name (作者主页 until read), studio plaque and `@handle`, bio, the IP line,
 * then the bar with 查看{tab} (the reading profile without a photo) and the 关注 / 粉丝 counts, when
 * supplied by the server. Only the owner can open a non-public list. A failed
 * read shows its error line with 重试. Over a photo the text wears the dark theme and the panel
 * carries the photo's shade, which hands over to the glass card as the cover collapses
 * ([progress]); in the collections stage ([contentStage]) its secondary text and counts take the
 * primary color. A [hidden] (condensed) identity leaves the accessibility tree.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfilePanel(
    header: ProfileHeader,
    photo: Boolean,
    reading: Boolean,
    tabLabel: String,
    contentStage: Boolean,
    hidden: Boolean,
    progress: () -> Float,
    onEnterCollection: () -> Unit,
    onOpenPeople: (ProfilePeople) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onSignInToFollow: (() -> Unit)? = null,
    relation: ProfileRelation? = null,
    avatarEntry: AvatarEntry? = null,
    coverBottomInset: Dp = 0.dp,
    preview: DisplayProfile? = null,
    stored: AccountProfile? = null,
    onOpenArticleDrafts: (() -> Unit)? = null,
) {
    val spacing = ArtVennDesign.spacing
    val pageColors = ArtVennDesign.colors
    val profile = (header as? ProfileHeader.Loaded)?.profile
    val local = preview?.takeIf { profile == null }
    val name = profile?.displayName ?: local?.name ?: stringResource(R.string.profile_name_pending)
    val shade = pageColors.getValue("paper-dark")
    val padding = PaddingValues(
        start = spacing.getValue(5), end = spacing.getValue(5),
        top = if (photo) PanelTopPhoto else spacing.getValue(4),
        bottom = profileIdentityBottomPadding(photo, coverBottomInset),
    )
    Column(
        modifier = modifier
            .testTag(PROFILE_IDENTITY_TAG)
            .fillMaxWidth()
            .then(if (hidden) Modifier.clearAndSetSemantics { } else Modifier)
            .then(if (photo) Modifier.drawBehind { drawShade(shade.copy(alpha = ProfileCover.identityShade(progress()))) } else Modifier)
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4))) {
            ProfileAvatar(profile, name, photo, shade, avatarEntry.takeIf { profile?.isOwner == true }, local?.avatar)
            OverPhoto(photo) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.getValue(1))) {
                    Text(
                        text = name,
                        color = ArtVennDesign.colors.getValue("text-primary"),
                        style = ArtVennDesign.type("page-title", editorial = true).copy(fontSize = NameSize, lineHeight = 1.2.em),
                        modifier = Modifier.semantics { heading() },
                    )
                    if (profile != null) Meta(profile, contentStage && photo)
                    else if (local != null) {
                        StudioPlaque(local.studio, prominent = true)
                        if (stored?.id == local.id) BioLine("@${stored.handle}", contentStage && photo)
                    }
                }
            }
        }
        if (profile != null) {
            OverPhoto(photo) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
                    val bio = remember(profile.bio) { collapseWhitespace(profile.bio) }
                    if (profile.bio.isNotEmpty()) BioLine(bio, contentStage && photo)
                    BioLine(stringResource(R.string.profile_ip, profile.ipLocation ?: stringResource(R.string.profile_ip_unavailable)), contentStage && photo)
                    val drafts = onOpenArticleDrafts.takeIf { profile.isOwner }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (drafts == null) Arrangement.spacedBy(spacing.getValue(4)) else Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (reading && !photo) CollectionEntry(stringResource(R.string.profile_collection_entry, tabLabel), onEnterCollection)
                        Counts(profile, contentStage && photo, onOpenPeople)
                        // Measure the entire label before wrapping. A weighted slot can leave
                        // room only for the icon on a narrow screen with long counts.
                        if (drafts != null) ArticleDraftsButton(drafts)
                        // A guest on another author's profile: 登录后关注 (A2b B01).
                        if (onSignInToFollow != null && !profile.isOwner) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                                CoverPill(stringResource(R.string.profile_sign_in_to_follow), onSignInToFollow)
                            }
                        }
                        // A signed-in reader on another author's profile (A2b B24, B26).
                        if (relation != null && !profile.isOwner) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                                RelationActions(profile.displayName, relation)
                            }
                        }
                    }
                }
            }
        }
        header.readFailure?.let { failure ->
            OverPhoto(photo) {
                ArtVennErrorLine(
                    message = stringResource(inscriptionsFailureMessage(failure)),
                    retryLabel = stringResource(R.string.retry),
                    onRetry = onRetry,
                )
            }
        }
    }
}

/**
 * The guest identity of the 用户 page (N11, author-profile.tsx with `id = null`): the 访 avatar on
 * seal-red (`访客的头像`), the name 访客, the Web explanation line and, in its bar, the 登录 pill
 * (A2b B01), laid out as an identity panel without a photo.
 */
@Composable
internal fun GuestPanel(onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val name = stringResource(R.string.user_guest_name)
    Column(
        modifier = modifier
            .testTag(PROFILE_IDENTITY_TAG)
            .fillMaxWidth()
            .padding(start = spacing.getValue(5), end = spacing.getValue(5), top = spacing.getValue(4), bottom = spacing.getValue(5)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4))) {
            ProfileAvatar(null, name, photo = false, shade = colors.getValue("paper-dark"))
            Text(
                text = name,
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("page-title", editorial = true).copy(fontSize = NameSize, lineHeight = 1.2.em),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        }
        BioLine(stringResource(R.string.user_guest_line), primaryText = false)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            CoverPill(stringResource(R.string.user_sign_in), onSignIn)
        }
    }
}

/**
 * The own identity of the 用户 page before its own read answers (A2b B10, cache-first): the stored
 * public profile (display name, studio name and `@handle`), laid out as the identity panel; after
 * a failed read the error line with 重试 follows, and the stored profile stays.
 */
@Composable
internal fun StoredIdentityPanel(
    stored: com.artvenn.reading.account.AccountProfile?,
    failure: com.artvenn.reading.ReadingFailure?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val name = stored?.displayName ?: stringResource(R.string.profile_name_pending)
    Column(
        modifier = modifier
            .testTag(PROFILE_IDENTITY_TAG)
            .fillMaxWidth()
            .padding(start = spacing.getValue(5), end = spacing.getValue(5), top = spacing.getValue(4), bottom = spacing.getValue(5)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4))) {
            ProfileAvatar(null, name, photo = false, shade = colors.getValue("paper-dark"))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.getValue(1))) {
                Text(
                    text = name,
                    color = colors.getValue("text-primary"),
                    style = ArtVennDesign.type("page-title", editorial = true).copy(fontSize = NameSize, lineHeight = 1.2.em),
                    modifier = Modifier.semantics { heading() },
                )
                if (stored != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
                        StudioPlaque(stored.studioName, prominent = true)
                        Text(
                            text = "@${stored.handle}",
                            color = colors.getValue("text-secondary"),
                            style = ArtVennDesign.type("body-small").copy(lineHeight = 1.5.em),
                        )
                    }
                }
            }
        }
        if (failure != null) {
            ArtVennErrorLine(
                message = stringResource(inscriptionsFailureMessage(failure)),
                retryLabel = stringResource(R.string.retry),
                onRetry = onRetry,
            )
        }
    }
}

/**
 * The cover bar's actions on another author's profile for a signed-in reader (B24, B26):
 * [following] its `following`; [enabled] false while a follow of this author runs or the identity
 * is checked (ruling 17's guard); [onFollow] sends the opposite; [onBlock] runs after 屏蔽's
 * confirmation.
 */
@Immutable
internal class ProfileRelation(
    val following: Boolean,
    val enabled: Boolean,
    val onFollow: () -> Unit,
    val onBlock: () -> Unit,
    val onMessage: (() -> Unit)? = null,
    val onReport: (() -> Unit)? = null,
)

/**
 * `.coverActions` (gap --yoyi-space-3): 关注 (the primary pill) or 取消关注 (the secondary pill)
 * with `aria-pressed`, then ⋯ 更多操作 whose menu 「对 {name} 的更多操作」 holds 屏蔽 only (ruling 20:
 * 举报用户 is A3); 屏蔽 asks 「屏蔽 {name}？双方的关注将移除。」 with 取消 and 确定 (ruling 18). No
 * 私信 (A3).
 */
@Composable
private fun RelationActions(name: String, relation: ProfileRelation) {
    var confirming by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
        if (relation.following) {
            CoverPill(stringResource(R.string.profile_unfollow), relation.onFollow, pressed = true, enabled = relation.enabled, secondary = true)
        } else {
            CoverPill(stringResource(R.string.profile_follow), relation.onFollow, pressed = false, enabled = relation.enabled)
        }
        relation.onMessage?.let { CoverPill(stringResource(R.string.messages_direct), it, secondary = true) }
        MoreMenu(name, onBlock = { confirming = true }, onReport = relation.onReport)
    }
    if (confirming) {
        SettingsConfirmDialog(
            text = stringResource(R.string.profile_block_confirm, name),
            onDismiss = { confirming = false },
            onConfirm = {
                confirming = false
                relation.onBlock()
            },
        )
    }
}

/**
 * `.moreButton`: a 34 dp round button (48 dp to the finger) in the secondary pill's colors with the
 * 18 dp dots, named 更多操作, opening its menu (`.moreMenu`: elevated, the error-colored items 44 dp
 * tall in body-small).
 */
@Composable
private fun MoreMenu(name: String, onBlock: () -> Unit, onReport: (() -> Unit)? = null) {
    val colors = ArtVennDesign.colors
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.profile_more_actions)
    val menuLabel = stringResource(R.string.profile_more_menu, name)
    Box {
        Box(
            Modifier
                .size(CountMinSize)
                .clickable(role = Role.Button, onClick = { open = !open })
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(PillHeight)
                    .background(colors.getValue("background-surface").copy(alpha = SECONDARY_SURFACE_ALPHA), CircleShape)
                    .border(1.dp, colors.getValue("border-default"), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(ArtVennIcons.ProfileMore, contentDescription = null, tint = colors.getValue("text-primary"), modifier = Modifier.size(MoreGlyph))
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.getValue("background-elevated"),
            modifier = Modifier.semantics { contentDescription = menuLabel },
        ) {
            if (onReport != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.support_report), style = ArtVennDesign.type("body-small")) },
                    onClick = {
                        open = false
                        onReport()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.profile_block), color = colors.getValue("error"), style = ArtVennDesign.type("body-small")) },
                onClick = {
                    open = false
                    onBlock()
                },
            )
        }
    }
}

/**
 * A primary pill of the identity bar (`.coverActions > .coverButton.coverPrimary` over the
 * publishing `primaryButton`): 34 dp to the eye (48 dp to the finger), at least 68 dp wide, padded
 * space-5, seal-red with the inverse text in body-small 600 with 0.02em tracking, and a soft
 * seal-red shadow.
 */
@Composable
private fun CoverPill(label: String, onClick: () -> Unit, pressed: Boolean? = null, enabled: Boolean = true, secondary: Boolean = false) {
    val colors = ArtVennDesign.colors
    val shape = CircleShape
    val sealRed = colors.getValue("seal-red")
    Box(
        Modifier
            .defaultMinSize(minWidth = CountMinSize, minHeight = CountMinSize)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(
                if (pressed == null) Modifier else Modifier.semantics { toggleableState = if (pressed) ToggleableState.On else ToggleableState.Off },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .then(if (secondary) Modifier else Modifier.defaultMinSize(minWidth = PillMinWidth))
                .height(PillHeight)
                .then(
                    if (secondary) {
                        // .coverButton:not(.coverPrimary): the surface at 88 % with a 1 px border-default.
                        Modifier
                            .background(colors.getValue("background-surface").copy(alpha = SECONDARY_SURFACE_ALPHA), shape)
                            .border(1.dp, colors.getValue("border-default"), shape)
                    } else {
                        Modifier
                            .shadow(PillShadow, shape, ambientColor = sealRed.copy(alpha = PILL_SHADOW_ALPHA), spotColor = sealRed.copy(alpha = PILL_SHADOW_ALPHA))
                            .background(sealRed, shape)
                    },
                )
                .padding(horizontal = ArtVennDesign.spacing.getValue(5)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = colors.getValue(if (secondary) "text-primary" else "text-inverse"),
                style = ArtVennDesign.type("body-small").copy(fontWeight = FontWeight(600), letterSpacing = 0.02.em),
                softWrap = false,
            )
        }
    }
}

/** Over a photo the identity's text wears the dark theme (`data-theme="dark"`); the avatar keeps the reader's. */
@Composable
private fun OverPhoto(photo: Boolean, content: @Composable () -> Unit) {
    if (photo) ArtVennTheme(appearance = ArtVennAppearance.DARK, content = content) else content()
}

@Composable
private fun ProfileAvatar(
    profile: AuthorProfile?, name: String, photo: Boolean, shade: Color, entry: AvatarEntry? = null,
    preview: com.artvenn.model.ProfileMedia? = null,
) {
    val colors = ArtVennDesign.colors
    val avatar = if (profile == null) preview else profile.avatar
    val media = remember(avatar) { avatar?.let { ImageMedia(it.id, ProfileMediaChoice.header(it), null) } }
    val label = stringResource(R.string.profile_avatar_label, name)
    val ring = if (photo) shade else colors.getValue("background-page")
    if (entry != null) {
        // The owner's 更换头像 entry (avatar-editor.tsx `AvatarEntry`): a button with the bottom band.
        val changeLabel = stringResource(R.string.avatar_change)
        Box(
            Modifier
                .size(AvatarSize)
                .clip(CircleShape)
                .testTag(PROFILE_AVATAR_ENTRY_TAG)
                .clickable(enabled = entry.enabled, role = Role.Button, onClick = entry.onClick)
                .clearAndSetSemantics {
                    contentDescription = changeLabel
                    role = Role.Button
                    if (!entry.enabled) disabled()
                },
        ) {
            ProfileAvatarCircle(media, name, photo, ring, Modifier)
            Text(
                text = changeLabel,
                color = colors.getValue("text-inverse"),
                style = ArtVennDesign.type("caption").copy(fontSize = EntryBandSize, lineHeight = 1.5.em),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(colors.getValue("ink-black").copy(alpha = ENTRY_BAND_ALPHA))
                    .padding(vertical = EntryBandPadding),
            )
        }
        return
    }
    ProfileAvatarCircle(
        media,
        name,
        photo,
        ring,
        Modifier.clearAndSetSemantics {
            contentDescription = label
            role = Role.Image
        },
    )
}

/** The owner's 更换头像 entry on the own identity; [enabled] is false while a save is pending and has not failed. */
@Immutable
internal data class AvatarEntry(val enabled: Boolean, val onClick: () -> Unit)

// .entryLabel: 11 px / 1.5 white on 65 % black, padded 3 px (avatar-editor.module.css).
private val EntryBandSize = 11.sp
private val EntryBandPadding = 3.dp
private const val ENTRY_BAND_ALPHA = 0.65f

internal const val PROFILE_AVATAR_ENTRY_TAG = "profile-avatar-entry"

@Composable
private fun ProfileAvatarCircle(media: ImageMedia?, name: String, photo: Boolean, ring: Color, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    AvatarCircle(
        media = media,
        letter = firstLetter(name),
        size = AvatarSize,
        background = colors.getValue("seal-red"),
        letterStyle = ArtVennDesign.type("page-title", editorial = true).copy(
            fontSize = AvatarLetterSize,
            fontWeight = FontWeight(650),
            color = colors.getValue("text-inverse"),
        ),
        modifier = modifier
            .then(if (photo) Modifier.shadow(AvatarShadow, CircleShape) else Modifier)
            .border(AvatarRing, ring, CircleShape),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Meta(profile: AuthorProfile, primaryText: Boolean) {
    val spacing = ArtVennDesign.spacing
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(1)),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        StudioPlaque(profile.studioName, prominent = true)
        Text(
            text = "@${profile.handle}",
            color = ArtVennDesign.colors.getValue(if (primaryText) "text-primary" else "text-secondary"),
            style = ArtVennDesign.type("body-small").copy(lineHeight = 1.5.em),
        )
    }
}

@Composable
private fun BioLine(text: String, primaryText: Boolean) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue(if (primaryText) "text-primary" else "text-secondary"),
        style = ArtVennDesign.type("body-small").copy(lineHeight = 1.6.em),
    )
}

/** This opens the existing article list. It neither starts a draft nor edits the profile. */
@Composable
internal fun ArticleDraftsButton(onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    Box(
        Modifier
            .testTag("article-drafts-entry")
            .heightIn(min = EntryMinHeight)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .heightIn(min = PillHeight)
                .background(colors.getValue("background-surface").copy(alpha = SECONDARY_SURFACE_ALPHA), CircleShape)
                .border(1.dp, colors.getValue("border-default"), CircleShape)
                .padding(horizontal = spacing.getValue(4), vertical = spacing.getValue(2)),
            horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ProfileMediaIcons.draftFolder(), contentDescription = null, tint = colors.getValue("text-primary"), modifier = Modifier.size(18.dp))
            Text(
                stringResource(R.string.article_editor_drafts),
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("body-small").copy(fontWeight = FontWeight.Medium),
                softWrap = false,
            )
        }
    }
}

@Composable
private fun CollectionEntry(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .defaultMinSize(minHeight = EntryMinHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ArtVennDesign.spacing.getValue(3)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = ArtVennDesign.colors.getValue("seal-red"), style = ArtVennDesign.type("body-small"))
    }
}

@Composable
private fun Counts(profile: AuthorProfile, primaryText: Boolean, onOpenPeople: (ProfilePeople) -> Unit) {
    val following = profile.totals.following
    val followers = profile.totals.followers
    if (following == null && followers == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(5))) {
        if (following != null) {
            CountButton(stringResource(R.string.profile_following), following, primaryText) {
                if (profile.isOwner || profile.privacy.following == ListPrivacy.PUBLIC) onOpenPeople(ProfilePeople.FOLLOWING)
            }
        }
        if (followers != null) {
            CountButton(stringResource(R.string.profile_followers), followers, primaryText) {
                if (profile.isOwner || profile.privacy.followers == ListPrivacy.PUBLIC) onOpenPeople(ProfilePeople.FOLLOWERS)
            }
        }
    }
}

/** `关注 {n}` / `粉丝 {n}`: the raw integer, never abbreviated. */
@Composable
private fun CountButton(label: String, count: Int, primaryText: Boolean, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val number = colors.getValue(if (primaryText) "text-primary" else "seal-red")
    val text: AnnotatedString = buildAnnotatedString {
        append(label)
        append(' ')
        withStyle(SpanStyle(color = number, fontWeight = FontWeight(650))) { append(count.toString()) }
    }
    Box(
        Modifier
            .defaultMinSize(minWidth = CountMinSize, minHeight = CountMinSize)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = colors.getValue(if (primaryText) "text-primary" else "text-secondary"),
            style = ArtVennDesign.type("label").copy(fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
            softWrap = false,
        )
    }
}

/** The bio as a browser lays it out: no preserved line breaks, runs of whitespace as one space. */
internal fun collapseWhitespace(value: String): String = value.trim().replace(Regex("[\\t\\n\\u000C\\r ]+"), " ")

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawShade(color: Color) {
    if (color.alpha <= 0f) return
    val px = density
    val stops = ShadeStops.map { (offset, share) -> (offset * px / size.height).coerceIn(0f, 1f) to color.copy(alpha = color.alpha * share) }
        .distinctBy { it.first }
    drawRect(Brush.verticalGradient(*stops.toTypedArray(), startY = 0f, endY = size.height))
}
