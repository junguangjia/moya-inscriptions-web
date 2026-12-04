package com.artvenn.reading.media

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min

// The durable avatar save (A2b ruling 23, B31), ported from apps/web/features/authors/avatar-save.ts
// (`useAvatarSave`: the intent record, the upload → bind → read-back → delete steps, the guards,
// the backoff, the definitive rejections and 重试保存). The app keeps the record and its PNG in
// app-private storage (not the credential store) and resumes the save after the first frame, on
// return to the foreground and when connectivity returns, while in the foreground.

/** A definitive refusal, stored in the record until 重试保存 clears it. */
public enum class AvatarSaveRejection {
    /** 409: 头像未更换：保存状态冲突，请重新选择照片。 */
    CONFLICT,

    /** 403, 413 or 422: 头像未更换：服务器未接受图像，请重新选择照片。 */
    NOT_ACCEPTED,
}

/**
 * One account's avatar intent (`PendingAvatar` without its PNG, which the store keeps beside the
 * record). [uploadId] is the upload's `x-request-id` and [saveId] the bind's `requestId`; both
 * stay the same across retries, so the Backend replays a committed step. Holds no credential.
 */
public data class AvatarSaveIntent(
    public val accountId: String,
    public val uploadId: String,
    public val saveId: String,
    public val mediaId: String? = null,
    public val rejection: AvatarSaveRejection? = null,
)

/** The global avatar status line (the app shows each through its string resource). */
public enum class AvatarSaveMessage {
    /** 正在保存头像，回到应用后会继续。 (A2b ruling 28) */
    PENDING,

    /** 头像保存等待网络恢复，回到应用后会自动继续。 (A2b ruling 28) */
    WAITING_FOR_NETWORK,

    /** 头像未更换：保存状态冲突，请重新选择照片。 (with 重试保存) */
    CONFLICT,

    /** 头像未更换：服务器未接受图像，请重新选择照片。 (with 重试保存) */
    NOT_ACCEPTED,

    /** 无法读取本机头像保存记录，请检查设备存储。 (A2b ruling 28) */
    UNREADABLE_RECORD,
}

/** `AvatarSaveState`: [failed] shows 重试保存. */
public data class AvatarSaveStatus(
    public val accountId: String,
    public val message: AvatarSaveMessage,
    public val failed: Boolean,
)

/** Why 保存头像 did not start (shown in the editor). */
public enum class AvatarSaveRefusal {
    /** 正在确认账户，请稍后保存 */
    ACCOUNT_UNCONFIRMED,

    /** 已有头像正在保存，请等待完成 */
    ALREADY_SAVING,

    /** 本机存储不可用，尚未开始保存。请释放设备存储空间后重试。 (A2b ruling 28) */
    STORAGE_UNAVAILABLE,
}

/** The outcome of 保存头像. */
public sealed interface AvatarSaveStart {
    /** Recorded before any request; the editor closes and [status] shows. */
    public data class Started(public val intent: AvatarSaveIntent, public val status: AvatarSaveStatus) : AvatarSaveStart

    public data class Refused(public val refusal: AvatarSaveRefusal) : AvatarSaveStart
}

/** The outcome of one [AvatarSaveRunner.run]. */
public sealed interface AvatarSaveRun {
    /** No intent for the account: no status line. */
    public data object Idle : AvatarSaveRun

    /** Another run is under way for this runner: nothing changes. */
    public data object Busy : AvatarSaveRun

    /** The record changed under the run (a new intent, or it was removed): this run's result is dropped. */
    public data object Superseded : AvatarSaveRun

    /**
     * Saved and the record deleted: 「头像已更换」 when [selectedIsCurrent], else
     * 「保存已确认，当前头像已在其他设备更新。」 (A2b ruling 28). [avatarId] is the read-back's avatar.
     */
    public data class Saved(public val selectedIsCurrent: Boolean, public val avatarId: String?) : AvatarSaveRun

    /**
     * Not finished: show [status]. When [retryAfterMillis] is set the app runs again after that
     * delay (the Web's backoff); null waits for the next trigger (account confirmation, the end of a
     * hold, 重试保存).
     */
    public data class Pending(public val status: AvatarSaveStatus?, public val retryAfterMillis: Long?) : AvatarSaveRun
}

