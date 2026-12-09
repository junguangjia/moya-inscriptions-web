package com.artvenn.reading.account

// Input validation and normalization of the sign-in layer (A2b r7 B03 to B05, rulings 26 and 27):
// apps/web/features/auth/auth-flow.tsx (`normalizedIdentifier`, `validateIdentifier`, the code
// field), packages/contracts/src/auth-schemas.ts (`authPasswordSchema`, the studio name schemas)
// and apps/web/features/authors/studio-name-field.tsx. Lengths follow the Web exactly: nicknames
// count UTF-16 units, passwords and 斋号 count code points (ruling 27).

/** JavaScript string semantics the Web rules rely on. */
public object JsText {
    /** `String.prototype.trim` / `\s`: WhiteSpace and LineTerminator of ECMAScript. */
    public fun isWhitespace(char: Char): Boolean = when (char) {
        '\u0009', '\u000A', '\u000B', '\u000C', '\u000D', ' ', ' ', ' ',
        ' ', ' ', ' ', ' ', '　', '﻿',
        -> true
        else -> char in ' '..' '
    }

    public fun trim(value: String): String = value.trim(::isWhitespace)

    /** `[...value].length`: code points, a lone surrogate counting as one. */
    public fun codePoints(value: String): Int = value.codePointCount(0, value.length)

    /** `[...value].slice(0, maximum).join("")`. */
    public fun limitCodePoints(value: String, maximum: Int): String =
        if (codePoints(value) <= maximum) value else value.substring(0, value.offsetByCodePoints(0, maximum))

    /** A NUL or a surrogate that is not half of a pair (`/[\uD800-\uDFFF]/u`). */
    public fun hasNulOrLoneSurrogate(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val char = value[index]
            when {
                char == '\u0000' -> return true
                char.isHighSurrogate() ->
                    if (index + 1 < value.length && value[index + 1].isLowSurrogate()) index++ else return true
                char.isLowSurrogate() -> return true
            }
            index++
        }
        return false
    }
}

/** Identifier, invitation and code rules. */
public object SignInInputs {
    private const val SPACE = "\\u0009-\\u000D\\u0020\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
    private val EMAIL = Regex("^[^${SPACE}@]+@[^${SPACE}@]+\\.[^${SPACE}@]+$")
    private val MAINLAND_MOBILE = Regex("^1[3-9][0-9]{9}$")
    private val HANDLE = Regex("^[a-z][a-z0-9-]{2,31}$")
    private val INVITATION = Regex("^[A-Za-z0-9_-]{22}$")
    private val CODE = Regex("^[0-9]{6}$")
    private val PHONE_PREFIX = Regex("^(?:\\+86|0086)")

    /** At most 254 UTF-16 units, sent trimmed with its case. */
    public const val EMAIL_MAX: Int = 254

    /** Email: trimmed, ≤254 units, `^[^\s@]+@[^\s@]+\.[^\s@]+$`; else null. */
    public fun email(input: String): String? {
        val value = JsText.trim(input)
        return if (value.length <= EMAIL_MAX && EMAIL.matches(value)) value else null
    }

    /**
     * Phone: trimmed, spaces, `(`, `)` and `-` removed, a leading +86 or 0086 dropped, then
     * `^1[3-9]\d{9}$`. Sent as `+86` plus the 11 digits; else null.
     */
    public fun phone(input: String): String? {
        val stripped = JsText.trim(input).filterNot { JsText.isWhitespace(it) || it == '(' || it == ')' || it == '-' }
        val digits = PHONE_PREFIX.replaceFirst(stripped, "")
        return if (MAINLAND_MOBILE.matches(digits)) "+86$digits" else null
    }

    /** What a typed phone keeps: a leading +86 or 0086 is dropped as it is typed. */
    public fun typedPhone(input: String): String = PHONE_PREFIX.replaceFirst(input, "")

    /** The channel's normalized identifier, or null. */
    public fun identifier(channel: AuthChannel, input: String): String? =
        if (channel == AuthChannel.EMAIL) email(input) else phone(input)

    /** Handle: trimmed (no case folding), `^[a-z][a-z0-9-]{2,31}$`; else null. */
    public fun handle(input: String): String? = JsText.trim(input).takeIf { HANDLE.matches(it) }

    /** Invitation: trimmed, `^[A-Za-z0-9_-]{22}$`; else null. */
    public fun invitation(input: String): String? = JsText.trim(input).takeIf { INVITATION.matches(it) }

