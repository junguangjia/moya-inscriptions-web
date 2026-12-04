package com.artvenn.app.shell

import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.reading.HomeFeed
import com.artvenn.reading.LinkDestination
import com.artvenn.reading.LinkLayer
import com.artvenn.reading.PlatformIdentity

/** Everything that changes the shell state. */
sealed interface ShellAction {
    /** A tap on a bottom bar entry (`navigatePrimary`). */
    data class SelectDestination(val destination: Destination) : ShellAction

    /** A Home tab tap or a settled page swipe. */
    data class SelectHomeFeed(val feed: HomeFeed) : ShellAction

    data class SelectDiscussionTab(val tab: DiscussionTab) : ShellAction

    data object OpenSearch : ShellAction

    data object OpenSettings : ShellAction

    /** A Settings page one level below the page shown (a factor flow below 账号与安全). */
    data class OpenSettingsChild(val child: SettingsChild) : ShellAction

    /**
     * Settings back on its root (A2b B28: the account-scoped reset leaves an account's private
     * pages when the account changes).
     */
    data object ShowSettingsRoot : ShellAction

    data class OpenDetail(val catalogId: String) : ShellAction

    /** A published work's Detail (`openContent` with a work target). */
    data class OpenWorkDetail(val workId: String) : ShellAction

    /** An author's profile (`openProfile`). */
    data class OpenProfile(val authorId: String) : ShellAction

    /** The 关注 or 粉丝 list of the profile on top (N04). */
    data class OpenProfilePeople(val authorId: String, val people: ProfilePeople) : ShellAction

    /** The people list's own 返回: closes the list of the profile on top. */
    data class CloseProfilePeople(val authorId: String) : ShellAction

    /** The Viewer on [mediaId] over the open Detail of the same record. */
    data class OpenDetailViewer(val catalogId: String, val mediaId: String) : ShellAction

    /** The Viewer on [mediaId] over the open Detail of the same work (N07). */
    data class OpenWorkDetailViewer(val workId: String, val mediaId: String) : ShellAction

    /** The Viewer on [mediaId] of a post in 发现, over the feed. */
    data class OpenFeedViewer(val target: ContentTarget, val mediaId: String) : ShellAction

    /** Paging inside the open Viewer: one layer, the media changes in place. */
    data class ChangeViewerMedia(val mediaId: String) : ShellAction

    /** A layer's own close control: the top layer only. */
    data class CloseLayer(val identity: String) : ShellAction

    /**
     * The sign-in layer (B01) over the screen that offers it: a bare destination, Settings, a
     * Detail or a profile. Add mode ([addAccount], B12) opens only over Settings (切换账号).
     */
    data class OpenSignIn(val addAccount: Boolean = false) : ShellAction

    /**
     * The sign-in layer over the closed-beta notice (B17 `sign_in_required`): the product is not
     * shown, so it opens over whatever the shell holds; success returns to it.
     */
    data object OpenSignInFromNotice : ShellAction

    /**
     * A session reset (ruling 4): every layer closes and 首页 › 发现 shows; [addAccount] lands on
     * 设置 › 切换账号 instead (添加账号 and 重新登录).
     */
    data class ResetSession(val addAccount: Boolean) : ShellAction

    /**
     * The avatar editor on a picked [photo] (A2b B31): over the bare 用户 page, over a profile layer
     * with no people list open (the entry shows only on the reader's own profile, as every own
     * AuthorProfile carries it on the Web), or over the sign-in layer's registration avatar step (B06).
     */
    data class OpenAvatarEditor(val photo: String) : ShellAction

    /**
     * The background editor (A2b B32) over the bare 用户 page or over a profile layer with no
     * people list open (the pencil shows only on the reader's own profile).
     */
    data object OpenBackgroundEditor : ShellAction

    /** System or predictive back. */
    data object Back : ShellAction

    /** A routed link (M29). */
    data class ApplyLink(val link: LinkDestination) : ShellAction
}

