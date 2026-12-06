package com.artvenn.reading

import com.artvenn.model.DiscoverInterests
import com.artvenn.model.InterestDimension
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json

// Device preferences (M08, M09, M10), ported from
// apps/web/features/product-shell/preferences.ts and
// apps/web/features/settings/discover-recommendations.tsx. The app keeps them in
// one string key-value store under the Web's own keys, so the parsing below is
// the Web's validation, tolerant of any stored garbage.

/**
 * The theme choice. Settings lists 跟随系统 ([SYSTEM]), 浅色 ([LIGHT]) and 深色
 * ([DARK]) in [settingsOrder]; the default is [LIGHT].
 */
public enum class ThemePreference(public val wireValue: String) {
    LIGHT("light"),
    DARK("dark"),
    SYSTEM("system"),
    ;

    /** The Web's cycle order: light, dark, system, then light again. */
    public fun next(): ThemePreference = entries[(ordinal + 1) % entries.size]

    public companion object {
        public val DEFAULT: ThemePreference = LIGHT

        /** The order of the 主题 choices in Settings (跟随系统, 浅色, 深色). */
        public val settingsOrder: List<ThemePreference> = listOf(SYSTEM, LIGHT, DARK)

        /** `parseThemePreference`: an unknown or absent value is [DEFAULT]. */
        public fun parse(value: String?): ThemePreference = entries.firstOrNull { it.wireValue == value } ?: DEFAULT
    }
}

/**
 * The 首页布局 choice: [SINGLE] is 书法模式 (the default), [DOUBLE] is 正常模式.
 * It applies to 发现 only; 碑刻 and 书帖 stay two-column.
 */
public enum class FeedLayout(public val wireValue: String) {
    SINGLE("single"),
    DOUBLE("double"),
    ;

    public fun next(): FeedLayout = if (this == SINGLE) DOUBLE else SINGLE

    public companion object {
        /** `defaultFeedLayoutFor`: every phone and tablet defaults to 书法模式. */
        public val DEFAULT: FeedLayout = SINGLE

        /** `parseFeedLayoutPreference`: an explicit choice, or null when none was made. */
        public fun parse(value: String?): FeedLayout? = entries.firstOrNull { it.wireValue == value }
    }
}

/** Chosen interest values by dimension, in the Web's dimension order 类别, 书体, 时代. */
public data class InterestChoices(
    public val category: List<String> = emptyList(),
    public val script: List<String> = emptyList(),
    public val era: List<String> = emptyList(),
) {
    public operator fun get(dimension: InterestDimension): List<String> = when (dimension) {
        InterestDimension.CATEGORY -> category
        InterestDimension.SCRIPT -> script
        InterestDimension.ERA -> era
    }

    public fun with(dimension: InterestDimension, values: List<String>): InterestChoices = when (dimension) {
        InterestDimension.CATEGORY -> copy(category = values)
        InterestDimension.SCRIPT -> copy(script = values)
        InterestDimension.ERA -> copy(era = values)
    }

    /** The number of chosen values across every dimension. */
    public val count: Int get() = category.size + script.size + era.size

    /** True when no dimension holds a value (the interest card may then be offered). */
    public fun isEmpty(): Boolean = count == 0

    /** The request shape: empty dimensions are not sent, so no choice is `{}`. */
    public fun toRequest(): DiscoverInterests = DiscoverInterests(
        category = category.takeIf { it.isNotEmpty() },
        script = script.takeIf { it.isNotEmpty() },
        era = era.takeIf { it.isNotEmpty() },
    )

    public companion object {
        public val EMPTY: InterestChoices = InterestChoices()
    }
}

/** The fields a Discover queue request carries for the preferences (`discoverRequestPreferences`). */
public data class DiscoverRequestPreferences(
    public val interests: DiscoverInterests?,
    public val personalization: String?,
)

/**
 * 推荐 preferences: the 个性化推荐 switch ([enabled], on by default), the interest
 * card dismissal and the chosen interests. They live only on the device.
 */
public data class DiscoverPreferences(
    public val enabled: Boolean = true,
    public val dismissed: Boolean = false,
    public val interests: InterestChoices = InterestChoices.EMPTY,
) {
    /**
     * With the switch on the request always carries `interests` (`{}` without a
     * choice); with it off it carries `personalization: "off"` and no interests.
     */
    public fun requestFields(): DiscoverRequestPreferences =
        if (enabled) DiscoverRequestPreferences(interests.toRequest(), null)
        else DiscoverRequestPreferences(null, PERSONALIZATION_OFF)

    /** 完成: save the draft and dismiss the card. */
    public fun completed(draft: InterestDraft): DiscoverPreferences =
        copy(interests = draft.choices, dismissed = true)

    /** 跳过 on the interest card. */
    public fun skipped(): DiscoverPreferences = copy(dismissed = true)

    /** 清空 in Settings: clears every choice at once and dismisses the card. */
    public fun cleared(): DiscoverPreferences = copy(interests = InterestChoices.EMPTY, dismissed = true)

    public companion object {
        public const val PERSONALIZATION_OFF: String = "off"
        public val DEFAULT: DiscoverPreferences = DiscoverPreferences()
    }
}

/**
 * The interest editor's draft (`InterestChoices` in discover-recommendations.tsx).
 * At most [MAX_SELECTED] values may be chosen in total; at the limit an
 * unselected option is disabled and its toggle is ignored, while selected ones
 * stay enabled.
 */
public data class InterestDraft(public val choices: InterestChoices) {
    public val count: Int get() = choices.count

