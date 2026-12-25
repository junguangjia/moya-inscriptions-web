package com.artvenn.reading

/**
 * How a failed read is presented. It mirrors the network layer's classification
 * so that `core-reading` never depends on `core-network`: the app adapter maps a
 * network failure to a [ReadingRequestException] carrying one of these values.
 */
public enum class ReadingFailure {
    /** 404: the record does not exist or is not public. */
    NOT_FOUND,

    /** 401, 403 or 503: the surface's unavailable state (A1 ruling 8). */
    UNAVAILABLE,

    /** 409: a version or queue refusal. */
    CONFLICT,

    /** A 2xx answer whose payload cannot be read. */
    INVALID_RESPONSE,

    /** No answer: offline, timed out or unreachable. */
    NETWORK,

    /** Any other failure. */
    UNEXPECTED,
    ;

    public companion object {
        /** The classification of an HTTP failure status. */
        public fun fromStatus(status: Int): ReadingFailure = when (status) {
            404 -> NOT_FOUND
            401, 403, 503 -> UNAVAILABLE
            409 -> CONFLICT
            else -> UNEXPECTED
        }
    }
}

/**
 * The failure signal of every reading interface in this module. [status] is the
 * HTTP status when the Backend answered. The message names only the
 * classification: never a URL, query, body or token.
 */
public class ReadingRequestException(
    public val failure: ReadingFailure,
    public val status: Int? = null,
) : Exception("Reading request failed: $failure") {
    /** A Backend answer with a failure [status]. */
    public constructor(status: Int) : this(ReadingFailure.fromStatus(status), status)
}

/** Any throwable from a reading interface, classified; unknown types are [ReadingFailure.UNEXPECTED]. */
internal fun Throwable.readingFailure(): ReadingFailure =
    (this as? ReadingRequestException)?.failure ?: ReadingFailure.UNEXPECTED


/**
 * ECMAScript whitespace, which the Web's `trim()`, `\s` and `\S` use: the
 * WhiteSpace and LineTerminator code points. Kotlin's `isWhitespace` differs
 * (it adds U+001C to U+001F and omits U+FEFF), so ported rules use this set.
 */
internal object JsText {
    fun isWhitespace(c: Char): Boolean = when (c) {
        '\u0009', '\u000A', '\u000B', '\u000C', '\u000D', ' ', ' ', ' ',
        ' ', ' ', ' ', ' ', '　', '﻿',
        -> true
        in ' '..' ' -> true
        else -> false
    }

    /** JavaScript `String.prototype.trim`. */
    fun trim(value: String): String = value.trim(::isWhitespace)
}

/**
 * The Web's platform identity rule (`packages/contracts` `platformIdentitySchema`,
 * `product-history.ts` direct identifiers): 1 to 128 UTF-16 units and no
 * ECMAScript whitespace. Catalog ids and media ids follow it.
 */
public object PlatformIdentity {
    public const val MAX_LENGTH: Int = 128

    public fun isValid(value: String?): Boolean =
        value != null && value.length in 1..MAX_LENGTH && value.none(JsText::isWhitespace)
}
