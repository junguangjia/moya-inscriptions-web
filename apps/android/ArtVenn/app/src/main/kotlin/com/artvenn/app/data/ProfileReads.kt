package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.model.AuthorPeoplePage
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ContentCollectionPage
import com.artvenn.model.UserWork
import com.artvenn.model.WorkPage
import com.artvenn.reading.FeedLayout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The reads of an author profile (N02 to N04): `readAuthor`,
 * `readAuthorWorks`, `readAuthorFavorites`, `readAuthorLikes`, `readFollowers` and `readFollowing`
 * on the Public API (12 or 20 per page, as the client fixes them). Failures arrive as
 * [com.artvenn.reading.ReadingRequestException]; nothing retries. The profiles read in this process
 * are kept ([cachedAuthor], the Web's `profile:{id}` cache) so a profile opened again shows at once
 * while it is read again; the works a 作品 page returns are recorded as known works, so their
 * Details open at once (the Web's work snapshots).
 */
interface ProfileSources {
    val displays: DisplayProfiles? get() = null

    suspend fun author(authorId: String): AuthorProfile

    suspend fun works(authorId: String, page: Long): WorkPage

    suspend fun favorites(authorId: String, page: Long): ContentCollectionPage

    suspend fun likes(authorId: String, page: Long): ContentCollectionPage

    suspend fun followers(authorId: String, page: Long): AuthorPeoplePage

    suspend fun following(authorId: String, page: Long): AuthorPeoplePage

    /** The profile of [authorId] read earlier in this process, or null. */
    fun cachedAuthor(authorId: String): AuthorProfile?

    /** Keep a profile its own read returned; [forgetAuthor] drops it after a refusal. */
    fun rememberAuthor(profile: AuthorProfile)

    fun forgetAuthor(authorId: String)

    /** Forgets every kept profile: a product access reload drops what this process held (N16). */
    fun forgetAllAuthors() {}

    /** Record the works a 作品 page returned (all of them, as the Web holds them). */
    fun recordWorks(works: List<UserWork>)

    /** The layout known now (null before the preferences were first read), then every change. */
    val currentFeedLayout: FeedLayout?
    val feedLayout: Flow<FeedLayout>
}

/**
 * [ProfileSources] on the session transport (the current account's credential when one is held,
 * A2b B19), off the main thread.
 */
class PublicProfileSources(
    private val transport: () -> SessionTransport,
    private val known: KnownWorks,
    private val preferences: () -> DevicePreferenceStore,
    override val displays: DisplayProfiles? = null,
    private val recent: RecentLists? = null,
) : ProfileSources {
    private val profiles = LinkedHashMap<String, AuthorProfile>()

    override suspend fun author(authorId: String): AuthorProfile {
        suspend fun read() = transport().reading { api, credential -> api.author(authorId, credential) }
        return displays?.author(authorId) { read() } ?: read()
    }

    override suspend fun works(authorId: String, page: Long): WorkPage = transport().reading { api, credential -> api.authorWorks(authorId, page, credential) }

    override suspend fun favorites(authorId: String, page: Long): ContentCollectionPage =
        transport().reading { api, credential -> api.authorFavorites(authorId, page, credential) }

    override suspend fun likes(authorId: String, page: Long): ContentCollectionPage = transport().reading { api, credential -> api.authorLikes(authorId, page, credential) }

    override suspend fun followers(authorId: String, page: Long): AuthorPeoplePage =
        recent.rememberFirstPage(ListSlot.FOLLOWERS, authorId, page, { ListPreview.people(it.items) }) {
            transport().reading { api, credential -> api.followers(authorId, page, credential) }
        }

    override suspend fun following(authorId: String, page: Long): AuthorPeoplePage =
        recent.rememberFirstPage(ListSlot.FOLLOWING, authorId, page, { ListPreview.people(it.items) }) {
            transport().reading { api, credential -> api.following(authorId, page, credential) }
        }

    @Synchronized
    override fun cachedAuthor(authorId: String): AuthorProfile? = profiles[authorId]?.takeIf {
        displays?.matches(it) != false
    }

    @Synchronized
    override fun rememberAuthor(profile: AuthorProfile) {
        if (displays?.matches(profile) == false) return
        profiles.remove(profile.id)
        profiles[profile.id] = profile
        while (profiles.size > PROFILE_CAPACITY) profiles.remove(profiles.keys.first())
    }

    @Synchronized
    override fun forgetAuthor(authorId: String) {
        displays?.forget(authorId)
        profiles.remove(authorId)
    }

    @Synchronized
    override fun forgetAllAuthors() {
        displays?.reset()
        profiles.clear()
    }

    override fun recordWorks(works: List<UserWork>) {
        works.forEach(known::record)
    }

    override val currentFeedLayout: FeedLayout? get() = preferences().latest?.effectiveFeedLayout

    override val feedLayout: Flow<FeedLayout>
        get() = preferences().preferences.map { it.effectiveFeedLayout }.distinctUntilChanged()

    private companion object {
        /** Profiles kept in memory for instant reopening; the least recently read leave first. */
        const val PROFILE_CAPACITY = 32
    }
}

/** The profile reads as a lazy handle: nothing is built until a profile first opens (P5). */
val LocalProfileSources = staticCompositionLocalOf<Lazy<ProfileSources>?> { null }