    public fun isSelected(dimension: InterestDimension, value: String): Boolean = value in choices[dimension]

    /** Whether an option's chip is enabled. */
    public fun isEnabled(dimension: InterestDimension, value: String): Boolean =
        isSelected(dimension, value) || count < MAX_SELECTED

    /** A selected value is removed; another is appended to its dimension while under the limit. */
    public fun toggle(dimension: InterestDimension, value: String): InterestDraft {
        val values = choices[dimension]
        return when {
            value in values -> InterestDraft(choices.with(dimension, values.filter { it != value }))
            count >= MAX_SELECTED -> this
            else -> InterestDraft(choices.with(dimension, values + value))
        }
    }

    /** 完成 is disabled on the interest card until something is chosen; in Settings it is always enabled. */
    public fun canComplete(onCard: Boolean): Boolean = !onCard || count > 0

    public companion object {
        public const val MAX_SELECTED: Int = 12
    }
}

/** Every device preference together. [feedLayout] is null when the reader never chose one. */
public data class DevicePreferences(
    public val theme: ThemePreference = ThemePreference.DEFAULT,
    public val feedLayout: FeedLayout? = null,
    public val discover: DiscoverPreferences = DiscoverPreferences.DEFAULT,
) {
    /** The layout 发现 uses: the explicit choice, else 书法模式. */
    public val effectiveFeedLayout: FeedLayout get() = feedLayout ?: FeedLayout.DEFAULT
}

/**
 * Parsing and serialization of [DevicePreferences] to and from the string map of
 * one key-value store. Reads never throw; writes return the single entry to put.
 * Legacy Web keys (`yoyi.theme-preference`, `yoyi.home-feed-layout`) are never
 * read, written or cleared.
 */
public object DevicePreferencesCodec {
    public const val THEME_KEY: String = "yoyi.theme-preference.v2"

    /** The phone and tablet key; the Web's desktop key never applies on Android. */
    public const val FEED_LAYOUT_KEY: String = "yoyi.home-feed-layout.v2"
    public const val DISCOVER_KEY: String = "yoyi.discover.preferences.v1"

    /** Every key this codec owns. */
    public val keys: Set<String> = setOf(THEME_KEY, FEED_LAYOUT_KEY, DISCOVER_KEY)

    /**
     * Read every preference. [previousDiscover] is returned for the Discover
     * entry when its text is not JSON, as the Web keeps its last value then.
     */
    public fun read(
        values: Map<String, String>,
        previousDiscover: DiscoverPreferences = DiscoverPreferences.DEFAULT,
    ): DevicePreferences = DevicePreferences(
        theme = ThemePreference.parse(values[THEME_KEY]),
        feedLayout = FeedLayout.parse(values[FEED_LAYOUT_KEY]),
        discover = readDiscover(values[DISCOVER_KEY], previousDiscover),
    )

    /**
     * `readDiscoverPreferences`. Absent text is the default. Text that is not
     * JSON keeps [previous]. Any JSON value is read field by field: the switch is
     * off only for a literal `false`, the dismissal is on only for a literal
     * `true`, and interests keep, per dimension in the order category, script,
     * era, the unique strings of 1 to 32 characters up to 12 in total; a
     * dimension left empty is dropped.
     */
    public fun readDiscover(raw: String?, previous: DiscoverPreferences = DiscoverPreferences.DEFAULT): DiscoverPreferences {
        if (raw.isNullOrEmpty()) return DiscoverPreferences.DEFAULT
        val data = try {
            Json.parseToJsonElement(raw)
        } catch (_: SerializationException) {
            return previous
        } catch (_: IllegalArgumentException) {
            return previous
        }
        val obj = data as? JsonObject ?: return DiscoverPreferences.DEFAULT
        val interests = obj["interests"] as? JsonObject
        var remaining = InterestDraft.MAX_SELECTED
        var choices = InterestChoices.EMPTY
        for (dimension in InterestDimension.entries) {
            val list = interests?.get(dimension.wireValue) as? JsonArray ?: continue
            val valid = list
                .mapNotNull { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }
                .filter { it.length in 1..MAX_INTEREST_LENGTH }
                .distinct()
                .take(remaining.coerceAtLeast(0))
            if (valid.isNotEmpty()) choices = choices.with(dimension, valid)
            remaining -= valid.size
        }
        return DiscoverPreferences(
            enabled = (obj["enabled"] as? JsonPrimitive)?.let { !it.isString && it.content == "false" } != true,
            dismissed = (obj["dismissed"] as? JsonPrimitive)?.let { !it.isString && it.content == "true" } == true,
            interests = choices,
        )
    }

    public fun writeTheme(theme: ThemePreference): Pair<String, String> = THEME_KEY to theme.wireValue

    public fun writeFeedLayout(layout: FeedLayout): Pair<String, String> = FEED_LAYOUT_KEY to layout.wireValue

    /** `setDiscoverPreferences`: the JSON `{enabled, dismissed, interests}` with empty dimensions left out. */
    public fun writeDiscover(preferences: DiscoverPreferences): Pair<String, String> {
        val json = buildJsonObject {
            put("enabled", preferences.enabled)
            put("dismissed", preferences.dismissed)
            put(
                "interests",
                buildJsonObject {
                    for (dimension in InterestDimension.entries) {
                        val values = preferences.interests[dimension]
                        if (values.isNotEmpty()) {
                            put(dimension.wireValue, buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
                        }
                    }
                },
            )
        }
        return DISCOVER_KEY to json.toString()
    }

    /** The longest interest value, in UTF-16 units. */
    public const val MAX_INTEREST_LENGTH: Int = 32
}
