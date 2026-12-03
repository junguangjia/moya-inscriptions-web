package com.artvenn.app.data

import com.artvenn.model.AuthorProfile
import com.artvenn.model.UserWork
import kotlinx.coroutines.CoroutineDispatcher

/**
 * The community reads a signed-out reader makes (A2a): `readAuthor` and `readExistingWork` on the
 * Public API. Failures arrive as [com.artvenn.reading.ReadingRequestException]; nothing retries.
 */
interface CommunitySources {
    suspend fun author(authorId: String): AuthorProfile

    suspend fun work(workId: String): UserWork
}

/** [CommunitySources] on the app's Public API access, off the main thread. */
class PublicCommunitySources(
    private val api: PublicApiAccess,
    private val io: CoroutineDispatcher,
) : CommunitySources {
    override suspend fun author(authorId: String): AuthorProfile = api.reading(io) { it.author(authorId) }

    override suspend fun work(workId: String): UserWork = api.reading(io) { it.work(workId) }
}
