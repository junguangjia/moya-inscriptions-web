package com.artvenn.reading.media

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The durable avatar save, ported from the avatar-save cases of
 * apps/web/features/authors/avatar-session.test.tsx and author-session-hold.test.tsx ("pauses a
 * pending avatar save while held and resumes it on release"). The editor, dialog and focus cases
 * belong to the app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AvatarSaveTest {
    private val owner = "user-00000000000000000000000000000001"
    private val other = "user-00000000000000000000000000000002"
    private val media = "user-media-00000000000000000000000000000001"
    private val png = byteArrayOf(1, 2, 3)

    private class Store : AvatarSaveStore {
        val records = mutableMapOf<String, AvatarSaveIntent>()
        val pngs = mutableMapOf<String, ByteArray>()
        var failReads = false
        var failWrites = false
        override suspend fun read(accountId: String): AvatarSaveIntent? {
            if (failReads) error("unreadable")
            return records[accountId]
        }
        override suspend fun create(intent: AvatarSaveIntent, png: ByteArray) {
            if (failWrites) error("full")
            records[intent.accountId] = intent
            pngs[intent.accountId] = png
        }
        override suspend fun update(intent: AvatarSaveIntent) {
            if (failWrites) error("full")
            records[intent.accountId] = intent
        }
        override suspend fun delete(accountId: String) {
            records.remove(accountId)
            pngs.remove(accountId)
        }
    }

    private inner class Requests : AvatarSaveRequests {
        val uploads = mutableListOf<String>()
        val binds = mutableListOf<Pair<String, String>>()
        var reads = 0
        var upload: suspend (AvatarSaveIntent) -> String = { media }
        var bind: suspend (String, String) -> Unit = { _, _ -> }
        var avatar: String? = media
        override suspend fun upload(intent: AvatarSaveIntent): String {
            uploads += intent.uploadId
            return upload.invoke(intent)
        }
        override suspend fun bind(saveId: String, mediaId: String) {
            binds += saveId to mediaId
            bind.invoke(saveId, mediaId)
        }
        override suspend fun readAvatarId(accountId: String): String? {
            reads += 1
            return avatar
        }
    }

    private class Guard(var current: String?, var paused: Boolean = false) : AvatarSaveGuard {
        override fun isCurrent(accountId: String): Boolean = current == accountId
        override fun isPaused(): Boolean = paused
    }

    private var ids = 0
    private val store = Store()
    private val requests = Requests()
    private val guard = Guard(owner)
    private val runner = AvatarSaveRunner(store, requests, guard) { "00000000-0000-4000-8000-${(++ids).toString().padStart(12, '0')}" }

    private suspend fun started(): AvatarSaveIntent = assertIs<AvatarSaveStart.Started>(runner.begin(owner, png)).intent

    @Test
    fun backsOffFromTwoToThirtySeconds() {
        assertEquals(listOf(2000L, 4000L, 8000L, 16000L, 30000L, 30000L, 30000L), (0..6).map(AvatarSaveBackoff::delayMillis))
        assertEquals(setOf(403, 409, 413, 422), AvatarSaveBackoff.REJECTION_STATUSES)
    }

    @Test
    fun recordsTheIntentBeforeAnyRequestThenUploadsBindsReadsBackAndDeletes() = runTest {
        val start = runner.begin(owner, png)
        assertIs<AvatarSaveStart.Started>(start)
        assertEquals(AvatarSaveStatus(owner, AvatarSaveMessage.PENDING, failed = false), start.status)
        assertEquals(start.intent, store.records[owner])
        assertContentEquals(png, store.pngs[owner])
        assertTrue(requests.uploads.isEmpty())
        val run = runner.run(owner)
        assertEquals(AvatarSaveRun.Saved(selectedIsCurrent = true, avatarId = media), run)
        assertEquals(listOf(start.intent.uploadId), requests.uploads)
        assertEquals(listOf(start.intent.saveId to media), requests.binds)
        assertEquals(1, requests.reads)
        assertNull(store.records[owner])
        assertNull(store.pngs[owner])
        assertEquals(AvatarSaveRun.Idle, runner.run(owner))
    }

    @Test
    fun reportsAnotherCurrentAvatarAfterTheReadBack() = runTest {
        started()
        requests.avatar = "user-media-00000000000000000000000000000009"
        assertEquals(AvatarSaveRun.Saved(selectedIsCurrent = false, avatarId = requests.avatar), runner.run(owner))
    }

    // "waits for same-owner … then saves" and the save-time refusals.
    @Test
    fun refusesToStartWithoutAConfirmedAccountOrWhileAnotherSaveIsPending() = runTest {
        guard.current = null
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.ACCOUNT_UNCONFIRMED), runner.begin(owner, png))
        guard.current = other
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.ACCOUNT_UNCONFIRMED), runner.begin(owner, png))
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.ACCOUNT_UNCONFIRMED), runner.begin(null, png))
        guard.current = owner
        guard.paused = true
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.ACCOUNT_UNCONFIRMED), runner.begin(owner, png))
        guard.paused = false
        started()
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.ALREADY_SAVING), runner.begin(owner, png))
        assertTrue(store.records.isNotEmpty() && requests.uploads.isEmpty())
    }

    @Test
    fun refusesToStartWhenTheStoreFails() = runTest {
        store.failWrites = true
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.STORAGE_UNAVAILABLE), runner.begin(owner, png))
        store.failWrites = false
        store.failReads = true
        assertEquals(AvatarSaveStart.Refused(AvatarSaveRefusal.STORAGE_UNAVAILABLE), runner.begin(owner, png))
        assertEquals(AvatarSaveStatus(owner, AvatarSaveMessage.UNREADABLE_RECORD, failed = true), runner.status(owner))
        val run = assertIs<AvatarSaveRun.Pending>(runner.run(owner))
        assertEquals(AvatarSaveMessage.UNREADABLE_RECORD, run.status?.message)
        assertNull(run.retryAfterMillis)
    }

    // "restores a Save after full provider unmount/reload during %s" (upload and bind).
    @Test
    fun resumesAnInterruptedUploadWithTheSameUploadId() = runTest {
        val intent = started()
        requests.upload = { error("connection reset") }
        val failed = assertIs<AvatarSaveRun.Pending>(runner.run(owner))
        assertEquals(AvatarSaveStatus(owner, AvatarSaveMessage.WAITING_FOR_NETWORK, failed = false), failed.status)
        assertEquals(2000L, failed.retryAfterMillis)
        assertEquals(4000L, assertIs<AvatarSaveRun.Pending>(runner.run(owner)).retryAfterMillis)
        requests.upload = { media }
        assertIs<AvatarSaveRun.Saved>(runner.run(owner))
        assertEquals(List(3) { intent.uploadId }, requests.uploads)
        // The backoff starts again after a save.
        started()
        requests.upload = { error("offline") }
        assertEquals(2000L, assertIs<AvatarSaveRun.Pending>(runner.run(owner)).retryAfterMillis)
    }

    @Test
    fun resumesAnInterruptedBindWithoutUploadingAgain() = runTest {
        val intent = started()
        requests.bind = { _, _ -> throw AvatarSaveRequestException(503) }
        assertIs<AvatarSaveRun.Pending>(runner.run(owner))
        assertEquals(media, store.records[owner]?.mediaId)
        requests.bind = { _, _ -> }
        assertIs<AvatarSaveRun.Saved>(runner.run(owner))
        assertEquals(listOf(intent.uploadId), requests.uploads)
        assertEquals(List(2) { intent.saveId to media }, requests.binds)
    }

    // "records a conflict without retrying, keeps the pending image and reads no profile".
    @Test
    fun recordsAConflictWithoutRetryingKeepsTheImageAndReadsNoProfile() = runTest {
        started()
        requests.bind = { _, _ -> throw AvatarSaveRequestException(409) }
        val run = assertIs<AvatarSaveRun.Pending>(runner.run(owner))
        assertEquals(AvatarSaveStatus(owner, AvatarSaveMessage.CONFLICT, failed = true), run.status)
        assertNull(run.retryAfterMillis)
        assertEquals(0, requests.reads)
        assertEquals(AvatarSaveRejection.CONFLICT, store.records[owner]?.rejection)
        assertContentEquals(png, store.pngs[owner])
        // A later trigger sends nothing.
        assertIs<AvatarSaveRun.Pending>(runner.run(owner))
        assertEquals(1, requests.binds.size)
        assertEquals(AvatarSaveStatus(owner, AvatarSaveMessage.CONFLICT, failed = true), runner.status(owner))
    }

    // "retries a definitive upload rejection with the retained crop and request IDs", and 重试保存 after a conflict.
    @Test
    fun retriesADefinitiveRejectionWithTheSameIds() = runTest {
        for (status in listOf(403, 413, 422)) {
            store.records.clear()
            requests.uploads.clear()
            val intent = started()
            requests.upload = { throw AvatarSaveRequestException(status) }
            val run = assertIs<AvatarSaveRun.Pending>(runner.run(owner))
            assertEquals(AvatarSaveMessage.NOT_ACCEPTED, run.status?.message)
            requests.upload = { media }
            assertIs<AvatarSaveRun.Saved>(runner.retry(owner))
            assertEquals(List(2) { intent.uploadId }, requests.uploads)
        }
        val intent = started()
        requests.bind = { _, _ -> throw AvatarSaveRequestException(409) }
        runner.run(owner)
        requests.bind = { _, _ -> }
        assertIs<AvatarSaveRun.Saved>(runner.retry(owner))
        assertEquals(intent.saveId to media, requests.binds.last())
    }

    @Test
    fun aRejectedIntentIsReplacedByANewSave() = runTest {
        val first = started()
        requests.bind = { _, _ -> throw AvatarSaveRequestException(409) }
        runner.run(owner)
        val second = started()
        assertTrue(second.saveId != first.saveId && second.uploadId != first.uploadId)
        assertNull(store.records[owner]?.rejection)
    }

    // "invalidates an old upload after a confirmed %s and never binds it" (switch and sign-out).
    @Test
    fun neverBindsAnUploadThatOutlivedTheAccount() = runTest {
        for (next in listOf(other, null)) {
            store.records.clear()
            requests.binds.clear()
            guard.current = owner
            started()
            val answer = CompletableDeferred<String>()
            requests.upload = { answer.await() }
            val run = async { runner.run(owner) }
            runCurrent()
            guard.current = next
            answer.complete(media)
            val result = assertIs<AvatarSaveRun.Pending>(run.await())
            assertEquals(AvatarSaveMessage.WAITING_FOR_NETWORK, result.status?.message)
            assertTrue(requests.binds.isEmpty())
            assertNull(store.records[owner]?.mediaId)
        }
    }

    // "does not overwrite another tab's replacement intent after a delayed conflict".
    @Test
    fun aDelayedConflictNeverOverwritesAReplacementIntent() = runTest {
        started()
        val conflict = CompletableDeferred<Unit>()
        requests.bind = { _, _ ->
            conflict.await()
            throw AvatarSaveRequestException(409)
        }
        val run = async { runner.run(owner) }
        runCurrent()
        val replacement = AvatarSaveIntent(owner, "00000000-0000-4000-8000-000000000002", "00000000-0000-4000-8000-000000000003")
        store.records[owner] = replacement
        conflict.complete(Unit)
        assertEquals(AvatarSaveRun.Superseded, run.await())
        assertEquals(replacement, store.records[owner])
    }

    // "rearms account confirmation when a delayed conflict overlaps a failed session refresh".
    @Test
    fun aConflictForAnUnconfirmedAccountIsNotRecordedAndConfirmsAgain() = runTest {
        started()
        val conflict = CompletableDeferred<Unit>()
        requests.bind = { _, _ ->
            conflict.await()
            throw AvatarSaveRequestException(409)
        }
        val run = async { runner.run(owner) }
        runCurrent()
        guard.current = null
        conflict.complete(Unit)
        val result = assertIs<AvatarSaveRun.Pending>(run.await())
        assertEquals(AvatarSaveMessage.PENDING, result.status?.message)
        assertEquals(2000L, result.retryAfterMillis)
        assertNull(store.records[owner]?.rejection)
        guard.current = owner
        requests.bind = { _, _ -> }
        assertIs<AvatarSaveRun.Saved>(runner.run(owner))
    }

    // "pauses a pending avatar save while held and resumes it on release", and a check under way.
    @Test
    fun waitsWhilePausedAndBacksOffForAnotherAccount() = runTest {
        started()
        guard.paused = true
        val paused = assertIs<AvatarSaveRun.Pending>(runner.run(owner))
        assertEquals(AvatarSaveStatus(owner, AvatarSaveMessage.PENDING, failed = false), paused.status)
        assertNull(paused.retryAfterMillis)
        assertTrue(requests.uploads.isEmpty())
        guard.paused = false
        guard.current = other
        assertEquals(2000L, assertIs<AvatarSaveRun.Pending>(runner.run(owner)).retryAfterMillis)
        assertTrue(requests.uploads.isEmpty())
        guard.current = owner
        assertIs<AvatarSaveRun.Saved>(runner.run(owner))
    }

    @Test
    fun aHoldDuringTheRunStopsBeforeTheNextRequest() = runTest {
        val intent = started()
        requests.upload = {
            guard.paused = true
            media
        }
        val run = assertIs<AvatarSaveRun.Pending>(runner.run(owner))
        assertEquals(AvatarSaveMessage.WAITING_FOR_NETWORK, run.status?.message)
        assertTrue(requests.binds.isEmpty())
        // The answer arrived under the hold: it is not recorded, and the upload is replayed by its id.
        assertNull(store.records[owner]?.mediaId)
        guard.paused = false
        requests.upload = { media }
        assertIs<AvatarSaveRun.Saved>(runner.run(owner))
        assertEquals(List(2) { intent.uploadId }, requests.uploads)
    }

    @Test
    fun runsOneSaveAtATime() = runTest {
        started()
        val answer = CompletableDeferred<String>()
        requests.upload = { answer.await() }
        val first = async { runner.run(owner) }
        runCurrent()
        assertEquals(AvatarSaveRun.Busy, runner.run(owner))
        answer.complete(media)
        assertIs<AvatarSaveRun.Saved>(first.await())
        assertEquals(1, requests.uploads.size)
    }

    @Test
    fun keepsNoCredentialOrImageInItsText() {
        val intent = AvatarSaveIntent(owner, "00000000-0000-4000-8000-000000000011", "00000000-0000-4000-8000-000000000012")
        assertTrue(listOf("credential", "token", "png").none { intent.toString().contains(it, ignoreCase = true) })
        assertEquals("Avatar save request failed: 422", AvatarSaveRequestException(422).message)
    }
}
