package com.artvenn.reading

import com.artvenn.model.DiscoverInterests
import com.artvenn.model.InterestDimension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ported from apps/web/features/product-shell/preferences.test.ts (every case),
 * plus the Discover preference store of preferences.ts and the interest editor
 * of discover-recommendations.tsx (M08, M09, M10).
 */
class DevicePreferencesTest {
    // preferences.test.ts: parses theme preference light, dark, system, sepia, null.
    @Test
    fun parsesThemePreference() {
        assertEquals(ThemePreference.LIGHT, ThemePreference.parse("light"))
        assertEquals(ThemePreference.DARK, ThemePreference.parse("dark"))
        assertEquals(ThemePreference.SYSTEM, ThemePreference.parse("system"))
        assertEquals(ThemePreference.LIGHT, ThemePreference.parse("sepia"))
        assertEquals(ThemePreference.LIGHT, ThemePreference.parse(null))
    }

    // preferences.test.ts: parses feed layout preference single, double, wide, null.
    @Test
    fun parsesFeedLayoutPreference() {
        assertEquals(FeedLayout.SINGLE, FeedLayout.parse("single"))
        assertEquals(FeedLayout.DOUBLE, FeedLayout.parse("double"))
        assertNull(FeedLayout.parse("wide"))
        assertNull(FeedLayout.parse(null))
    }

    // preferences.test.ts: defaults every device to calligraphy while retaining explicit choices.
    @Test
    fun defaultsToCalligraphyWhileRetainingExplicitChoices() {
        assertEquals(FeedLayout.SINGLE, DevicePreferences().effectiveFeedLayout)
        assertEquals(FeedLayout.SINGLE, DevicePreferencesCodec.read(emptyMap()).effectiveFeedLayout)
        assertEquals(
            FeedLayout.DOUBLE,
            DevicePreferencesCodec.read(mapOf(DevicePreferencesCodec.FEED_LAYOUT_KEY to "double")).effectiveFeedLayout,
        )
    }

    // preferences.test.ts: keeps desktop choices separate from phone/tablet choices.
    // Android is a phone or tablet: it reads only the phone/tablet key.
    @Test
    fun readsOnlyThePhoneAndTabletLayoutKey() {
        assertEquals("yoyi.home-feed-layout.v2", DevicePreferencesCodec.FEED_LAYOUT_KEY)
        val values = mutableMapOf(
            DevicePreferencesCodec.FEED_LAYOUT_KEY to "double",
            "yoyi.desktop-feed-layout.v1" to "single",
        )
        assertEquals(FeedLayout.DOUBLE, DevicePreferencesCodec.read(values).feedLayout)
        values.remove(DevicePreferencesCodec.FEED_LAYOUT_KEY)
        assertNull(DevicePreferencesCodec.read(values).feedLayout)
        values[DevicePreferencesCodec.FEED_LAYOUT_KEY] = "invalid"
        assertNull(DevicePreferencesCodec.read(values).feedLayout)
        assertFalse("yoyi.desktop-feed-layout.v1" in DevicePreferencesCodec.keys)
    }

    // preferences.test.ts: uses canonical storage keys and fails closed when storage is unavailable.
    // A store that cannot be read gives the app an empty map.
    @Test
    fun usesCanonicalKeysAndFailsClosed() {
        assertEquals("yoyi.theme-preference.v2", DevicePreferencesCodec.THEME_KEY)
        val unavailable = DevicePreferencesCodec.read(emptyMap())
        assertEquals(ThemePreference.LIGHT, unavailable.theme)
        assertNull(unavailable.feedLayout)
        assertEquals(DiscoverPreferences.DEFAULT, unavailable.discover)
        assertEquals(DevicePreferencesCodec.THEME_KEY to "dark", DevicePreferencesCodec.writeTheme(ThemePreference.DARK))
        assertEquals(DevicePreferencesCodec.FEED_LAYOUT_KEY to "single", DevicePreferencesCodec.writeFeedLayout(FeedLayout.SINGLE))
    }

