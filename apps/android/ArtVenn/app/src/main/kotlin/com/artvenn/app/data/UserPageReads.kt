package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The reads of the 用户 guest page (N11): the device favorites and the device history of the
 * reader identity, `readContentCard` on the Public API to resolve them into cards
 * (profile-list.tsx with local-content-list.ts), and the feed layout of its grids. The page makes
 * no other request: 作品 and 喜欢 are empty for a guest.
 */
interface UserPageSources {
    /** `readContentCard`; failures arrive as [com.artvenn.reading.ReadingRequestException]. */
    val cards: ContentCardReader

    /** The device favorites, newest first. */
    suspend fun favorites(): List<ContentTarget>

    /** The device history, newest first. */
    suspend fun history(): List<ContentTarget>

    /** The layout known now (null before the preferences were first read), then every change. */
    val currentFeedLayout: FeedLayout?
    val feedLayout: Flow<FeedLayout>
}

/** [UserPageSources] on the app's Public API access and the identity's device stores, off the main thread. */
class PublicUserPageSources(
    private val api: PublicApiAccess,
    private val favoritesStore: () -> DeviceFavoritesStore,
    private val historyStore: () -> DeviceHistoryStore,
    private val preferences: () -> DevicePreferenceStore,
    private val io: CoroutineDispatcher,
) : UserPageSources {
    override val cards = ContentCardReader { target: ContentTarget ->
        api.reading<ContentCard>(io) { it.contentCard(target.type, target.id) }
    }

    override suspend fun favorites(): List<ContentTarget> = favoritesStore().targets()

    override suspend fun history(): List<ContentTarget> = historyStore().read()

    override val currentFeedLayout: FeedLayout? get() = preferences().latest?.effectiveFeedLayout

    override val feedLayout: Flow<FeedLayout>
        get() = preferences().preferences.map { it.effectiveFeedLayout }.distinctUntilChanged()
}

/** The 用户 page reads as a lazy handle: nothing is built until the 用户 destination first opens (P5). */
val LocalUserPageSources = staticCompositionLocalOf<Lazy<UserPageSources>?> { null }
