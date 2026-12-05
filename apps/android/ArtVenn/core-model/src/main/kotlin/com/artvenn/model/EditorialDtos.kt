package com.artvenn.model

import java.net.URI
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val ARTICLE_ID = Regex("^article-[0-9a-f]{32}$")
private val COLLECTION_ID = Regex("^collection-[0-9a-f]{32}$")
private val STABLE_ARTICLE_ID = Regex("^[A-Za-z0-9_-]{1,128}$")
private val OWN_MEDIA_PATH = Regex("^/api/community/media/user-media-[0-9a-f]{32}$")
private val PUBLISHING_MEDIA_PATH = Regex(
    "^/api/community/publishing/media/media-item-[0-9a-f]{32}/(thumb|display|full|motion|cover)/(base|[0-9a-f]{32})$",
)
private const val SAFE_INTEGER = 9_007_199_254_740_991L

public fun isPublishedArticleId(value: String): Boolean = ARTICLE_ID.matches(value)

public fun isPublishedCollectionId(value: String): Boolean = COLLECTION_ID.matches(value)

@Serializable
public enum class ArticlePresentation(public val wire: String?) {
    @SerialName("news") NEWS("news"),
    @SerialName("academic") ACADEMIC("academic"),
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN(null),
}

/** Published managed media; never resolves an operator or original-media route. */
@Serializable
public data class ArticleManagedMedia(
    public val id: String,
    public val src: String,
    public val width: Int,
    public val height: Int,
    public val kind: WorkMediaKind? = null,
    public val motionSrc: String? = null,
    public val hasAudio: Boolean? = null,
    public val placeholderColor: String? = null,
    public val renditions: List<CardRendition>? = null,
) {
    init {
        require(width > 0 && height > 0)
        require(src.isPublicArticleMediaSource())
        require(motionSrc == null || motionSrc.isPublicArticleMediaSource())
        require(renditions.orEmpty().all { it.src.isPublicArticleMediaSource() })
    }

    override fun toString(): String = "ArticleManagedMedia(id=$id)"
}

@Serializable
public data class PublishedArticleSummary(
    public val id: String,
    public val presentation: ArticlePresentation,
    public val title: String,
    public val subtitle: String?,
    public val summary: String?,
    public val section: String?,
    public val issue: String?,
    public val byline: String,
    public val cover: CatalogMedia?,
    public val firstPublishedAt: String,
    public val publishedAt: String,
    public val updatedAt: String,
    public val managedCover: ArticleManagedMedia? = null,
) {
    init {
        require(isPublishedArticleId(id) && title.codePointCount(0, title.length) in 1..120)
        require(byline.codePointCount(0, byline.length) in 1..60)
        requirePublicationTimes(firstPublishedAt, publishedAt, updatedAt)
    }

    override fun toString(): String = "PublishedArticleSummary(id=$id)"
}

@Serializable
public data class ArticlePage(
    public val items: List<PublishedArticleSummary>,
    public val page: Long,
    public val pageSize: Int,
    public val total: Long,
    public val totalPages: Long,
) {
    init { requireEditorialPage(items, page, pageSize, total, totalPages) }
}

@Serializable
public data class PublishedArticleSection(
    public val heading: String?,
    public val paragraphs: List<String>,
    public val image: CatalogMedia?,
    public val imageCaption: String?,
) {
    init { require(paragraphs.size in 1..400) }
    override fun toString(): String = "PublishedArticleSection"
}

@Serializable
public data class PublishedArticleCitation(public val text: String, public val url: String?) {
    override fun toString(): String = "PublishedArticleCitation"
}

/** The legacy and canonical bodies remain distinct. Canonical structures are decoded separately. */
@Serializable
public data class PublishedArticleDetail(
    public val id: String,
    public val presentation: ArticlePresentation,
    public val title: String,
    public val subtitle: String?,
    public val summary: String?,
    public val section: String?,
    public val issue: String?,
    public val byline: String,
    public val cover: CatalogMedia?,
    public val firstPublishedAt: String,
    public val publishedAt: String,
    public val updatedAt: String,
    public val intro: String?,
    public val sections: List<PublishedArticleSection>,
    public val citations: List<PublishedArticleCitation>,
    public val managedCover: ArticleManagedMedia? = null,
    @Transient public val document: PublishedArticleDocument? = null,
    @Transient public val resolvedReferences: Map<String, PublishedArticleResolvedReference> = emptyMap(),
) {
    init {
        require(isPublishedArticleId(id) && title.codePointCount(0, title.length) in 1..120)
        require(byline.codePointCount(0, byline.length) in 1..60)
        require(sections.size <= 40 && citations.size <= 50)
        requirePublicationTimes(firstPublishedAt, publishedAt, updatedAt)
    }

    override fun toString(): String = "PublishedArticleDetail(id=$id)"
}

