package com.artvenn.app.profile

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.data.BLOCK
import com.artvenn.app.data.FOLLOW
import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.LocalProfileSources
import com.artvenn.app.data.LocalSocialState
import com.artvenn.app.data.LocalUserPageSources
import com.artvenn.app.data.READER_ID
import com.artvenn.app.data.SAVED
import com.artvenn.app.data.SESSION_BACKEND
import com.artvenn.app.data.SHARE_WEB_ORIGIN
import com.artvenn.app.data.SOCIAL_AUTHOR
import com.artvenn.app.data.ScriptedBackend
import com.artvenn.app.data.idleUntil
import com.artvenn.app.data.settle
import com.artvenn.app.data.signInAndConfirm
import com.artvenn.app.data.softwareKey
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import okhttp3.Interceptor
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The profile layer's social wiring (A2b B24 to B26; rulings 17, 18 and 20) with the real social
 * state on scripted answers and fake profile reads, against apps/web/features/authors/author-profile.tsx
 * (the follow re-reads the profile through `authorRevision`, and its label and counts change only
 * then; 屏蔽 confirmed closes the profile) and people-list.tsx (`dismissible={!mutating}`: Back
 * waits while a run is processing).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileLayerSocialTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Holds a follow command at the network edge while [hold] is set; [entered] counts held calls. */
    private class CommandGate : Interceptor {
        @Volatile var hold: CountDownLatch? = null
        @Volatile var entered = 0

        override fun intercept(chain: Interceptor.Chain): Response {
            if (chain.request().url.encodedPath == FOLLOW) {
                hold?.let { latch ->
                    entered += 1
                    latch.await(WAIT_MS, TimeUnit.MILLISECONDS)
                }
            }
            return chain.proceed(chain.request())
        }
    }

    private val backend = ScriptedBackend()
    private val gate = CommandGate()
    private val graph = graph()
    private val sources = FakeProfileSources()
    private val actions = CopyOnWriteArrayList<ShellAction>()
    private var outerBacks = 0

    @After
    fun release() {
        gate.hold?.countDown()
    }

    /** A graph like `socialGraph`, with [gate] in front of the scripted Backend. */
    private fun graph(): AppGraph {
        val context = ApplicationProvider.getApplicationContext<Application>()
        File(context.noBackupFilesDir, "credentials").deleteRecursively()
        File(context.filesDir, "reader").deleteRecursively()
        val aes = softwareKey()
        return AppGraph(
            context,
            NetworkConfig(backendOrigin = SESSION_BACKEND, allowCleartext = false, interceptors = listOf(gate, backend)),
            webOrigin = SHARE_WEB_ORIGIN,
            credentialCipher = { KeystoreCredentialCipher { aes } },
        )
    }

    /** [own]: the app's 用户 sources too, as the shell provides them (the reader's own lists). */
    private fun show(layer: ShellLayer.Profile, own: Boolean = false) {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalProfileSources provides lazyOf(sources),
                    LocalContentActions provides graph.contentActionsHandle,
                    LocalSocialState provides graph.socialStateHandle,
                    LocalUserPageSources provides graph.userPageSourcesHandle.takeIf { own },
                ) {
                    // Registered first, so it hears system Back only when nothing in the layer takes it.
                    BackHandler { outerBacks += 1 }
                    ProfileLayer(layer, top = true, onAction = { actions += it })
                }
            }
        }
        rule.waitForIdle()
    }

    private fun waitFor(condition: () -> Boolean) {
        idleUntil(WAIT_MS, condition)
        rule.waitForIdle()
    }

    private fun shown(text: String): Boolean = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun systemBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun author(following: Boolean, followers: Int) =
        authorProfile(id = SOCIAL_AUTHOR, name = "墨池拾遗", followers = followers).copy(following = following)

    @Test
    fun aFollowChangesTheLabelAndCountsOnlyWhenTheProfileReadsAgain() {
        signInAndConfirm(graph, backend)
        backend.answer(FOLLOW, 200, SAVED)
        sources.authors += Scripted.Value(author(following = false, followers = 2))
        sources.authors += Scripted.Value(author(following = true, followers = 3))
        show(ShellLayer.Profile(SOCIAL_AUTHOR))
        waitFor { shown("关注") }
        rule.onNodeWithText("粉丝 2").assertExists()

        // Hold the re-read: the command answers first, and the profile keeps its label meanwhile.
        sources.gate = CompletableDeferred()
        rule.onNodeWithText("关注").performClick()
        waitFor { backend.calls(FOLLOW).size == 1 && sources.requests.count { it == "author:$SOCIAL_AUTHOR" } == 2 }
        assertTrue(backend.calls(FOLLOW).single().body!!.contains("\"enabled\":true"))
        rule.onNodeWithText("关注").assertExists()
        rule.onAllNodesWithText("取消关注").assertCountEquals(0)
        rule.onNodeWithText("粉丝 2").assertExists()

        sources.gate!!.complete(Unit)
        waitFor { shown("取消关注") }
        rule.onNodeWithText("粉丝 3").assertExists()
        assertEquals(1, backend.calls(FOLLOW).size)
        assertTrue(actions.isEmpty())
    }

    // Ruling 17 at the screen level: a fast double tap on 关注 sends one command; the second tap
    // lands while the first is in flight (held at the network edge) and is ignored.
    @Test
    fun aFastDoubleTapOnFollowSendsOneCommand() {
        signInAndConfirm(graph, backend)
        backend.answer(FOLLOW, 200, SAVED)
        sources.authors += Scripted.Value(author(following = false, followers = 2))
        show(ShellLayer.Profile(SOCIAL_AUTHOR))
        waitFor { shown("关注") }
        val latch = CountDownLatch(1)
        gate.hold = latch
        rule.onNodeWithText("关注").performTouchInput {
            click()
            advanceEventTime(60)
            click()
        }
        waitFor { gate.entered == 1 }
        // While the first is held, the second tap has had every chance to send.
        settle { gate.entered + backend.calls(FOLLOW).size }
        assertEquals(1, gate.entered)
        latch.countDown()
        waitFor { backend.calls(FOLLOW).size == 1 }
        settle { backend.seen.size }
        assertEquals(1, backend.calls(FOLLOW).size)
        assertEquals(1, gate.entered)
    }

    @Test
    fun aConfirmedBlockClosesTheProfile() {
        signInAndConfirm(graph, backend)
        backend.answer(BLOCK, 200, SAVED)
        sources.authors += Scripted.Value(author(following = true, followers = 2))
        show(ShellLayer.Profile(SOCIAL_AUTHOR))
        waitFor { rule.onAllNodesWithContentDescription("更多操作").fetchSemanticsNodes().isNotEmpty() }
        val revision = graph.revisions.revision.value

        rule.onNodeWithContentDescription("更多操作").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("屏蔽").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("屏蔽 墨池拾遗？双方的关注将移除。").assertExists()
        assertTrue(backend.calls(BLOCK).isEmpty())
        rule.onNodeWithText("确定").performClick()

        val close = ShellAction.CloseLayer(ShellLayer.Profile(SOCIAL_AUTHOR).identity)
        waitFor { close in actions }
        assertEquals(listOf<ShellAction>(close), actions.toList())
        assertEquals(1, backend.calls(BLOCK).size)
        assertTrue(backend.calls(BLOCK).single().body!!.contains("\"enabled\":true"))
        assertTrue(graph.revisions.revision.value > revision)
    }

    @Test
    fun systemBackWaitsWhileAnOwnListRunIsProcessing() {
        signInAndConfirm(graph, backend)
        backend.answer(FOLLOW, 200, SAVED)
        sources.following += Scripted.Value(peoplePage(listOf(person(1)), total = 1))
        // The own 关注 list over the 用户 destination.
        show(ShellLayer.Profile(READER_ID, ProfilePeople.FOLLOWING, peopleOnly = true), own = true)
        waitFor { shown("取关") }

        gate.hold = CountDownLatch(1)
        rule.onNodeWithText("取关").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("取消关注这 1 位用户？").assertExists()
        rule.onNodeWithText("确定").performClick()
        waitFor { gate.entered == 1 }
        rule.onNodeWithText("正在逐一处理，请稍候…").assertExists()

        systemBack()
        assertEquals(0, outerBacks)
        assertTrue(actions.isEmpty())

        gate.hold!!.countDown()
        waitFor { backend.calls(FOLLOW).size == 1 && !shown("正在逐一处理，请稍候…") }
        systemBack()
        assertEquals(1, outerBacks)
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
