package com.artvenn.app.data

import com.artvenn.app.catalog.modelScope
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.media.AvatarSaveIntent
import com.artvenn.reading.media.AvatarSaveMessage
import com.artvenn.reading.media.AvatarSaveRefusal
import com.artvenn.reading.media.AvatarSaveRejection
import com.artvenn.reading.media.AvatarSaveRequestException
import com.artvenn.reading.media.AvatarSaveRequests
import com.artvenn.reading.media.AvatarSaveStart
import com.artvenn.reading.media.AvatarSaveStatus
import com.artvenn.reading.media.AvatarSaveStore
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The durable avatar save in the app (A2b ruling 23, B31) with avatar-save.ts as the oracle: the
 * pending line, a transient failure retried with the backoff while in the foreground, a definitive
 * rejection, 重试保存 with the same ids, the success and its read-back, and the account rules.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AvatarSavesTest {
    private val owner = "user-" + "a".repeat(32)
    private val other = "user-" + "b".repeat(32)
    private val media = "user-media-" + "1".repeat(32)
    private val png = byteArrayOf(1, 2, 3)

    private val identity = MutableStateFlow(state(owner, IdentityStatus.CONFIRMED))
    private val store = MemoryStore()
    private val requests = ScriptedRequests()
    private var foreground = true
    private val statuses = CopyOnWriteArrayList<AvatarSaveStatus?>()
    private val saved = CopyOnWriteArrayList<Pair<String, Boolean>>()
    private val ids = AtomicInteger()

    private fun state(accountId: String?, status: IdentityStatus, sequence: Long = 1) =
        IdentityState(accountId, accountId?.let { AccountProfile(it, "owner", "主人甲") }, status, revision = 1, sequence = sequence)

    private fun TestScope.saves() = AvatarSaves(
        store = store,
        requests = requests,
        identity = identity,
        scope = modelScope(),
        isForeground = { foreground },
        onStatus = { statuses += it },
        onSaved = { account, current -> saved += account to current },
        newId = { "00000000-0000-4000-8000-" + ids.incrementAndGet().toString().padStart(12, '0') },
    ).also {
        it.start()
        runCurrent()
    }

    @Test
    fun nothingRunsBeforeTheFirstFrameAndAGuestHasNoStatus() = runTest {
        store.records[owner] = AvatarSaveIntent(owner, "u", "s") to png
        val saves = AvatarSaves(store, requests, identity, modelScope(), { foreground })
        runCurrent()
        assertTrue("no request before start", requests.calls.isEmpty())
        assertNull(saves.status.value)
        identity.value = state(null, IdentityStatus.GUEST)
        saves.start()
        runCurrent()
        assertNull(saves.status.value)
        assertTrue(requests.calls.isEmpty())
    }

    @Test
    fun saveRecordsTheIntentBeforeAnyRequestThenUploadsBindsAndReadsBack() = runTest {
        val saves = saves()
        requests.avatarId = media
        val start = saves.begin(png)
        assertTrue(start is AvatarSaveStart.Started)
        start as AvatarSaveStart.Started
        assertEquals("the intent was stored first", png, store.records.getValue(owner).second)
        assertEquals(AvatarSaveMessage.PENDING, saves.status.value?.message)
        assertTrue(saves.saving.value)
        runCurrent()
        assertEquals(listOf("upload:${start.intent.uploadId}", "bind:${start.intent.saveId}:$media", "read:$owner"), requests.calls.toList())
        assertNull("the record is deleted", store.records[owner])
        assertNull(saves.status.value)
        assertFalse(saves.saving.value)
        assertEquals(listOf(owner to true), saved.toList())
    }

    @Test
    fun aReadBackShowingAnotherAvatarSaysItChangedElsewhere() = runTest {
        val saves = saves()
        requests.avatarId = "user-media-" + "9".repeat(32)
        saves.begin(png)
        runCurrent()
        assertEquals(listOf(owner to false), saved.toList())
    }

    @Test
    fun aTransientFailureWaitsForTheNetworkAndRetriesWithTheBackoff() = runTest {
        val saves = saves()
        requests.uploadFailures += IOException("offline")
        requests.uploadFailures += AvatarSaveRequestException(503)
        requests.avatarId = media
        saves.begin(png)
        runCurrent()
        assertEquals(AvatarSaveMessage.WAITING_FOR_NETWORK, saves.status.value?.message)
        assertFalse(saves.status.value!!.failed)
        assertTrue("still saving: the entry stays disabled", saves.saving.value)
        assertEquals(1, requests.uploads.get())
        advanceTimeBy(1_999)
        runCurrent()
        assertEquals(1, requests.uploads.get())
        advanceTimeBy(1)
        runCurrent()
        assertEquals("the first retry after 2 s", 2, requests.uploads.get())
        // The second retry is due 4 s after the first one (at 6 s).
        advanceTimeBy(3_999)
        runCurrent()
        assertEquals(2, requests.uploads.get())
        advanceTimeBy(1)
        runCurrent()
        assertEquals("the next after 4 s", 3, requests.uploads.get())
        assertEquals(listOf(owner to true), saved.toList())
        val uploadIds = requests.calls.filter { it.startsWith("upload:") }.distinct()
        assertEquals("every attempt keeps the upload id", 1, uploadIds.size)
    }

    @Test
    fun noRetryIsScheduledInTheBackgroundAndTheForegroundResumes() = runTest {
        val saves = saves()
        requests.uploadFailures += IOException("offline")
        saves.begin(png)
        runCurrent()
        foreground = false
        saves.pause()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, requests.uploads.get())
        foreground = true
        saves.resume()
        runCurrent()
        assertEquals(2, requests.uploads.get())
    }

    @Test
    fun aDefinitiveRejectionStopsAndRetrySaveKeepsBothIds() = runTest {
        val saves = saves()
        requests.bindFailures += AvatarSaveRequestException(409)
        requests.avatarId = media
        val start = saves.begin(png) as AvatarSaveStart.Started
        runCurrent()
        val status = saves.status.value!!
        assertEquals(AvatarSaveMessage.CONFLICT, status.message)
        assertTrue(status.failed)
        assertFalse("a failed save enables the entry again", saves.saving.value)
        assertEquals(AvatarSaveRejection.CONFLICT, store.records.getValue(owner).first.rejection)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals("no automatic retry after a rejection", 1, requests.binds.get())
        saves.retry()
        runCurrent()
        assertEquals(2, requests.binds.get())
        assertEquals("the upload is not repeated", 1, requests.uploads.get())
        assertEquals(listOf("bind:${start.intent.saveId}:$media", "bind:${start.intent.saveId}:$media"), requests.calls.filter { it.startsWith("bind") })
        assertNull(saves.status.value)
    }

    @Test
    fun theOtherRejectionsReadAsNotAccepted() = runTest {
        for (code in listOf(403, 413, 422)) {
            store.records.clear()
            requests.uploadFailures.clear()
            requests.uploadFailures += AvatarSaveRequestException(code)
            val saves = saves()
            saves.begin(png)
            runCurrent()
            assertEquals("status $code", AvatarSaveMessage.NOT_ACCEPTED, saves.status.value?.message)
        }
    }

    @Test
    fun saveIsRefusedWhileUnconfirmedOrWhileAnotherSaveIsPending() = runTest {
        identity.value = state(owner, IdentityStatus.CHECKING)
        val saves = saves()
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.ACCOUNT_UNCONFIRMED), saves.begin(png))
        identity.value = state(owner, IdentityStatus.CONFIRMED)
        runCurrent()
        store.records[owner] = AvatarSaveIntent(owner, "u", "s") to png
        requests.uploadFailures += IOException("offline")
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.ALREADY_SAVING), saves.begin(png))
        store.failWrites = true
        store.records.clear()
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.STORAGE_UNAVAILABLE), saves.begin(png))
    }

    @Test
    fun thePendingIntentResumesWhenTheAccountIsConfirmedAndBelongsToItsAccount() = runTest {
        store.records[owner] = AvatarSaveIntent(owner, "00000000-0000-4000-8000-0000000000aa", "00000000-0000-4000-8000-0000000000bb") to png
        identity.value = state(owner, IdentityStatus.CHECKING)
        requests.avatarId = media
        val saves = saves()
        assertEquals(AvatarSaveMessage.PENDING, saves.status.value?.message)
        assertTrue("paused while checking", requests.calls.isEmpty())
        identity.value = state(owner, IdentityStatus.CONFIRMED, sequence = 2)
        runCurrent()
        assertEquals("upload:00000000-0000-4000-8000-0000000000aa", requests.calls.first())
        assertNull(saves.status.value)
        // Another account shows no line for this one.
        store.records[owner] = AvatarSaveIntent(owner, "u2", "s2") to png
        identity.value = state(other, IdentityStatus.CONFIRMED, sequence = 3)
        runCurrent()
        assertNull(saves.status.value)
    }

    @Test
    fun anUnreadableRecordSaysSo() = runTest {
        store.unreadable = true
        val saves = saves()
        assertEquals(AvatarSaveMessage.UNREADABLE_RECORD, saves.status.value?.message)
        assertTrue(saves.status.value!!.failed)
    }

    @Test
    fun theStatusReachesTheFeedbackBar() = runTest {
        val saves = saves()
        requests.uploadFailures += AvatarSaveRequestException(422)
        saves.begin(png)
        runCurrent()
        assertEquals(AvatarSaveMessage.NOT_ACCEPTED, statuses.last()?.message)
    }

    @Test
    fun aRefusedAvatarRequestReachesTheProductAccessWatcher() = runTest {
        val reported = CopyOnWriteArrayList<Throwable>()
        var status = 403
        // The transport's own refusal stands in for a Backend answer of [status].
        val refusing = PublicAvatarSaveRequests(
            transport = { throw PublicApiFailure(status, null) },
            png = { png },
            reportRefusal = { reported += it },
        )
        val upload = runCatching { refusing.upload(AvatarSaveIntent(owner, "u", "s")) }.exceptionOrNull()
        assertEquals(403, (upload as AvatarSaveRequestException).status)
        val bind = runCatching { refusing.bind("s", media) }.exceptionOrNull()
        assertEquals(403, (bind as AvatarSaveRequestException).status)
        assertEquals(listOf(403, 403), reported.map { (it as PublicApiFailure).status })
        // Other failures stay the avatar save's own.
        status = 500
        assertEquals(500, (runCatching { refusing.bind("s", media) }.exceptionOrNull() as AvatarSaveRequestException).status)
        assertEquals(2, reported.size)
    }

    private class MemoryStore : AvatarSaveStore {
        val records = LinkedHashMap<String, Pair<AvatarSaveIntent, ByteArray>>()
        var unreadable = false
        var failWrites = false

        override suspend fun read(accountId: String): AvatarSaveIntent? {
            if (unreadable) throw IOException("unreadable")
            return records[accountId]?.first
        }

        override suspend fun create(intent: AvatarSaveIntent, png: ByteArray) {
            if (failWrites) throw IOException("full")
            records[intent.accountId] = intent to png
        }

        override suspend fun update(intent: AvatarSaveIntent) {
            val existing = records[intent.accountId] ?: throw IOException("missing")
            records[intent.accountId] = intent to existing.second
        }

        override suspend fun delete(accountId: String) {
            records.remove(accountId)
        }
    }

    private inner class ScriptedRequests : AvatarSaveRequests {
        val calls = CopyOnWriteArrayList<String>()
        val uploads = AtomicInteger()
        val binds = AtomicInteger()
        val uploadFailures = ArrayDeque<Exception>()
        val bindFailures = ArrayDeque<Exception>()
        var avatarId: String? = null

        override suspend fun upload(intent: AvatarSaveIntent): String {
            uploads.incrementAndGet()
            calls += "upload:${intent.uploadId}"
            uploadFailures.removeFirstOrNull()?.let { throw it }
            return media
        }

        override suspend fun bind(saveId: String, mediaId: String) {
            binds.incrementAndGet()
            calls += "bind:$saveId:$mediaId"
            bindFailures.removeFirstOrNull()?.let { throw it }
        }

        override suspend fun readAvatarId(accountId: String): String? {
            calls += "read:$accountId"
            return avatarId
        }
    }
}
