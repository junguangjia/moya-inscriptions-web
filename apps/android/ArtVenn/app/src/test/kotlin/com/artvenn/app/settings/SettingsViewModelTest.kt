package com.artvenn.app.settings

import com.artvenn.app.catalog.modelScope
import com.artvenn.app.data.PolicyLinks
import com.artvenn.model.DiscoverInterests
import com.artvenn.model.InterestDimension
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.InterestChoices
import com.artvenn.reading.ThemePreference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings logic (M08 to M10), with discovery-feed.test.tsx and discover-recommendations.tsx as oracle. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val sources = FakeSettingsSources()

    private fun TestScope.model() = SettingsViewModel(sources, modelScope())

    /** The state once the work already due has run (the UI's main dispatcher runs it at once). */
    private fun TestScope.state(model: SettingsViewModel): SettingsUiState {
        runCurrent()
        return model.state.value
    }

    private val options = listOf(
        interestOption(InterestDimension.CATEGORY, "stele", "碑刻"),
        interestOption(InterestDimension.SCRIPT, "楷书"),
        interestOption(InterestDimension.SCRIPT, "行书"),
        interestOption(InterestDimension.ERA, "唐"),
    )

    @Test
    fun startsFromTheStoredPreferencesAndThePolicyLinks() = runTest {
        sources.preferenceFlow.value = DevicePreferences(theme = ThemePreference.DARK, feedLayout = FeedLayout.DOUBLE)
        val model = model()
        advanceUntilIdle()
        assertEquals(ThemePreference.DARK, state(model).preferences.theme)
        assertEquals(FeedLayout.DOUBLE, state(model).preferences.effectiveFeedLayout)
        assertNull("兴趣方向 starts collapsed", state(model).editor)
        assertEquals(PolicyLinks("$TEST_WEB_ORIGIN/policies", "$TEST_WEB_ORIGIN/policies/reporting"), state(model).policyLinks)
        assertEquals(0, sources.optionRequests)
    }

    @Test
    fun themeAndLayoutApplyAtOnceAndAreStored() = runTest {
        val model = model()
        advanceUntilIdle()
        model.setTheme(ThemePreference.SYSTEM)
        model.setFeedLayout(FeedLayout.DOUBLE)
        assertEquals(ThemePreference.SYSTEM, state(model).preferences.theme)
        assertEquals(FeedLayout.DOUBLE, state(model).preferences.feedLayout)
        advanceUntilIdle()
        assertEquals(listOf(ThemePreference.SYSTEM), sources.themeWrites.toList())
        assertEquals(listOf(FeedLayout.DOUBLE), sources.layoutWrites.toList())
    }

    @Test
    fun theSwitchOffMakesTheNextRequestSendPersonalizationOffAndKeepsTheInterests() = runTest {
        val choices = InterestChoices(era = listOf("唐"))
        sources.preferenceFlow.value = DevicePreferences(discover = DiscoverPreferences(interests = choices))
        val model = model()
        advanceUntilIdle()
        assertTrue(state(model).preferences.discover.enabled)
        model.setPersonalization(false)
        advanceUntilIdle()
        val stored = sources.preferenceFlow.value.discover
        assertFalse(stored.enabled)
        assertEquals("interests stay stored", choices, stored.interests)
        val request = stored.requestFields()
        assertEquals("off", request.personalization)
        assertNull(request.interests)

        model.setPersonalization(true)
        advanceUntilIdle()
        assertEquals(DiscoverInterests(era = listOf("唐")), sources.preferenceFlow.value.discover.requestFields().interests)
    }

    @Test
    fun theEditorRequestsOptionsWhenItExpandsAndGroupsThemInWebOrder() = runTest {
        sources.options = options.reversed()
        sources.preferenceFlow.value = DevicePreferences(discover = DiscoverPreferences(interests = InterestChoices(script = listOf("楷书"))))
        val gate = CompletableDeferred<Unit>()
        sources.gate = gate
        val model = model()
        advanceUntilIdle()
        model.toggleInterestEditor()
        val loading = state(model).editor!!
        assertTrue(loading.loading)
        assertTrue(loading.groups.isEmpty())
        model.completeInterests()
        model.clearInterests()
        assertTrue(state(model).editor!!.loading)
        assertTrue(sources.discoverWrites.isEmpty())
        assertFalse(loading.failed)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, sources.optionRequests)
        val editor = state(model).editor!!
        assertEquals(listOf(InterestDimension.CATEGORY, InterestDimension.SCRIPT, InterestDimension.ERA), editor.groups.map { it.first })
        assertEquals("the draft starts from the stored interests", listOf("楷书"), editor.draft.choices.script)

        // Collapsing drops the draft; re-expanding shows the last options while it re-reads.
        model.toggleInterest(InterestDimension.ERA, "唐")
        model.toggleInterestEditor()
        assertNull(state(model).editor)
        model.toggleInterestEditor()
        assertEquals(3, state(model).editor!!.groups.size)
        assertEquals(InterestChoices(script = listOf("楷书")), state(model).editor!!.draft.choices)
        advanceUntilIdle()
        assertEquals(2, sources.optionRequests)
    }

    @Test
    fun aFailedReadShowsRetryAndARetryLoadsAFreshEditor() = runTest {
        sources.options = null
        val model = model()
        advanceUntilIdle()
        model.toggleInterestEditor()
        advanceUntilIdle()
        assertTrue(state(model).editor!!.failed)
        assertTrue(state(model).editor!!.groups.isEmpty())

        // Retry replaces the error with a loading state.
        sources.options = options
        val gate = CompletableDeferred<Unit>()
        sources.gate = gate
        model.retryInterestOptions()
        model.retryInterestOptions()
        advanceUntilIdle()
        assertTrue(state(model).editor!!.loading)
        assertFalse(state(model).editor!!.failed)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, sources.optionRequests)
        assertFalse(state(model).editor!!.failed)
        assertFalse(state(model).editor!!.loading)
        assertEquals(3, state(model).editor!!.groups.size)
    }

    @Test
    fun theSummaryTracksAnOutstandingDeviceWriteAfterTheEditorCloses() = runTest {
        sources.options = options
        sources.saveGate = CompletableDeferred()
        val model = model()
        model.toggleInterestEditor()
        advanceUntilIdle()
        model.toggleInterest(InterestDimension.ERA, "唐")
        model.completeInterests()
        assertNull(state(model).editor)
        assertTrue(state(model).savingInterests)
        sources.saveGate!!.complete(Unit)
        advanceUntilIdle()
        assertFalse(state(model).savingInterests)
        assertEquals(1, state(model).preferences.discover.interests.count)
    }

    @Test
    fun collapsingCancelsTheReadInFlight() = runTest {
        sources.options = options
        sources.gate = CompletableDeferred()
        val model = model()
        advanceUntilIdle()
        model.toggleInterestEditor()
        advanceUntilIdle()
        model.collapseInterestEditor()
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        sources.gate = CompletableDeferred()
        model.toggleInterestEditor()
        assertTrue("the cancelled read left no options", state(model).editor!!.groups.isEmpty())
    }

    @Test
    fun atMostTwelveValuesMayBeChosenAndHiddenStoredValuesCount() = runTest {
        val many = (1..14).map { interestOption(InterestDimension.SCRIPT, "体$it") }
        sources.options = many
        // One stored value the options no longer list.
        sources.preferenceFlow.value = DevicePreferences(discover = DiscoverPreferences(interests = InterestChoices(era = listOf("秦"))))
        val model = model()
        advanceUntilIdle()
        model.toggleInterestEditor()
        advanceUntilIdle()
        many.forEach { model.toggleInterest(InterestDimension.SCRIPT, it.value) }
        val draft = state(model).editor!!.draft
        assertEquals(12, draft.count)
        assertEquals((1..11).map { "体$it" }, draft.choices.script)
        assertFalse(draft.isEnabled(InterestDimension.SCRIPT, "体12"))
        assertTrue("a chosen value stays enabled", draft.isEnabled(InterestDimension.SCRIPT, "体1"))

        model.completeInterests()
        advanceUntilIdle()
        assertNull("完成 collapses the editor", state(model).editor)
        val stored = sources.preferenceFlow.value.discover
        assertEquals(listOf("秦"), stored.interests.era)
        assertEquals(11, stored.interests.script.size)
        assertTrue("完成 dismisses the interest card", stored.dismissed)
    }

    @Test
    fun doneIsEnabledWithoutAChoiceAndClearStoresAtOnceKeepingTheEditorOpen() = runTest {
        sources.options = options
        sources.preferenceFlow.value = DevicePreferences(discover = DiscoverPreferences(interests = InterestChoices(script = listOf("楷书"))))
        val model = model()
        advanceUntilIdle()
        model.toggleInterestEditor()
        advanceUntilIdle()
        model.clearInterests()
        advanceUntilIdle()
        assertEquals(DiscoverPreferences(enabled = true, dismissed = true, interests = InterestChoices.EMPTY), sources.preferenceFlow.value.discover)
        val editor = state(model).editor!!
        assertEquals(0, editor.draft.count)
        assertTrue(editor.draft.canComplete(onCard = false))

        model.completeInterests()
        advanceUntilIdle()
        assertNull(state(model).editor)
        assertEquals(InterestChoices.EMPTY, sources.preferenceFlow.value.discover.interests)
    }

    @Test
    fun noWebOriginMeansNoPolicyLinks() {
        assertNull(PolicyLinks.on(""))
        assertNull(PolicyLinks.on("  "))
        assertEquals(PolicyLinks("https://example.test/policies", "https://example.test/policies/reporting"), PolicyLinks.on("https://example.test/"))
    }
}