/**
 * The pure shell reducer. Guards and Back order follow
 * apps/web/features/product-shell/product-shell.tsx and docs history-router section 5,
 * reduced to the A1 layers and the A2a profile and work Detail layers. A refused action returns
 * the same state instance.
 *
 * - Destination and tab switches are refused under any layer (tabs add no Back entries).
 * - Search and Settings open only from a bare destination.
 * - A Catalog or work Detail opens from a bare destination, from Search (Back returns to Search)
 *   or over a profile (Back returns to the profile); the same record already open is a no-op.
 *   A link opens it too. A work's id must be `^work-[0-9a-f]{32}$`.
 * - A profile opens from a bare destination, over a work or Catalog Detail or over another
 *   profile, never over Search, Settings or a Viewer (`openProfile`); the author's id must be
 *   `^user-[0-9a-f]{32}$`.
 * - A profile or Detail already open lower in the stack is returned to (the layers above it
 *   close) rather than opened twice, so every open layer keeps one identity.
 * - The Viewer opens only over the Catalog or work Detail of its record, or over a 发现 post from
 *   bare 首页.
 * - A people list opens only on the profile on top whose counts offered it; opening another
 *   profile or a Detail from there closes the list first (the Web's dialog consumes its entry
 *   before navigating), so Back from that layer returns to the bare profile.
 * - The sign-in layer opens over a bare destination, Settings, a Detail or a profile (add mode only
 *   over Settings), never over Search, a Viewer or itself; Back and success pop it.
 * - A session reset closes every layer and shows 首页 › 发现 (or 设置 › 切换账号 after 添加账号).
 * - The avatar editor opens over the bare 用户 destination, a profile layer with no people list
 *   open (the reader's own: only it shows the entry) or the sign-in layer (its registration avatar
 *   step); the background editor over the bare 用户 destination or such a profile layer.
 * - A Settings page opens only from its parent page (the root, or 账号与安全 for a factor flow).
 * - Back steps a Settings page to its parent or closes a profile's people list, then the top layer, then returns
 *   to 首页 from another destination; on bare 首页 it is not handled and the app leaves.
 */
object ShellReducer {
    fun reduce(state: ShellState, action: ShellAction): ShellState = when (action) {
        is ShellAction.SelectDestination -> selectDestination(state, action.destination)
        is ShellAction.SelectHomeFeed -> selectHomeFeed(state, action.feed)
        is ShellAction.SelectDiscussionTab ->
            if (state.layers.isNotEmpty() || state.discussionTab == action.tab) state
            else state.copy(discussionTab = action.tab)
        ShellAction.OpenSearch -> if (state.layers.isEmpty()) state.push(ShellLayer.Search) else state
        ShellAction.OpenSettings -> if (state.layers.isEmpty()) state.push(ShellLayer.Settings()) else state
        is ShellAction.OpenSettingsChild -> openSettingsChild(state, action.child)
        ShellAction.ShowSettingsRoot -> {
            val top = state.topLayer as? ShellLayer.Settings
            if (top?.child == null) state else state.copy(layers = state.layers.dropLast(1) + top.copy(child = null))
        }
        is ShellAction.OpenDetail -> openDetail(state, action.catalogId)
        is ShellAction.OpenWorkDetail -> openWorkDetail(state, action.workId)
        is ShellAction.OpenProfile -> openProfile(state, action.authorId)
        is ShellAction.OpenProfilePeople -> openProfilePeople(state, action.authorId, action.people)
        is ShellAction.CloseProfilePeople -> {
            val top = state.topLayer as? ShellLayer.Profile
            if (top == null || top.authorId != action.authorId || top.people == null) state else state.withoutPeople()
        }
        is ShellAction.OpenDetailViewer -> openDetailViewer(state, action.catalogId, action.mediaId)
        is ShellAction.OpenWorkDetailViewer -> openWorkDetailViewer(state, action.workId, action.mediaId)
        is ShellAction.OpenFeedViewer -> openFeedViewer(state, action.target, action.mediaId)
        is ShellAction.ChangeViewerMedia -> changeViewerMedia(state, action.mediaId)
        is ShellAction.CloseLayer ->
            if (state.topLayer?.identity == action.identity) state.pop() else state
        is ShellAction.OpenSignIn -> openSignIn(state, action.addAccount)
        ShellAction.OpenSignInFromNotice ->
            if (state.topLayer is ShellLayer.SignIn) state else state.push(ShellLayer.SignIn())
        is ShellAction.ResetSession -> state.copy(
            destination = Destination.HOME,
            homeFeed = HomeFeed.DISCOVER,
            layers = if (action.addAccount) listOf(ShellLayer.Settings(SettingsChild.ACCOUNTS)) else emptyList(),
            openedHomeFeeds = state.openedHomeFeeds + HomeFeed.DISCOVER,
        )
        is ShellAction.OpenAvatarEditor -> when (val top = state.topLayer) {
            null -> if (state.destination == Destination.USER) state.push(ShellLayer.AvatarEditor(action.photo)) else state
            is ShellLayer.Profile -> if (top.people == null) state.push(ShellLayer.AvatarEditor(action.photo)) else state
            is ShellLayer.SignIn -> state.push(ShellLayer.AvatarEditor(action.photo))
            else -> state
        }
        ShellAction.OpenBackgroundEditor -> when (val top = state.topLayer) {
            null -> if (state.destination == Destination.USER) state.push(ShellLayer.BackgroundEditor) else state
            is ShellLayer.Profile -> if (top.people == null) state.push(ShellLayer.BackgroundEditor) else state
            else -> state
        }
        ShellAction.Back -> back(state)
        is ShellAction.ApplyLink -> applyLink(state, action.link)
    }

