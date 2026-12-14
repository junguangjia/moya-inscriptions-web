package com.artvenn.app.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.ViewModelStoreOwner
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.data.LocalProfileSources
import com.artvenn.app.data.LocalUserPageSources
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
import com.artvenn.reading.ProfilePageSizes

/**
 * An owner overlay uses the same shell model as 用户, keeping its own pager and scroll in
 * the layer. A people-only layer is the list directly above that destination. Visitor reads
 * and people commands live only in the layer's own store.
 */
@Composable
internal fun ProfileLayer(
    layer: ShellLayer.Profile,
    top: Boolean,
    onAction: (ShellAction) -> Unit,
    shellOwner: ViewModelStoreOwner? = null,
) {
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
    val user = LocalUserPageSources.current
    val identities = LocalSessionIdentity.current ?: user?.value?.identity
    val viewer = identities?.collectAsStateWithLifecycle()?.value
    val viewerId = viewer?.accountId
    val guest = viewerId == null && identities != null
    val session = social?.session?.collectAsStateWithLifecycle()?.value
    val signIn = remember(onAction) { { onAction(ShellAction.OpenSignIn()) } }
    val people = layer.people
    val self = user != null && viewerId == layer.authorId
    val behind = if (people == null) Modifier else Modifier.clearAndSetSemantics { }.graphicsLayer { alpha = 0f }
    if (self && !layer.peopleOnly) {
        UserPage(
            onOpenOwnWork = { onAction(ShellAction.OpenWorkDetail(it, preferOwner = true)) },
            active = top && people == null,
            contentPadding = profilePanelPadding(),
            onOpenContent = openContent,
            onOpenPeople = { _, kind -> openPeople(kind) },
            onOpenAvatarEditor = { photo -> onAction(ShellAction.OpenAvatarEditor(photo)) },
            onEditBackground = { onAction(ShellAction.OpenBackgroundEditor) },
            overlayBack = close,
            shellOwner = shellOwner,
            modifier = behind.testTag(PROFILE_LAYER_TAG),
        )
        if (people == null) return
    }
    val justPeople = self || layer.peopleOnly
    val factory = remember(sources, layer.authorId, social, justPeople, identities, user) {
        viewModelFactory {
            initializer {
                ProfileViewModel(
                    layer.authorId, sources.value, revisions = social?.revision,
                    visibility = user?.value?.visibility, identities = identities,
                    peopleOnly = justPeople, initiallyVisible = top,
                    refusedWorks = user?.value?.refusedWorks,
                )
            }
        }
    }
    val model: ProfileViewModel = viewModel(key = if (justPeople) "own-people" else "visitor", factory = factory)
    DisposableEffect(model, top) {
        model.present(top)
        onDispose { model.present(false) }
    }
    DisposableEffect(model, people) {
        onDispose { if (people != null) model.closePeople() }
    }
    val header by model.header.collectAsStateWithLifecycle()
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
    val manages = social != null && session?.accountId == layer.authorId && (self || profile?.isOwner == true)
    Box(Modifier.fillMaxSize()) {
        if (!justPeople) {
            val layout by model.layout.collectAsStateWithLifecycle()
            val revision by model.refresh.collectAsStateWithLifecycle()
            val lists: Map<ProfileTab, ProfileListState<ContentCard>> = ProfileTab.entries.associateWith {
                model.list(it).state.collectAsStateWithLifecycle().value
            }
            ProfileScreen(
                header = header,
                layout = layout,
                lists = lists,
                active = top && people == null,
                intents = model,
                onBack = close,
                onOpenContent = openContent,
                onOpenPeople = openPeople,
                modifier = behind,
                onSignInToFollow = signIn.takeIf { guest },
                relation = relation,
                revision = revision,
            )
        }
        if (people != null && justPeople && (!self || viewer.confirmedAccountId != layer.authorId ||
                (social != null && social.confirmedAccountId != layer.authorId))) {
            // A retained layer during a login check cannot expose old people or selection state.
            PeopleListScreen(
                kind = people,
                state = ProfileListState(ProfilePageSizes.PEOPLE, loading = true),
                onBack = { onAction(ShellAction.CloseProfilePeople(layer.authorId)) },
                onLoadMore = {}, onRetry = {}, onOpenProfile = {},
            )
        } else if (people != null && manages) {
            val list = remember(model, people, social, viewer) {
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
            val list = remember(model, people, viewer) { model.people(people) }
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
    }
}

/** No data (tests without sources): nothing loads. */
private object NoProfileIntents : ProfileIntents {
    override fun activate(tab: ProfileTab) = Unit

    override fun loadMore(tab: ProfileTab) = Unit

    override fun retry(tab: ProfileTab) = Unit

    override fun retryProfile() = Unit
}
