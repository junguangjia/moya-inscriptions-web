package com.artvenn.app.data

import com.artvenn.model.DiscoverInterestOption
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ThemePreference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow

/**
 * The Web's policy pages on the configured Web origin (D26), opened in the reader's browser:
 * 服务条款与社区规则 opens the index and 举报与申诉说明 the reporting page
 * (apps/web/features/authors/profile-settings.tsx).
 */
data class PolicyLinks(val terms: String, val reporting: String) {
    companion object {
        const val TERMS_PATH = "/policies"
        const val REPORTING_PATH = "/policies/reporting"

        /** The links on [webOrigin], or null when no Web origin is configured (the rows are hidden). */
        fun on(webOrigin: String): PolicyLinks? {
            val origin = webOrigin.trim().trimEnd('/')
            if (origin.isEmpty()) return null
            return PolicyLinks(origin + TERMS_PATH, origin + REPORTING_PATH)
        }
    }
}

/**
 * What Settings reads and writes (M07 to M10): the device preferences, the interest options on
 * the Public API (requested when the 兴趣方向 editor expands) and the policy links.
 */
interface SettingsSources {
    /** The current preferences, then every change. */
    val preferences: Flow<DevicePreferences>

    /** The preferences already read in this process, or null. */
    val latestPreferences: DevicePreferences?

    /** The policy links, or null when no Web origin is configured. */
    val policyLinks: PolicyLinks?

    /** `GET v1/community/discover/interests`; failures are thrown. */
    suspend fun interestOptions(): List<DiscoverInterestOption>

    suspend fun setTheme(theme: ThemePreference)

    suspend fun setFeedLayout(layout: FeedLayout)

    suspend fun setDiscoverPreferences(preferences: DiscoverPreferences)
}

/** [SettingsSources] on the device preference store and the app's Public API access; reads run on [io]. */
class PublicSettingsSources(
    private val api: PublicApiAccess,
    private val preferenceStore: () -> DevicePreferenceStore,
    webOrigin: String,
    private val io: CoroutineDispatcher,
) : SettingsSources {
    override val preferences: Flow<DevicePreferences> get() = preferenceStore().preferences

    override val latestPreferences: DevicePreferences? get() = preferenceStore().latest

    override val policyLinks: PolicyLinks? = PolicyLinks.on(webOrigin)

    override suspend fun interestOptions(): List<DiscoverInterestOption> = api.reading(io) { it.interestOptions().options }

    override suspend fun setTheme(theme: ThemePreference) {
        preferenceStore().setTheme(theme)
    }

    override suspend fun setFeedLayout(layout: FeedLayout) {
        preferenceStore().setFeedLayout(layout)
    }

    override suspend fun setDiscoverPreferences(preferences: DiscoverPreferences) {
        preferenceStore().setDiscover(preferences)
    }
}
