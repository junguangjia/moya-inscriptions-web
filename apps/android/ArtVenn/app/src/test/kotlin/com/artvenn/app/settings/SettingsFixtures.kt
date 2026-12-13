package com.artvenn.app.settings

import com.artvenn.app.data.PolicyLinks
import com.artvenn.app.data.SettingsSources
import com.artvenn.model.DiscoverInterestOption
import com.artvenn.model.InterestDimension
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.ThemePreference
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal const val TEST_WEB_ORIGIN = "http://127.0.0.1:3000"

internal fun interestOption(dimension: InterestDimension, value: String, label: String = value) =
    DiscoverInterestOption(dimension, value, label, 3)

/**
 * Fake Settings sources over an in-memory preference flow (shared with the fake 发现 sources when
 * a test wires both). [options] null fails the read; [gate] holds it until completed.
 */
internal class FakeSettingsSources(
    val preferenceFlow: MutableStateFlow<DevicePreferences> = MutableStateFlow(DevicePreferences()),
    override val policyLinks: PolicyLinks? = PolicyLinks.on(TEST_WEB_ORIGIN),
) : SettingsSources {
    var options: List<DiscoverInterestOption>? = emptyList()
    var optionRequests = 0
    var gate: CompletableDeferred<Unit>? = null
    var saveGate: CompletableDeferred<Unit>? = null
    val themeWrites = CopyOnWriteArrayList<ThemePreference>()
    val layoutWrites = CopyOnWriteArrayList<FeedLayout>()
    val discoverWrites = CopyOnWriteArrayList<DiscoverPreferences>()

    override val preferences = preferenceFlow

    override val latestPreferences: DevicePreferences get() = preferenceFlow.value

    override suspend fun interestOptions(): List<DiscoverInterestOption> {
        optionRequests++
        gate?.await()
        return options ?: throw ReadingRequestException(ReadingFailure.NETWORK)
    }

    override suspend fun setTheme(theme: ThemePreference) {
        themeWrites += theme
        preferenceFlow.update { it.copy(theme = theme) }
    }

    override suspend fun setFeedLayout(layout: FeedLayout) {
        layoutWrites += layout
        preferenceFlow.update { it.copy(feedLayout = layout) }
    }

    override suspend fun setDiscoverPreferences(preferences: DiscoverPreferences) {
        saveGate?.await()
        discoverWrites += preferences
        preferenceFlow.update { it.copy(discover = preferences) }
    }
}