@Serializable
public data class PublishedArticleCollectionSummary(
    public val id: String,
    public val title: String,
    public val subtitle: String?,
    public val summary: String?,
    public val issue: String?,
    public val category: String?,
    public val cover: CatalogMedia?,
    public val memberTotal: Long,
    public val firstPublishedAt: String,
    public val publishedAt: String,
    public val updatedAt: String,
) {
    init {
        require(isPublishedCollectionId(id) && title.isNotBlank() && memberTotal in 0..SAFE_INTEGER)
        requirePublicationTimes(firstPublishedAt, publishedAt, updatedAt)
    }

    override fun toString(): String = "PublishedArticleCollectionSummary(id=$id)"
}

@Serializable
public data class ArticleCollectionPage(
    public val items: List<PublishedArticleCollectionSummary>,
    public val page: Long,
    public val pageSize: Int,
    public val total: Long,
    public val totalPages: Long,
) {
    init { requireEditorialPage(items, page, pageSize, total, totalPages) }
}

public sealed interface PublishedArticleCollectionMember {
    public val position: Long

    public data class Article(
        override val position: Long,
        public val article: PublishedArticleSummary,
    ) : PublishedArticleCollectionMember

    public data class Catalog(
        override val position: Long,
        public val record: CatalogSummary,
    ) : PublishedArticleCollectionMember {
        override fun toString(): String = "PublishedArticleCollectionMember.Catalog(position=$position)"
    }
}

@Serializable
public data class PublishedArticleCollectionDetail(
    public val id: String,
    public val title: String,
    public val subtitle: String?,
    public val summary: String?,
    public val issue: String?,
    public val category: String?,
    public val cover: CatalogMedia?,
    public val memberTotal: Long,
    public val firstPublishedAt: String,
    public val publishedAt: String,
    public val updatedAt: String,
    @Transient public val members: List<PublishedArticleCollectionMember> = emptyList(),
) {
    init {
        require(isPublishedCollectionId(id) && title.isNotBlank() && memberTotal in 0..SAFE_INTEGER)
        requirePublicationTimes(firstPublishedAt, publishedAt, updatedAt)
    }

    override fun toString(): String = "PublishedArticleCollectionDetail(id=$id)"
}

public data class PublishedArticleDocument(
    public val blocks: List<PublishedArticleBlock>,
    public val galleries: Map<String, PublishedArticleGallery>,
    public val references: Map<String, PublishedArticleReference>,
) {
    override fun toString(): String = "PublishedArticleDocument"
}

@Serializable
public data class PublishedArticleGallery(public val referenceIds: List<String>) {
    init { require(referenceIds.size in 1..20 && referenceIds.all(STABLE_ARTICLE_ID::matches)) }
}

public sealed interface PublishedArticleReference {
    public data class Managed(public val itemId: String) : PublishedArticleReference
    public data class Catalog(public val catalogId: String, public val mediaId: String) : PublishedArticleReference
}

public sealed interface PublishedArticleResolvedReference {
    public data class Managed(public val media: ArticleManagedMedia) : PublishedArticleResolvedReference

    public data class Catalog(public val media: CatalogMedia) : PublishedArticleResolvedReference {
        override fun toString(): String = "PublishedArticleResolvedReference.Catalog"
    }

    public data class Unavailable(public val reason: String) : PublishedArticleResolvedReference
}

public enum class PublishedArticleBlockKind(internal val wire: String) {
    PARAGRAPH("paragraph"),
    HEADING("heading"),
    BULLET_LIST_ITEM("bulletListItem"),
    NUMBERED_LIST_ITEM("numberedListItem"),
    QUOTE("quote"),
    DIVIDER("divider"),
    MANAGED_IMAGE("managedImage"),
    IMAGE_GALLERY("imageGallery"),
    CATALOG_REFERENCE("catalogReference"),
    UNKNOWN(""),
}

public data class PublishedArticleBlock(
    public val kind: PublishedArticleBlockKind,
    public val id: String,
    public val content: List<PublishedArticleTextSpan>,
    public val children: List<PublishedArticleBlock>,
    public val props: PublishedArticleBlockProps,
)

