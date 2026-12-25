package com.artvenn.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

internal val articleStableId: Regex = Regex("[A-Za-z0-9_-]{1,128}")
private val listKinds = setOf("numberedListItem", "bulletListItem")
private val textKinds = listKinds + setOf("paragraph", "heading", "quote")
private val colors = setOf("default", "gray", "red", "brown")
private val cropKeys = listOf("cropX", "cropY", "cropWidth", "cropHeight")

/** Same content limits for new drafts and edits. Empty titles are allowed until validation for submission. */
public fun isValidArticleContent(title: String, coverRefId: String?, document: JsonObject): Boolean =
    try {
        requireArticleText(title, 120)
        requireArticleDocument(document, coverRefId)
        true
    } catch (_: IllegalArgumentException) {
        false
    }

internal fun requireArticleText(value: String, limit: Int): Int {
    require(value.length <= limit * 2)
    var index = 0
    var count = 0
    while (index < value.length) {
        val point = value.codePointAt(index)
        require(point == 9 || point == 10 || point == 13 ||
            (point >= 32 && point != 127 && point !in 0xd800..0xdfff))
        index += Character.charCount(point)
        require(++count <= limit)
    }
    return count
}

private fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: throw InvalidPublicApiPayload()
private fun JsonElement?.array(): JsonArray = this as? JsonArray ?: throw InvalidPublicApiPayload()
private fun JsonElement?.text(): String = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    ?: throw InvalidPublicApiPayload()
private fun JsonElement?.integer(): Int = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    ?: throw InvalidPublicApiPayload()
private fun JsonElement?.number(): Double = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    ?: throw InvalidPublicApiPayload()
private fun JsonElement?.opaqueId(): String = text().also { require(isPublicUserId(it)) }

/** Keep incomplete local edits recoverable without accepting an invalid submission. */
public fun isRecoverableArticleDocument(document: JsonObject, coverRefId: String?): Boolean = try {
    requireArticleDocument(document, coverRefId, recovering = true)
    true
} catch (_: IllegalArgumentException) {
    false
}

