package com.artvenn.app.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.PolicyLinks
import com.artvenn.app.data.SettingsSources
import com.artvenn.model.DiscoverInterestOption
import com.artvenn.model.InterestDimension
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.InterestCardRules
import com.artvenn.reading.InterestChoices
import com.artvenn.reading.InterestDraft
import com.artvenn.reading.ThemePreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * The expanded 兴趣方向 editor: the options in groups (类别, 书体, 时代; a dimension without options
 * is left out), the draft, and distinct loading, failed and ready states.
 */
@Immutable
data class InterestEditorState(
    val groups: List<Pair<InterestDimension, List<DiscoverInterestOption>>>,
    val draft: InterestDraft,
    val failed: Boolean,
    val loading: Boolean = false,
)

/** The immutable state of the Settings layer. [editor] is null while 兴趣方向 is collapsed. */
@Immutable
data class SettingsUiState(
    val preferences: DevicePreferences = DevicePreferences(),
    val editor: InterestEditorState? = null,
    val policyLinks: PolicyLinks? = null,
    val savingInterests: Boolean = false,
)

/** What the Settings views ask of their ViewModel; tests supply their own. */
interface SettingsIntents {
    fun setTheme(theme: ThemePreference) {}

    fun setFeedLayout(layout: FeedLayout) {}

    fun setPersonalization(enabled: Boolean) {}

    /** 兴趣方向: expands the editor (requesting the options) or collapses it, dropping the draft. */
    fun toggleInterestEditor() {}

    /** Collapses the editor (the root leaving for a child view drops it, as the Web unmounts it). */
    fun collapseInterestEditor() {}

    fun toggleInterest(dimension: InterestDimension, value: String) {}

    fun completeInterests() {}

    fun clearInterests() {}

    fun retryInterestOptions() {}
}

/** The options read of the open editor: the last answer, kept across collapses, or a failure. */
private data class OptionsLoad(val options: List<DiscoverInterestOption>, val failed: Boolean)

/**
 * Settings (M07 to M10), ported from apps/web/features/authors/profile-settings.tsx and
 * apps/web/features/settings/discover-recommendations.tsx.
 *
 * - Theme, layout and the 个性化推荐 switch apply at once in memory, then are stored on the
 *   device off the main thread; the app theme and 发现 follow the stored preferences.
 * - Expanding 兴趣方向 snapshots the stored interests as the draft and requests the options
 *   (`useInterestOptions`): a success replaces the options, any failure shows 重试, and
 *   collapsing cancels the read but keeps its last answer.
 * - 完成 stores the draft and dismisses the interest card, then collapses; 清空 stores no
 *   interests at once, dismisses the card and keeps the editor open. Stored values absent from
 *   the options stay in the draft, count toward the 12 and are written back.
 *
 * [scope] replaces `viewModelScope` in tests.
 */
class SettingsViewModel(
    private val sources: SettingsSources,
    scope: CoroutineScope? = null,
) : ViewModel(), SettingsIntents {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val preferences = MutableStateFlow(sources.latestPreferences ?: DevicePreferences())
    private val editorOpen = MutableStateFlow(false)
    private val load = MutableStateFlow<OptionsLoad?>(null)
    private val draft = MutableStateFlow(InterestDraft(InterestChoices.EMPTY))
    private var optionsJob: Job? = null
    private val pendingInterestWrites = MutableStateFlow(0)

    val state: StateFlow<SettingsUiState> = combine(
        preferences, editorOpen, load, draft, pendingInterestWrites,
    ) { preferences, open, load, draft, pending ->
        SettingsUiState(
            preferences = preferences,
            editor = if (open) InterestEditorState(
                InterestCardRules.groups(load?.options.orEmpty()), draft, failed = load?.failed == true, loading = load == null,
            ) else null,
            policyLinks = sources.policyLinks,
            savingInterests = pending > 0,
        )
    }.stateIn(work, SharingStarted.Eagerly, SettingsUiState(preferences.value, policyLinks = sources.policyLinks))

    init {
        work.launch { sources.preferences.collect { preferences.value = it } }
    }

    override fun setTheme(theme: ThemePreference) {
        preferences.update { it.copy(theme = theme) }
        work.launch { sources.setTheme(theme) }
    }

    override fun setFeedLayout(layout: FeedLayout) {
        preferences.update { it.copy(feedLayout = layout) }
        work.launch { sources.setFeedLayout(layout) }
    }

    /** Off: the next queue request sends `personalization: "off"` and no interests; they stay stored. */
    override fun setPersonalization(enabled: Boolean) {
        applyDiscover(preferences.value.discover.copy(enabled = enabled))
    }

    override fun toggleInterestEditor() {
        if (editorOpen.value) collapseInterestEditor() else expandInterestEditor()
    }

    override fun collapseInterestEditor() {
        if (!editorOpen.value) return
        editorOpen.value = false
        optionsJob?.cancel()
        optionsJob = null
    }

    override fun toggleInterest(dimension: InterestDimension, value: String) {
        if (editorReady) draft.update { it.toggle(dimension, value) }
    }

    override fun completeInterests() {
        if (!editorReady) return
        applyDiscover(preferences.value.discover.completed(draft.value))
        collapseInterestEditor()
    }

    override fun clearInterests() {
        if (!editorReady) return
        draft.value = InterestDraft(InterestChoices.EMPTY)
        applyDiscover(preferences.value.discover.cleared())
    }

    private val editorReady: Boolean get() = editorOpen.value && load.value?.failed == false

    override fun retryInterestOptions() {
        if (editorOpen.value && load.value?.failed == true) requestOptions()
    }

    private fun expandInterestEditor() {
        draft.value = InterestDraft(preferences.value.discover.interests)
        editorOpen.value = true
        requestOptions()
    }

    private fun requestOptions() {
        optionsJob?.cancel()
        if (load.value?.failed == true) {
            load.value = null
            draft.value = InterestDraft(preferences.value.discover.interests)
        }
        optionsJob = work.launch {
            val options = try {
                sources.interestOptions()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (options == null) {
                load.value = OptionsLoad(emptyList(), failed = true)
                return@launch
            }
            load.value = OptionsLoad(options, failed = false)
        }
    }

    /** In memory at once, then stored off the main thread. */
    private fun applyDiscover(next: DiscoverPreferences) {
        preferences.update { it.copy(discover = next) }
        pendingInterestWrites.update { it + 1 }
        work.launch {
            try {
                sources.setDiscoverPreferences(next)
            } finally {
                pendingInterestWrites.update { it - 1 }
            }
        }
    }
}