/**
 * The app's record store, serialized by the app. [read] throws when the record exists but cannot
 * be read. [create] writes the record and its PNG together; [delete] removes both.
 */
public interface AvatarSaveStore {
    public suspend fun read(accountId: String): AvatarSaveIntent?
    public suspend fun create(intent: AvatarSaveIntent, png: ByteArray)
    public suspend fun update(intent: AvatarSaveIntent)
    public suspend fun delete(accountId: String)
}

/**
 * The requests, each carrying the account's assertion. A failure the Backend answered throws
 * [AvatarSaveRequestException] with its status; anything else thrown is a request without an answer.
 */
public interface AvatarSaveRequests {
    /** `uploadOwnedMedia` with the intent's PNG and `x-request-id` = [AvatarSaveIntent.uploadId]; returns the media id. */
    public suspend fun upload(intent: AvatarSaveIntent): String

    /** `changeOwnAvatar` `{requestId: saveId, mediaId}`. */
    public suspend fun bind(saveId: String, mediaId: String)

    /** `readAuthor` for the account: the read-back's avatar id, or null without one. */
    public suspend fun readAvatarId(accountId: String): String?
}

/** A Backend answer with a failure [status]. The message names only the status. */
public class AvatarSaveRequestException(public val status: Int) : Exception("Avatar save request failed: $status")

/** The account and hold state the guards read at each step. */
public interface AvatarSaveGuard {
    /** Whether [accountId] is the confirmed current account (no check failure, no other account). */
    public fun isCurrent(accountId: String): Boolean

    /**
     * True while an identity check is under way or a session hold is active: no save starts and
     * none is scheduled; one under way stops before its next request.
     */
    public fun isPaused(): Boolean
}

public object AvatarSaveBackoff {
    public const val BASE_MS: Long = 2000
    public const val MAX_MS: Long = 30000

    /** min(30000, 2000 · 2^min(n, 4)): 2, 4, 8, 16, 30, 30 … s. */
    public fun delayMillis(attempt: Int): Long = min(MAX_MS, BASE_MS shl min(attempt.coerceAtLeast(0), 4))

    /** The definitive rejections: no automatic retry. */
    public val REJECTION_STATUSES: Set<Int> = setOf(403, 409, 413, 422)

    public fun rejectionFor(status: Int): AvatarSaveRejection? = when (status) {
        409 -> AvatarSaveRejection.CONFLICT
        403, 413, 422 -> AvatarSaveRejection.NOT_ACCEPTED
        else -> null
    }
}