@Serializable
public data class PublishedArticleBlockProps(
    public val level: Int? = null,
    public val start: Int? = null,
    public val textAlignment: String? = null,
    public val lineSpacing: String? = null,
    public val refId: String? = null,
    public val groupId: String? = null,
    public val catalogId: String? = null,
    public val caption: String? = null,
    public val alt: String? = null,
    public val cropX: Double? = null,
    public val cropY: Double? = null,
    public val cropWidth: Double? = null,
    public val cropHeight: Double? = null,
    public val displayWidth: Double? = null,
)

public data class PublishedArticleTextSpan(
    public val text: String,
    public val href: String? = null,
    public val bold: Boolean = false,
    public val italic: Boolean = false,
    public val underline: Boolean = false,
    public val textColor: String? = null,
    public val backgroundColor: String? = null,
) {
    override fun toString(): String = "PublishedArticleTextSpan"
}

@Serializable
private data class ArticleSpanStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val textColor: String? = null,
    val backgroundColor: String? = null,
)

private fun requirePublicationTimes(firstPublishedAt: String, publishedAt: String, updatedAt: String) {
    requirePublishedOffsetDateTime(firstPublishedAt)
    requirePublishedOffsetDateTime(publishedAt)
    requirePublishedOffsetDateTime(updatedAt)
}

private fun requireEditorialPage(items: List<*>, page: Long, pageSize: Int, total: Long, totalPages: Long) {
    require(page in 1..SAFE_INTEGER && pageSize in 1..50 && items.size <= pageSize)
    require(total in 0..SAFE_INTEGER && totalPages in 0..SAFE_INTEGER)
}

private fun safeArticleLink(value: String): String? {
    if (value.length !in 1..2048 || value.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return null }
    return value.takeIf {
        (uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) &&
            !uri.rawAuthority.isNullOrEmpty() && uri.rawUserInfo == null
    }
}

private fun String.isPublicArticleMediaSource(): Boolean =
    PUBLISHING_MEDIA_PATH.matches(this) || OWN_MEDIA_PATH.matches(this) ||
        (safeArticleLink(this) != null && startsWith("https://", ignoreCase = true) &&
            URI(this).let { it.rawPath.startsWith("/") && it.rawQuery == null && it.rawFragment == null })

