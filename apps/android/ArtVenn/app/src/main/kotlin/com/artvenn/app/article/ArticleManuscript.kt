package com.artvenn.app.article

import com.artvenn.model.ArticleDraft
import com.artvenn.model.PublishingCrop
import com.artvenn.model.isValidArticleContent
import com.artvenn.model.isRecoverableArticleDocument
import com.artvenn.model.isValidArticleLink
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal fun articleId(): String = UUID.randomUUID().toString()
private val emptyProps = JsonObject(emptyMap())
private fun JsonObject.str(name: String): String? = (get(name) as? JsonPrimitive)?.content
private val lists = setOf("bulletListItem", "numberedListItem")
private val textKinds = lists + setOf("paragraph", "quote", "heading")

internal fun safeArticleLink(value: String): Boolean = isValidArticleLink(value)

/** A span's offsets are always UTF-16 offsets, the same unit used by the Android IME. */
internal data class Ink(val text: String, val marks: JsonObject = emptyProps, val href: String? = null) {
    fun has(mark: String) = marks[mark]?.jsonPrimitive?.booleanOrNull == true
    fun toggle(mark: String, on: Boolean) = copy(marks = JsonObject(
        if (on) marks + (mark to JsonPrimitive(true)) else marks - mark,
    ))
    fun color(name: String): String = marks.str(name) ?: "default"
    fun color(name: String, value: String): Ink = copy(marks = JsonObject(
        if (value == "default") marks - name else marks + (name to JsonPrimitive(value)),
    ))
    fun node() = buildJsonObject {
        put("type", "text")
        put("text", text)
        put("styles", marks)
    }
    override fun toString() = "Ink"
}

internal fun List<Ink>.portion(start: Int, end: Int): List<Ink> = buildList {
    var pos = 0
    for (run in this@portion) {
        val left = maxOf(0, start - pos)
        val right = minOf(run.text.length, end - pos)
        if (right > left) add(run.copy(text = run.text.substring(left, right)))
        pos += run.text.length
        if (pos >= end) break
    }
}

private fun List<Ink>.inlineContent(): JsonArray {
    val compact = mutableListOf<Ink>()
    for (run in this) {
        if (run.text.isEmpty()) continue
        val last = compact.lastOrNull()
        if (last != null && last.marks == run.marks && last.href == run.href) {
            compact[compact.lastIndex] = last.copy(text = last.text + run.text)
        } else compact.add(run)
    }
    return JsonArray(buildList {
        var index = 0
        while (index < compact.size) {
            val run = compact[index++]
            if (run.href == null) add(run.node()) else {
                val parts = mutableListOf(run.node())
                while (parts.size < 1000 && compact.getOrNull(index)?.href == run.href) parts += compact[index++].node()
                add(buildJsonObject {
                    put("type", "link")
                    put("href", run.href)
                    put("content", JsonArray(parts))
                })
            }
        }
    })
}

/** Parent and depth belong to this read-only view, never to the BlockNote document. */
internal data class ArticleBlock(val raw: JsonObject, val depth: Int = 0, val parentId: String? = null) {
    val id = raw.getValue("id").jsonPrimitive.content
    val kind = raw.getValue("type").jsonPrimitive.content
    val props = raw.getValue("props").jsonObject
    val ref = props.str("refId").takeIf { kind == "managedImage" }
    val groupId = props.str("groupId").takeIf { kind == "imageGallery" }
    val catalogId = props.str("catalogId").takeIf { kind == "catalogReference" }
    val textual = kind in textKinds
    val isList = kind in lists
    val children: List<ArticleBlock> by lazy {
        raw.getValue("children").jsonArray.map { ArticleBlock(it.jsonObject, depth + 1, id) }
    }

    fun withChildren(value: List<ArticleBlock>) =
        copy(raw = JsonObject(raw + ("children" to JsonArray(value.map { it.raw }))))

