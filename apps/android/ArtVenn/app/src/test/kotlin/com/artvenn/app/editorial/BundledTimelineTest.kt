package com.artvenn.app.editorial

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.performClick
import com.artvenn.app.data.ME
import com.artvenn.app.data.READER_ID
import com.artvenn.app.data.READER_JSON
import com.artvenn.app.data.SYNTHETIC_SESSION_VALUE
import com.artvenn.app.data.ScriptedBackend
import com.artvenn.app.data.TimelineDirectory
import com.artvenn.app.data.sessionGraph
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.graph.AppGraph
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInKind
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-mdpi")
class BundledTimelineTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val path = "/v1/community/timeline"
    private val counts = "$path/post-counts"
    private val data = """{"entries":[{"id":"row","title":"内置条目","fullTitle":"合成条目","chapter":"商","precision":"year",
        "startYear":-1200,"endYear":-1200,"dateLabel":null,"disputed":false,"onAxis":true,"catalogId":null,
        "groupId":null,"groupTitle":null,"holder":null,"polity":null,"province":null,"media":null}]}"""
    private val replacement = data.replace("row", "second").replace("内置条目", "更新条目")
    private val asset = Json.encodeToString(TimelineDirectory.serializer(),
        TimelineDirectory.from(PublicApiDtoCodec.decodeTimeline(data), 1L))

    private fun reader(graph: AppGraph, contents: String = asset) = EditorialSources(
        graph.publicApi, { graph.sessionTransportHandle.value }, Dispatchers.IO, graph.revisions.contentRevision,
        graph.publicDirectoryStore, { contents.byteInputStream() },
    )

    private fun render(sources: EditorialSources) {
        val handle = lazyOf(sources)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalEditorialSources provides handle) {
                    TimelinePanel(true, PaddingValues(), null) {}
                }
            }
        }
    }

    private fun await(text: String) {
        rule.waitUntil(5_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun firstInstallShowsPackagedTextBeforeTheNetworkAndAdoptsWithdrawalsOnRestart() {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        backend.answer(path, 200, replacement)
        backend.answer(counts, 200, """{"counts":{"second":3}}""")
        val held = backend.holdNextResponse(path)
        try {
            render(reader(graph))
            await("内置条目")
            rule.waitUntil(5_000) { backend.calls(path).size == 1 }
            assertTrue(backend.calls(counts).isEmpty())
        } finally {
            held.countDown()
        }
        await("3 篇帖子")
        rule.onNodeWithText("内置条目").assertDoesNotExist()
        rule.onNodeWithText("更新条目").assertExists()
        val restarted = reader(graph)
        runBlocking {
            val identity = restarted.identity.value.discussionReader()
            val snapshot = checkNotNull(restarted.restoreTimeline(identity, graph.revisions.contentRevision.value))
            assertEquals("second", snapshot.index.timeline.entries.single().id)
            assertTrue(snapshot.index.projected)
            assertNull(snapshot.counts)
        }
        assertEquals(1, backend.calls(path).size)
    }

    @Test
    fun offlineFirstVisitKeepsTheTextAndManualRetryReplacesIt() {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        backend.fail(path, IOException("offline"))
        backend.answer(path, 200, replacement)
        backend.answer(counts, 200, """{"counts":{}}""")
        render(reader(graph))
        await("正在显示本地目录，更新未完成")
        rule.onNodeWithText("内置条目").assertExists()
        rule.onNodeWithText("时间轴暂时不可用").assertDoesNotExist()
        rule.onNodeWithText("重试").performClick()
        await("更新条目")
        assertEquals(2, backend.calls(path).size)
    }

    @Test
    fun emptyOrDeniedRetiresEvenAValidBundleAcrossRecreation() = runBlocking {
        for (status in listOf(200, 403, 404)) {
            val backend = ScriptedBackend()
            val graph = sessionGraph(backend)
            backend.answer(path, status, """{"entries":[]}""")
            val source = reader(graph)
            val identity = source.identity.value.discussionReader()
            val revision = graph.revisions.contentRevision.value
            assertTrue(source.restoreTimeline(identity, revision) != null)
            assertTrue(backend.calls(path).isEmpty())
            assertEquals(status == 200, runCatching { source.timelinePage(identity, revision) }.isSuccess)
            assertNull(reader(graph).restoreTimeline(identity, revision))
        }
    }

    @Test
    fun anUnchangedDirectoryIsNotRewrittenAfterARestoreOrAfterTheMediaExpires() = runBlocking {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        val store = graph.publicDirectoryStore
        assertTrue(store.saveTimelineDirectory(TimelineDirectory.from(PublicApiDtoCodec.decodeTimeline(data), 1L)) { true })
        val source = reader(graph)
        val identity = source.identity.value.discussionReader()
        val revision = graph.revisions.contentRevision.value
        assertTrue(checkNotNull(source.restoreTimeline(identity, revision)).index.projected)
        backend.answer(path, 200, data)
        backend.answer(path, 200, data)
        backend.answer(path, 200, replacement)
        assertFalse(source.timelinePage(identity, revision).index.projected)
        assertEquals(1L, store.readTimelineDirectory()?.savedAt)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(5))
        assertNull(source.cachedTimeline(identity, revision))
        source.timelinePage(identity, revision)
        assertEquals(1L, store.readTimelineDirectory()?.savedAt)
        source.timelinePage(identity, revision, force = true)
        assertEquals("second", store.readTimelineDirectory()?.timeline?.entries?.single()?.id)
        assertEquals(3, backend.calls(path).size)
    }

    @Test
    fun failedPullAfterMediaExpiresRestoresOnlyTheUpdatedText() {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        backend.answer(path, 200, replacement)
        backend.answer(path, 503)
        backend.answer(counts, 200, """{"counts":{"second":2}}""")
        render(reader(graph))
        await("2 篇帖子")
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(5))
        rule.onNodeWithTag("timeline-feed").performTouchInput { swipeDown(startY = height * .2f, endY = height * .9f) }
        await("正在显示本地目录，更新未完成")
        rule.onNodeWithText("更新条目").assertExists()
        rule.onNodeWithText("内置条目").assertDoesNotExist()
        rule.onNodeWithText("2 篇帖子").assertDoesNotExist()
        assertEquals(2, backend.calls(path).size)
    }

    @Test
    fun pendingIdentityCanReadThePackageButARefusedReadRetiresItBeforeRecheck() = runBlocking {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        val session = graph.sessionTransportHandle.value
        val grant = SessionGrant(
            SessionCredential(SYNTHETIC_SESSION_VALUE, "2030-01-01T00:00:00Z"),
            AccountProfile(READER_ID, "reader", "合成读者"),
        )
        session.completeSignIn(grant, SignInKind.ORDINARY, emptySet())
        val source = reader(graph)
        val revision = graph.revisions.contentRevision.value
        val pending = source.identity.value.discussionReader()
        assertNull(pending.confirmedAccountId)
        assertTrue(checkNotNull(source.restoreTimeline(pending, revision)).index.projected)
        assertTrue(backend.calls(path).isEmpty() && backend.calls(counts).isEmpty())
        backend.answer(ME, 200, READER_JSON)
        assertTrue(checkNotNull(session.checkIdentity().await()).confirmed)
        val confirmed = source.identity.value.discussionReader()
        backend.answer(path, 401)
        val hold = backend.holdNextResponse(ME)
        try {
            assertTrue(runCatching { source.timelinePage(confirmed, revision) }.isFailure)
            assertNull(reader(graph).restoreTimeline(source.identity.value.discussionReader(), revision))
        } finally {
            hold.countDown()
        }
        session.checkIdentity().await()
        assertNull(reader(graph).restoreTimeline(source.identity.value.discussionReader(), revision))
    }

    @Test
    fun invalidBundledDataCannotBeUsedAsAnAuthoritativePage() = runBlocking {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        val current = graph.sessionTransportHandle.value.identity.value.discussionReader()
        val revision = graph.revisions.contentRevision.value
        for (bad in listOf("", "broken", asset.replace("内置条目", "https://example.invalid/test"),
            asset.replace("\"catalogId\":null", "\"catalogId\":\"catalog-1\""), "x".repeat(TimelineDirectory.MAX_BYTES + 1))) {
            assertNull(reader(graph, bad).restoreTimeline(current, revision))
        }
        backend.answer(path, 200, replacement)
        val recovered = reader(graph, "broken").timelinePage(current, revision)
        assertEquals("second", recovered.index.timeline.entries.single().id)
    }
}
