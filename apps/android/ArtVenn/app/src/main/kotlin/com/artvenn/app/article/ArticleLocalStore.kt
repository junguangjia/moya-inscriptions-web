package com.artvenn.app.article

import com.artvenn.app.messages.DraftWrite
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** [payload] is the editor's local JSON with stable media references. Times are epoch milliseconds. */
@Serializable
internal data class ArticleLocalDraft(
    val id: String,
    val payload: String,
    val createdAt: Long,
    val editedAt: Long,
) {
    override fun toString() = "ArticleLocalDraft"
}

internal class ArticleLocalStore(private val files: ArticleDraftFiles) {
    /** Null means the list could not be recovered safely. An empty list means no drafts. */
    suspend fun list(account: String): List<ArticleLocalDraft>? =
        files.readArticleDrafts(account, ArticleLocalDraft::id, ::decode)
            ?.sortedWith(compareByDescending<ArticleLocalDraft> { it.editedAt }.thenBy { it.id })

    suspend fun save(
        account: String, expected: ArticleLocalDraft?, draft: ArticleLocalDraft, current: () -> Boolean,
    ): DraftWrite {
        if (expected != null && (expected.id != draft.id || expected.createdAt != draft.createdAt)) {
            return DraftWrite.Conflict
        }
        return files.writeArticleDraft(
            account, draft.id, replaces = { it?.let(::decode) == expected },
            encode = {
                validate(draft)
                Json.encodeToString(ArticleLocalDraft.serializer(), draft).encodeToByteArray()
            },
            current = current,
        )
    }

    suspend fun delete(
        account: String, expected: ArticleLocalDraft, current: () -> Boolean,
    ): DraftWrite = files.writeArticleDraft(
        account, expected.id, replaces = { it != null && decode(it) == expected },
        encode = { null }, current = current,
    )

    private fun decode(bytes: ByteArray): ArticleLocalDraft =
        Json.decodeFromString(ArticleLocalDraft.serializer(), bytes.decodeToString(throwOnInvalidSequence = true))
            .also(::validate)

    private fun validate(draft: ArticleLocalDraft) {
        require(UUID.fromString(draft.id).toString() == draft.id)
        require(draft.createdAt >= 0 && draft.editedAt >= draft.createdAt)
        require(draft.payload.length <= MAX_BYTES && draft.payload.encodeToByteArray(throwOnInvalidSequence = true).size <= MAX_BYTES)
    }

    private companion object {
        const val MAX_BYTES = 2 * 1024 * 1024 + 16 * 1024
    }
}
