package com.artvenn.app.data

import com.artvenn.app.messages.ReadingStamp
import com.artvenn.model.AuthorPerson
import com.artvenn.model.AuthorWorkCard
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.CardMedia
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.NotificationItem
import com.artvenn.model.NotificationObservation
import com.artvenn.model.NotificationReason
import com.artvenn.model.PublicUserProfile
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecentListsTest {
    @get:Rule val files = TemporaryFolder()
    private val account = authorId('a')
    private val peer = authorId('b')
    private val login = IdentityState(account, null, IdentityStatus.CONFIRMED, 1L, 2L)
    private var identity = login
    private var entry = "first-login"
    private var now = ReadingStamp(1_000L, 1_700_000_000_000L, 4)
    private val cipher = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        .let { key -> KeystoreCredentialCipher { key } }
    private fun TestScope.store(onWrite: () -> Unit = {}, canStore: () -> Boolean = { true }) = RecentLists(
        File(files.root, "inbox/summaries"), "test", { identity }, { entry }, { true }, { now },
        cipher, backgroundScope, StandardTestDispatcher(testScheduler), onWrite = onWrite, canStore = canStore,
    )
    private val sample = ContentCard(ContentTarget(ContentTargetType.CATALOG, "record"), "示例文字",
        emptyList(), null, null, null, CardMedia("image", "https://example.invalid/image?size=2", 256, 256))
    private suspend fun RecentLists.cards() = read(ListSlot.FAVORITES, login, changes.value)?.rows?.cards

    @Test fun aRestartRequiresCurrentOnlineConfirmationAndTheSameLogin() = runTest {
        val active = store()
        active.fetch(ListSlot.FAVORITES, account, { ListPreview.cards(it) }) { listOf(sample) }
        runCurrent()
        val next = store()
        assertEquals(sample.title, next.cards()?.single()?.title)
        assertNull(next.cards()?.single()?.media)
        assertNull(next.read(ListSlot.LIKES, login, 0))
        assertFalse(files.root.walk().filter(File::isFile).any { it.readText().contains(sample.title) })
        identity = login.copy(status = IdentityStatus.UNAVAILABLE)
        assertNull(next.read(ListSlot.FAVORITES, identity, 0))
        identity = login.copy(accountId = peer)
        assertNull(next.read(ListSlot.FAVORITES, identity, 0))
        identity = login
        entry = "different-login"
        assertNull(next.cards())
        entry = "first-login"
        now = now.copy(elapsed = now.elapsed + 1_800_000, wall = now.wall + 1_800_000)
        assertNull(next.cards())
    }

    @Test fun anUnchangedRecentPageKeepsItsFileAndIsNotChargedAgain() = runTest {
        var writes = 0
        val active = store(onWrite = { writes++ })
        val file = File(files.root, "inbox/summaries/favorites")
        suspend fun refresh(rows: List<ContentCard>) {
            active.fetch(ListSlot.FAVORITES, account, { ListPreview.cards(it) }) { rows }
            runCurrent()
        }
        refresh(listOf(sample))
        val stored = file.readBytes()
        assertEquals(1, writes)
        now = now.copy(elapsed = now.elapsed + 60_000, wall = now.wall + 60_000)
        refresh(listOf(sample))
        assertEquals(1, writes)
        assertTrue(stored.contentEquals(file.readBytes()))
        assertEquals(1, active.cards()?.size)
        // Renew an unchanged page after five minutes, and always store a different one.
        now = now.copy(elapsed = now.elapsed + 300_000, wall = now.wall + 300_000)
        refresh(listOf(sample))
        assertEquals(2, writes)
        refresh(listOf(sample, sample.copy(target = ContentTarget(ContentTargetType.CATALOG, "second"))))
        assertEquals(3, writes)
        assertEquals(2, store().cards()?.size)
        // A retired slot is written again even when the answer matches the last write.
        active.invalidateCollection(favorites = true)
        runCurrent()
        refresh(listOf(sample, sample.copy(target = ContentTarget(ContentTargetType.CATALOG, "second"))))
        assertEquals(4, writes)
        assertEquals(2, store().cards()?.size)
    }

    @Test fun storagePressureStillDiscardsAnUnchangedPage() = runTest {
        var allowed = true
        val active = store(canStore = { allowed })
        val file = File(files.root, "inbox/summaries/favorites")
        active.fetch(ListSlot.FAVORITES, account, { ListPreview.cards(it) }) { listOf(sample) }
        runCurrent()
        assertTrue(file.isFile)
        allowed = false
        active.fetch(ListSlot.FAVORITES, account, { ListPreview.cards(it) }) { listOf(sample) }
        runCurrent()
        assertFalse(file.isFile)
    }

    @Test fun aLateAnswerCannotOverwriteWithdrawalOrClearing() = runTest {
        val active = store()
        val gate = CompletableDeferred<Unit>()
        val old = async { active.fetch(ListSlot.FAVORITES, account, { ListPreview.cards(it) }) { gate.await(); listOf(sample) } }
        runCurrent()
        active.fetch(ListSlot.FAVORITES, account, { ListPreview.cards(it) }) { emptyList<ContentCard>() }
        runCurrent()
        gate.complete(Unit)
        old.await()
        runCurrent()
        assertEquals(emptyList<ContentCard>(), store().cards())
        active.fetch(ListSlot.FAVORITES, account, { ListPreview.cards(it) }) { listOf(sample) }
        runCurrent()
        assertEquals(1, active.cards()?.size)
        runCatching {
            active.rememberFirstPage<List<ContentCard>>(ListSlot.FAVORITES, account, 2, { ListPreview.cards(it) }) {
                throw ReadingRequestException(403)
            }
        }
        assertNull(store().cards())
        active.fetch(ListSlot.FAVORITES, account, { ListPreview.cards(it) }) { listOf(sample) }
        active.clear()
        runCurrent()
        assertNull(store().cards())
    }

    @Test fun aPublicProfileOrLaterPageCannotPopulateTheOwnersList() = runTest {
        val active = store()
        val people = listOf(AuthorPerson(peer, "test-person", "合成", null))
        active.rememberFirstPage(ListSlot.FOLLOWERS, peer, 1, { ListPreview.people(it) }) { people }
        active.rememberFirstPage(ListSlot.FOLLOWERS, account, 2, { ListPreview.people(it) }) { people }
        runCurrent()
        assertNull(active.read(ListSlot.FOLLOWERS, identity, 0))
        active.rememberFirstPage(ListSlot.FOLLOWERS, account, 1, { ListPreview.people(it) }) { people }
        runCurrent()
        assertEquals(people, store().read(ListSlot.FOLLOWERS, identity, 0)?.rows?.people)
    }

    @Test fun activityPreviewHasNoObservationOrNavigationTarget() {
        val row = NotificationItem(
            "notification-" + "a".repeat(32), NotificationReason.LIKE, true,
            com.artvenn.model.DiscussionTarget(com.artvenn.model.DiscussionTargetType.WORK, "work-" + "c".repeat(32)), null,
            listOf(PublicUserProfile(peer, "actor-one", "甲")), 1, "摘要", "2026-12-04T00:00:00Z",
            true, NotificationObservation("synthetic-observation"),
        )
        val projection = ListPreview.activity(listOf(row, row.copy(available = false, text = "隐藏"), row.copy(target = null, text = "隐藏")))
        assertEquals(1, projection.activity.size)
        val saved = Json.encodeToString(ListPreview.serializer(), projection)
        assertTrue(saved.contains("摘要"))
        for (forbidden in listOf("synthetic-observation", "隐藏", peer, row.id, "actor-one", "unread")) {
            assertFalse(saved.contains(forbidden))
        }
    }

    @Test fun worksAreBoundToTheOwnerAndNeverCarryPrivateCoversOrLiveAuthority() = runTest {
        val active = store()
        val privateCard = sample.copy(
            authorId = account,
            target = ContentTarget(ContentTargetType.WORK, "one"),
            media = CardMedia("restricted", "/api/community/publishing/media/restricted/cover/base", 640, 640),
            live = true,
        )
        val publicCard = privateCard.copy(
            target = ContentTarget(ContentTargetType.WORK, "two"),
            media = CardMedia("public", "https://example.invalid/cover", 640, 640),
        )
        val rows = listOf(
            AuthorWorkCard(privateCard, 7L, false, true, PublishingVisibility.SELF, false),
            AuthorWorkCard(publicCard, 3L, true, false, PublishingVisibility.PUBLIC, true),
            AuthorWorkCard(privateCard.copy(authorId = peer), 1L, true, false),
            AuthorWorkCard(sample.copy(authorId = account), 1L, true, false),
        )
        active.rememberFirstPage(ListSlot.WORKS, account, 1, { ListPreview.works(account, it) }) { rows }
        runCurrent()
        val next = store()
        val preview = checkNotNull(next.read(ListSlot.WORKS, login, 0)).rows
        assertEquals(listOf("one", "two"), preview.cards.map { it.target.id })
        assertEquals(listOf(7L, 3L), preview.cards.map { it.mediaCount })
        assertNull(preview.cards.first().media)
        assertEquals(publicCard.media, preview.cards.last().media)
        assertTrue(preview.cards.all { it.gallery == null && it.live == null })
        val json = Json.encodeToString(ListPreview.serializer(), preview)
        assertFalse(json.contains("restricted") || json.contains("ownerVersion") || json.contains("publiclyVisible"))
        assertFalse(files.root.walk().filter(File::isFile).any { it.readText().contains(sample.title) })
        identity = login.copy(accountId = peer)
        assertNull(next.read(ListSlot.WORKS, identity, 0))
        identity = login.copy(status = IdentityStatus.CHECKING)
        assertNull(next.read(ListSlot.WORKS, identity, 0))
        identity = login
        entry = "new-login"
        assertNull(next.read(ListSlot.WORKS, login, 0))
        entry = "first-login"
        now = now.copy(elapsed = now.elapsed + 1_800_000, wall = now.wall + 1_800_000)
        assertNull(next.read(ListSlot.WORKS, login, 0))
    }

    @Test fun aLikeChangeDoesNotCancelAnUnrelatedWriteButAProfileRefusalClearsAllItsLists() = runTest {
        val active = store()
        val gate = CompletableDeferred<Unit>()
        val owner = async {
            active.fetch(ListSlot.WORKS, account, { ListPreview.cards(it) }) {
                gate.await()
                listOf(sample)
            }
        }
        for (slot in listOf(ListSlot.LIKES, ListSlot.FAVORITES)) {
            active.fetch(slot, account, { ListPreview.cards(it) }) { listOf(sample) }
        }
        runCurrent()
        active.invalidateCollection(favorites = false)
        gate.complete(Unit)
        owner.await()
        runCurrent()
        val next = store()
        assertNull(next.read(ListSlot.LIKES, login, 0))
        assertEquals(1, next.cards()?.size)
        assertEquals(1, next.read(ListSlot.WORKS, login, 0)?.rows?.cards?.size)
        next.denyProfile()
        assertNull(store().read(ListSlot.WORKS, login, 0))
        assertNull(store().cards())
    }
}
