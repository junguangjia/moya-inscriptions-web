package com.artvenn.app.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.authors.StudioPlaque
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.catalog.inscriptionsFailureMessage
import com.artvenn.app.discover.ListNearEndEffect
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennEmptyLine
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennLoadingLine
import com.artvenn.model.AuthorPerson
import com.artvenn.reading.ProfileAvatars
import com.artvenn.reading.ProfileListState

// The people list (N04): apps/web/features/authors/people-list.tsx in the full-page dialog of
// author-dialog.tsx, with author-styles.css (.phase4-people-list rows: a 48 dp avatar, the name and
// its studio plaque, then `@handle` in small text). The header carries 返回 and the title; the
// page stays inside the profile layer, as the Web's dialog stays over its profile. No follow or
// management control (A2b).
private val HeaderHeight = 52.dp
private val BackTarget = 48.dp
private val BackVisual = 44.dp
private val BackIcon = 24.dp
private val RowAvatar = 48.dp
private val RowMinHeight = 64.dp
private const val NEAR_END_DP = 200

/** The test tag of the people list page. */
internal const val PEOPLE_LIST_TAG = "people-list"

/**
 * The 关注 or 粉丝 list of a profile: `已显示 {loaded} / {total} 位`, the rows (each opening that
 * author's profile through [onOpenProfile]), 暂无关注 / 暂无粉丝 when the list is empty, 读取中…
 * while reading, the error line with 重试 (内容不可用或此列表未公开 for a private list, which shows
 * no rows), and 加载更多 while more exist; the next 20 load when the end comes near.
 */
@Composable
internal fun PeopleListScreen(
    kind: ProfilePeople,
    state: ProfileListState<AuthorPerson>,
    onBack: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpenProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    val colors = ArtVennDesign.colors
    val title = stringResource(if (kind == ProfilePeople.FOLLOWING) R.string.people_title_following else R.string.people_title_followers)
    val sectionLabel = stringResource(if (kind == ProfilePeople.FOLLOWING) R.string.people_label_following else R.string.people_label_followers)
    val items = state.items
    ListNearEndEffect(listState, itemCount = items.size + 2, armed = state.canLoadMore, onNearEnd = onLoadMore, thresholdDp = NEAR_END_DP)
    Column(
        modifier
            .testTag(PEOPLE_LIST_TAG)
            .fillMaxSize()
            .drawBehind { drawRect(colors.getValue("background-page")) },
    ) {
        PeopleHeader(title, onBack)
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = ArtVennDesign.spacing.getValue(5),
                end = ArtVennDesign.spacing.getValue(5),
                top = ArtVennDesign.spacing.getValue(3),
                bottom = ArtVennDesign.spacing.getValue(7),
            ),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .semantics { contentDescription = sectionLabel },
        ) {
            item(key = "summary", contentType = "summary") {
                if (state.page > 0) {
                    Text(
                        text = stringResource(R.string.people_shown, items.size, state.total.toInt()),
                        color = colors.getValue("text-secondary"),
                        style = ArtVennDesign.type("body-small"),
                        modifier = Modifier.padding(vertical = ArtVennDesign.spacing.getValue(2)),
                    )
                }
                if (!state.loading && state.page > 0 && state.failure == null && state.total == 0L) {
                    ArtVennEmptyLine(
                        stringResource(if (kind == ProfilePeople.FOLLOWING) R.string.people_empty_following else R.string.people_empty_followers),
                    )
                }
            }
            items(items, key = { "person:${it.id}" }, contentType = { "person" }) { person ->
                PersonRow(person, onOpen = { onOpenProfile(person.id) }, modifier = Modifier.fillMaxWidth())
            }
            item(key = "footer", contentType = "footer") { PeopleFooter(state, onLoadMore, onRetry) }
        }
    }
}

/** The list's header: 返回 (disabled unless [backEnabled]) and the title. */
@Composable
internal fun PeopleHeader(title: String, onBack: () -> Unit, backEnabled: Boolean = true) {
    val colors = ArtVennDesign.colors
    val label = stringResource(R.string.people_back)
    val rule = colors.getValue("border-subtle")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HeaderHeight)
            .drawBehind {
                val line = 1.dp.toPx()
                drawLine(rule, Offset(0f, size.height - line / 2f), Offset(size.width, size.height - line / 2f), line)
            }
            .padding(horizontal = ArtVennDesign.spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        Box(
            Modifier
                .size(BackTarget)
                .clip(CircleShape)
                .clickable(enabled = backEnabled, role = Role.Button, onClick = onBack)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(BackVisual), contentAlignment = Alignment.Center) {
                Icon(ArtVennIcons.Back, contentDescription = null, tint = colors.getValue("text-primary"), modifier = Modifier.size(BackIcon))
            }
        }
        Text(
            text = title,
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("card-title"),
            modifier = Modifier.semantics { heading() },
        )
    }
}

/**
 * A row: the 48 dp avatar (the smallest rendition covering it, else the first character), the name
 * with its plaque, `@handle`; it opens the person unless [enabled] is false.
 */
@Composable
internal fun PersonRow(person: AuthorPerson, onOpen: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = ArtVennDesign.colors
    val avatar = remember(person.avatar) { person.avatar?.let { ImageMedia(it.id, ProfileAvatars.thumb(it), null) } }
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = RowMinHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
            .padding(vertical = ArtVennDesign.spacing.getValue(3)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
    ) {
        AvatarCircle(
            media = avatar,
            letter = firstLetter(person.displayName),
            size = RowAvatar,
            background = colors.getValue("background-muted"),
            letterStyle = ArtVennDesign.type("body", editorial = true).copy(color = colors.getValue("text-secondary")),
        )
        Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(1))) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
                Text(person.displayName, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body").copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
                StudioPlaque(person.studioName)
            }
            Text("@${person.handle}", color = colors.getValue("text-secondary"), style = ArtVennDesign.type("caption"))
        }
    }
}

@Composable
private fun PeopleFooter(state: ProfileListState<AuthorPerson>, onLoadMore: () -> Unit, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val failure = state.failure
        if (state.hasMore && failure == null && !state.loading) {
            FooterButton(stringResource(R.string.inscriptions_load_more), enabled = true, onClick = onLoadMore)
        }
        if (state.loading || (state.page == 0L && failure == null)) ArtVennLoadingLine(stringResource(R.string.people_loading))
        if (failure != null) {
            ArtVennErrorLine(
                message = stringResource(inscriptionsFailureMessage(failure.kind)),
                retryLabel = stringResource(R.string.retry),
                onRetry = onRetry,
            )
        }
    }
}