    val runs by lazy {
        buildList {
            fun append(value: JsonObject, href: String?) {
                add(Ink(value.str("text").orEmpty(), value.getValue("styles").jsonObject, href))
            }
            if (textual) raw.getValue("content").jsonArray.forEach { element ->
                val node = element.jsonObject
                if (node.str("type") == "link") {
                    node.getValue("content").jsonArray.forEach { append(it.jsonObject, node.str("href")) }
                } else append(node, null)
            }
        }
    }
    val text by lazy { runs.joinToString("") { it.text } }
    fun prop(name: String) = props.str(name)
    private fun withProps(value: Map<String, kotlinx.serialization.json.JsonElement>) =
        copy(raw = JsonObject(raw + ("props" to JsonObject(value))))
    fun withProp(name: String, value: String) = withProps(props + (name to JsonPrimitive(value)))
    fun withoutProp(name: String) = withProps(props - name)
    fun number(name: String, value: Number) = withProps(props + (name to
        JsonPrimitive(if (value.toDouble() == value.toInt().toDouble()) value.toInt() else value)))
    fun withoutCrop() = withProps(props - setOf("cropX", "cropY", "cropWidth", "cropHeight"))
    val crop get() = prop("cropX")?.let { x -> PublishingCrop(x.toDouble(), checkNotNull(prop("cropY")).toDouble(),
        checkNotNull(prop("cropWidth")).toDouble(), checkNotNull(prop("cropHeight")).toDouble()) }
    fun withCrop(crop: PublishingCrop) = number("cropX", crop.x).number("cropY", crop.y)
        .number("cropWidth", crop.width).number("cropHeight", crop.height)

    fun canStyle(type: String) = textual && type in textKinds &&
        (type in lists || depth == 0 && children.isEmpty())

    fun style(type: String): ArticleBlock {
        if (type == kind || !canStyle(type)) return this
        val layout = props - "level" - "start"
        val next = if (type == "heading") layout + ("level" to JsonPrimitive(2)) else layout
        return copy(raw = JsonObject(raw + ("type" to JsonPrimitive(type)) + ("props" to JsonObject(next))))
    }
    fun withRuns(value: List<Ink>): ArticleBlock =
        if (!textual || value == runs) this else copy(raw = JsonObject(raw + ("content" to value.inlineContent())))
    fun format(start: Int, end: Int, change: (Ink) -> Ink): ArticleBlock {
        if (start >= end || start < 0 || end > text.length) return this
        val left = if (text[start].isLowSurrogate()) start - 1 else start
        val right = if (text[end - 1].isHighSurrogate()) end + 1 else end
        return withRuns(runs.portion(0, left) + runs.portion(left, right).map(change) + runs.portion(right, text.length))
    }

    /** Anchor repeated letters to the actual cursor. Never split a surrogate pair when diffing IME edits. */
    fun replace(value: String, cursor: Int, typing: Ink? = null): ArticleBlock {
        if (value == text || !textual) return this
        var start = 0
        val limit = minOf(text.length, value.length, (cursor - maxOf(0, value.length - text.length)).coerceAtLeast(0))
        while (start < limit && text[start] == value[start]) start++
        if (start > 0 && text[start - 1].isHighSurrogate()) start--
        var tail = 0
        while (tail < minOf(text.length, value.length) - start &&
            text[text.lastIndex - tail] == value[value.lastIndex - tail]) tail++
        if (tail > 0 && text[text.length - tail].isLowSurrogate()) tail--
        val before = runs.portion(0, start)
        val after = runs.portion(text.length - tail, text.length)
        val removed = runs.portion(start, text.length - tail)
        val base = typing ?: removed.firstOrNull() ?: before.lastOrNull() ?: after.firstOrNull() ?: Ink("")
        val href = if (removed.isNotEmpty()) {
            removed.first().href?.takeIf { link -> removed.all { it.href == link } }
        } else {
            before.lastOrNull()?.href?.takeIf { after.firstOrNull()?.href == it }
        }
        val ink = base.copy(text = value.substring(start, value.length - tail), href = href)
        return withRuns(before + ink + after)
    }

    override fun toString() = "ArticleBlock"

    companion object {
        fun blank(type: String = "paragraph", ref: String? = null): ArticleBlock = ArticleBlock(buildJsonObject {
            put("id", articleId())
            put("type", type)
            put("props", buildJsonObject {
                if (type == "heading") put("level", 2)
                if (ref != null) {
                    put("refId", ref)
                    put("caption", "")
                    put("alt", "")
                }
            })
            if (type in textKinds) put("content", JsonArray(emptyList()))
            put("children", JsonArray(emptyList()))
        })
    }
}

