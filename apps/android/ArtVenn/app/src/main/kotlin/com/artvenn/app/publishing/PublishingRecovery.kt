package com.artvenn.app.publishing

import android.util.AtomicFile
import com.artvenn.model.NewPublishingDraft
import com.artvenn.model.PublishingContent
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingSubmissionCommand
import com.artvenn.model.SavePublishingDraft
import com.artvenn.model.isPublishingDraftId
import com.artvenn.model.isThreadId
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class DraftOrigin(
    val id: String,
    val revision: Long,
    val baseRevisionId: String?,
    val workId: String? = null,
) {
    init { require(isPublishingDraftId(id) && revision >= 1L) }
}

@Serializable
internal data class PublishingJournal(
    val content: PublishingContent,
    val dirty: Boolean = false,
    val photos: List<LocalPublishingPhoto> = emptyList(),
    val coverPhotoKey: String? = null,
    val coverPhotoCrop: PublishingCrop? = null,
    val origin: DraftOrigin? = null,
    val sessionRequestId: String? = null,
    val sessionId: String? = null,
    val pendingCreate: NewPublishingDraft? = null,
    val pendingSnapshot: SavePublishingDraft? = null,
    val pendingSubmit: PublishingSubmissionCommand? = null,
    val threadId: String? = null,
    val albumOrder: List<String> = emptyList(),
) {
    init { require(threadId == null || isThreadId(threadId) && content.timelineEntryId == null) }
    val commandPending: Boolean get() = pendingCreate != null || pendingSnapshot != null || pendingSubmit != null

    override fun toString(): String = "PublishingJournal"
}

internal interface PublishingRecovery {
    suspend fun read(account: String): PublishingJournal?
    suspend fun write(account: String, state: PublishingJournal?)
}

/**
 * Private, unbacked, account-scoped recovery. An immutable pending command is
 * written durably before sending it. The file contains drafts and opaque IDs,
 * never credentials, picker URIs, media bytes, or an authentication proof.
 */
internal class FilePublishingRecovery(
    private val directory: File,
    private val io: CoroutineDispatcher,
) : PublishingRecovery {
    private val mutex = Mutex()
    private val removedAccounts = mutableSetOf<String>()
    private val json = Json { ignoreUnknownKeys = true }
    private val accountId = Regex("^user-[0-9a-f]{32}$")

    override suspend fun read(account: String): PublishingJournal? = withContext(io) {
        mutex.withLock {
            if (account in removedAccounts) return@withLock null
            val file = file(account)
            val bytes = try {
                file.openRead().use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8_192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= MAX_BYTES)
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
            } catch (_: FileNotFoundException) {
                return@withLock null
            }
            try {
                json.decodeFromString(PublishingJournal.serializer(), bytes.decodeToString())
            } catch (_: IllegalArgumentException) {
                throw IllegalStateException("Publishing recovery is unreadable")
            }
        }
    }

    override suspend fun write(account: String, state: PublishingJournal?): Unit = withContext(io) {
        mutex.withLock {
            if (account in removedAccounts) return@withLock
            val file = file(account)
            if (state == null) {
                file.delete()
            } else {
                val bytes = json.encodeToString(PublishingJournal.serializer(), state).encodeToByteArray()
                require(bytes.size <= MAX_BYTES)
                val output = file.startWrite()
                try {
                    output.write(bytes)
                    file.finishWrite(output)
                } catch (failure: Exception) {
                    file.failWrite(output)
                    throw failure
                }
            }
        }
    }

    suspend fun eraseAccount(account: String) = withContext(io) {
        mutex.withLock {
            file(account).delete()
            removedAccounts += account
            check(!file(account).baseFile.exists())
        }
    }

    private fun file(account: String): AtomicFile {
        require(accountId.matches(account))
        return AtomicFile(File(directory, "$account.json"))
    }

    private companion object {
        const val MAX_BYTES = 250_000
    }
}