    private fun selectDestination(state: ShellState, destination: Destination): ShellState =
        if (state.layers.isNotEmpty() || state.destination == destination) {
            state
        } else {
            state.copy(destination = destination)
        }

    private fun selectHomeFeed(state: ShellState, feed: HomeFeed): ShellState =
        if (state.layers.isNotEmpty() || state.homeFeed == feed) {
            state
        } else {
            state.copy(homeFeed = feed, openedHomeFeeds = state.openedHomeFeeds + feed)
        }

    private fun openSettingsChild(state: ShellState, child: SettingsChild): ShellState {
        val top = state.topLayer as? ShellLayer.Settings ?: return state
        if (top.child != child.parent) return state
        return state.copy(layers = state.layers.dropLast(1) + top.copy(child = child))
    }

    private fun openDetail(state: ShellState, catalogId: String): ShellState {
        if (!PlatformIdentity.isValid(catalogId)) return state
        return openContentLayer(state, ShellLayer.Detail(catalogId))
    }

    private fun openWorkDetail(state: ShellState, workId: String): ShellState {
        if (!CommunityIdentifiers.isWorkId(workId)) return state
        return openContentLayer(state, ShellLayer.WorkDetail(workId))
    }

    /** A Detail over a bare destination, Search or a profile (closing its people list). */
    private fun openContentLayer(state: ShellState, layer: ShellLayer): ShellState = when (state.topLayer) {
        null, ShellLayer.Search -> state.pushOrReturn(layer)
        is ShellLayer.Profile -> state.withoutPeople().pushOrReturn(layer)
        else -> state
    }

    private fun openProfile(state: ShellState, authorId: String): ShellState {
        if (!CommunityIdentifiers.isAuthorId(authorId)) return state
        return when (state.topLayer) {
            null, is ShellLayer.Detail, is ShellLayer.WorkDetail -> state.pushOrReturn(ShellLayer.Profile(authorId))
            is ShellLayer.Profile -> state.withoutPeople().pushOrReturn(ShellLayer.Profile(authorId))
            else -> state
        }
    }

    private fun openSignIn(state: ShellState, addAccount: Boolean): ShellState {
        val allowed = when (state.topLayer) {
            is ShellLayer.Settings -> true
            null, is ShellLayer.Detail, is ShellLayer.WorkDetail, is ShellLayer.Profile -> !addAccount
            else -> false
        }
        return if (allowed) state.push(ShellLayer.SignIn(addAccount)) else state
    }

    private fun openProfilePeople(state: ShellState, authorId: String, people: ProfilePeople): ShellState {
        val top = state.topLayer as? ShellLayer.Profile ?: return state
        if (top.authorId != authorId || top.people != null) return state
        return state.copy(layers = state.layers.dropLast(1) + top.copy(people = people))
    }