/** One account's pending intent. */
public class AvatarSaveRunner(
    private val store: AvatarSaveStore,
    private val requests: AvatarSaveRequests,
    private val guard: AvatarSaveGuard,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val running = AtomicBoolean(false)
    private val attempts = AtomicInteger(0)

    /** The status line for [accountId] from its record, without running. */
    public suspend fun status(accountId: String): AvatarSaveStatus? {
        val intent = try {
            store.read(accountId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return AvatarSaveStatus(accountId, AvatarSaveMessage.UNREADABLE_RECORD, failed = true)
        } ?: return null
        return statusOf(intent)
    }

    /**
     * 保存头像: records a new intent with fresh ids before any request. Refused while the account
     * is not confirmed, while another intent is pending (a rejected one is replaced), or when the
     * store fails.
     */
    public suspend fun begin(accountId: String?, png: ByteArray): AvatarSaveStart {
        if (accountId == null || guard.isPaused() || !guard.isCurrent(accountId)) {
            return AvatarSaveStart.Refused(AvatarSaveRefusal.ACCOUNT_UNCONFIRMED)
        }
        val intent = AvatarSaveIntent(accountId, uploadId = newId(), saveId = newId())
        try {
            val existing = store.read(accountId)
            if (existing != null && existing.rejection == null) return AvatarSaveStart.Refused(AvatarSaveRefusal.ALREADY_SAVING)
            store.create(intent, png)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return AvatarSaveStart.Refused(AvatarSaveRefusal.STORAGE_UNAVAILABLE)
        }
        attempts.set(0)
        return AvatarSaveStart.Started(intent, AvatarSaveStatus(accountId, AvatarSaveMessage.PENDING, failed = false))
    }

    /** 重试保存: clears the rejection, keeps both ids, resets the backoff and runs. */
    public suspend fun retry(accountId: String): AvatarSaveRun {
        if (guard.isPaused() || !guard.isCurrent(accountId)) return AvatarSaveRun.Pending(status(accountId), null)
        try {
            val intent = store.read(accountId) ?: return AvatarSaveRun.Idle
            store.update(intent.copy(rejection = null))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return AvatarSaveRun.Pending(status(accountId), null)
        }
        attempts.set(0)
        return run(accountId)
    }

    /** Runs the pending intent of [accountId] to its next stop. */
    public suspend fun run(accountId: String): AvatarSaveRun {
        val pending = try {
            store.read(accountId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return AvatarSaveRun.Pending(AvatarSaveStatus(accountId, AvatarSaveMessage.UNREADABLE_RECORD, failed = true), null)
        } ?: return AvatarSaveRun.Idle
        val shown = statusOf(pending)
        if (pending.rejection != null) return AvatarSaveRun.Pending(shown, null)
        if (!running.compareAndSet(false, true)) return AvatarSaveRun.Busy
        try {
            if (guard.isPaused()) return AvatarSaveRun.Pending(shown, null)
            if (!guard.isCurrent(accountId)) return AvatarSaveRun.Pending(shown, nextDelay())
            return steps(accountId, pending)
        } finally {
            running.set(false)
        }
    }

    private suspend fun steps(accountId: String, start: AvatarSaveIntent): AvatarSaveRun {
        var pending = start
        try {
            check(accountId, pending)
            val mediaId = pending.mediaId ?: requests.upload(pending).also { id ->
                check(accountId, pending)
                pending = pending.copy(mediaId = id)
                store.update(pending)
            }
            check(accountId, pending)
            requests.bind(pending.saveId, mediaId)
            check(accountId, pending)
            val avatarId = requests.readAvatarId(accountId)
            check(accountId, pending)
            store.delete(accountId)
            attempts.set(0)
            return AvatarSaveRun.Saved(selectedIsCurrent = avatarId == mediaId, avatarId = avatarId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return failed(accountId, pending, e)
        }
    }

    private suspend fun failed(accountId: String, pending: AvatarSaveIntent, error: Exception): AvatarSaveRun {
        val stored = try {
            store.read(accountId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        // A replacement intent (or none) now owns the record: never restore the stale one.
        if (stored == null || stored.saveId != pending.saveId) return AvatarSaveRun.Superseded
        val rejection = (error as? AvatarSaveRequestException)?.let { AvatarSaveBackoff.rejectionFor(it.status) }
        if (rejection != null && !guard.isCurrent(accountId)) {
            // The answer outlived the confirmed account: record nothing, confirm the account again.
            return AvatarSaveRun.Pending(statusOf(stored), nextDelay())
        }
        if (rejection != null) {
            try {
                store.update(stored.copy(rejection = rejection))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the original intent.
            }
            return AvatarSaveRun.Pending(statusOf(stored.copy(rejection = rejection)), null)
        }
        return AvatarSaveRun.Pending(AvatarSaveStatus(accountId, AvatarSaveMessage.WAITING_FOR_NETWORK, failed = false), nextDelay())
    }

    /** Before and after every request: the same confirmed account, no hold, the same intent. */
    private suspend fun check(accountId: String, pending: AvatarSaveIntent) {
        // The Web throws a 401 here, which is a transient failure (scheduled again).
        if (!guard.isCurrent(accountId) || guard.isPaused()) throw AvatarSaveRequestException(401)
        if (store.read(accountId)?.saveId != pending.saveId) throw SupersededException()
    }

    private fun nextDelay(): Long = AvatarSaveBackoff.delayMillis(attempts.getAndIncrement())

    private fun statusOf(intent: AvatarSaveIntent): AvatarSaveStatus = when (intent.rejection) {
        null -> AvatarSaveStatus(intent.accountId, AvatarSaveMessage.PENDING, failed = false)
        AvatarSaveRejection.CONFLICT -> AvatarSaveStatus(intent.accountId, AvatarSaveMessage.CONFLICT, failed = true)
        AvatarSaveRejection.NOT_ACCEPTED -> AvatarSaveStatus(intent.accountId, AvatarSaveMessage.NOT_ACCEPTED, failed = true)
    }

    private class SupersededException : Exception("Avatar save superseded")
}
