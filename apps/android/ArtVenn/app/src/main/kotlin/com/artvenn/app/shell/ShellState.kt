package com.artvenn.app.shell

import androidx.compose.runtime.Immutable
import com.artvenn.app.article.ArticleEditorEntry
import com.artvenn.app.discussion.LocatedDiscussion
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.ContentTarget
import com.artvenn.model.NotificationObservation
import com.artvenn.reading.HomeFeed
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

// The shell's single immutable state (M02 to M06), modeled on the Web's history states in
// apps/web/features/product-shell/product-history.ts for the A1 subset and the A2a profile and
// work Detail entries: the primary destination, the Home feed, the 讨论 tab and the stack of
// open layers.

/** The primary destinations in the Web's order (primary-bottom-navigation.tsx). */
@Serializable
enum class Destination {
    @SerialName("home") HOME,
    @SerialName("discussion") DISCUSSION,
    @SerialName("user") USER,
}

/** A private/actor-bound notification request, held only in process. */
data class DiscussionJump(val commentId: String, val accountId: String, val revision: Long, val observation: NotificationObservation? = null) {
    // A one-use, process-only transfer. The layer's jump is transient, and neither the page
    // contents nor an observation belongs in a saved navigation identity.
    internal var located: LocatedDiscussion? = null
        private set

    internal fun withLocation(result: LocatedDiscussion) = apply { located = result }

    internal fun takeLocation(): LocatedDiscussion? = located.also { located = null }
}

/** The 讨论 feeds in the Web's order (discussion-screen.tsx): 近闻, 话题, 专题. */
@Serializable
enum class DiscussionTab {
    @SerialName("news") NEWS,
    @SerialName("threads") THREADS,
    @SerialName("topics") TOPICS,
}

/**
 * A page of the Settings layer below the root (M07, A2b B28): 外观, 列表隐私, 已屏蔽账户, 账号与安全
 * 切换账号 and 编辑资料 sit one level down (where 添加账号 and 重新登录 return, ruling 4); a factor flow
 * (绑定, 换绑 or 解除) sits under 账号与安全, as the Web's depth 2 (profile-settings.tsx). 推荐
 * expands inline on the root, as on the Web. [parent] is the page Back returns to (null: the root).
 */
@Serializable
enum class SettingsChild(val parent: SettingsChild? = null) {
    @SerialName("display") DISPLAY,
    @SerialName("accounts") ACCOUNTS,
    @SerialName("privacy") PRIVACY,
    @SerialName("blocks") BLOCKS,
    @SerialName("security") SECURITY,
    @SerialName("factor") FACTOR(SECURITY),

    /** 编辑资料 (B30), from the root's 编辑信息; Back returns to the root, as the Web's editor returns to Settings. */
    @SerialName("edit") EDIT_PROFILE,
    @SerialName("storage") STORAGE,
}

@Serializable
enum class SupportDestination {
    @SerialName("feedback") FEEDBACK,
    @SerialName("cases") CASES,
    @SerialName("report") REPORT,
    @SerialName("delete_account") DELETE_ACCOUNT,
    @SerialName("own_comments") OWN_COMMENTS,
}

/** The people lists of a profile (N04): 关注 and 粉丝. */
@Serializable
enum class ProfilePeople {
    @SerialName("following") FOLLOWING,
    @SerialName("followers") FOLLOWERS,
}

/** What a Viewer opens over: a Catalog or work Detail (its stage or Carousel) or a feed post in 发现 (M25, M26, N07). */
@Serializable
sealed interface ViewerOwner {
    val identity: String

    @Serializable
    @SerialName("detail")
    data class Detail(val catalogId: String) : ViewerOwner {
        override val identity: String get() = "detail:catalog:$catalogId"
    }

    /** A work Detail; its identity is the work Detail layer's, whose store holds the work. */
    @Serializable
    @SerialName("work-detail")
    data class WorkDetail(val workId: String) : ViewerOwner {
        override val identity: String get() = "detail:work:$workId"
    }

    @Serializable
    @SerialName("editorial-article")
    data class EditorialArticle(
        val articleId: String,
        val referenceId: String,
        @Transient val alt: String? = null,
    ) : ViewerOwner {
        override val identity: String get() = "editorial-detail:false:$articleId"
    }

    @Serializable
    @SerialName("feed-post")
    data class FeedPost(val target: ContentTarget) : ViewerOwner {
        override val identity: String get() = "feed-post:${target.type.pathValue}:${target.id}"
    }
}

/**
 * A full-screen layer above the destinations. Each carries a stable [identity] (the
 * Web's history entry identity), used as its composition key so that its own state and
 * scroll survive changes beneath it and restoration.
 */
@Serializable
sealed interface ShellLayer {
    val identity: String

    @Serializable
    @SerialName("article-authoring")
    data class ArticleAuthoring(val entry: ArticleEditorEntry) : ShellLayer {
        override val identity: String get() = "article-authoring"
    }

    @Serializable
    @SerialName("publishing")
    data class Publishing(
        val timelineEntryId: String? = null, val editDraftId: String? = null, val threadId: String? = null,
    ) : ShellLayer {
        override val identity: String get() = "publishing"
    }

    @Serializable
    @SerialName("thread-proposal")
    data object ThreadProposal : ShellLayer {
        override val identity: String get() = "thread-proposal"
    }

