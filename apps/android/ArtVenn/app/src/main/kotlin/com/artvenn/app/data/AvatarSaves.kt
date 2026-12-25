package com.artvenn.app.data

import com.artvenn.model.AvatarUpdate
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.media.AvatarSaveGuard
import com.artvenn.reading.media.AvatarSaveIntent
import com.artvenn.reading.media.AvatarSaveRejection
import com.artvenn.reading.media.AvatarSaveRequestException
import com.artvenn.reading.media.AvatarSaveRequests
import com.artvenn.reading.media.AvatarSaveRun
import com.artvenn.reading.media.AvatarSaveRunner
import com.artvenn.reading.media.AvatarSaveStart
import com.artvenn.reading.media.AvatarSaveStatus
import com.artvenn.reading.media.AvatarSaveStore
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The durable avatar save in the app (A2b ruling 23, B31): the record store in app-private files
// (never the credential store: it holds no credential), the requests over the session transport,
// and the controller that drives core-reading's AvatarSaveRunner for the current account: after
// the first frame, on every return to the foreground, when connectivity returns while in the
// foreground and when the account is confirmed, with the Web's backoff between attempts
// (apps/web/features/authors/avatar-save.ts `useAvatarSave`).

/**
 * One intent per account under [directory] (`filesDir/avatar-save/`): `<account>.json` (the ids,
 * the media id once uploaded and a definitive rejection) beside `<account>.png`. Each file is
 * written atomically (a temporary file, then a rename) on [io]; one lock serializes the store.
 * [read] throws when a record exists but cannot be read.
 */
class FileAvatarSaveStore(private val directory: () -> File, private val io: CoroutineDispatcher) : AvatarSaveStore {
    private val lock = Mutex()

    @Serializable
    private data class Record(
        val accountId: String,
        val uploadId: String,
        val saveId: String,
        val mediaId: String? = null,
        val rejection: String? = null,
    )

    override suspend fun read(accountId: String): AvatarSaveIntent? = withContext(io) {
        lock.withLock {
            val record = recordFile(accountId)
            if (!record.exists()) return@withLock null
            val stored = json.decodeFromString(Record.serializer(), record.readText())
            if (stored.accountId != accountId || !pngFile(accountId).isFile) throw IOException("avatar record unreadable")
            AvatarSaveIntent(
                accountId = stored.accountId,
                uploadId = stored.uploadId,
                saveId = stored.saveId,
                mediaId = stored.mediaId,
                rejection = when (stored.rejection) {
                    null -> null
                    CONFLICT -> AvatarSaveRejection.CONFLICT
                    else -> AvatarSaveRejection.NOT_ACCEPTED
                },
            )
        }
    }

    override suspend fun create(intent: AvatarSaveIntent, png: ByteArray) {
        withContext(io) {
            lock.withLock {
                val dir = directory()
                if (!dir.isDirectory && !dir.mkdirs()) throw IOException("no avatar directory")
                writeAtomically(pngFile(intent.accountId), png)
                writeRecord(intent)
            }
        }
    }

    override suspend fun update(intent: AvatarSaveIntent) {
        withContext(io) {
            lock.withLock {
                if (!recordFile(intent.accountId).exists()) throw IOException("no avatar record")
                writeRecord(intent)
            }
        }
    }

    override suspend fun delete(accountId: String) {
        withContext(io) {
            lock.withLock {
                recordFile(accountId).delete()
                pngFile(accountId).delete()
            }
        }
    }

    internal suspend fun eraseDeleted(accountId: String): Boolean {
        delete(accountId)
        return withContext(io) { !recordFile(accountId).exists() && !pngFile(accountId).exists() }
    }

    /** The intent's PNG, for the upload. */
    suspend fun png(accountId: String): ByteArray = withContext(io) { lock.withLock { pngFile(accountId).readBytes() } }