public fun isValidArticleLink(value: String): Boolean {
    if (value.length !in 1..2048 || value.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
    // Web accepts paths like /拓本[1]. Check the authority in isolation without rewriting the link.
    val start = value.indexOf("://")
    if (start !in 4..5) return false
    val end = value.indexOfAny(charArrayOf('/', '?', '#'), start + 3).takeIf { it >= 0 } ?: value.length
    val uri = try { java.net.URI(value.substring(0, end)) } catch (_: java.net.URISyntaxException) { return false }
    return (uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) &&
            !uri.rawAuthority.isNullOrEmpty() && uri.rawUserInfo == null &&
            '@' !in uri.rawAuthority && uri.port <= 65535 &&
            (uri.host != null || validInternationalAuthority(uri.rawAuthority))
}

// java.net.URI exposes no host for Unicode names. Validate only the authority;
// retain the original spelling and path in the document.
private fun validInternationalAuthority(authority: String): Boolean {
    val name = authority.substringBefore(':')
    if (name.isBlank() || '%' in name) return false
    val port = authority.substringAfter(':', "")
    if (port.isNotEmpty() && (port.any { it !in '0'..'9' } || port.toIntOrNull() !in 0..65535)) return false
    return try {
        java.net.IDN.toASCII(name).isNotBlank()
    } catch (_: IllegalArgumentException) {
        false
    }
}

private fun styledLength(span: JsonObject, recovering: Boolean): Int {
    require(span["type"].text() == "text" && span.size == 3)
    val styles = span["styles"].obj()
    for ((key, value) in styles) {
        when (key) {
            "bold", "italic", "underline" -> require(value is JsonPrimitive && !value.isString && value.booleanOrNull != null)
            "backgroundColor", "textColor" -> require(value.text() in colors)
        }
    }
    return if (recovering) span["text"].text().length else requireArticleText(span["text"].text(), 40_000)
}

private fun inlineLength(element: JsonElement, recovering: Boolean): Int {
    val part = element.obj()
    if (part["type"].text() == "text") return styledLength(part, recovering)
    require(part.size == 3 && part["type"].text() == "link" && isValidArticleLink(part["href"].text()))
    val children = part["content"].array()
    require(children.isNotEmpty() && (recovering || children.size <= 1000))
    return children.sumOf { styledLength(it.obj(), recovering) }
}

private fun checkImageProps(props: JsonObject) {
    props["displayWidth"]?.let { require(it.number() in 0.15..1.0) }
    if (cropKeys.none { it in props }) return
    val (x, y, width, height) = cropKeys.map { props[it].number() }
    require(x in 0.0..1.0 && y in 0.0..1.0 && width in 0.01..1.0 && height in 0.01..1.0)
    require(x + width <= 1.0 + 1e-9 && y + height <= 1.0 + 1e-9)
}

private fun checkParagraphProps(kind: String, props: JsonObject) {
    props["textColor"]?.let { require(it.text() == "default") }
    props["backgroundColor"]?.let { require(it.text() == "default") }
    props["textAlignment"]?.let { require(it.text() in setOf("left", "center", "right", "justify")) }
    props["lineSpacing"]?.let { require(it.text() in setOf("normal", "compact", "relaxed")) }
    if (kind == "heading") require(props["level"].integer() in 2..3)
    if (kind == "numberedListItem") props["start"]?.let { require(it.integer() in 1..1_000_000) }
}

/**
 * Validate in place. Do not deserialize/rebuild individual blocks: older drafts can have
 * styled links, nested lists, inactive references and galleries outside the visible body.
 * Reject unsupported structural kinds before presenting an editable document.
 */
internal fun requireArticleDocument(document: JsonObject, coverRefId: String?, recovering: Boolean = false) {
    require(document["format"].text() == "blocknote" && document["version"].integer() == 1)
    val references = document["references"].obj()
    val galleries = document["galleries"].obj()
    val catalogs = mutableSetOf<String>()
    require(references.size <= 60 && galleries.size <= 400)
    require(coverRefId == null || coverRefId in references)
    for ((id, value) in references) {
        require(articleStableId.matches(id) && id != "__proto__")
        val ref = value.obj()
        when (ref["type"].text()) {
            "managed" -> require(isPublishingMediaItemId(ref["itemId"].text()))
            "catalog" -> {
                catalogs += ref["catalogId"].opaqueId()
                ref["mediaId"].opaqueId()
            }
            else -> throw InvalidPublicApiPayload()
        }
    }
    for ((id, value) in galleries) {
        require(articleStableId.matches(id) && id != "__proto__")
        val members = value.obj()["referenceIds"].array()
        require(members.size in 1..20 && members.distinct().size == members.size)
        require(members.all { it.text() in references })
    }
    val ids = mutableSetOf<String>()
    var length = 0
    fun visit(blocks: JsonArray, depth: Int) {
        require(depth <= 3 && blocks.size in 1..400)
        for (item in blocks) {
            val block = item.obj()
            val id = block["id"].text()
            require(articleStableId.matches(id) && ids.add(id) && ids.size <= 400)
            val kind = block["type"].text()
            val props = block["props"].obj()
            require(depth == 1 || kind in listKinds)
            when (kind) {
                in textKinds -> {
                    checkParagraphProps(kind, props)
                    val content = block["content"].array()
                    require(recovering || content.size <= 4000)
                    for (part in content) {
                        length += inlineLength(part, recovering)
                        require(recovering || length <= 40_000)
                    }
                }
                "managedImage" -> {
                    require(props["refId"].text() in references)
                    checkImageProps(props)
                    for (key in listOf("alt", "caption")) {
                        val value = props[key].text()
                        if (!recovering) length += requireArticleText(value, 200)
                    }
                    require(recovering || length <= 40_000)
                }
                "imageGallery" -> require(props["groupId"].text() in galleries)
                "catalogReference" -> catalogs += props["catalogId"].opaqueId()
                "divider" -> Unit
                else -> throw InvalidPublicApiPayload()
            }
            val children = block["children"].array()
            if (children.isNotEmpty()) {
                require(kind in listKinds)
                visit(children, depth + 1)
            }
        }
    }
    visit(document["blocks"].array(), 1)
    require(catalogs.size <= 30 && (recovering || document.toString().encodeToByteArray().size <= 1_048_576))
}