    // preferences.test.ts: ignores legacy dark and system preferences without writing or clearing storage.
    @Test
    fun ignoresLegacyPreferences() {
        for (legacyTheme in listOf("dark", "system")) {
            val values = mapOf(
                "yoyi.theme-preference" to legacyTheme,
                "yoyi.home-feed-layout" to "double",
                "yoyi.publishing.original-quality" to "true",
                "artvenn.editor.interruption.test-account" to "synthetic-draft",
                "yoyi-avatar-save-v1:test-account" to "synthetic-avatar",
            )
            val read = DevicePreferencesCodec.read(values)
            assertEquals(ThemePreference.LIGHT, read.theme)
            assertNull(read.feedLayout)
            assertTrue(values.keys.none { it in DevicePreferencesCodec.keys })
        }
    }

    // preferences.test.ts: retains a later dark and system, and normal-mode, choice despite legacy writes.
    @Test
    fun retainsLaterChoicesDespiteLegacyWrites() {
        for (theme in listOf(ThemePreference.DARK, ThemePreference.SYSTEM)) {
            val values = mutableMapOf<String, String>()
            values += DevicePreferencesCodec.writeTheme(theme)
            values += DevicePreferencesCodec.writeFeedLayout(FeedLayout.DOUBLE)
            values["yoyi.theme-preference"] = "light"
            values["yoyi.home-feed-layout"] = "single"
            val read = DevicePreferencesCodec.read(values)
            assertEquals(theme, read.theme)
            assertEquals(FeedLayout.DOUBLE, read.feedLayout)
        }
    }

    // preferences.test.ts: cycles only the approved bounded values.
    @Test
    fun cyclesOnlyTheApprovedValues() {
        assertEquals(ThemePreference.DARK, ThemePreference.LIGHT.next())
        assertEquals(ThemePreference.SYSTEM, ThemePreference.DARK.next())
        assertEquals(ThemePreference.LIGHT, ThemePreference.SYSTEM.next())
        assertEquals(FeedLayout.DOUBLE, FeedLayout.SINGLE.next())
        assertEquals(FeedLayout.SINGLE, FeedLayout.DOUBLE.next())
    }

    // preferences.test.ts: applies theme and layout attributes without creating another theme system.
    // Android has no root attributes; the logical content is the three-valued preference itself.
    @Test
    fun keepsOneThemeModelWithSystemFollowingTheDevice() {
        assertEquals(listOf(ThemePreference.SYSTEM, ThemePreference.LIGHT, ThemePreference.DARK), ThemePreference.settingsOrder)
        assertEquals(listOf("light", "dark", "system"), ThemePreference.entries.map { it.wireValue })
        assertEquals(ThemePreference.LIGHT, ThemePreference.DEFAULT)
    }

    @Test
    fun readsDiscoverPreferencesWithTheWebDefaults() {
        assertEquals(DiscoverPreferences(true, false, InterestChoices.EMPTY), DevicePreferencesCodec.readDiscover(null))
        assertEquals(DiscoverPreferences.DEFAULT, DevicePreferencesCodec.readDiscover(""))
        for (other in listOf("null", "5", "\"text\"", "[]", "true")) {
            assertEquals(DiscoverPreferences.DEFAULT, DevicePreferencesCodec.readDiscover(other), other)
        }
    }

    @Test
    fun keepsThePreviousDiscoverValueForTextThatIsNotJson() {
        val previous = DiscoverPreferences(enabled = false, dismissed = true)
        assertEquals(previous, DevicePreferencesCodec.readDiscover("{not json", previous))
    }

