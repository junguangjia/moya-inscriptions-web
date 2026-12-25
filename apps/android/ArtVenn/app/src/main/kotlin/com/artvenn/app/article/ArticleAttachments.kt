package com.artvenn.app.article

import com.artvenn.model.isPublicUserId
import com.artvenn.model.isPublishingMediaItemId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private fun JsonObject.memberIds() = getValue("referenceIds").jsonArray.map { it.jsonPrimitive.content }

internal fun ArticleCopy.members(row: ArticleBlock): List<String> =
    row.groupId?.let { galleries[it]?.jsonObject?.memberIds() }.orEmpty()

private fun ArticleCopy.withGalleries(value: JsonObject) =
    copy(document = JsonObject(document + ("galleries" to value)))

/** Only prune IDs explicitly detached by this action. Old drafts can have inactive attachments. */
private fun ArticleCopy.release(candidates: List<String>): ArticleCopy {
    if (candidates.isEmpty()) return this
    val used = blocks.mapNotNullTo(mutableSetOf()) { it.ref }
    // Cover is a separate use. Removing its body figure must not change the published thumbnail.
    cover?.let(used::add)
    for (gallery in galleries.values) used.addAll(gallery.jsonObject.memberIds())
    val unused = candidates.filterNot { it in used }
    if (unused.isEmpty()) return this
    return copy(
        document = JsonObject(document + ("references" to JsonObject(refs - unused))),
        temporaryImages = temporaryImages - unused,
    )
}

internal fun ArticleCopy.detach(removed: ArticleBlock): ArticleCopy {
    removed.ref?.let { return release(listOf(it)) }
    val group = removed.groupId ?: return this
    if (blocks.any { it.groupId == group }) return this
    return withGalleries(JsonObject(galleries - group)).release(members(removed))
}

/** A gallery shared by two rows needs its own group only when one of the rows changes. */
private fun ArticleCopy.replaceMembers(row: ArticleBlock, ids: List<String>): ArticleCopy {
    val old = row.groupId ?: return this
    if (ids.isEmpty()) return remove(row)
    if (ids.size > 20 || ids.distinct().size != ids.size) return this
    val shared = blocks.any { it.id != row.id && it.groupId == old }
    if (shared && galleries.size >= 400) return this
    val group = if (shared) articleId() else old
    val next = if (shared) update(row.withProp("groupId", group)) else this
    val value = JsonObject(galleries.getValue(old).jsonObject +
        ("referenceIds" to JsonArray(ids.map { JsonPrimitive(it) })))
    return next.withGalleries(JsonObject(galleries + (group to value)))
}

internal fun ArticleCopy.moveMember(row: ArticleBlock, ref: String, delta: Int): ArticleCopy {
    val current = this.row(row.id) ?: return this
    val ids = members(current).toMutableList()
    val index = ids.indexOf(ref)
    if (index < 0 || delta == 0 || index + delta !in ids.indices) return this
    ids.add(index + delta, ids.removeAt(index))
    return replaceMembers(current, ids)
}

internal fun ArticleCopy.removeMember(row: ArticleBlock, ref: String): ArticleCopy {
    val current = this.row(row.id) ?: return this
    val ids = members(current)
    if (ref !in ids) return this
    return replaceMembers(current, ids - ref).release(listOf(ref))
}

private fun managed(itemId: String) = buildJsonObject {
    put("type", "managed")
    put("itemId", itemId)
}

private fun catalogImage(catalogId: String, mediaId: String) = buildJsonObject {
    put("type", "catalog")
    put("catalogId", catalogId)
    put("mediaId", mediaId)
}

private fun ArticleCopy.canAddCatalog(catalogId: String) =
    isPublicUserId(catalogId) && (catalogIds.size < 30 || catalogId in catalogIds)

internal fun ArticleCopy.insert(
    after: String, itemId: String? = null, divider: Boolean = false, uploaded: Boolean = false,
): ArticleCopy = when {
    divider -> insertAfter(after, ArticleBlock.blank("divider"))
    itemId == null -> insertAfter(after, ArticleBlock.blank())
    !isPublishingMediaItemId(itemId) -> this
    else -> attach(after, managed(itemId), uploaded, gallery = false)
}

internal fun ArticleCopy.insertCatalog(after: String, catalogId: String, mediaId: String? = null): ArticleCopy {
    if (!canAddCatalog(catalogId)) return this
    if (mediaId == null) return insertAfter(after, ArticleBlock.blank("catalogReference").withProp("catalogId", catalogId))
    if (!isPublicUserId(mediaId)) return this
    return attach(after, catalogImage(catalogId, mediaId), uploaded = false, gallery = false)
}

internal fun ArticleCopy.addToGallery(
    after: String, itemId: String, uploaded: Boolean = false, newGroup: Boolean = false,
): ArticleCopy {
    if (!isPublishingMediaItemId(itemId)) return this
    return attach(after, managed(itemId), uploaded, gallery = true, newGroup = newGroup)
}

internal fun ArticleCopy.addCatalogToGallery(
    after: String, catalogId: String, mediaId: String, newGroup: Boolean = false,
): ArticleCopy {
    if (!canAddCatalog(catalogId) || !isPublicUserId(mediaId)) return this
    return attach(after, catalogImage(catalogId, mediaId), uploaded = false, gallery = true, newGroup = newGroup)
}

/** Resolve the complete edit before adding its attachment or changing the temporary-upload guard. */
private fun ArticleCopy.attach(
    after: String, reference: JsonObject, uploaded: Boolean, gallery: Boolean, newGroup: Boolean = false,
): ArticleCopy {
    val anchor = row(after) ?: return this
    val existing = refs.entries.firstOrNull { it.value == reference }?.key
    if (existing == null && refs.size >= 60) return this
    val ref = existing ?: articleId()
    val next = when {
        !gallery -> insertAfter(after, ArticleBlock.blank("managedImage", ref))
        !newGroup && anchor.groupId != null -> replaceMembers(anchor, members(anchor) + ref)
        else -> {
            if (flat.size >= 400 || galleries.size >= 400) return this
            val group = articleId()
            val value = buildJsonObject { put("referenceIds", JsonArray(listOf(JsonPrimitive(ref)))) }
            insertAfter(after, ArticleBlock.blank("imageGallery").withProp("groupId", group))
                .withGalleries(JsonObject(galleries + (group to value)))
        }
    }
    if (next === this) return this
    val references = if (existing != null) refs else JsonObject(refs + (ref to reference))
    return next.copy(
        document = JsonObject(next.document + ("references" to references)),
        cover = if (remote == null && refs.isEmpty()) cover ?: ref else cover,
        temporaryImages = if (uploaded) temporaryImages + ref else temporaryImages,
    )
}
