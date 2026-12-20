package com.artvenn.app.article

import com.artvenn.app.data.SessionTransport
import com.artvenn.app.messages.DraftWrite
import com.artvenn.app.publishing.PublishingActor
import com.artvenn.app.publishing.publishingActor
import com.artvenn.model.ArticleCandidateCommand
import com.artvenn.model.ArticleDraft
import com.artvenn.model.ArticleDraftPage
import com.artvenn.model.ArticleOwnMediaPage
import com.artvenn.model.ArticlePublicationResult
import com.artvenn.model.ArticleValidationResult
import com.artvenn.model.CreateArticleDraftCommand
import com.artvenn.model.DeleteArticleDraftCommand
import com.artvenn.model.SessionCredential
import com.artvenn.model.UpdateArticleDraftCommand
import com.artvenn.network.PublicApiClient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal interface ArticleSources {
    val actor: PublishingActor
    fun current(): Boolean
    suspend fun local(): List<ArticleLocalDraft>?
    suspend fun store(previous: ArticleLocalDraft?, next: ArticleLocalDraft): DraftWrite
    suspend fun discard(draft: ArticleLocalDraft): DraftWrite
    suspend fun list(cursor: String?): ArticleDraftPage
    suspend fun media(cursor: String?): ArticleOwnMediaPage
    suspend fun read(id: String): ArticleDraft
    suspend fun save(copy: ArticleCopy): ArticleDraft
    suspend fun validate(copy: ArticleCopy): ArticleValidationResult
    suspend fun preview(copy: ArticleCopy): ArticleValidationResult
    suspend fun publish(copy: ArticleCopy): ArticlePublicationResult
    suspend fun withdraw(copy: ArticleCopy): ArticleDraft
    suspend fun delete(copy: ArticleCopy): Boolean
}

internal class NativeArticleSources(
    override val actor: PublishingActor,
    private val session: SessionTransport,
    private val drafts: ArticleLocalStore,
) : ArticleSources {
    override fun current() = session.identity.value.publishingActor() == actor

    private fun sameLogin() = session.identity.value.let { it.accountId == actor.id && it.revision == actor.revision }
    override suspend fun local() = if (current()) drafts.list(actor.id)?.takeIf { current() } else null
    override suspend fun store(previous: ArticleLocalDraft?, next: ArticleLocalDraft) =
        drafts.save(actor.id, previous, next, ::sameLogin)
    override suspend fun discard(draft: ArticleLocalDraft) = drafts.delete(actor.id, draft, ::current)

    private suspend fun <T> call(
        write: Boolean = false, block: suspend (PublicApiClient, SessionCredential, String) -> T,
    ): T {
        check(current())
        val guarded: suspend (PublicApiClient, SessionCredential, String) -> T = { api, credential, account ->
            check(current() && account == actor.id)
            block(api, credential, account)
        }
        val result = if (write) session.write(guarded) else session.authorized(guarded)
        check(current())
        return result
    }

    override suspend fun list(cursor: String?) = call { api, key, owner -> api.listOwnedArticleDrafts(cursor, key, owner) }
    override suspend fun media(cursor: String?) = call { api, key, owner -> api.listOwnReadyArticleMedia(cursor, key, owner) }
    override suspend fun read(id: String) = call { api, key, owner -> api.readOwnedArticleDraft(id, key, owner) }
    override suspend fun save(copy: ArticleCopy) = call(true) { api, key, owner ->
        if (copy.remote == null) api.createOwnedArticleDraft(
            CreateArticleDraftCommand(copy.saveId, copy.title, copy.cover, copy.document), key, owner,
        ) else api.saveOwnedArticleDraft(
            copy.remote, UpdateArticleDraftCommand(copy.saveId, copy.version, copy.title, copy.cover, copy.document), key, owner,
        )
    }

    private fun ArticleCopy.candidate(id: String = articleId()) =
        ArticleCandidateCommand(id, version, checkNotNull(fingerprint))

    override suspend fun validate(copy: ArticleCopy) = call(true) { api, key, owner ->
        api.validateOwnedArticleCandidate(checkNotNull(copy.remote), copy.candidate(), key, owner)
    }
    override suspend fun preview(copy: ArticleCopy) = call(true) { api, key, owner ->
        val result = api.previewOwnedArticleCandidate(checkNotNull(copy.remote), copy.candidate(), key, owner)
        check(sameArticleDocument(result.draft.document, copy.document) && result.draft.title == copy.title && result.draft.coverRefId == copy.cover)
        result.validation
    }
    override suspend fun publish(copy: ArticleCopy) = call(true) { api, key, owner ->
        api.publishOwnedArticleCandidate(checkNotNull(copy.remote), copy.candidate(copy.publishId), key, owner)
    }
    override suspend fun withdraw(copy: ArticleCopy) = call(true) { api, key, owner ->
        api.withdrawOwnedArticle(checkNotNull(copy.remote), copy.candidate(), key, owner)
    }
    override suspend fun delete(copy: ArticleCopy) = call(true) { api, key, owner ->
        api.deleteOwnedArticleDraft(checkNotNull(copy.remote), DeleteArticleDraftCommand(articleId(), copy.version), key, owner).deleted
    }
}

/** JS and Kotlin can serialize the same finite crop coordinate as 0.0005 and 5.0E-4.
 * Only accept numeric equivalence for typed geometry. Every other field must match exactly. */
internal fun sameArticleDocument(left: JsonObject, right: JsonObject): Boolean {
    if (left == right) return true
    if (left - "blocks" != right - "blocks") return false
    val a = left.getValue("blocks").jsonArray
    val b = right.getValue("blocks").jsonArray
    if (a.size != b.size) return false
    val geometry = setOf("cropX", "cropY", "cropWidth", "cropHeight", "displayWidth")
    return a.indices.all { index ->
        val first = a[index].jsonObject
        val second = b[index].jsonObject
        if (first == second) return@all true
        if (first["type"] != JsonPrimitive("managedImage") || first - "props" != second - "props") return@all false
        val x = first.getValue("props").jsonObject
        val y = second.getValue("props").jsonObject
        x.keys == y.keys && x.all { (key, value) ->
            val actual = y.getValue(key)
            value == actual || (key in geometry && !value.jsonPrimitive.isString && !actual.jsonPrimitive.isString &&
                value.jsonPrimitive.doubleOrNull?.let { it.isFinite() && it == actual.jsonPrimitive.doubleOrNull } == true)
        }
    }
}