    private fun writeRecord(intent: AvatarSaveIntent) {
        val record = Record(
            accountId = intent.accountId,
            uploadId = intent.uploadId,
            saveId = intent.saveId,
            mediaId = intent.mediaId,
            rejection = when (intent.rejection) {
                null -> null
                AvatarSaveRejection.CONFLICT -> CONFLICT
                AvatarSaveRejection.NOT_ACCEPTED -> NOT_ACCEPTED
            },
        )
        writeAtomically(recordFile(intent.accountId), json.encodeToString(Record.serializer(), record).toByteArray())
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            temp.delete()
            throw IOException("avatar record not written")
        }
    }

    private fun recordFile(accountId: String): File = File(directory(), "${checked(accountId)}.json")

    private fun pngFile(accountId: String): File = File(directory(), "${checked(accountId)}.png")

    /** Only the published account grammar names a file. */
    private fun checked(accountId: String): String {
        if (!ACCOUNT.matches(accountId)) throw IOException("unexpected account")
        return accountId
    }

    companion object {
        private val ACCOUNT = Regex("^user-[0-9a-f]{32}$")
        private const val CONFLICT = "conflict"
        private const val NOT_ACCEPTED = "not_accepted"
        private val json = Json { ignoreUnknownKeys = true }

        fun directory(filesDir: File): File = File(filesDir, "avatar-save")
    }
}

/**
 * The avatar requests over the session transport, each asserting the confirmed account (ruling 8):
 * the upload with `x-request-id` = the intent's upload id, the bind with its save id, the read-back
 * with the session. A Backend answer with a failure status becomes an
 * [AvatarSaveRequestException]; a write refused before it was sent (no confirmed account) reads as
 * the Web's 401 while confirming, which is retried. A 403 also reaches the product access watcher
 * through [reportRefusal] (N16), as the profile and background requests do.
 */
class PublicAvatarSaveRequests(
    private val transport: () -> SessionTransport,
    private val png: suspend (String) -> ByteArray,
    private val reportRefusal: (Throwable) -> Unit = {},
) : AvatarSaveRequests {
    override suspend fun upload(intent: AvatarSaveIntent): String = request {
        val bytes = png(intent.accountId)
        transport().write { client, credential, account ->
            if (account != intent.accountId) throw AvatarSaveRequestException(UNAUTHENTICATED)
            client.uploadOwnedMedia(bytes, intent.uploadId, credential, account).id
        }
    }

    override suspend fun bind(saveId: String, mediaId: String) {
        request { transport().write { client, credential, account -> client.changeOwnAvatar(AvatarUpdate(saveId, mediaId), credential, account) } }
    }

    override suspend fun readAvatarId(accountId: String): String? =
        request { transport().reading { client, credential -> client.author(accountId, credential) } }.avatar?.id

    private suspend fun <T> request(block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: PublicApiFailure) {
        if (failure.status == FORBIDDEN) reportRefusal(failure)
        throw AvatarSaveRequestException(failure.status)
    } catch (_: SessionRequired) {
        throw AvatarSaveRequestException(UNAUTHENTICATED)
    }

    private companion object {
        const val UNAUTHENTICATED = 401
        const val FORBIDDEN = 403
    }
}

/**
 * The current account's avatar save. [status] is the status line of the current account's intent
 * (null without one); [saving] is true while it is pending and has not failed (the 更换头像 entry is
 * disabled and 切换账号 names 头像仍在保存). Nothing runs before [start] (the first frame); from then
 * on [resume] runs the intent (on return to the foreground and when connectivity returns, while in
 * the foreground), an account confirmation resumes it, and a transient failure is retried after
 * the Web's backoff while the app stays in the foreground. A completed save reaches [onSaved] and
 * [saved]. Runs on [scope] (the main thread in the app); the store and requests switch threads
 * themselves.
 */
