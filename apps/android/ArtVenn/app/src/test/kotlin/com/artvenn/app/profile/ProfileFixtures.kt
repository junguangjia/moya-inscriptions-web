package com.artvenn.app.profile

import com.artvenn.app.data.ProfileSources
import com.artvenn.model.AuthorPeoplePage
import com.artvenn.model.AuthorPerson
import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.AuthorProfile
import com.artvenn.model.AuthorTotals
import com.artvenn.model.CardMedia
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentCollectionPage
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.ListPrivacy
import com.artvenn.model.UserWork
import com.artvenn.model.AuthorWorkCard
import com.artvenn.model.AuthorWorkCardPage
import com.artvenn.model.PublishingVisibility
import com.artvenn.reading.WorkCards
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingRequestException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

// Synthetic profile fixtures for the A2a profile tests (N02 to N04); no real records or media.

internal val OWNER = "user-" + "1".repeat(32)
internal val FRIEND = "user-" + "3".repeat(32)

internal fun authorProfile(
    id: String = OWNER,
    name: String = "作者",
    following: Int? = 1,
    followers: Int? = 2,
    privacy: AuthorPrivacy = AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC),
    bio: String = "",
    ipLocation: String? = null,
    studioName: String? = null,
) = AuthorProfile(
    id = id,
    handle = "synthetic-owner",
    displayName = name,
    bio = bio,
    avatar = null,
    isOwner = false,
    following = false,
    privacy = privacy,
    totals = AuthorTotals(works = 0, following = following, followers = followers, favorites = 0, likes = 0),
    nextAvatarChangeAt = null,
    ipLocation = ipLocation,
    studioName = studioName,
)

internal fun profileWork(n: Int, available: Boolean = true, title: String = "作品$n") = UserWork(
    id = "work-" + n.toString().padStart(32, '0'),
    authorId = OWNER,
    authorName = "作者",
    title = title,
    text = "",
    media = emptyList(),
    firstPublishedAt = "2026-09-01T00:00:00.000Z",
    version = 1,
    canEdit = false,
    available = available,
)

internal fun gridFixture(works: List<UserWork>, total: Int = works.size, page: Long = 1) = AuthorWorkCardPage(
    works.map { work ->
        AuthorWorkCard(
            card = WorkCards.card(work).copy(gallery = null, mediaCount = null),
            mediaCount = work.media.size.toLong(),
            available = work.available,
            ownerVersion = work.canEdit && (work.visibility == PublishingVisibility.SELF || work.publiclyVisible == false),
            visibility = work.visibility,
            publiclyVisible = work.publiclyVisible,
        )
    }, total, page, 12,
)

internal fun workCardOf(n: Int, title: String = "临《兰亭序》$n", live: Boolean = false, count: Long? = null) = ContentCard(
    target = ContentTarget(ContentTargetType.WORK, "work-" + n.toString().padStart(32, '0')),
    title = title,
    aliases = emptyList(),
    authorId = OWNER,
    firstPublishedAt = null,
    kind = null,
    media = CardMedia("media-item-$n", "/api/community/publishing/media/media-item-$n/cover/base", 800, 1200),
    live = live,
    mediaCount = count,
)

internal fun catalogCardOf(id: String, title: String) = ContentCard(
    target = ContentTarget(ContentTargetType.CATALOG, id),
    title = title,
    aliases = emptyList(),
    authorId = null,
    firstPublishedAt = null,
    kind = ContentKind.INSCRIPTION,
    media = null,
)

internal fun person(n: Int) = AuthorPerson(
    id = "user-" + n.toString().padStart(32, '0'),
    handle = "synthetic-$n",
    displayName = "读者$n",
    avatar = null,
)

/** A scripted answer: a value, or a failure with a status (null: no answer). */
internal sealed interface Scripted<out T> {
    data class Value<T>(val value: T) : Scripted<T>

    data class Failure(val status: Int?) : Scripted<Nothing>
}

/**
 * Fake profile reads: each operation answers from its queue (the last answer repeats; an empty
 * queue is a network failure) and records its requests; [gate], when set, holds every answer.
 */
internal class FakeProfileSources(cached: AuthorProfile? = null) : ProfileSources {
    val authors = ArrayDeque<Scripted<AuthorProfile>>()
    val works = ArrayDeque<Scripted<AuthorWorkCardPage>>()
    val favorites = ArrayDeque<Scripted<ContentCollectionPage>>()
    val likes = ArrayDeque<Scripted<ContentCollectionPage>>()
    val followers = ArrayDeque<Scripted<AuthorPeoplePage>>()
    val following = ArrayDeque<Scripted<AuthorPeoplePage>>()
    val requests = CopyOnWriteArrayList<String>()
    val remembered = CopyOnWriteArrayList<String>()
    val forgotten = CopyOnWriteArrayList<String>()
    var gate: CompletableDeferred<Unit>? = null
    private var cache: AuthorProfile? = cached
    val layoutFlow = MutableStateFlow(FeedLayout.SINGLE)

    private suspend fun <T> answer(queue: ArrayDeque<Scripted<T>>, request: String): T {
        requests += request
        gate?.await()
        val next = if (queue.size > 1) queue.removeFirst() else queue.firstOrNull()
        return when (next) {
            is Scripted.Value -> next.value
            is Scripted.Failure -> throw next.status?.let(::ReadingRequestException)
                ?: ReadingRequestException(com.artvenn.reading.ReadingFailure.NETWORK)
            null -> throw ReadingRequestException(com.artvenn.reading.ReadingFailure.NETWORK)
        }
    }

    override suspend fun author(authorId: String): AuthorProfile = answer(authors, "author:$authorId")

    override suspend fun works(authorId: String, page: Long): AuthorWorkCardPage = answer(works, "works:$page")

    override suspend fun favorites(authorId: String, page: Long): ContentCollectionPage = answer(favorites, "favorites:$page")

    override suspend fun likes(authorId: String, page: Long): ContentCollectionPage = answer(likes, "likes:$page")

    override suspend fun followers(authorId: String, page: Long): AuthorPeoplePage = answer(followers, "followers:$page")

    override suspend fun following(authorId: String, page: Long): AuthorPeoplePage = answer(following, "following:$page")

    override fun cachedAuthor(authorId: String): AuthorProfile? = cache?.takeIf { it.id == authorId }

    override fun rememberAuthor(profile: AuthorProfile) {
        remembered += profile.id
        cache = profile
    }

    override fun forgetAuthor(authorId: String) {
        forgotten += authorId
        cache = null
    }

    override val currentFeedLayout: FeedLayout get() = layoutFlow.value
    override val feedLayout = layoutFlow
}

internal fun collection(items: List<ContentCard>, total: Long = items.size.toLong(), page: Long = 1) =
    ContentCollectionPage(items, total, page, 12)

internal fun peoplePage(items: List<AuthorPerson>, total: Int = items.size, page: Long = 1) = AuthorPeoplePage(items, total, page, 20)
