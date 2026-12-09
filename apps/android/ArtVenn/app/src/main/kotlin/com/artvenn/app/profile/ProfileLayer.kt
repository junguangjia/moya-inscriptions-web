package com.artvenn.app.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.data.LocalProfileSources
import com.artvenn.app.messages.LocalMessageSources
import com.artvenn.app.messages.LocalSupportSources
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.app.data.LocalSessionIdentity
import com.artvenn.app.data.LocalSocialState
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListState

/**
 * The author profile layer of [layer] (N02 to N04, N15). Its ViewModel lives in the layer's own
 * store, so it survives rotation and a Detail above it, and is cleared when the layer closes; the
 * tab, the cover's position and each tab's scroll are saved with the layer's identity, the open
 * people list with the shell state. 返回 closes the layer; a card opens its Catalog or work Detail
 * over it; 关注 and 粉丝 open the people list, whose rows open another author's profile over this
 * one. [top] is true while no layer is above it.
 */
@Composable
internal fun ProfileLayer(layer: ShellLayer.Profile, top: Boolean, onAction: (ShellAction) -> Unit) {
    val close = remember(layer.identity) { { onAction(ShellAction.CloseLayer(layer.identity)) } }
    val openContent = remember(onAction) {
        { target: ContentTarget ->
            when (target.type) {
                ContentTargetType.CATALOG -> onAction(ShellAction.OpenDetail(target.id))
                ContentTargetType.WORK -> onAction(ShellAction.OpenWorkDetail(target.id))
                ContentTargetType.UNKNOWN -> Unit
            }
        }
    }
    val openPeople = remember(layer.authorId, onAction) {
        { people: ProfilePeople -> onAction(ShellAction.OpenProfilePeople(layer.authorId, people)) }
    }
    val sources = LocalProfileSources.current
    if (sources == null) {
        ProfileScreen(ProfileHeader.Loading, FeedLayout.DEFAULT, emptyMap(), top, NoProfileIntents, close, openContent, openPeople)
        return
    }
    val social = LocalSocialState.current?.value
    val factory = remember(sources, layer.authorId, social) {
        viewModelFactory { initializer { ProfileViewModel(layer.authorId, sources.value, revisions = social?.revision) } }
    }
    val model: ProfileViewModel = viewModel(factory = factory)
    val header by model.header.collectAsStateWithLifecycle()
    val layout by model.layout.collectAsStateWithLifecycle()
    val works by model.list(ProfileTab.WORKS).state.collectAsStateWithLifecycle()
    val favorites by model.list(ProfileTab.FAVORITES).state.collectAsStateWithLifecycle()
    val likes by model.list(ProfileTab.LIKES).state.collectAsStateWithLifecycle()
    val lists: Map<ProfileTab, ProfileListState<ContentCard>> =
        mapOf(ProfileTab.WORKS to works, ProfileTab.FAVORITES to favorites, ProfileTab.LIKES to likes)
    val people = layer.people
    // A guest sees 登录后关注 (A2b B01); a signed-in reader sees 关注 / 取消关注 and ⋯ 屏蔽 on another
    // author's profile (B24, B26) and manages the own lists (B25).
    val identities = LocalSessionIdentity.current
    val viewerId = identities?.collectAsStateWithLifecycle()?.value?.accountId
    val guest = viewerId == null && identities != null
    val signIn = remember(onAction) { { onAction(ShellAction.OpenSignIn()) } }
    val session = social?.session?.collectAsStateWithLifecycle()?.value
    val revision = social?.revision?.collectAsStateWithLifecycle()?.value ?: 0L
    val profile = (header as? ProfileHeader.Loaded)?.profile
    val relation = if (social != null && session?.signedIn == true && profile != null && !profile.isOwner) {
        val headers by social.headers.state.collectAsStateWithLifecycle()
        val following = profile.following
        val messages = LocalMessageSources.current
        val support = LocalSupportSources.current
        ProfileRelation(
            following = following,
            onMessage = if (messages == null || viewerId != session.accountId || session.checking) null else {
                { onAction(ShellAction.OpenMessageWith(layer.authorId, profile.displayName)) }
            },
            // Ruling 17: the post header's guard; the label changes only when the re-read answers.
            enabled = !headers.isFollowing(layer.authorId) && !session.checking,
            onFollow = { social.followAsync(layer.authorId, enabled = !following) },
            onBlock = { social.blockAsync(layer.authorId, onBlocked = close) },
            onReport = support?.let {
                { onAction(ShellAction.OpenReport(CommunityReportTarget(CommunityReportTargetType.USER, layer.authorId))) }
            },
        )
    } else {
        null
    }
    // `canManage`: the reader's own profile; `allowed` waits for the confirmed account.
    val manages = social != null && session?.accountId == layer.authorId && profile?.isOwner == true
    // `ownProfile` (author-profile.tsx): every own profile carries 更换头像 and 编辑主页背景 (A2b B31,
    // B32), whose editors open over this layer. Only the own profile reaches the media sources.
    val own = viewerId != null && viewerId == layer.authorId && profile?.isOwner == true
    val media = if (own) {
        rememberOwnMediaEntries(
            onOpenAvatarEditor = { photo -> onAction(ShellAction.OpenAvatarEditor(photo)) },
            onEditBackground = { onAction(ShellAction.OpenBackgroundEditor) },
        )
    } else {
        null
    }
    Box(Modifier.fillMaxSize()) {
        // The profile stays composed under its people list (keeping its tab and scroll), hidden
        // from sight and accessibility, as the Web hides its pager while the list is open.
        ProfileScreen(
            header = header,
            layout = layout,
            lists = lists,
            active = top && people == null,
            intents = model,
            onBack = close,
            onOpenContent = openContent,
            onOpenPeople = openPeople,
            modifier = if (people == null) Modifier else Modifier.clearAndSetSemantics { }.graphicsLayer { alpha = 0f },
            onSignInToFollow = signIn.takeIf { guest },
            relation = relation,
            revision = revision,
            media = media,
        )
        if (people != null && manages) {
            val list = remember(model, people, social) {
                model.ownPeople(
                    kind = people,
                    command = social.peopleCommand,
                    allowed = { social.confirmedAccountId == layer.authorId },
                    accountEpoch = { social.accountEpoch },
                    onBlocked = social::blockedFollower,
                    onChanged = social::peopleChanged,
                )
            }
            val state by list.state.collectAsStateWithLifecycle()
            // Back waits while a run is processing (`dismissible={!mutating}`).
            BackHandler(enabled = state.processing) {}
            OwnPeopleListScreen(
                kind = people,
                list = list,
                allowed = session.accountId == layer.authorId && !session.checking && !session.unavailable,
                onBack = { onAction(ShellAction.CloseProfilePeople(layer.authorId)) },
                onOpenProfile = { authorId -> onAction(ShellAction.OpenProfile(authorId)) },
                modifier = Modifier.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent()
                    }
                },
            )
        } else if (people != null) {
            val list = remember(model, people) { model.people(people) }
            val state by list.state.collectAsStateWithLifecycle()
            PeopleListScreen(
                kind = people,
                state = state,
                onBack = { onAction(ShellAction.CloseProfilePeople(layer.authorId)) },
                onLoadMore = { list.loadMore() },
                onRetry = { list.retry() },
                onOpenProfile = { authorId -> onAction(ShellAction.OpenProfile(authorId)) },
                // Modal over the profile: it keeps every touch from the profile beneath (without
                // consuming, which would cancel the list's own taps and drags).
                modifier = Modifier.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent()
                    }
                },
            )
        }
        // A closed list starts afresh next time, as the Web mounts a new one.
        LaunchedEffect(model, people == null) { if (people == null) model.closePeople() }
    }
}

/** No data (tests without sources): nothing loads. */
private object NoProfileIntents : ProfileIntents {
    override fun activate(tab: ProfileTab) = Unit

    override fun loadMore(tab: ProfileTab) = Unit

    override fun retry(tab: ProfileTab) = Unit

    override fun retryProfile() = Unit
}