    @Serializable
    @SerialName("thread-detail")
    data class ThreadDetail(val id: String) : ShellLayer {
        override val identity: String get() = "thread-detail:$id"
    }

    /** Search: a utility layer with no URL on the Web (utility-modal-isolation.ts). */
    @Serializable
    @SerialName("search")
    data object Search : ShellLayer {
        override val identity: String get() = "search"
    }

    /** The private inbox URL carries no selected recipient or conversation after process death. */
    @Serializable
    @SerialName("messages")
    data class Messages(
        @Transient val recipientId: String? = null,
        @Transient val recipientName: String? = null,
        val scope: Int = 0,
    ) : ShellLayer {
        override val identity: String get() = if (scope == 0) "messages" else "messages:$scope"
    }

    @Serializable
    @SerialName("community-support")
    data class Support(
        val destination: SupportDestination,
        @Transient val reportTarget: CommunityReportTarget? = null,
    ) : ShellLayer {
        override val identity: String get() = "community-support"
    }

    /** 设置 with its open child view, if any. */
    @Serializable
    @SerialName("settings")
    data class Settings(val child: SettingsChild? = null) : ShellLayer {
        override val identity: String get() = "settings"
    }

    @Serializable
    @SerialName("detail")
    data class Detail(
        val catalogId: String,
        @Transient val jump: DiscussionJump? = null,
        val openComments: Boolean = false,
    ) : ShellLayer {
        override val identity: String get() = "detail:catalog:$catalogId"
    }

    /**
     * An author's profile (N02): a full-screen layer; Detail may open over it and Back returns to
     * it. [people] is its open people list (N04), which Back closes first, as the Web's list dialog
     * consumes its own history entry.
     */
    @Serializable
    @SerialName("profile")
    data class Profile(
        val authorId: String,
        val people: ProfilePeople? = null,
        val peopleOnly: Boolean = false,
        val fromMessages: Boolean = false,
        val discussionOrigin: String? = null,
    ) : ShellLayer {
        override val identity: String get() = when {
            discussionOrigin != null -> "profile:discussion:$discussionOrigin:$authorId"
            fromMessages -> "profile:messages:$authorId"
            else -> "profile:$authorId"
        }
    }

    /** A published work's Detail (N05). */
    @Serializable
    @SerialName("work-detail")
    data class WorkDetail(
        val workId: String,
        @Transient val jump: DiscussionJump? = null,
        val openComments: Boolean = false,
        @Transient val preferOwner: Boolean = false,
    ) : ShellLayer {
        override val identity: String get() = "detail:work:$workId"
    }

    @Serializable
    @SerialName("timeline-entry")
    data class TimelineEntry(val entryId: String) : ShellLayer {
        override val identity: String get() = "timeline-entry:$entryId"
    }

    @Serializable
    @SerialName("editorial-detail")
    data class EditorialDetail(
        val id: String, val collection: Boolean = false, @Transient val jump: DiscussionJump? = null,
    ) : ShellLayer {
        override val identity: String get() = "editorial-detail:$collection:$id"
    }

    @Serializable
    @SerialName("viewer")
    data class Viewer(val owner: ViewerOwner, val mediaId: String) : ShellLayer {
        // One layer per Viewer: paging between images keeps the identity.
        override val identity: String get() = "viewer:${owner.identity}"
    }

    /**
     * 更换头像 (A2b B31, B06): the avatar editor over the 用户 page, the own profile layer or the
     * registration avatar step.
     * [photo] is the picked photo's URI, kept in memory only: after process death the editor
     * reopens without it (选择照片，调整你的头像。), as nothing of a chosen file outlives the Web page.
     */
    @Serializable
    @SerialName("avatar-editor")
    data class AvatarEditor(@Transient val photo: String? = null) : ShellLayer {
        override val identity: String get() = "avatar-editor"
    }

    /** 主页背景 (A2b B32): the background editor over the 用户 page or the own profile layer, opening at its overview. */
    @Serializable
    @SerialName("background-editor")
    data object BackgroundEditor : ShellLayer {
        override val identity: String get() = "background-editor"
    }

    /**
     * The sign-in layer (A2b B01): full screen, popped back to its opener on success or 返回原页面.
     * Only the add-mode flag is saved; its steps, inputs and proofs live in its ViewModel, so after
     * process death it reopens at its first step with nothing kept (ruling 9, B34).
     */
    @Serializable
    @SerialName("sign-in")
    data class SignIn(val addAccount: Boolean = false) : ShellLayer {
        override val identity: String get() = "sign-in"
    }
}

/**
 * The shell state. [openedHomeFeeds] records the Home feeds shown at least once: a feed
 * other than 发现 is composed (and loads) only from its first opening (M03).
 */
@Immutable
@Serializable
data class ShellState(
    val destination: Destination = Destination.HOME,
    val homeFeed: HomeFeed = HomeFeed.DISCOVER,
    val timelineYear: Int? = null,
    val discussionTab: DiscussionTab = DiscussionTab.NEWS,
    val layers: List<ShellLayer> = emptyList(),
    val openedHomeFeeds: Set<HomeFeed> = setOf(HomeFeed.DISCOVER),
) {
    val topLayer: ShellLayer? get() = layers.lastOrNull()

    /** True while Back has something to do inside the app (otherwise it leaves the app). */
    val handlesBack: Boolean get() = layers.isNotEmpty() || destination != Destination.HOME
}