/** Replay the exact saved intent after a lost receipt, even if typing subsequently continued. */
@Serializable
internal data class SaveAttempt(
    val id: String, val title: String, val document: JsonObject, val cover: String?,
) {
    override fun toString() = "SaveAttempt"
}

/** Only a canonical BlockNote document and optimistic concurrency metadata enter the local journal. */
@Serializable
internal data class ArticleCopy(
    val title: String = "",
    val document: JsonObject = buildJsonObject {
        put("format", "blocknote")
        put("version", 1)
        put("blocks", JsonArray(listOf(ArticleBlock.blank().raw)))
        put("references", emptyProps)
        put("galleries", emptyProps)
    },
    val cover: String? = null,
    val remote: String? = null,
    val version: Int = 0,
    val fingerprint: String? = null,
    val status: String = "draft",
    val modified: Boolean = true,
    val saveId: String = articleId(),
    val publishId: String = articleId(),
    val awaitingPublication: Boolean = false,
    val saving: SaveAttempt? = null,
    val temporaryImages: Set<String> = emptySet(),
) {
    val blocks by lazy { document.getValue("blocks").jsonArray.map { ArticleBlock(it.jsonObject) } }

    /** Preorder is for presentation only. Mutations always address siblings by stable ID. */
    val flat: List<ArticleBlock> by lazy {
        buildList {
            fun visit(row: ArticleBlock) {
                add(row)
                row.children.forEach(::visit)
            }
            blocks.forEach(::visit)
        }
    }
    val refs get() = document.getValue("references").jsonObject
    val galleries get() = document.getValue("galleries").jsonObject
    val catalogIds by lazy {
        (flat.mapNotNull { it.catalogId } + refs.keys.mapNotNull { catalog(it) }).toSet()
    }
    val supported get() = isRecoverableArticleDocument(document, cover)

    fun image(ref: String?) = ref?.let { refs[it]?.jsonObject?.str("itemId") }
    fun catalog(ref: String?) = ref?.let { refs[it]?.jsonObject?.str("catalogId") }
    fun media(ref: String?) = ref?.let { refs[it]?.jsonObject?.str("mediaId") }

    fun recoverable(): Boolean = supported &&
        status in setOf("draft", "pending", "published", "withdrawn") &&
        (if (remote == null) version == 0 && fingerprint == null && !awaitingPublication
        else version > 0 && fingerprint != null && com.artvenn.model.isPublishedArticleId(remote)) &&
        (!awaitingPublication || !modified && saving == null) &&
        (saving == null || modified && isValidArticleContent(saving.title, saving.cover, saving.document))

    fun valid() = isValidArticleContent(title, cover, document)

    fun rearrange(next: List<ArticleBlock>, references: JsonObject = refs): ArticleCopy {
        val rows = next.ifEmpty { listOf(ArticleBlock.blank()) }
        return copy(document = JsonObject(document + ("blocks" to JsonArray(rows.map { it.raw })) +
            ("references" to references)), temporaryImages = temporaryImages.intersect(references.keys))
    }

    fun row(id: String): ArticleBlock? = flat.firstOrNull { it.id == id }
    fun siblings(row: ArticleBlock): List<ArticleBlock> = row.parentId?.let { this.row(it)?.children } ?: blocks

    private fun replaceSiblings(parentId: String?, next: List<ArticleBlock>): ArticleCopy {
        if (parentId == null) return rearrange(next)
        val parent = row(parentId) ?: return this
        return splice(parent, listOf(parent.withChildren(next)))
    }

    private fun splice(row: ArticleBlock, next: List<ArticleBlock>): ArticleCopy {
        val rows = siblings(row).toMutableList()
        val index = rows.indexOfFirst { it.id == row.id }
        if (index < 0) return this
        rows.removeAt(index)
        rows.addAll(index, next)
        return replaceSiblings(row.parentId, rows)
    }

    fun canStyle(id: String, kind: String): Boolean = row(id)?.canStyle(kind) == true

    /** An IME or toolbar callback must not replace a subtree with an older snapshot. */
    fun update(block: ArticleBlock): ArticleCopy {
        val old = row(block.id) ?: return this
        if (block.kind != old.kind && !old.canStyle(block.kind)) return this
        if (old.catalogId != block.catalogId || old.ref != block.ref) return this
        return splice(old, listOf(block.withChildren(old.children)))
    }

    fun canMove(id: String, delta: Int): Boolean {
        val current = row(id) ?: return false
        val rows = siblings(current)
        return delta != 0 && rows.indexOf(current) + delta in rows.indices
    }

    fun move(id: String, delta: Int): ArticleCopy {
        val current = row(id) ?: return this
        val rows = siblings(current).toMutableList()
        val index = rows.indexOf(current)
        if (index + delta !in rows.indices) return this
        rows.add(index + delta, rows.removeAt(index))
        return replaceSiblings(current.parentId, rows)
    }

    fun canIndent(id: String): Boolean {
        val current = row(id) ?: return false
        val rows = siblings(current)
        fun fits(node: ArticleBlock): Boolean = node.depth < 2 && node.children.all(::fits)
        return current.isList && fits(current) && rows.getOrNull(rows.indexOf(current) - 1)?.isList == true
    }

    fun indent(id: String): ArticleCopy {
        if (!canIndent(id)) return this
        val current = row(id) ?: return this
        val rows = siblings(current).toMutableList()
        val index = rows.indexOf(current)
        val parent = rows[index - 1]
        rows[index - 1] = parent.withChildren(parent.children + rows.removeAt(index))
        return replaceSiblings(current.parentId, rows)
    }

    fun canOutdent(id: String) = row(id)?.parentId != null

    /** Keep the reading order: following siblings remain at their original depth. */
    fun outdent(id: String): ArticleCopy {
        val current = row(id) ?: return this
        val parent = row(current.parentId ?: return this) ?: return this
        val at = parent.children.indexOf(current)
        val rest = parent.children.drop(at + 1)
        return splice(parent, listOf(parent.withChildren(parent.children.take(at)),
            current.withChildren(current.children + rest)))
    }

    fun insertAfter(after: String, block: ArticleBlock): ArticleCopy {
        if (flat.size >= 400 || row(block.id) != null || block.children.isNotEmpty()) return this
        var anchor = row(after) ?: return this
        if (!block.isList) {
            while (anchor.parentId != null) anchor = row(anchor.parentId) ?: return this
        }
        val next = mutableListOf(anchor, block)
        if (!block.textual && anchor == blocks.last() && flat.size < 399) next.add(ArticleBlock.blank())
        return splice(anchor, next)
    }

    fun split(row: ArticleBlock, at: Int): ArticleCopy {
        val current = this.row(row.id) ?: return this
        if (current != row || !current.textual || flat.size >= 400 || at !in 0..current.text.length ||
            current.text.getOrNull(at)?.isLowSurrogate() == true) return this
        val next = ArticleBlock.blank(if (current.isList) current.kind else "paragraph")
            .withRuns(current.runs.portion(at, current.text.length))
        val layout = current.props - "start" - "level"
        val following = next.copy(raw = JsonObject(next.raw + ("props" to JsonObject(layout))))
        return splice(current, listOf(current.withRuns(current.runs.portion(0, at)), following))
    }

    fun mergePrevious(row: ArticleBlock): ArticleCopy {
        val current = this.row(row.id) ?: return this
        val rows = siblings(current).toMutableList()
        val index = rows.indexOf(current)
        val previous = rows.getOrNull(index - 1) ?: return this
        if (current != row || !current.textual || !previous.textual || previous.children.isNotEmpty() ||
            current.children.isNotEmpty() && !previous.isList) return this
        rows[index - 1] = previous.withRuns(previous.runs + current.runs).withChildren(current.children)
        rows.removeAt(index)
        return replaceSiblings(current.parentId, rows)
    }

    /** Removing a list item promotes its descendants without deleting their content. */
    fun remove(block: ArticleBlock): ArticleCopy {
        val current = row(block.id) ?: return this
        return splice(current, current.children).detach(current)
    }

    override fun toString() = "ArticleCopy"
}

internal fun ArticleDraft.asCopy(): ArticleCopy = ArticleCopy(
    title, document, coverRefId, id, version, fingerprint, status, modified = false,
)