class AvatarSaves(
    private val store: AvatarSaveStore,
    private val requests: AvatarSaveRequests,
    private val identity: StateFlow<IdentityState>,
    private val scope: CoroutineScope,
    private val isForeground: () -> Boolean,
    private val onStatus: (AvatarSaveStatus?) -> Unit = {},
    private val onSaved: (accountId: String, selectedIsCurrent: Boolean) -> Unit = { _, _ -> },
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutableStatus = MutableStateFlow<AvatarSaveStatus?>(null)
    private val mutableSaving = MutableStateFlow(false)
    private val savedEvents = MutableSharedFlow<String>(extraBufferCapacity = SAVED_BUFFER)
    private val runners = HashMap<String, AvatarSaveRunner>()
    private var retryJob: Job? = null
    private var started = false
    private var shownAccount: String? = null

    val status: StateFlow<AvatarSaveStatus?> = mutableStatus.asStateFlow()
    val saving: StateFlow<Boolean> = mutableSaving.asStateFlow()

    /** The accounts whose save completed (the registration step reads its avatar again). */
    val saved: SharedFlow<String> = savedEvents.asSharedFlow()

    private val guard = object : AvatarSaveGuard {
        override fun isCurrent(accountId: String): Boolean = identity.value.confirmedAccountId == accountId

        override fun isPaused(): Boolean = identity.value.checking
    }

    /** The first frame is on screen: the current account's intent is read and resumed. */
    fun start() {
        if (started) return
        started = true
        scope.launch { identity.collect(::onIdentity) }
    }

    /** Return to the foreground, or connectivity regained while in the foreground. */
    fun resume() {
        if (!started || !isForeground()) return
        val accountId = identity.value.accountId ?: return
        scope.launch { drive(accountId) { it.run(accountId) } }
    }

    /** The app left the foreground: no retry is scheduled until it returns. */
    fun pause() {
        retryJob?.cancel()
    }

    /**
     * 保存头像: records the intent before any request, then runs it. Refused while the account is
     * not confirmed, while another save is pending, or when the store fails.
     */
    suspend fun begin(png: ByteArray): AvatarSaveStart {
        val accountId = identity.value.confirmedAccountId
        val start = runnerFor(accountId ?: UNCONFIRMED).begin(accountId, png)
        if (start is AvatarSaveStart.Started) {
            show(start.intent.accountId, start.status)
            scope.launch { drive(start.intent.accountId) { it.run(start.intent.accountId) } }
        }
        return start
    }

    /** 重试保存: the rejection clears and the same ids run again. */
    fun retry() {
        val accountId = identity.value.accountId ?: return
        scope.launch { drive(accountId) { it.retry(accountId) } }
    }

    private suspend fun onIdentity(state: IdentityState) {
        val accountId = state.accountId
        if (accountId != shownAccount) {
            retryJob?.cancel()
            shownAccount = accountId
            show(accountId, if (accountId == null) null else runnerFor(accountId).status(accountId))
        }
        // A confirmation resumes the intent; the run is its own job, so the identity keeps flowing.
        if (accountId != null && state.confirmedAccountId == accountId && isForeground()) {
            scope.launch { drive(accountId) { it.run(accountId) } }
        }
    }

    private suspend fun drive(accountId: String, step: suspend (AvatarSaveRunner) -> AvatarSaveRun) {
        val runner = runnerFor(accountId)
        val result = step(runner)
        when (result) {
            AvatarSaveRun.Idle -> show(accountId, null)
            AvatarSaveRun.Busy -> Unit
            AvatarSaveRun.Superseded -> show(accountId, runner.status(accountId))
            is AvatarSaveRun.Saved -> {
                show(accountId, null)
                onSaved(accountId, result.selectedIsCurrent)
                savedEvents.tryEmit(accountId)
            }
            is AvatarSaveRun.Pending -> {
                show(accountId, result.status)
                result.retryAfterMillis?.let { schedule(accountId, it) }
            }
        }
    }

    private fun schedule(accountId: String, delayMillis: Long) {
        retryJob?.cancel()
        if (!isForeground()) return
        retryJob = scope.launch {
            delay(delayMillis)
            if (isForeground() && identity.value.accountId == accountId) drive(accountId) { it.run(accountId) }
        }
    }

    /** Shows [status] when it belongs to the current account. */
    private fun show(accountId: String?, status: AvatarSaveStatus?) {
        if (accountId != identity.value.accountId) return
        mutableStatus.value = status
        mutableSaving.value = status != null && !status.failed
        onStatus(status)
    }

    private fun runnerFor(accountId: String): AvatarSaveRunner =
        runners.getOrPut(accountId) { AvatarSaveRunner(store, requests, guard, newId) }

    private companion object {
        const val SAVED_BUFFER = 4
        const val UNCONFIRMED = ""
    }
}
