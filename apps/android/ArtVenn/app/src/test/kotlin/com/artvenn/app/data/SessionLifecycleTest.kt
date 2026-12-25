package com.artvenn.app.data

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.RequestIdentity
import com.artvenn.app.publishing.publishingActor
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.ReaderIdentity
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AccountsView
import com.artvenn.reading.account.AccountRow
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.SignOutAllDecision
import com.artvenn.reading.account.SignOutCurrentResult
import com.artvenn.reading.account.SwitchResult
import com.artvenn.reading.social.FavoriteMergeNotice
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The session lifecycle in the shell (A2b rulings 2 to 4, 11, 12 and 15; B10, B13, B15 to B18):
 * nothing before the first frame, the identity check and pending sign-outs after it, the resets of
 * a switch, a sign-out and an added account (what is cleared and what is kept), the silent guest
 * after a refused account, the revision bus and the device favorites merge with its notices.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionLifecycleTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val backend = AccountsBackend()
    private val graph = graphOn(backend)
    private val transport get() = graph.sessionTransportHandle.value
    private val lifecycle get() = graph.sessionLifecycle

    private val first = AccountProfile(FIRST_ID, "first", "甲")
    private val second = AccountProfile(SECOND_ID, "second", "乙")
    private val work = ContentTarget(ContentTargetType.WORK, "work-" + "d".repeat(32))

    private fun signIn(profile: AccountProfile, value: String, kind: SignInKind = SignInKind.ORDINARY) = runBlocking {
        transport.completeSignIn(SessionGrant(SessionCredential(value, EXPIRES), profile), kind, emptySet())
    }

    private fun start() {
        lifecycle.afterFirstFrame()
        settle { transport.identity.value.status != IdentityStatus.CHECKING }
    }

    /** Runs the main looper until the IO work and the main-thread reactions are done. */
    private fun settle(condition: () -> Boolean = { true }) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        var quiet = 0
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) quiet++ else quiet = 0
            if (quiet >= QUIET_ROUNDS) return
            Thread.sleep(STEP_MS)
        }
        throw AssertionError("Timed out")
    }

    private fun seedCaches(identity: String) {
        val reader = File(context.filesDir, "reader/$identity").apply { mkdirs() }
        File(reader, ReaderSnapshotStore.DISCOVER_FILE).writeText("{}")
        File(reader, ReaderSnapshotStore.INSCRIPTIONS_FILE).writeText("{}")
        File(reader, ReaderSnapshotStore.DETAILS_DIRECTORY).mkdirs()
        File(reader, "${ReaderSnapshotStore.DETAILS_DIRECTORY}/entry.json").writeText("{}")
        File(reader, ReaderSnapshotStore.HISTORY_FILE).writeText("[]")
        File(context.cacheDir, "images/$identity").apply { mkdirs() }.resolve("image").writeText("x")
    }

    private fun contentKept(identity: String): Boolean = File(context.filesDir, "reader/$identity/${ReaderSnapshotStore.DISCOVER_FILE}").exists()

    private fun historyKept(identity: String): Boolean = File(context.filesDir, "reader/$identity/${ReaderSnapshotStore.HISTORY_FILE}").exists()

    private fun imagesKept(identity: String): Boolean = File(context.cacheDir, "images/$identity/image").exists()

    @Test
    fun nothingRunsBeforeTheFirstFrameAndTheCheckFollowsIt() {
        signIn(first, SYNTHETIC_FIRST_VALUE)
        settle()
        assertTrue("No identity check before the first frame", backend.calls(ME).isEmpty())
        start()
        settle { backend.calls(ME).isNotEmpty() }
        assertEquals("Bearer $SYNTHETIC_FIRST_VALUE", backend.calls(ME).single().authorization)
        assertEquals(IdentityStatus.CONFIRMED, transport.identity.value.status)
        assertEquals(FIRST_ID, graph.readerIdentity)
    }

    @Test
    fun aSameAccountRecheckBumpsNoRevisionButAnIdentityChangeDoes() {
        start()
        val start = graph.revisions.revision.value
        signIn(first, SYNTHETIC_FIRST_VALUE)
        settle { transport.identity.value.status == IdentityStatus.CONFIRMED }
        val afterSignIn = graph.revisions.revision.value
        assertTrue("The identity change bumped the revision", afterSignIn > start)
        // Return to the foreground: the same account re-checked, the revision kept (ruling 15).
        graph.setForeground(false)
        graph.setForeground(true)
        settle { backend.calls(ME).size == 2 }
        assertEquals(afterSignIn, graph.revisions.revision.value)
    }

    // r12 F2: withdrawing a work (only-me or deleted) is targeted, not a broad Discover revalidation.
    @Test
    fun aWithdrawnWorkLeavesTheListsWithoutABroadRevalidationOrBump() {
        start()
        signIn(first, SYNTHETIC_FIRST_VALUE)
        settle { transport.identity.value.status == IdentityStatus.CONFIRMED && graph.readerIdentity == FIRST_ID }
        backend.answers["/v1/community/publishing/works/${work.id}/visibility"] =
            200 to """{"visibility":"self","workId":"${work.id}"}"""
        val revalidations = graph.revisions.revalidations.value
        val revision = graph.revisions.revision.value
        val content = graph.revisions.contentRevision.value
        val actor = checkNotNull(transport.identity.value.publishingActor())
        val refused = runBlocking {
            coroutineScope {
                val next = async(start = CoroutineStart.UNDISPATCHED) { graph.revisions.refusedWorks.first() }
                graph.publishingSourcesHandle.value.management
                    .visibility(actor, work.id, PublishingVisibility.SELF, RequestIdentity.next())
                withTimeout(WAIT_MS) { next.await() }
            }
        }
        assertEquals(work.id, refused)
        assertEquals(revalidations, graph.revisions.revalidations.value)
        assertEquals(revision, graph.revisions.revision.value)
        assertEquals(content, graph.revisions.contentRevision.value)
    }

    @Test
    fun aGuestSignInReturnsWithoutAResetAndBindsTheReaderIdentity() {
        start()
        seedCaches(ReaderIdentity.GUEST)
        signIn(first, SYNTHETIC_FIRST_VALUE)
        settle { transport.identity.value.status == IdentityStatus.CONFIRMED }
        assertNull("Ruling 5: the opener keeps its state", lifecycle.resets.value)
        assertEquals(FIRST_ID, graph.readerIdentity)
        // The guest's caches are not an account's: they stay.
        assertTrue(contentKept(ReaderIdentity.GUEST))
    }

    @Test
    fun anAddedAccountResetsToTheAccountsPageAndClearsTheLeavingAccountsCachesOnly() {
        signIn(first, SYNTHETIC_FIRST_VALUE)
        start()
        seedCaches(FIRST_ID)
        signIn(second, SYNTHETIC_SECOND_VALUE, SignInKind.ADD)
        settle { lifecycle.resets.value != null && !contentKept(FIRST_ID) }
        assertEquals(SessionReset(1, ResetLanding.ACCOUNTS), lifecycle.resets.value)
        assertEquals(SECOND_ID, graph.readerIdentity)
        assertFalse("First pages and Details leave", File(context.filesDir, "reader/$FIRST_ID/${ReaderSnapshotStore.DETAILS_DIRECTORY}").exists())
        assertFalse("Its images leave", imagesKept(FIRST_ID))
        assertTrue("Its history stays", historyKept(FIRST_ID))
    }

    @Test
    fun aSwitchResetsToDiscoverAndTheSwitchedAccountIsChecked() {
        signIn(first, SYNTHETIC_FIRST_VALUE)
        signIn(second, SYNTHETIC_SECOND_VALUE, SignInKind.ADD)
        start()
        seedCaches(SECOND_ID)
        val before = backend.calls(ME).size
        assertTrue(runBlocking { transport.switchTo(FIRST_ID) } is SwitchResult.Switched)
        settle { lifecycle.resets.value != null && !contentKept(SECOND_ID) && transport.identity.value.status == IdentityStatus.CONFIRMED }
        assertEquals(SessionReset(1, ResetLanding.DISCOVER), lifecycle.resets.value)
        assertEquals(FIRST_ID, graph.readerIdentity)
        assertTrue(historyKept(SECOND_ID))
        // The target check, then the identity check of the new current account.
        assertEquals(listOf("Bearer $SYNTHETIC_FIRST_VALUE", "Bearer $SYNTHETIC_FIRST_VALUE"), backend.calls(ME).drop(before).map { it.authorization })
    }

    @Test
    fun aSignOutResetsToDiscoverAsAGuestAndKeepsTheDeviceFavorites() {
        signIn(first, SYNTHETIC_FIRST_VALUE)
        runBlocking { graph.snapshotsFor(ReaderIdentity.GUEST).updateFavorites { it.with(work, true) } }
        backend.merge = { 503 to "{}" }
        start()
        settle { graph.contentActionsHandle.isInitialized() && graph.contentActionsHandle.value.feedback.value.merge != null }
        seedCaches(FIRST_ID)
        assertEquals(SignOutCurrentResult.SIGNED_OUT, runBlocking { transport.signOutCurrent(FIRST_ID) })
        settle { lifecycle.resets.value != null && !contentKept(FIRST_ID) }
        assertEquals(SessionReset(1, ResetLanding.DISCOVER), lifecycle.resets.value)
        assertEquals(ReaderIdentity.GUEST, graph.readerIdentity)
        assertEquals(FIRST_ID, backend.calls(SIGN_OUT).single().assertion)
        assertEquals(listOf(work), runBlocking { graph.snapshotsFor(ReaderIdentity.GUEST).readFavorites().targets })
        assertTrue(historyKept(FIRST_ID))
    }

    @Test
    fun aPartialSignOutAllResetsWithItsOneTimeNotice() {
        signIn(first, SYNTHETIC_FIRST_VALUE)
        signIn(second, SYNTHETIC_SECOND_VALUE, SignInKind.ADD)
        start()
        backend.signOutStatus[SYNTHETIC_FIRST_VALUE] = 503
        val shown = AccountsView(second, listOf(AccountRow.ready(first)))
        val decision = runBlocking { transport.signOutAll(shown) }
        assertTrue(decision is SignOutAllDecision.ResetSignedOut)
        settle { lifecycle.resets.value != null }
        assertEquals(listOf("甲"), lifecycle.notice.value?.names)
        lifecycle.noticeShown()
        assertNull(lifecycle.notice.value)
    }

    @Test
    fun aRefusedAccountBecomesAGuestSilentlyAndItsCredentialWaitsForItsSignOut() {
        signIn(first, SYNTHETIC_FIRST_VALUE)
        backend.refused += SYNTHETIC_FIRST_VALUE
        backend.signOutStatus[SYNTHETIC_FIRST_VALUE] = 503
        seedCaches(FIRST_ID)
        start()
        settle { transport.identity.value.accountId == null && !contentKept(FIRST_ID) }
        assertNull("Silently: no reset", lifecycle.resets.value)
        assertEquals(ReaderIdentity.GUEST, graph.readerIdentity)
        // Ruling 3: the credential waits for its sign-out, retried on the next return.
        val tries = backend.calls(SIGN_OUT).size
        assertTrue(tries >= 1)
        graph.setForeground(false)
        graph.setForeground(true)
        settle { backend.calls(SIGN_OUT).size > tries }
        assertEquals(setOf("Bearer $SYNTHETIC_FIRST_VALUE"), backend.calls(SIGN_OUT).map { it.authorization }.toSet())
    }

    @Test
    fun theMergeRunsAfterAConfirmedCheckAndAnnouncesItsRound() {
        runBlocking { graph.snapshotsFor(ReaderIdentity.GUEST).updateFavorites { it.with(work, true) } }
        signIn(first, SYNTHETIC_FIRST_VALUE)
        backend.merge = { 200 to """{"acknowledged":[{"type":"work","id":"${work.id}"}]}""" }
        val before = graph.revisions.revision.value
        start()
        settle { backend.calls(MERGE).isNotEmpty() && graph.contentActionsHandle.isInitialized() && graph.contentActionsHandle.value.feedback.value.merge != null }
        val call = backend.calls(MERGE).single()
        assertEquals("Bearer $SYNTHETIC_FIRST_VALUE", call.authorization)
        assertEquals(FIRST_ID, call.assertion)
        assertTrue(call.body!!.contains("\"expectedAccountId\":\"$FIRST_ID\""))
        assertEquals(FavoriteMergeNotice.MERGED, graph.contentActionsHandle.value.feedback.value.merge)
        assertTrue("Acknowledged favorites leave the device", runBlocking { graph.snapshotsFor(ReaderIdentity.GUEST).readFavorites().targets }.isEmpty())
        assertEquals("The round bumped the revision; the same-account check did not", before + 1, graph.revisions.revision.value)
    }

    @Test
    fun aFailedMergeOffersItsRetryWhichChecksAndMergesAgain() {
        runBlocking { graph.snapshotsFor(ReaderIdentity.GUEST).updateFavorites { it.with(work, true) } }
        signIn(first, SYNTHETIC_FIRST_VALUE)
        backend.merge = { 503 to "{}" }
        start()
        val actions = { graph.contentActionsHandle.value }
        settle { graph.contentActionsHandle.isInitialized() && actions().feedback.value.merge == FavoriteMergeNotice.FAILED }
        assertTrue(FavoriteMergeNotice.FAILED.offersRetry)
        val checks = backend.calls(ME).size
        backend.merge = { 200 to """{"acknowledged":[{"type":"work","id":"${work.id}"}]}""" }
        actions().retryMerge()
        settle { actions().feedback.value.merge == FavoriteMergeNotice.MERGED }
        assertEquals(checks + 1, backend.calls(ME).size)
        assertEquals(2, backend.calls(MERGE).size)
        // The replay keeps its request id (a reserved batch is replay-safe).
        val ids = backend.calls(MERGE).map { Regex("\"requestId\":\"([^\"]+)\"").find(it.body!!)!!.groupValues[1] }
        assertEquals(ids.first(), ids.last())
    }

    /** A read refused with 401 while the identity check still accepts the account. */
    private fun refusedRead() {
        backend.queue = { 401 to "{}" }
        val failure = runCatching {
            runBlocking { transport.read { client, credential -> client.serveDiscoverQueue(DiscoverQueueRequest(0, 12, emptyList()), credential) } }
        }.exceptionOrNull()
        assertEquals("The confirmed account is kept and the read fails", 401, (failure as PublicApiFailure).status)
    }

    private val acknowledgedWork get() = 200 to """{"acknowledged":[{"type":"work","id":"${work.id}"}]}"""

    @Test
    fun aConfirmingRecheckAfterA401StartsOneMerge() {
        runBlocking { graph.snapshotsFor(ReaderIdentity.GUEST).updateFavorites { it.with(work, true) } }
        signIn(first, SYNTHETIC_FIRST_VALUE)
        // The first check's run: nothing acknowledged, the favorite stays reserved.
        backend.merge = { 200 to """{"acknowledged":[]}""" }
        start()
        val actions = { graph.contentActionsHandle.value }
        settle { graph.contentActionsHandle.isInitialized() && actions().feedback.value.merge == FavoriteMergeNotice.PARTIAL }
        assertEquals(1, backend.calls(MERGE).size)
        val checks = backend.calls(ME).size
        backend.merge = { acknowledgedWork }
        // A read refused with 401: the transport's re-check confirms the account, not through check().
        refusedRead()
        settle { actions().feedback.value.merge == FavoriteMergeNotice.MERGED }
        assertEquals("One re-check", checks + 1, backend.calls(ME).size)
        assertEquals(IdentityStatus.CONFIRMED, transport.identity.value.status)
        assertEquals("The confirming re-check started exactly one run", 2, backend.calls(MERGE).size)
        assertTrue(runBlocking { graph.snapshotsFor(ReaderIdentity.GUEST).readFavorites().targets }.isEmpty())
    }

    @Test
    fun aRecheckDuringAMergeRunChainsItsRunWithoutOverlap() {
        runBlocking { graph.snapshotsFor(ReaderIdentity.GUEST).updateFavorites { it.with(work, true) } }
        signIn(first, SYNTHETIC_FIRST_VALUE)
        val release = CountDownLatch(1)
        val inFlight = AtomicInteger()
        val most = AtomicInteger()
        val calls = AtomicInteger()
        backend.merge = {
            most.accumulateAndGet(inFlight.incrementAndGet()) { a, b -> maxOf(a, b) }
            try {
                if (calls.incrementAndGet() == 1) {
                    release.await(WAIT_MS, TimeUnit.MILLISECONDS)
                    200 to """{"acknowledged":[]}"""
                } else {
                    acknowledgedWork
                }
            } finally {
                inFlight.decrementAndGet()
            }
        }
        start()
        settle { backend.calls(MERGE).size == 1 }
        val checks = backend.calls(ME).size
        // While the first run waits for its answer, a 401 re-check confirms the account again.
        refusedRead()
        settle { backend.calls(ME).size == checks + 1 && transport.identity.value.status == IdentityStatus.CONFIRMED }
        assertEquals("The second run waits for the first", 1, backend.calls(MERGE).size)
        release.countDown()
        val actions = { graph.contentActionsHandle.value }
        settle { graph.contentActionsHandle.isInitialized() && actions().feedback.value.merge == FavoriteMergeNotice.MERGED }
        assertEquals(2, backend.calls(MERGE).size)
        assertEquals("Runs never overlap", 1, most.get())
    }

    /** A Backend that answers `/v1/me` by the credential it carries. */
    class AccountsBackend : Interceptor {
        val seen = CopyOnWriteArrayList<SeenCall>()
        val refused: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val signOutStatus = ConcurrentHashMap<String, Int>()

        @Volatile
        var merge: () -> Pair<Int, String> = { 200 to """{"acknowledged":[]}""" }

        @Volatile
        var queue: () -> Pair<Int, String> = { 404 to "{}" }

        /** Scripted answers by path, ahead of the account routes. */
        val answers = ConcurrentHashMap<String, Pair<Int, String>>()

        fun calls(path: String): List<SeenCall> = seen.filter { it.path == path }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }
            val path = request.url.encodedPath
            val authorization = request.header("Authorization")
            seen += SeenCall(request.method, path, request.url.toString(), authorization, request.header("x-author-account"), body)
            val value = authorization?.removePrefix("Bearer ")
            val (status, text) = answers[path] ?: when (path) {
                ME -> when {
                    value in refused -> 401 to "{}"
                    value == SYNTHETIC_FIRST_VALUE -> 200 to """{"id":"$FIRST_ID","handle":"first","displayName":"甲"}"""
                    value == SYNTHETIC_SECOND_VALUE -> 200 to """{"id":"$SECOND_ID","handle":"second","displayName":"乙"}"""
                    else -> 401 to "{}"
                }
                SIGN_OUT -> (signOutStatus[value] ?: 204) to ""
                MERGE -> merge()
                QUEUE -> queue()
                else -> 404 to "{}"
            }
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("synthetic")
                .body(text.toResponseBody("application/json".toMediaType())).build()
        }
    }

    private companion object {
        const val FIRST_ID = "user-11111111111111111111111111111111"
        const val SECOND_ID = "user-22222222222222222222222222222222"
        const val SYNTHETIC_FIRST_VALUE = "synthetic_credentialFffffffffffffffffffffff"
        const val SYNTHETIC_SECOND_VALUE = "synthetic_credentialGgggggggggggggggggggggg"
        const val EXPIRES = "2026-12-10T00:00:00.000Z"
        const val MERGE = "/v1/community/favorites/merge"
        const val QUEUE = "/v1/community/discover/queue"
        const val WAIT_MS = 20_000L
        const val STEP_MS = 10L
        const val QUIET_ROUNDS = 5

        fun graphOn(backend: Interceptor): AppGraph {
            val context = ApplicationProvider.getApplicationContext<Application>()
            File(context.noBackupFilesDir, "credentials").deleteRecursively()
            File(context.filesDir, "reader").deleteRecursively()
            File(context.cacheDir, "images").deleteRecursively()
            val key = softwareKey()
            return AppGraph(
                context,
                NetworkConfig(backendOrigin = SESSION_BACKEND, allowCleartext = false, interceptors = listOf(backend)),
                credentialCipher = { KeystoreCredentialCipher { key } },
            )
        }
    }
}