    @Test
    fun readsTheSwitchAndDismissalOnlyFromLiteralBooleans() {
        assertFalse(DevicePreferencesCodec.readDiscover("""{"enabled":false}""").enabled)
        for (value in listOf("\"false\"", "0", "null", "true", "{}")) {
            assertTrue(DevicePreferencesCodec.readDiscover("""{"enabled":$value}""").enabled, value)
        }
        assertTrue(DevicePreferencesCodec.readDiscover("""{"dismissed":true}""").dismissed)
        for (value in listOf("\"true\"", "1", "null", "false")) {
            assertFalse(DevicePreferencesCodec.readDiscover("""{"dismissed":$value}""").dismissed, value)
        }
    }

    @Test
    fun sanitizesInterestsInTheWebOrderWithAGlobalCapOfTwelve() {
        val raw = """{"interests":{
            "era":["唐","宋","元","明","清"],
            "category":["碑刻","",5,null,"碑刻","${"x".repeat(33)}","${"y".repeat(32)}"],
            "script":["楷书","隶书","行书","草书","篆书","魏碑","章草","小楷","大楷","行楷"],
            "unknown":["a"]
        }}"""
        val read = DevicePreferencesCodec.readDiscover(raw).interests
        assertEquals(listOf("碑刻", "y".repeat(32)), read.category)
        assertEquals(10, read.script.size)
        assertEquals(listOf<String>(), read.era)
        assertEquals(12, read.count)
        val oneLeft = DevicePreferencesCodec.readDiscover("""{"interests":{"script":["${(1..11).joinToString("\",\"") { "s$it" }}"],"era":["唐","宋"]}}""")
        assertEquals(listOf("唐"), oneLeft.interests.era)
        assertEquals(InterestChoices.EMPTY, DevicePreferencesCodec.readDiscover("""{"interests":["唐"]}""").interests)
        assertEquals(InterestChoices.EMPTY, DevicePreferencesCodec.readDiscover("""{"interests":{"era":"唐"}}""").interests)
    }

    @Test
    fun writesDiscoverPreferencesAsTheWebJson() {
        val prefs = DiscoverPreferences(enabled = false, dismissed = true, interests = InterestChoices(era = listOf("唐")))
        val (key, text) = DevicePreferencesCodec.writeDiscover(prefs)
        assertEquals("yoyi.discover.preferences.v1", key)
        assertEquals("""{"enabled":false,"dismissed":true,"interests":{"era":["唐"]}}""", text)
        assertEquals(prefs, DevicePreferencesCodec.readDiscover(text))
        assertEquals(
            """{"enabled":true,"dismissed":false,"interests":{}}""",
            DevicePreferencesCodec.writeDiscover(DiscoverPreferences.DEFAULT).second,
        )
    }

    @Test
    fun theRequestCarriesInterestsOnlyWhilePersonalizationIsOn() {
        assertEquals(DiscoverRequestPreferences(DiscoverInterests(), null), DiscoverPreferences.DEFAULT.requestFields())
        assertEquals(
            DiscoverRequestPreferences(null, "off"),
            DiscoverPreferences(enabled = false, interests = InterestChoices(era = listOf("唐"))).requestFields(),
        )
    }

    @Test
    fun theInterestEditorAllowsAtMostTwelveValues() {
        var draft = InterestDraft(InterestChoices.EMPTY)
        for (n in 1..12) draft = draft.toggle(InterestDimension.SCRIPT, "s$n")
        assertEquals(12, draft.count)
        assertFalse(draft.isEnabled(InterestDimension.ERA, "唐"))
        assertTrue(draft.isEnabled(InterestDimension.SCRIPT, "s1"))
        assertEquals(draft, draft.toggle(InterestDimension.ERA, "唐"))
        draft = draft.toggle(InterestDimension.SCRIPT, "s1")
        assertEquals(11, draft.count)
        draft = draft.toggle(InterestDimension.ERA, "唐")
        assertEquals(listOf("唐"), draft.choices.era)
        assertTrue(draft.canComplete(onCard = false))
        assertTrue(InterestDraft(InterestChoices.EMPTY).canComplete(onCard = false))
        assertFalse(InterestDraft(InterestChoices.EMPTY).canComplete(onCard = true))
    }
}