    /** Code input and paste keep ASCII digits only, the first six (no auto-submit, ruling 27). */
    public fun code(input: String): String = input.filter { it in '0'..'9' }.take(6)

    public fun isCode(value: String): Boolean = CODE.matches(value)
}

/** The creation policy (`authPasswordSchema`). Never applied on sign-in (B03). */
public object PasswordPolicy {
    /** 6–20 code points, an ASCII uppercase letter and an ASCII digit, no NUL or lone surrogate; not trimmed. */
    public fun isValid(value: String): Boolean {
        val length = JsText.codePoints(value)
        return length in 6..20 && value.any { it in 'A'..'Z' } && value.any { it in '0'..'9' } &&
            !JsText.hasNulOrLoneSurrogate(value)
    }

    /** The sign-in password cap of the contract (`max(80)` UTF-16 units). */
    public const val SIGN_IN_MAX: Int = 80
}

/** 昵称 (auth-flow.tsx `confirm`; profile-editor.tsx). */
public object Nicknames {
    public const val MAX: Int = 40

    /** Trimmed, 1–40 UTF-16 units; else null (「昵称需要 1 到 40 个字符。」). */
    public fun normalize(input: String): String? = JsText.trim(input).takeIf { it.length in 1..MAX }
}

/** A 斋号 write: the combined name and its suffix; both empty clears the studio name. */
public data class StudioNameWrite(val studioName: String, val studioNameSuffix: String) {
    public val clears: Boolean get() = studioName.isEmpty()
}

/** The 斋号 pair (`studioNameInput`, `studioNameInputSchema`, studio-name-field.tsx). */
public object StudioNames {
    /** The 称谓 select; anything else is 其他 with a custom suffix. */
    public val SUFFIXES: List<String> = listOf("斋", "堂", "室", "房", "庐")
    public const val DEFAULT_SUFFIX: String = "斋"
    public const val NAME_MAX: Int = 5
    public const val SUFFIX_MAX: Int = 2
    public const val DISPLAY_MAX: Int = 7

    public fun isCustomSuffix(suffix: String): Boolean = suffix !in SUFFIXES

    /** The 名称 field limit, applied after IME composition ends (ruling 27). */
    public fun limitName(value: String): String = JsText.limitCodePoints(value, NAME_MAX)

    /** The 自定义称谓 field limit, applied after IME composition ends. */
    public fun limitSuffix(value: String): String = JsText.limitCodePoints(value, SUFFIX_MAX)

    /**
     * `studioNameInput(name, suffix)`: base = trimmed name, ending = trimmed suffix; a blank name
     * clears both; otherwise base 1–5 code points, suffix 1–2, display ≤7, no NUL or lone
     * surrogate. Null when invalid (「斋号名称最多 5 字，称谓需要 1 到 2 字。」).
     */
    public fun input(name: String, suffix: String): StudioNameWrite? {
        val base = JsText.trim(name)
        val ending = JsText.trim(suffix)
        return pair(if (base.isEmpty()) "" else base + ending, if (base.isEmpty()) "" else ending)
    }

    /** `studioNameInputSchema`: the trimmed display and suffix, then `validStudioNamePair`. */
    public fun pair(studioName: String, studioNameSuffix: String): StudioNameWrite? {
        val display = JsText.trim(studioName)
        val ending = JsText.trim(studioNameSuffix)
        if (JsText.codePoints(display) > DISPLAY_MAX || JsText.hasNulOrLoneSurrogate(display)) return null
        if (JsText.codePoints(ending) > SUFFIX_MAX || JsText.hasNulOrLoneSurrogate(ending)) return null
        if (display.isEmpty() && ending.isEmpty()) return StudioNameWrite("", "")
        if (ending.isEmpty() || !display.endsWith(ending)) return null
        val base = display.substring(0, display.length - ending.length)
        if (base != JsText.trim(base) || JsText.codePoints(base) !in 1..NAME_MAX) return null
        return StudioNameWrite(display, ending)
    }

    /** The 显示为 preview: the combined name when valid and not empty. */
    public fun preview(name: String, suffix: String): String? = input(name, suffix)?.studioName?.takeIf { it.isNotEmpty() }

    /** The suffix an editor starts with: the stored one, else 斋. */
    public fun initialSuffix(stored: String?): String = stored?.takeIf { it.isNotEmpty() } ?: DEFAULT_SUFFIX
}