private fun JsonElement.editorialObject(): JsonObject = this as? JsonObject ?: throw InvalidPublicApiPayload()
private fun JsonElement.editorialArray(): JsonArray = this as? JsonArray ?: throw InvalidPublicApiPayload()
private fun JsonElement.editorialString(): String =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw InvalidPublicApiPayload()
private fun JsonObject.editorialField(key: String): JsonElement = get(key) ?: throw InvalidPublicApiPayload()
private fun JsonObject.editorialText(key: String): String = editorialField(key).editorialString()
private fun JsonObject.editorialInteger(key: String): Long =
    (editorialField(key) as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toLongOrNull()
        ?: throw InvalidPublicApiPayload()

internal fun readPublishedArticleCollectionsMembers(value: JsonElement): List<PublishedArticleCollectionMember> =
    value.editorialArray().also { require(it.size <= 200) }.mapNotNull { member ->
        val item = member.editorialObject()
        val position = item.editorialInteger("position")
        require(position in 0..SAFE_INTEGER)
        when (item.editorialText("kind")) {
            "article" -> PublishedArticleCollectionMember.Article(
                position,
                PublicApiDtoCodec.decodeWith(item.editorialField("article").toString(), PublishedArticleSummary.serializer()),
            )
            "catalog" -> {
                val record = item.editorialField("record")
                if (record.editorialObject().editorialText("kind") !in setOf("inscription", "calligraphy")) {
                    null
                } else {
                    PublishedArticleCollectionMember.Catalog(
                        position,
                        PublicApiDtoCodec.decodeWith(record.toString(), CatalogSummary.serializer()),
                    )
                }
            }
            else -> null
        }
    }

internal fun readPublishedArticleDocument(value: JsonElement): PublishedArticleDocument {
    val root = value.editorialObject()
    require(root.toString().encodeToByteArray().size <= 1_048_576)
    require(root.editorialText("format") == "blocknote" && root.editorialInteger("version") == 1L)
    val references = root.editorialField("references").editorialObject()
    val galleries = root.editorialField("galleries").editorialObject()
    require(references.size <= 60 && galleries.size <= 400)
    require((references.keys + galleries.keys).all { STABLE_ARTICLE_ID.matches(it) && it != "__proto__" })
    val refs = references.mapNotNull { (id, raw) ->
        val ref = raw.editorialObject()
        val result = when (ref.editorialText("type")) {
            "managed" -> PublishedArticleReference.Managed(ref.editorialText("itemId"))
            "catalog" -> PublishedArticleReference.Catalog(ref.editorialText("catalogId"), ref.editorialText("mediaId"))
            else -> null
        }
        result?.let { id to it }
    }.toMap()
    val groups = galleries.mapValues { (_, group) ->
        PublicApiDtoCodec.decodeWith(group.toString(), PublishedArticleGallery.serializer())
    }
    val blocks = root.editorialField("blocks").editorialArray()
    require(blocks.size in 1..400)
    return PublishedArticleDocument(ArticleBodyReader().blocks(blocks, 1), groups, refs)
}

internal fun readPublishedArticleResolutions(value: JsonElement): Map<String, PublishedArticleResolvedReference> {
    val root = value.editorialObject()
    require(root.size <= 60 && root.keys.all(STABLE_ARTICLE_ID::matches))
    return root.mapValues { (_, raw) ->
        val ref = raw.editorialObject()
        when (ref.editorialText("type")) {
            "managed" -> PublishedArticleResolvedReference.Managed(
                PublicApiDtoCodec.decodeWith(ref.editorialField("media").toString(), ArticleManagedMedia.serializer()),
            )
            "catalog" -> PublishedArticleResolvedReference.Catalog(
                PublicApiDtoCodec.decodeWith(ref.editorialField("media").toString(), CatalogMedia.serializer()),
            )
            "unavailable" -> PublishedArticleResolvedReference.Unavailable(ref.editorialText("reason"))
            else -> PublishedArticleResolvedReference.Unavailable("media_unavailable")
        }
    }
}

/** Bounded walking of the canonical BlockNote subset with forward-compatible unknown block and span types. */
private class ArticleBodyReader {
    private val ids = HashSet<String>()
    private var textCodePoints = 0

    fun blocks(nodes: JsonArray, depth: Int): List<PublishedArticleBlock> {
        require(depth <= 3 || nodes.isEmpty())
        return nodes.map { parseBlock(it.editorialObject(), depth) }
    }

    private fun parseBlock(block: JsonObject, depth: Int): PublishedArticleBlock {
        val id = block.editorialText("id")
        require(STABLE_ARTICLE_ID.matches(id) && ids.add(id) && ids.size <= 400)
        val type = block.editorialText("type")
        val kind = PublishedArticleBlockKind.entries.firstOrNull { it.wire == type } ?: PublishedArticleBlockKind.UNKNOWN
        val children = blocks(block.editorialField("children").editorialArray(), depth + 1)
        if (kind == PublishedArticleBlockKind.UNKNOWN) {
            return PublishedArticleBlock(kind, id, emptyList(), children, PublishedArticleBlockProps())
        }
        val props = PublicApiDtoCodec.decodeWith(block.editorialField("props").toString(), PublishedArticleBlockProps.serializer())
        val content = block["content"]?.takeUnless { it == JsonNull }?.editorialArray()?.let(::spans).orEmpty()
        return PublishedArticleBlock(kind, id, content, children, props)
    }

    private fun spans(nodes: JsonArray): List<PublishedArticleTextSpan> {
        require(nodes.size <= 4_000)
        return nodes.flatMap { raw ->
            val node = raw.editorialObject()
            when (node.editorialText("type")) {
                "text" -> listOf(span(node, null))
                "link" -> {
                    val href = safeArticleLink(node.editorialText("href"))
                    val children = node.editorialField("content").editorialArray()
                    require(children.size in 1..1_000)
                    children.map { span(it.editorialObject(), href) }
                }
                else -> emptyList()
            }
        }
    }

    private fun span(node: JsonObject, href: String?): PublishedArticleTextSpan {
        require(node.editorialText("type") == "text")
        val text = node.editorialText("text")
        textCodePoints += text.codePointCount(0, text.length)
        require(textCodePoints <= 40_000 && '\u0000' !in text)
        val style = PublicApiDtoCodec.decodeWith(node.editorialField("styles").toString(), ArticleSpanStyle.serializer())
        return PublishedArticleTextSpan(text, href, style.bold, style.italic, style.underline, style.textColor, style.backgroundColor)
    }
}