    /** The profile on top without its people list (the same state when none is open). */
    private fun ShellState.withoutPeople(): ShellState {
        val top = topLayer as? ShellLayer.Profile
        return if (top?.people == null) this else copy(layers = layers.dropLast(1) + top.copy(people = null))
    }

    private fun openDetailViewer(state: ShellState, catalogId: String, mediaId: String): ShellState {
        val top = state.topLayer as? ShellLayer.Detail ?: return state
        if (top.catalogId != catalogId || !PlatformIdentity.isValid(mediaId)) return state
        return state.push(ShellLayer.Viewer(ViewerOwner.Detail(catalogId), mediaId))
    }

    private fun openWorkDetailViewer(state: ShellState, workId: String, mediaId: String): ShellState {
        val top = state.topLayer as? ShellLayer.WorkDetail ?: return state
        if (top.workId != workId || !PlatformIdentity.isValid(mediaId)) return state
        return state.push(ShellLayer.Viewer(ViewerOwner.WorkDetail(workId), mediaId))
    }

    private fun openFeedViewer(state: ShellState, target: ContentTarget, mediaId: String): ShellState {
        val valid = target.type != ContentTargetType.UNKNOWN &&
            PlatformIdentity.isValid(target.id) &&
            PlatformIdentity.isValid(mediaId)
        if (!valid || state.layers.isNotEmpty() || state.destination != Destination.HOME) return state
        return state.push(ShellLayer.Viewer(ViewerOwner.FeedPost(target), mediaId))
    }

    private fun changeViewerMedia(state: ShellState, mediaId: String): ShellState {
        val top = state.topLayer as? ShellLayer.Viewer ?: return state
        if (!PlatformIdentity.isValid(mediaId) || top.mediaId == mediaId) return state
        return state.copy(layers = state.layers.dropLast(1) + top.copy(mediaId = mediaId))
    }

    private fun back(state: ShellState): ShellState {
        val top = state.topLayer
        return when {
            top is ShellLayer.Settings && top.child != null ->
                state.copy(layers = state.layers.dropLast(1) + top.copy(child = top.child.parent))
            top is ShellLayer.Profile && top.people != null -> state.withoutPeople()
            top != null -> state.pop()
            state.destination != Destination.HOME -> state.copy(destination = Destination.HOME)
            else -> state
        }
    }

    /**
     * A link lands on 首页 with its feed selected and its layer above (the Web's cold-start
     * order: Detail, then the Viewer over it). Layers already open are replaced, as a link
     * is a new page on the Web. The 讨论 tab and the opened feeds are kept.
     */
    private fun applyLink(state: ShellState, link: LinkDestination): ShellState {
        val layers = when (val layer = link.layer) {
            LinkLayer.None -> emptyList()
            LinkLayer.Settings -> listOf(ShellLayer.Settings())
            is LinkLayer.Detail -> listOf(ShellLayer.Detail(layer.catalogId))
            is LinkLayer.Viewer -> listOf(
                ShellLayer.Detail(layer.catalogId),
                ShellLayer.Viewer(ViewerOwner.Detail(layer.catalogId), layer.mediaId),
            )
            is LinkLayer.Profile -> listOf(ShellLayer.Profile(layer.authorId))
            is LinkLayer.WorkDetail -> listOf(ShellLayer.WorkDetail(layer.workId))
        }
        return state.copy(
            destination = Destination.HOME,
            homeFeed = link.feed,
            layers = layers,
            openedHomeFeeds = state.openedHomeFeeds + link.feed,
        )
    }

    private fun ShellState.push(layer: ShellLayer): ShellState = copy(layers = layers + layer)

    /**
     * [layer] on top: pushed, or, when the same layer is already open (on top: no change), the
     * stack returns to it. The Web pushes a second history entry instead; one layer per identity
     * keeps each layer's saved state and ViewModels its own.
     */
    private fun ShellState.pushOrReturn(layer: ShellLayer): ShellState {
        val index = layers.indexOfFirst { it.identity == layer.identity }
        return when {
            index < 0 -> push(layer)
            index == layers.lastIndex -> this
            else -> copy(layers = layers.take(index + 1))
        }
    }

    private fun ShellState.pop(): ShellState = copy(layers = layers.dropLast(1))
}
