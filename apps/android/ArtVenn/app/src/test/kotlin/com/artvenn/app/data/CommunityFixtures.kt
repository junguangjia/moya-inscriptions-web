package com.artvenn.app.data

import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.AuthorProfile
import com.artvenn.model.AuthorTotals
import com.artvenn.model.ListPrivacy
import com.artvenn.model.ProfileMedia
import com.artvenn.model.UserWork
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred

// Synthetic author and work fixtures for the A2a post tests; no real records or media.

internal fun authorId(digit: Char): String = "user-" + digit.toString().repeat(32)

internal fun workId(digit: Char): String = "work-" + digit.toString().repeat(32)

internal fun profile(
    id: String,
    name: String = "墨池拾遗",
    studioName: String? = null,
    avatar: ProfileMedia? = null,
) = AuthorProfile(
    id = id,
    handle = "synthetic",
    displayName = name,
    bio = "",
    avatar = avatar,
    isOwner = false,
    following = false,
    privacy = AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC),
    totals = AuthorTotals(works = 1, following = 0, followers = 0, favorites = 0, likes = 0),
    nextAvatarChangeAt = null,
    studioName = studioName,
)

internal fun userWork(id: String, text: String, available: Boolean = true, authorId: String = authorId('a')) = UserWork(
    id = id,
    authorId = authorId,
    authorName = "墨池拾遗",
    title = "合成作品",
    text = text,
    media = emptyList(),
    firstPublishedAt = null,
    version = 1,
    canEdit = false,
    available = available,
)

/**
 * Fake community reads: answers from [profiles] and [works] (absent = a network failure), each
 * request recorded; [authorGate] and [workGate], when set, hold the answers until completed.
 */
internal class FakeCommunitySources : CommunitySources {
    val profiles = HashMap<String, AuthorProfile>()
    val works = HashMap<String, UserWork>()
    val authorRequests = CopyOnWriteArrayList<String>()
    val workRequests = CopyOnWriteArrayList<String>()
    var authorGate: CompletableDeferred<Unit>? = null
    var workGate: CompletableDeferred<Unit>? = null

    override suspend fun author(authorId: String): AuthorProfile {
        authorRequests += authorId
        authorGate?.await()
        return profiles[authorId] ?: throw ReadingRequestException(ReadingFailure.NETWORK)
    }

    override suspend fun work(workId: String): UserWork {
        workRequests += workId
        workGate?.await()
        return works[workId] ?: throw ReadingRequestException(ReadingFailure.NETWORK)
    }
}
