package com.artvenn.model

import java.net.URI
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

public object PublicApiContract {
    public const val version: String = "1.0.0"
}

@Serializable
public enum class HealthStatus {
    @SerialName("ok") OK,
}

@Serializable
public data class HealthResponse(public val status: HealthStatus)

@Serializable
public enum class CatalogKind(public val queryValue: String) {
    @SerialName("inscription") INSCRIPTION("inscription"),
    @SerialName("calligraphy") CALLIGRAPHY("calligraphy"),
}

@Serializable
public data class CatalogPage(
    public val items: List<CatalogSummary>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
) {
    init {
        require(total in 0..maxSafeInteger && totalPages in 0..maxSafeInteger)
        require(page in 1..maxSafeInteger && pageSize in 1..100)
    }
}

@Serializable
public data class CatalogSummary(
    public val id: String,
    public val kind: CatalogKind,
    public val title: String,
    public val aliases: List<String>,
    public val periodLabel: String? = null,
    public val province: String? = null,
    public val representativeMedia: CatalogMedia? = null,
    public val summary: String? = null,
) {
    init {
        id.requireId()
        title.requireLength(500)
        aliases.forEach { it.requireLength(500) }
        periodLabel?.requireLength(200)
        province?.requireLength(500)
        summary?.requireLength(2000)
    }
}

@Serializable
public enum class MediaKind {
    @SerialName("image") IMAGE,
}

@Serializable
public data class CatalogMedia(
    public val id: String,
    public val kind: MediaKind,
    public val src: String,
    public val alt: String,
    public val width: Long,
    public val height: Long,
    public val placeholderColor: String? = null,
    public val renditions: List<CatalogRendition>? = null,
) {
    init {
        id.requireId()
        src.requireHttpUri()
        alt.requireLength(2000)
        require(width in 1..maxSafeInteger && height in 1..maxSafeInteger)
        require(placeholderColor == null || placeholderPattern.matches(placeholderColor))
        require(renditions == null || renditions.size in 1..8)
    }
}

@Serializable
public enum class CatalogRenditionType {
    @SerialName("image/jpeg") JPEG,
    @SerialName("image/webp") WEBP,
}

@Serializable
public data class CatalogRendition(
    public val src: String,
    public val width: Int,
    public val height: Int,
    public val contentType: CatalogRenditionType,
) {
    init {
        src.requireHttpUri()
        require(width in 1..65535 && height in 1..65535)
    }
}

@Serializable
public enum class ApiErrorCode {
    CONFLICT,
    INVALID_QUERY,
    INVALID_INPUT,
    ITEM_NOT_FOUND,
    UNAUTHENTICATED,
    ACCESS_RESTRICTED,
    SERVICE_UNAVAILABLE,
    INTERNAL_ERROR,
}

@Serializable
public data class ApiErrorResponse(public val error: ApiError)

@Serializable
public data class ApiError(
    public val code: ApiErrorCode,
    public val message: String,
    public val requestId: String,
) {
    init {
        message.requireLength(500)
        requestId.requireLength(200)
    }
}

public class InvalidPublicApiPayload : IllegalArgumentException("Invalid Public API payload")

public object PublicApiDtoCodec {
    public fun decodeHealth(body: String): HealthResponse = decode(body, HealthResponse.serializer())

    public fun decodeCatalog(body: String): CatalogPage = decode(body, CatalogPage.serializer())

    public fun decodeError(body: String): ApiErrorResponse = decode(body, ApiErrorResponse.serializer())

    private fun <T> decode(body: String, type: DeserializationStrategy<T>): T {
        try {
            val json = Json.parseToJsonElement(body)
            require(!json.hasExplicitNull())
            return Json.decodeFromJsonElement(type, json)
        } catch (_: IllegalArgumentException) {
            // Serialization failures can contain the original payload, including resolved media URLs.
            throw InvalidPublicApiPayload()
        }
    }
}

private const val maxSafeInteger = 9_007_199_254_740_991L
private val placeholderPattern = Regex("#[0-9a-f]{6}")

private fun String.requireId() {
    requireLength(128)
    require(none { it.isWhitespace() || it == '\uFEFF' })
}

private fun String.requireLength(maximum: Int) {
    require(codePointCount(0, length) in 1..maximum)
}

private fun String.requireHttpUri() {
    val parsed = try {
        URI(this)
    } catch (_: java.net.URISyntaxException) {
        throw InvalidPublicApiPayload()
    }
    require(parsed.scheme.equals("https", ignoreCase = true) || parsed.scheme.equals("http", ignoreCase = true))
    require(parsed.rawAuthority?.isNotEmpty() == true)
}

private fun JsonElement.hasExplicitNull(): Boolean = when (this) {
    JsonNull -> true
    is JsonObject -> values.any { it.hasExplicitNull() }
    is JsonArray -> any { it.hasExplicitNull() }
    else -> false
}
