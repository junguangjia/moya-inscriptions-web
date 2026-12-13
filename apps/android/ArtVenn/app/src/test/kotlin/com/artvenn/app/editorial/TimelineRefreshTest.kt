package com.artvenn.app.editorial

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.artvenn.app.data.ScriptedBackend
import com.artvenn.app.data.TimelineDirectory
import com.artvenn.app.data.sessionGraph
import com.artvenn.app.discussion.discussionReader
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.PublicApiDtoCodec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-mdpi")
class TimelineRefreshTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun awaitText(text: String) {
        rule.waitUntil(5_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private val path = "/v1/community/timeline"
    private val counts = "$path/post-counts"
    private val rows = """{"entries":[{"id":"entry","title":"旧条目","fullTitle":"合成条目","chapter":"商","precision":"year",
            "startYear":-1200,"endYear":-1200,"dateLabel":null,"disputed":false,"onAxis":true,"catalogId":null,
            "groupId":null,"groupTitle":null,"holder":null,"polity":null,"province":null,"media":null}]}"""

    @Test
    fun reentryReusesTheDirectoryAndCountsButInvalidationDropsBoth() {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        val sources = graph.editorialSourcesHandle
        backend.answer(path, 200, rows)
        backend.answer(path, 200, rows.replace("旧条目", "新条目"))
        backend.answer(counts, 200, """{"counts":{"entry":2}}""")
        backend.answer(counts, 200, """{"counts":{"entry":3}}""")
        val mounted = mutableStateOf(true)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalEditorialSources provides sources) {
                    if (mounted.value) TimelinePanel(true, PaddingValues(), null) {}
                }
            }
        }
        awaitText("2 篇帖子")
        rule.runOnIdle { mounted.value = false }
        rule.waitForIdle()
        rule.onNodeWithTag("timeline-feed").assertDoesNotExist()
        rule.runOnIdle { mounted.value = true }
        rule.waitForIdle()
        rule.onNodeWithText("旧条目").assertExists()
        rule.onNodeWithText("2 篇帖子").assertExists()
        assertEquals(1, backend.calls(path).size)
        assertEquals(1, backend.calls(counts).size)

        rule.runOnIdle { graph.revisions.bump() }
        awaitText("3 篇帖子")
        rule.onNodeWithText("新条目").assertExists()
        assertEquals(2, backend.calls(path).size)
        assertEquals(2, backend.calls(counts).size)
        rule.runOnIdle { mounted.value = false }
        rule.waitForIdle()
        val source = sources.value
        val reader = source.identity.value.discussionReader()
        val revision = source.contentRevision.value
        assertTrue(source.cachedTimeline(reader, revision) != null)
        assertEquals(3L, source.knownPostCount(reader, revision, "entry"))
        source.clearReader()
        assertNull(source.cachedTimeline(reader, revision))
        assertNull(source.knownPostCount(reader, revision, "entry"))
    }

    @Test
    fun firstVisitAfterProcessRestartShowsTheDirectoryWhileTheNetworkIsStillHeld() {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        val sources = graph.editorialSourcesHandle
        val reader = sources.value.identity.value.discussionReader()
        val revision = sources.value.contentRevision.value
        runBlocking {
            val preview = TimelineDirectory.from(PublicApiDtoCodec.decodeTimeline(rows), System.currentTimeMillis())
            graph.publicDirectoryStore.saveTimelineDirectory(preview) { true }
            sources.value.prepareTimeline(reader, revision, allowNetwork = false)
        }
        assertTrue(backend.calls(path).isEmpty())
        assertTrue(backend.calls(counts).isEmpty())
        assertNull(sources.value.knownPostCount(reader, revision, "entry"))
        backend.answer(path, 200, rows.replace("旧条目", "新条目"))
        backend.answer(counts, 200, """{"counts":{"entry":3}}""")
        val gate = backend.holdNextResponse(path)
        try {
            rule.setContent {
                ArtVennTheme(ArtVennAppearance.LIGHT) {
                    CompositionLocalProvider(LocalEditorialSources provides sources) {
                        TimelinePanel(true, PaddingValues(), null) {}
                    }
                }
            }
            awaitText("旧条目")
            rule.waitUntil(5_000) { backend.calls(path).isNotEmpty() }
            assertTrue(backend.calls(counts).isEmpty())
        } finally {
            gate.countDown()
        }
        awaitText("3 篇帖子")
        rule.onNodeWithText("新条目").assertExists()
        rule.onNodeWithText("旧条目").assertDoesNotExist()
        assertEquals(1, backend.calls(path).size)
    }

    @Test
    fun pullBypassesCacheAndFailedReadKeepsPreviousRowsAndCountsUntilRetry() {
        val backend = ScriptedBackend()
        val sources = sessionGraph(backend).editorialSourcesHandle
        backend.answer(path, 200, rows)
        backend.answer(path, 503)
        backend.answer(path, 200, rows.replace("旧条目", "新条目"))
        backend.answer(counts, 200, """{"counts":{"entry":2}}""")
        backend.answer(counts, 200, """{"counts":{"entry":3}}""")
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalEditorialSources provides sources) {
                    TimelinePanel(true, PaddingValues(), null) {}
                }
            }
        }
        awaitText("2 篇帖子")
        rule.onNodeWithTag("timeline-feed").performTouchInput {
            swipeDown(startY = height * .2f, endY = height * .9f)
        }
        awaitText("时间轴暂时不可用")
        rule.onNodeWithText("旧条目").assertExists()
        rule.onNodeWithText("2 篇帖子").assertExists()
        assertEquals(2, backend.calls(path).size)
        assertEquals(1, backend.calls(counts).size)
        rule.onNodeWithText("重试").performClick()
        awaitText("3 篇帖子")
        rule.onNodeWithText("新条目").assertExists()
        rule.onNodeWithText("旧条目").assertDoesNotExist()
        assertEquals(3, backend.calls(path).size)
        assertEquals(2, backend.calls(counts).size)
    }
}
