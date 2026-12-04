package com.artvenn.app.data

import android.app.Application
import android.net.ConnectivityManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.media.AvatarSaveIntent
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

/**
 * A pending avatar intent after a guest cold start (A2b ruling 23, B31): signing in to its account
 * resumes it on the confirmation, on each return to the foreground and when connectivity returns,
 * with no Settings, 用户 page or profile editor ever composed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AvatarResumeTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val backend = ScriptedBackend()
    private lateinit var graph: AppGraph

    @Before
    fun setUp() {
        File(context.filesDir, "avatar-save").deleteRecursively()
        graph = sessionGraph(backend)
        // An intent this account left behind before the launch (its PNG and ids in app files).
        val store = FileAvatarSaveStore({ FileAvatarSaveStore.directory(context.filesDir) }, Dispatchers.Unconfined)
        runBlocking {
            store.create(
                AvatarSaveIntent(READER_ID, "00000000-0000-4000-8000-000000000001", "00000000-0000-4000-8000-000000000002"),
                byteArrayOf(1, 2, 3),
            )
        }
    }

    private fun uploads() = backend.calls(UPLOAD).size

    /** Runs the main Looper before each check (the avatar save runs on the main thread; TestWaits.kt). */
    private fun waitWithMainLooper(condition: () -> Boolean) = com.artvenn.app.waitWithMainLooper(WAIT_MS, POLL_MS, condition)

    @Test
    fun aGuestColdStartResumesThePendingIntentOnceTheAccountSignsIn() {
        backend.answer(ME, 200, READER_JSON)
        // A transient failure: the save stays pending, so each trigger runs it again.
        backend.answer(UPLOAD, 500)
        graph.setForeground(true)
        graph.firstFrameShown()
        graph.afterFirstFrame()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("A guest launch builds no avatar save", graph.avatarSavesHandle.isInitialized())

        val transport = graph.sessionTransportHandle.value
        runBlocking {
            val reader = AccountProfile(READER_ID, "reader", "读者甲")
            transport.completeSignIn(SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader), SignInKind.ORDINARY, emptySet())
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("The sign-in starts the avatar save", graph.avatarSavesHandle.isInitialized())
        assertTrue("No write before the account is confirmed", uploads() == 0)

        // The confirmation resumes the intent.
        runBlocking { transport.checkIdentity().await() }
        waitWithMainLooper { uploads() == 1 }

        // Each return to the foreground runs it again (a run still in flight answers Busy).
        waitWithMainLooper {
            graph.setForeground(false)
            graph.setForeground(true)
            uploads() >= 2
        }

        // So does connectivity regained while in the foreground.
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val callbacks = shadowOf(manager).networkCallbacks
        assertTrue("The avatar save listens for connectivity", callbacks.isNotEmpty())
        val before = uploads()
        waitWithMainLooper {
            callbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
            uploads() > before
        }

        assertFalse("No Settings", graph.settingsSourcesHandle.isInitialized())
        assertFalse("No account Settings", graph.accountSettingsSourcesHandle.isInitialized())
        assertFalse("No 用户 page", graph.userPageSourcesHandle.isInitialized())
        assertFalse("No profile editor", graph.profileMediaSourcesHandle.isInitialized())
    }

    // Ruling 23 for a signed-in launch (AppGraph.watchConnectivity): connectivity regained resumes
    // the pending avatar save in the foreground, and does nothing while the app is in the background.
    @Test
    fun connectivityRegainedResumesTheAvatarSaveOnlyInTheForeground() {
        backend.answer(ME, 200, READER_JSON)
        backend.answer(UPLOAD, 500)
        val transport = graph.sessionTransportHandle.value
        runBlocking {
            val reader = AccountProfile(READER_ID, "reader", "读者甲")
            transport.completeSignIn(SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader), SignInKind.ORDINARY, emptySet())
            transport.checkIdentity().await()
        }
        graph.setForeground(true)
        graph.firstFrameShown()
        graph.afterFirstFrame()
        waitWithMainLooper { uploads() == 1 }
        settle { backend.seen.size }
        val callbacks = shadowOf(context.getSystemService(ConnectivityManager::class.java)).networkCallbacks
        assertEquals("one connectivity callback", 1, callbacks.size)

        // In the background: nothing runs.
        graph.setForeground(false)
        val background = uploads()
        callbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
        settle { backend.seen.size }
        assertEquals(background, uploads())

        // Back in the foreground (which itself resumes once), connectivity runs it again.
        graph.setForeground(true)
        waitWithMainLooper { uploads() == background + 1 }
        settle { backend.seen.size }
        val before = uploads()
        waitWithMainLooper {
            callbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
            uploads() > before
        }
    }

    private companion object {
        const val UPLOAD = "/v1/community/media"
        const val WAIT_MS = 10_000L
        const val POLL_MS = 10L
    }
}
