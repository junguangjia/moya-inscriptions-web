package com.artvenn.app.data

import com.artvenn.app.profile.FakeProfileSources
import com.artvenn.app.storage.Meter
import com.artvenn.app.storage.PORTRAIT_FILE
import com.artvenn.app.storage.StorageFiles
import com.artvenn.model.AuthorProfile
import com.artvenn.model.badge
import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.ProfileMedia
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DisplayProfilesTest {
    @get:Rule val files = TemporaryFolder()
    private val account = authorId('a')
    private val other = authorId('b')
    private val portraitId = "user-media-" + "1".repeat(32)
    private val path = "/api/community/media/$portraitId/"
    private var now = 1_800_000_000_000L
    private var identity = IdentityState(account, null, IdentityStatus.CONFIRMED, 1L, 4L)
    private val owned get() = File(files.root, "reader/$account/$PORTRAIT_FILE")

    private fun media(vararg roles: String) = ProfileMedia(
        portraitId, "original-must-never-appear", 3000, 3000,
        roles.mapIndexed { index, name -> CardRendition(path + name, (index + 1) * 128, 128, CatalogRenditionType.WEBP) },
    )

    private fun owner() = profile(account, avatar = media("avatar-128", "avatar-512")).copy(
        isOwner = true, background = media("background-960", "background-1600"), bio = "unrelated bio", ipLocation = "region",
    )

    private fun TestScope.store(environment: String = "development") = DisplayProfiles(
        { files.root }, { identity.accountId ?: "guest" }, { identity }, environment,
        StandardTestDispatcher(testScheduler), clock = { now }, scope = backgroundScope,
    )

    @Test
    fun aFullProfileOvertakingABadgeAlsoCompletesTheHeader() = runTest {
        val profiles = store()
        val started = CompletableDeferred<Unit>()
        val blocked = CompletableDeferred<AuthorProfile>()
        val badge = async { profiles.badge(account) { started.complete(Unit); blocked.await().badge() } }
        started.await()
        val full = async { profiles.author(account) { owner() } }
        advanceUntilIdle()
        assertEquals(owner().badge(), badge.await())
        assertEquals(owner(), full.await())
        assertTrue(profiles.matches(full.await()))
    }

    @Test
    fun aBadgeWaiterKeepsTheOvertakingFullReadAfterTheProfileLeavesFirst() = runTest {
        val profiles = store()
        val started = CompletableDeferred<Unit>()
        val blocked = CompletableDeferred<AuthorProfile>()
        val badge = async { profiles.badge(account) { started.complete(Unit); blocked.await().badge() } }
        started.await()
        val fullStarted = CompletableDeferred<Unit>()
        val fullGate = CompletableDeferred<Unit>()
        val full = async { profiles.author(account) { fullStarted.complete(Unit); fullGate.await(); owner() } }
        fullStarted.await()
        full.cancel()
        runCurrent()
        fullGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(owner().badge(), badge.await())
    }

    @Test
    fun exactMediaPathsAndFamiliesMustBelongToTheDeclaredResource() {
        val wrong = media("avatar-128").copy(id = "user-media-" + "2".repeat(32))
        assertNull(owner().copy(avatar = wrong).displayOnly().avatar)
        val untrusted = media("avatar-128?invalid", "avatar-128#x", "../avatar-128", "background-960", "avatar-1600")
        assertNull(owner().copy(avatar = untrusted).displayOnly().avatar)
        assertNull(owner().copy(background = media("avatar-128", "background-1920")).displayOnly().background)
        val projected = owner().displayOnly()
        assertEquals(path + "avatar-512", projected.avatar?.src)
        assertEquals(path + "background-1600", projected.background?.src)
        assertEquals(2, projected.avatar?.renditions?.size)
        assertTrue(projected.safe())
    }

    @Test
    fun restartOnlyRestoresPresentationAndClearingPreservesTheWithdrawalRules() = runTest {
        val initial = store()
        initial.author(account) { owner() }
        val text = owned.readText()
        listOf("original-must-never-appear", "bio", "region", "isOwner", "privacy", "totals", "following", "handle").forEach {
            assertFalse(text.contains(it))
        }
        assertTrue(owned.length() in 1..131_072L)
        assertTrue(StorageFiles(files.root, files.root, files.root).reading(Meter()) >= owned.length())
        val restored = store()
        restored.prime()
        assertNotNull(restored.now(account)?.avatar)
        assertFalse(restored.matches(owner()))
        val elsewhere = store("production")
        elsewhere.prime()
        assertNull(elsewhere.now(account))
        val changed = owner().copy(avatar = null, background = null)
        restored.author(account) { changed }
        val latest = store()
        latest.prime()
        assertEquals(changed.displayName, latest.now(account)?.name)
        assertNull(latest.now(account)?.background)
        assertNull(latest.now(account)?.avatar)
        val snapshots = ReaderSnapshotStore({ owned.parentFile!! }, StandardTestDispatcher(testScheduler))
        assertTrue(snapshots.clearContent())
        assertFalse(owned.exists())
    }

    @Test
    fun anUnchangedAnswerRenewsMemoryAndRewritesTheFileOnlyWhenDueOrChanged() = runTest {
        val display = store()
        display.author(other) { profile(other) }
        val first = owned.readText()
        now += 60_000
        display.author(other) { profile(other) }
        assertEquals(first, owned.readText())
        assertEquals(now, display.now(other)?.fetched)
        now += 30L * 60 * 1000
        display.author(other) { profile(other) }
        assertFalse(first == owned.readText())
        val renewed = owned.readText()
        now += 60_000
        display.author(other) { profile(other, "改名") }
        assertFalse(renewed == owned.readText())
        val reopened = store()
        reopened.prime()
        assertEquals("改名", reopened.now(other)?.name)
    }

    @Test
    fun appliedAnswersExtendTheLoadedRowsWithoutRereadingTheFileButNeverReviveAClearedOne() = runTest {
        val display = store()
        display.prime()
        display.author(other) { profile(other) }
        // Only a writer outside this cache could change the file. The loaded rows stay the base.
        owned.writeText("{}")
        display.author(account) { owner() }
        val reopened = store()
        reopened.prime()
        assertNotNull(reopened.now(other))
        assertNotNull(reopened.now(account))
        assertTrue(ReaderSnapshotStore({ owned.parentFile!! }, StandardTestDispatcher(testScheduler)).clearContent(false))
        assertFalse(owned.exists())
        now += 60_000
        display.author(account) { owner() }
        val cleared = store()
        cleared.prime()
        assertNull(cleared.now(other))
        assertNotNull(cleared.now(account))
    }

    @Test
    fun anInterruptedReplacementOrTamperedRenditionCannotRestoreAnOlderPicture() = runTest {
        val cache = store()
        cache.author(account) { owner() }
        val body = owned.readText()
        owned.writeText(body.replace("avatar-128", "avatar-128?unexpected"))
        val corrupted = store()
        corrupted.prime()
        assertNull(corrupted.now(account))
        owned.writeText(body)
        owned.resolveSibling(PORTRAIT_FILE + "1.tmp").writeText("partial")
        val reopened = store()
        reopened.prime()
        assertNull(reopened.now(account))
    }

    @Test
    fun noRenewalOnReadTimeoutClockReversalOrIdentityChange() = runTest {
        val display = store()
        display.author(account) { owner() }
        val readAt = now
        now += DISPLAY_LIFETIME - 1
        runCatching { display.author(account) { throw ReadingRequestException(ReadingFailure.NETWORK) } }
        assertNotNull(display.now(account))
        now++
        assertNull(display.now(account))
        now = readAt - 1
        assertNull(display.now(account))
        now = readAt
        identity = identity.copy(accountId = other, revision = 2L)
        assertNull(display.now(account))
        identity = identity.copy(accountId = account, revision = 3L)
        assertNull(display.now(account))
    }

    @Test
    fun aPendingReadCannotOverwriteBlockOrReappearAfterRefusal() = runTest {
        val display = store()
        display.author(other) { profile(other) }
        val gate = CompletableDeferred<Unit>()
        val late = async {
            display.author(other) {
                withContext(NonCancellable) { gate.await() }
                profile(other, "old")
            }
        }
        runCurrent()
        display.forget(other)
        assertNull(display.now(other))
        gate.complete(Unit)
        runCurrent()
        assertTrue(late.isCancelled)
        val reopened = store()
        reopened.prime()
        assertNull(reopened.now(other))
        reopened.author(other) { profile(other) }
        runCatching { reopened.author(other) { throw ReadingRequestException(403) } }
        assertNull(reopened.now(other))
        val afterRefusal = store()
        afterRefusal.prime()
        assertNull(afterRefusal.now(other))
    }

    @Test
    fun aPostAndOpenProfileShareOneRequestWhileTheLocalAvatarIsAlreadyVisible() = runTest {
        store().author(other) { profile(other, "之前", avatar = media("avatar-128")) }
        val cache = store()
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val sources = object : ProfileSources by FakeProfileSources() {
            override val displays = cache
            override suspend fun author(authorId: String): AuthorProfile = cache.author(authorId) {
                calls++
                gate.await()
                profile(authorId, "最新")
            }
        }
        val posts = PostReads(FakeCommunitySources(), backgroundScope, profiles = { sources })
        posts.readAuthor(other)
        val opened = async { sources.author(other) }
        val early = async { posts.author(other).first { it is PostAuthor.Known } }
        runCurrent()
        assertTrue(early.isCompleted)
        val preview = early.await() as PostAuthor.Known
        assertEquals("之前", preview.name)
        assertNotNull(preview.avatar)
        assertEquals(1, calls)
        gate.complete(Unit)
        runCurrent()
        assertEquals("最新", opened.await().displayName)
        assertEquals(PostAuthor.Known("最新", null, null), posts.authorNow(other))
    }

    @Test
    fun aBadgeAnsweredWhileTheIdentityIsCheckingStillShowsOnThePost() = runTest {
        identity = identity.copy(status = IdentityStatus.CHECKING)
        val cache = store()
        val sources = object : ProfileSources by FakeProfileSources() {
            override val displays = cache
            override suspend fun badge(authorId: String) = cache.badge(authorId) { profile(authorId, "检查中").badge() }
        }
        val posts = PostReads(FakeCommunitySources(), backgroundScope, profiles = { sources })
        posts.readAuthor(other)
        runCurrent()
        // The unconfirmed reader reads around the display store, so only this reader's memory holds it.
        assertNull(cache.now(other))
        assertEquals(PostAuthor.Known("检查中", null, null), posts.authorNow(other))
        posts.clear()
        assertEquals(PostAuthor.Pending, posts.authorNow(other))
    }

    @Test
    fun aBadgeWhoseRequestKeyChangesInFlightIsReadOnceMoreForThePost() = runTest {
        val cache = store()
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val sources = object : ProfileSources by FakeProfileSources() {
            override val displays = cache
            override suspend fun badge(authorId: String) = cache.badge(authorId) {
                calls++
                if (calls == 1) gate.await()
                profile(authorId, "前台复查后").badge()
            }
        }
        val posts = PostReads(FakeCommunitySources(), backgroundScope, profiles = { sources })
        posts.readAuthor(other)
        runCurrent()
        // Returning to the foreground re-checks the identity while the badge is in flight.
        identity = identity.copy(sequence = identity.sequence + 1)
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(PostAuthor.Known("前台复查后", null, null), posts.authorNow(other))
    }
}
