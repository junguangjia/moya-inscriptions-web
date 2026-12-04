package com.artvenn.app.profile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import com.artvenn.app.data.PostAuthor
import com.artvenn.app.authors.PostAuthorHeaderContent
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.graph.RequestKind
import com.artvenn.app.graph.RequestRecord
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.media.ProfileImages
import com.artvenn.app.waitWithMainLooper
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CardRendition
import com.artvenn.model.ContentCard
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.ProfileMedia
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.media.CoverDevice
import com.artvenn.reading.media.CoverGeometry
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P4 for the A2b profile media (r7 criterion 5, ruling 22), on a fake network with the request
 * observer: each avatar and cover slot issues one rendition request, never the original, and the
 * original PNG (`readEligibleOwnedMedia`, the media's `src`) is requested only by the background
 * editor's header replica.
 *
 * - The post header's avatar is `avatarThumbSrc`: the smallest rendition.
 * - The profile header's avatar (80 dp, here 240 px at xxhdpi) is the smallest rendition that covers
 *   its slot: `avatar-512`, not `avatar-128` (too small) and not the original.
 * - The cover is the Web's `coverSrc`: the largest rendition (one source for the photo, the compact
 *   cover and the frost; profile renditions never list the original).
 * - The signed-in own 用户 page (OwnPage over the 用户 page frame, with its media entries) asks for
 *   the same two renditions as the profile layer: `background-1600` and `avatar-512`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "xxhdpi")
class ProfileImageRequestTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val records = CopyOnWriteArrayList<RequestRecord>()
    private val network = FakeNetwork()
    private lateinit var graph: AppGraph

    // The wire shapes: the original is the owned-media relay path, each rendition its profile
    // rendition path (both resolved on the configured Backend, D25).
    private val avatar = ProfileMedia(
        MEDIA_ONE,
        "/api/community/media/$MEDIA_ONE",
        1024,
        1024,
        listOf(rendition(MEDIA_ONE, "avatar-128", 128, 128), rendition(MEDIA_ONE, "avatar-512", 512, 512)),
    )
    private val background = ProfileMedia(
        MEDIA_TWO,
        "/api/community/media/$MEDIA_TWO",
        2400,
        1800,
        listOf(rendition(MEDIA_TWO, "background-960", 960, 720), rendition(MEDIA_TWO, "background-1600", 1600, 1200)),
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        File(context.cacheDir, "images").deleteRecursively()
        graph = AppGraph(
            context,
            NetworkConfig(backendOrigin = BACKEND, allowCleartext = false, observer = records::add, interceptors = listOf(network)),
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
        )
    }

    private fun show(body: @Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(LocalImagePipeline provides graph.imagePipelineHandle) {
                ArtVennTheme(ArtVennAppearance.LIGHT) { body() }
            }
        }
    }

    /** Waits for [count] image requests, then lets anything late arrive (it would fail the counts). */
    private fun awaitImageRequests(count: Int) {
        rule.waitWithMainLooper { network.seen.size >= count }
        rule.waitForIdle()
        rule.waitWithMainLooper { true }
    }

    private fun imagePaths(): List<String> = network.seen.map { it.path }

    /** Requests of an original (`readEligibleOwnedMedia`: the media path with no rendition segment). */
    private fun originalRequests(): List<String> = imagePaths().filter { ORIGINAL.matches(it) }

    @Test
    fun thePostHeaderAvatarRequestsOnlyTheSmallestRendition() {
        show { PostAuthorHeaderContent(PostAuthor.Known("主人甲", null, ProfileImages.avatarThumb(avatar)), onOpenProfile = {}) }
        awaitImageRequests(1)
        assertEquals(listOf("/v1/community/media/$MEDIA_ONE/avatar-128"), imagePaths())
        assertEquals(listOf(RequestKind.IMAGE), records.map { it.kind })
    }

    @Test
    fun theProfileHeaderRequestsTheCoveringAvatarAndTheLargestCoverRenditionNeverTheOriginal() {
        show {
            ProfileScreen(
                header = ProfileHeader.Loaded(mediaProfile(avatar = avatar, background = background)),
                layout = FeedLayout.DEFAULT,
                lists = emptyMap(),
                active = true,
                intents = NoProfileIntents,
                onBack = {},
                onOpenContent = {},
                onOpenPeople = {},
            )
        }
        awaitImageRequests(2)
        assertEquals(listOf("/v1/community/media/$MEDIA_ONE/avatar-512", "/v1/community/media/$MEDIA_TWO/background-1600"), imagePaths().sorted())
        assertEquals(emptyList<String>(), originalRequests())
        val images = records.filter { it.kind == RequestKind.IMAGE }
        assertEquals("one request per slot", 2, images.map { it.cacheIdentity }.toSet().size)
        assertTrue("no zoom level beyond an anchor", images.none { it.rendition!!.beyondAnchor })
    }

    @Test
    fun theSignedInOwnUserPageRequestsTheCoveringAvatarAndTheLargestCoverRenditionNeverTheOriginal() {
        val loaded = ProfileListState<ContentCard>(ProfilePageSizes.CONTENT, page = 1)
        show {
            OwnPage(
                owner = UserPageOwner(MEDIA_OWNER_ID, AccountProfile(MEDIA_OWNER_ID, "owner", "主人甲")),
                header = ProfileHeader.Loaded(mediaProfile(avatar = avatar, background = background)),
                layout = FeedLayout.DEFAULT,
                lists = UserTab.entries.associateWith { loaded },
                active = true,
                intents = NoUserPageTestIntents,
                contentPadding = PaddingValues(),
                onOpenContent = {},
                onOpenPeople = { _, _ -> },
                media = OwnMediaEntries(avatarSaving = false, onChangeAvatar = {}, onEditBackground = {}),
            )
        }
        awaitImageRequests(2)
        assertEquals(listOf("/v1/community/media/$MEDIA_ONE/avatar-512", "/v1/community/media/$MEDIA_TWO/background-1600"), imagePaths().sorted())
        assertEquals(emptyList<String>(), originalRequests())
        val images = records.filter { it.kind == RequestKind.IMAGE }
        assertEquals("one request per slot", 2, images.map { it.cacheIdentity }.toSet().size)
        assertTrue("no zoom level beyond an anchor", images.none { it.rendition!!.beyondAnchor })
    }

    @Test
    fun theBackgroundEditorReplicaIsTheOnlyRequestForTheOriginal() {
        val headers = mapOf(CoverDevice.PHONE to CoverGeometry.PHONE_HEADER, CoverDevice.DESKTOP to CoverGeometry.DESKTOP_HEADER)
        val state = BackgroundEditorState(
            identity = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CONFIRMED),
            profile = mediaProfile(avatar = avatar, background = background),
        )
        show { BackgroundEditorScreen(state, object : BackgroundEditorIntents {}, headers, onBack = {}, onPick = {}) }
        awaitImageRequests(1)
        // readEligibleOwnedMedia on the configured Backend (D25), once.
        assertEquals(listOf("/v1/community/media/$MEDIA_TWO"), originalRequests())
        assertTrue(network.seen.single { ORIGINAL.matches(it.path) }.url.startsWith("$BACKEND/"))
        assertEquals("nothing else is requested here", 1, network.seen.size)
    }

    private companion object {
        const val BACKEND = "https://backend.example.invalid"
        val ORIGINAL = Regex("^/v1/community/media/[^/]+$")

        fun rendition(id: String, name: String, w: Int, h: Int) = CardRendition("/api/community/media/$id/$name", w, h, CatalogRenditionType.WEBP)
    }
}

/** No data: the profile layer's lists stay empty. */
private object NoProfileIntents : ProfileIntents {
    override fun activate(tab: ProfileTab) = Unit

    override fun loadMore(tab: ProfileTab) = Unit

    override fun retry(tab: ProfileTab) = Unit

    override fun retryProfile() = Unit
}

/** No data: the 用户 page's lists stay as given. */
private object NoUserPageTestIntents : UserPageIntents {
    override fun activate(tab: UserTab) = Unit

    override fun loadMore(tab: UserTab) = Unit

    override fun retry(tab: UserTab) = Unit
}
