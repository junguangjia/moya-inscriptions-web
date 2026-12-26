package com.artvenn.app.shell

import com.artvenn.app.article.ArticleEditorEntry

import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.isPublishingTimelineEntryId
import com.artvenn.model.isPublishingDraftId
import com.artvenn.model.isThreadId
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.isPublicUserId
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

    data class OpenArticleAuthoring(val entry: ArticleEditorEntry) : ShellAction

    data class OpenPublishing(
        val timelineEntryId: String? = null, val editDraftId: String? = null, val threadId: String? = null,
    ) : ShellAction

    data class OpenPublishedWork(val workId: String) : ShellAction

    data object OpenThreadProposal : ShellAction

    data class OpenProposedThread(val id: String) : ShellAction

    data class OpenThread(val id: String) : ShellAction

    data object OpenSearch : ShellAction

    data object OpenMessages : ShellAction

    data class OpenNotificationTarget(val target: DiscussionTarget, val jump: DiscussionJump?) : ShellAction
    data class OpenOwnComment(val target: DiscussionTarget, val jump: DiscussionJump) : ShellAction

    data class OpenMessageWith(val authorId: String, val displayName: String) : ShellAction

    data class OpenSupport(val destination: SupportDestination) : ShellAction

    data class OpenReport(val target: CommunityReportTarget) : ShellAction

    /** Only the LIVE work menu in the single-column feed emits this action. */
    data class OpenLiveWorkReport(val workId: String) : ShellAction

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
    data class OpenWorkDetail(val workId: String, val preferOwner: Boolean = false) : ShellAction
    data class OpenContentComments(val target: ContentTarget) : ShellAction
    data class OpenTimelineEntry(val entryId: String) : ShellAction
    data class OpenEditorialDetail(val id: String, val collection: Boolean = false) : ShellAction

    /** An author's profile (`openProfile`). */
    data class OpenProfile(val authorId: String, val fromComment: Boolean = false) : ShellAction

    /** The 关注 or 粉丝 list of the profile on top (N04). */
    data class OpenProfilePeople(val authorId: String, val people: ProfilePeople) : ShellAction

    /** The people list's own 返回: closes the list of the profile on top. */
    data class CloseProfilePeople(val authorId: String) : ShellAction

    /** The Viewer on [mediaId] over the open Detail of the same record. */
    data class OpenDetailViewer(val catalogId: String, val mediaId: String) : ShellAction

    /** The Viewer on [mediaId] over the open Detail of the same work (N07). */
    data class OpenWorkDetailViewer(val workId: String, val mediaId: String) : ShellAction

    data class OpenArticleViewer(
        val articleId: String, val referenceId: String, val mediaId: String, val alt: String? = null,
    ) : ShellAction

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
        is ShellAction.OpenArticleAuthoring -> {
            val allowed = when (action.entry) {
                ArticleEditorEntry.NEW -> state.topLayer == null && state.destination == Destination.DISCUSSION
                ArticleEditorEntry.DRAFTS -> state.topLayer == null && state.destination == Destination.USER
                ArticleEditorEntry.CONNECTIONS -> (state.topLayer as? ShellLayer.Settings)?.child == SettingsChild.SECURITY
            }
            if (allowed) state.push(ShellLayer.ArticleAuthoring(action.entry)) else state
        }
        is ShellAction.OpenPublishing -> openPublishing(state, action)
        is ShellAction.OpenPublishedWork ->
            if (state.topLayer !is ShellLayer.Publishing || !CommunityIdentifiers.isWorkId(action.workId)) state
            else state.pop().pushOrReturn(ShellLayer.WorkDetail(action.workId))
        ShellAction.OpenThreadProposal ->
            if (state.layers.isEmpty() && state.destination == Destination.DISCUSSION) state.push(ShellLayer.ThreadProposal)
            else state
        is ShellAction.OpenProposedThread ->
            if (state.topLayer == ShellLayer.ThreadProposal && isThreadId(action.id)) {
                state.pop().copy(discussionTab = DiscussionTab.THREADS).push(ShellLayer.ThreadDetail(action.id))
            } else state
        is ShellAction.OpenThread ->
            if (state.layers.isEmpty() && state.destination == Destination.DISCUSSION &&
                state.discussionTab == DiscussionTab.THREADS && isThreadId(action.id)
            ) state.push(ShellLayer.ThreadDetail(action.id)) else state
        ShellAction.OpenSearch -> if (state.layers.isEmpty()) state.push(ShellLayer.Search) else state
        ShellAction.OpenMessages -> if (state.layers.isEmpty()) state.push(ShellLayer.Messages()) else state
        is ShellAction.OpenNotificationTarget -> if (state.topLayer is ShellLayer.Messages) {
            openDiscussionTarget(state, action.target, action.jump)
        } else state
        is ShellAction.OpenOwnComment -> if (
            (state.topLayer is ShellLayer.Messages ||
                (state.topLayer as? ShellLayer.Support)?.destination == SupportDestination.OWN_COMMENTS) &&
                action.jump.observation == null
        ) openDiscussionTarget(state, action.target, action.jump) else state
        is ShellAction.OpenMessageWith -> {
            val top = state.topLayer as? ShellLayer.Profile
            if (top?.authorId == action.authorId && top.people == null && CommunityIdentifiers.isAuthorId(action.authorId)) {
                // A profile can sit above an inbox, a located comment and its live composer.
                // Each opened conversation owns a separate store. Never unwind through those layers.
                val scope = state.layers.count { it is ShellLayer.Messages }
                state.push(ShellLayer.Messages(action.authorId, action.displayName, scope))
            } else state
        }
        is ShellAction.OpenSupport -> when {
            (state.topLayer as? ShellLayer.Settings)?.child == SettingsChild.SECURITY &&
                action.destination == SupportDestination.DELETE_ACCOUNT -> state.push(ShellLayer.Support(action.destination))
            state.topLayer is ShellLayer.Settings &&
                action.destination in setOf(SupportDestination.FEEDBACK, SupportDestination.CASES, SupportDestination.OWN_COMMENTS) ->
                state.push(ShellLayer.Support(action.destination))
            state.topLayer is ShellLayer.Messages && action.destination in setOf(SupportDestination.CASES, SupportDestination.OWN_COMMENTS) ->
                state.push(ShellLayer.Support(action.destination))
            else -> state
        }
        is ShellAction.OpenReport -> openReport(state, action.target)
        is ShellAction.OpenLiveWorkReport -> {
            if (!isBareDiscover(state) || !CommunityIdentifiers.isWorkId(action.workId)) state
            else state.push(ShellLayer.Support(
                SupportDestination.REPORT, CommunityReportTarget(CommunityReportTargetType.WORK, action.workId),
            ))
        }
        ShellAction.OpenSettings -> if (state.layers.isEmpty()) state.push(ShellLayer.Settings()) else state
        is ShellAction.OpenSettingsChild -> openSettingsChild(state, action.child)
        ShellAction.ShowSettingsRoot -> {
            val top = state.topLayer as? ShellLayer.Settings
            if (top?.child == null) state else state.copy(layers = state.layers.dropLast(1) + top.copy(child = null))
        }
        is ShellAction.OpenDetail -> openDetail(state, action.catalogId)
        is ShellAction.OpenWorkDetail -> openWorkDetail(state, action.workId, action.preferOwner)
        is ShellAction.OpenContentComments -> openFeedComments(state, action.target)
        is ShellAction.OpenTimelineEntry -> if (TIMELINE_ENTRY_ID.matches(action.entryId)) {
            when (state.topLayer) {
                null, is ShellLayer.Detail, is ShellLayer.WorkDetail ->
                    state.pushOrReturn(ShellLayer.TimelineEntry(action.entryId))
                is ShellLayer.TimelineEntry -> state.pop().pushOrReturn(ShellLayer.TimelineEntry(action.entryId))
                else -> state
            }
        } else state
        is ShellAction.OpenEditorialDetail -> if (validEditorialId(action.id, action.collection)) {
            when (state.topLayer) {
                null, is ShellLayer.EditorialDetail -> state.pushOrReturn(ShellLayer.EditorialDetail(action.id, action.collection))
                is ShellLayer.ArticleAuthoring -> if (!action.collection && state.topLayer !=
                    ShellLayer.ArticleAuthoring(ArticleEditorEntry.CONNECTIONS)
                ) state.push(ShellLayer.EditorialDetail(action.id, false)) else state
                else -> state
            }
        } else state
        is ShellAction.OpenProfile -> openProfile(state, action.authorId, action.fromComment)
        is ShellAction.OpenProfilePeople -> openProfilePeople(state, action.authorId, action.people)
        is ShellAction.CloseProfilePeople -> {
            val top = state.topLayer as? ShellLayer.Profile
            if (top == null || top.authorId != action.authorId || top.people == null) state else state.withoutPeople()
        }
        is ShellAction.OpenDetailViewer -> openDetailViewer(state, action.catalogId, action.mediaId)
        is ShellAction.OpenWorkDetailViewer -> openWorkDetailViewer(state, action.workId, action.mediaId)
        is ShellAction.OpenArticleViewer -> openArticleViewer(state, action)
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
        is ShellAction.ApplyLink -> if (state.layers.any { it is ShellLayer.ArticleAuthoring }) state
            else applyLink(state, action.link)
    }

    private val TIMELINE_ENTRY_ID = Regex("^[a-z0-9-]{1,64}$")
    private val ARTICLE_ID = Regex("^article-[0-9a-f]{32}$")
    private val COLLECTION_ID = Regex("^collection-[0-9a-f]{32}$")

    private fun validEditorialId(id: String, collection: Boolean): Boolean =
        (if (collection) COLLECTION_ID else ARTICLE_ID).matches(id)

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

    private fun openDiscussionTarget(state: ShellState, target: DiscussionTarget, jump: DiscussionJump?): ShellState {
        if (jump?.commentId?.let(::isPublicUserId) == false) return state
        val layer = when (target.type) {
            DiscussionTargetType.CATALOG -> if (PlatformIdentity.isValid(target.id)) {
                ShellLayer.Detail(target.id, jump)
            } else return state
            DiscussionTargetType.WORK -> if (CommunityIdentifiers.isWorkId(target.id)) {
                ShellLayer.WorkDetail(target.id, jump)
            } else return state
            DiscussionTargetType.ARTICLE -> if (validEditorialId(target.id, collection = false)) {
                ShellLayer.EditorialDetail(target.id, jump = jump)
            } else return state
            DiscussionTargetType.UNKNOWN -> return state
        }
        return if (jump == null) state.pushOrReturn(layer)
        else state.copy(layers = state.layers.filterNot { it.identity == layer.identity } + layer)
    }

    private fun openDetail(state: ShellState, catalogId: String): ShellState {
        if (!PlatformIdentity.isValid(catalogId)) return state
        return openContentLayer(state, ShellLayer.Detail(catalogId))
    }

    private fun openWorkDetail(state: ShellState, workId: String, preferOwner: Boolean = false): ShellState {
        if (!CommunityIdentifiers.isWorkId(workId)) return state
        return openContentLayer(state, ShellLayer.WorkDetail(workId, preferOwner = preferOwner))
    }

    private fun isBareDiscover(state: ShellState): Boolean =
        state.layers.isEmpty() && state.destination == Destination.HOME && state.homeFeed == HomeFeed.DISCOVER

    private fun openFeedComments(state: ShellState, target: ContentTarget): ShellState {
        if (!isBareDiscover(state)) return state
        return when (target.type) {
            ContentTargetType.CATALOG -> if (PlatformIdentity.isValid(target.id)) {
                state.push(ShellLayer.Detail(target.id, openComments = true))
            } else state
            ContentTargetType.WORK -> if (CommunityIdentifiers.isWorkId(target.id)) {
                state.push(ShellLayer.WorkDetail(target.id, openComments = true))
            } else state
            ContentTargetType.UNKNOWN -> state
        }
    }

    /** A Detail over a bare destination, Search or a profile (closing its people list). */
    private fun openContentLayer(state: ShellState, layer: ShellLayer): ShellState = when (state.topLayer) {
        null, ShellLayer.Search, is ShellLayer.TimelineEntry, is ShellLayer.EditorialDetail,
        is ShellLayer.Messages, is ShellLayer.ThreadDetail -> state.pushOrReturn(layer)
        is ShellLayer.Profile -> state.withoutPeople().pushOrReturn(layer)
        else -> state
    }

    private fun openPublishing(state: ShellState, action: ShellAction.OpenPublishing): ShellState {
        val entryId = action.timelineEntryId
        val draftId = action.editDraftId
        val threadId = action.threadId
        val allowed = when (val opener = state.topLayer) {
            null -> entryId == null && draftId == null &&
                (threadId == null || isThreadId(threadId) && state.destination == Destination.DISCUSSION &&
                    state.discussionTab == DiscussionTab.THREADS)
            is ShellLayer.TimelineEntry ->
                entryId != null && entryId == opener.entryId && draftId == null && threadId == null &&
                    isPublishingTimelineEntryId(entryId)
            is ShellLayer.Settings -> opener.child == SettingsChild.STORAGE && entryId == null && draftId == null && threadId == null
            is ShellLayer.WorkDetail -> entryId == null && draftId != null && threadId == null && isPublishingDraftId(draftId)
            is ShellLayer.ThreadDetail -> entryId == null && draftId == null && threadId == opener.id
            // An edit waiting for a failed queue opens that queue in its own place.
            is ShellLayer.Publishing -> return if (opener.editDraftId != null && entryId == null && draftId == null &&
                threadId == null) state.pop().push(ShellLayer.Publishing()) else state
            else -> false
        }
        return if (allowed) state.push(ShellLayer.Publishing(entryId, draftId, threadId)) else state
    }

    private fun openReport(state: ShellState, target: CommunityReportTarget): ShellState {
        val top = state.topLayer
        val matches = when (target.type) {
            CommunityReportTargetType.CATALOG -> top is ShellLayer.Detail && top.catalogId == target.id
            CommunityReportTargetType.WORK -> top is ShellLayer.WorkDetail && top.workId == target.id
            CommunityReportTargetType.USER -> top is ShellLayer.Profile && top.authorId == target.id
            CommunityReportTargetType.ARTICLE -> top is ShellLayer.EditorialDetail && !top.collection && top.id == target.id
            CommunityReportTargetType.THREAD -> top is ShellLayer.ThreadDetail && top.id == target.id
            CommunityReportTargetType.COMMENT -> top is ShellLayer.Detail || top is ShellLayer.WorkDetail ||
                top is ShellLayer.EditorialDetail && !top.collection || isBareDiscover(state)
            else -> false
        }
        return if (matches) state.push(ShellLayer.Support(SupportDestination.REPORT, target)) else state
    }

    private fun openProfile(state: ShellState, authorId: String, fromComment: Boolean): ShellState {
        if (!CommunityIdentifiers.isAuthorId(authorId)) return state
        if (fromComment) {
            val origin = state.topLayer ?: return state
            if (origin !is ShellLayer.Detail && origin !is ShellLayer.WorkDetail &&
                !(origin is ShellLayer.EditorialDetail && !origin.collection)
            ) return state
            // A previous copy of this profile may sit underneath a discussion with an unsent draft.
            return state.pushOrReturn(ShellLayer.Profile(authorId, discussionOrigin = origin.identity))
        }
        return when (state.topLayer) {
            null, is ShellLayer.Detail, is ShellLayer.WorkDetail -> state.pushOrReturn(ShellLayer.Profile(authorId))
            is ShellLayer.Messages -> {
                val messages = state.topLayer as ShellLayer.Messages
                state.pushOrReturn(ShellLayer.Profile(authorId, fromMessages = true,
                    discussionOrigin = messages.identity.takeIf { messages.scope > 0 }))
            }
            is ShellLayer.Profile -> state.withoutPeople().pushOrReturn(ShellLayer.Profile(authorId))
            else -> state
        }
    }

    private fun openSignIn(state: ShellState, addAccount: Boolean): ShellState {
        val allowed = when (state.topLayer) {
            is ShellLayer.Settings -> true
            null, is ShellLayer.Detail, is ShellLayer.WorkDetail, is ShellLayer.Profile,
            is ShellLayer.EditorialDetail, is ShellLayer.Publishing, is ShellLayer.Messages,
            is ShellLayer.Support, is ShellLayer.ThreadDetail -> !addAccount
            else -> false
        }
        return if (allowed) state.push(ShellLayer.SignIn(addAccount)) else state
    }

    private fun openProfilePeople(state: ShellState, authorId: String, people: ProfilePeople): ShellState {
        if (state.topLayer == null && state.destination == Destination.USER && CommunityIdentifiers.isAuthorId(authorId)) {
            return state.push(ShellLayer.Profile(authorId, people = people, peopleOnly = true))
        }
        val top = state.topLayer as? ShellLayer.Profile ?: return state
        if (top.authorId != authorId || top.people != null) return state
        return state.copy(layers = state.layers.dropLast(1) + top.copy(people = people))
    }

    /** The profile on top without its people list (the same state when none is open). */
    private fun ShellState.withoutPeople(): ShellState {
        val top = topLayer as? ShellLayer.Profile
        return when {
            top?.people == null -> this
            top.peopleOnly -> pop()
            else -> copy(layers = layers.dropLast(1) + top.copy(people = null))
        }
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

    private fun openArticleViewer(state: ShellState, action: ShellAction.OpenArticleViewer): ShellState {
        val top = state.topLayer as? ShellLayer.EditorialDetail ?: return state
        if (top.collection || top.id != action.articleId ||
            !PlatformIdentity.isValid(action.referenceId) || !PlatformIdentity.isValid(action.mediaId)
        ) return state
        val owner = ViewerOwner.EditorialArticle(action.articleId, action.referenceId, action.alt)
        return state.push(ShellLayer.Viewer(owner, action.mediaId))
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
            is LinkLayer.WorkDetail -> buildList {
                add(ShellLayer.WorkDetail(layer.workId))
                layer.mediaId?.takeIf { PlatformIdentity.isValid(it) }?.let {
                    add(ShellLayer.Viewer(ViewerOwner.WorkDetail(layer.workId), it))
                }
            }
            is LinkLayer.Editorial -> listOf(ShellLayer.EditorialDetail(layer.id, layer.collection))
            is LinkLayer.Thread -> listOf(ShellLayer.ThreadDetail(layer.id))
        }
        val discussionTab = when (val layer = link.layer) {
            is LinkLayer.Editorial -> if (layer.collection) DiscussionTab.TOPICS else DiscussionTab.NEWS
            is LinkLayer.Thread -> DiscussionTab.THREADS
            else -> null
        }
        return state.copy(
            destination = if (discussionTab == null) Destination.HOME else Destination.DISCUSSION,
            discussionTab = discussionTab ?: state.discussionTab,
            homeFeed = link.feed,
            timelineYear = link.timelineYear,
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
