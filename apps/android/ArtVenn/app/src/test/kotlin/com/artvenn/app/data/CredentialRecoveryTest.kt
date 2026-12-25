package com.artvenn.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AddAdmission
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.PublicSessionState
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.SignOutCurrentResult
import java.io.File
import javax.crypto.SecretKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * A2b C1 on the device: an unreadable store file is moved aside (kept one generation, never
 * deleted) and the app continues as a guest; credentials that can never be opened (the Keystore
 * key was lost and regenerated) are discarded locally without any request, and the reader sees
 * the guest state. Signing in, adding an account and signing out work afterwards. Nothing logs a
 * credential.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CredentialRecoveryTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val file = CredentialFiles.store(context)
    private val aside = File(file.parentFile, file.name + FileCredentialPersistence.QUARANTINE_SUFFIX)
    private val reader = AccountProfile(READER_ID, "reader", "读者甲")
    private val other = AccountProfile(OTHER_ID, "other", "读者乙")
    private val backend = ScriptedBackend()

    @Before
    fun setUp() {
        file.parentFile?.deleteRecursively()
        File(context.filesDir, "reader").deleteRecursively()
        ShadowLog.clear()
    }

    /** A graph over the credential file as it is (a new process), sealing with [aes]. */
    private fun graph(aes: SecretKey): AppGraph = AppGraph(
        context,
        NetworkConfig(backendOrigin = SESSION_BACKEND, allowCleartext = false, interceptors = listOf(backend)),
        credentialCipher = { KeystoreCredentialCipher { aes } },
    )

    private fun grant(value: String, profile: AccountProfile) =
        SessionGrant(SessionCredential(value, "2026-12-10T00:00:00.000Z"), profile)

    @Test
    fun anUnreadableStoreFileIsMovedAsideAndTheAppContinuesAsAGuest() = runBlocking {
        val damaged = "{\"v\":1,\"records\":[{\"damaged\":".encodeToByteArray()
        file.parentFile!!.mkdirs()
        file.writeBytes(damaged)
        val graph = graph(softwareKey())
        val transport = graph.sessionTransportHandle.value
        assertEquals(PublicSessionState.SIGNED_OUT, graph.publicSession.await())
        transport.retryPendingSignOuts()
        assertEquals(IdentityStatus.GUEST, transport.identity.value.status)
        // Moved aside, not deleted.
        assertArrayEquals(damaged, aside.readBytes())
        assertFalse(file.exists())

        signInAddAndSignOut(graph)
        // One generation is kept: still the damaged bytes.
        assertArrayEquals(damaged, aside.readBytes())
        assertNoCredentialLogged()
    }

    @Test
    fun aRegeneratedKeystoreKeyDiscardsTheStoredCredentialsAndLeavesAGuest() = runBlocking {
        val before = graph(softwareKey())
        assertEquals(
            SignInCompletion.SignedIn(reader, null),
            before.accountSessions.completeSignIn(grant(SYNTHETIC_SESSION_VALUE, reader), SignInKind.ORDINARY),
        )
        backend.seen.clear()

        // A new process whose Keystore key is another one: nothing stored opens any more.
        val after = graph(softwareKey())
        val transport = after.sessionTransportHandle.value
        transport.load()
        // The first frame still shows the stored account (read without the cipher).
        assertEquals(READER_ID, transport.identity.value.accountId)
        transport.checkIdentity().await()
        assertEquals(IdentityStatus.GUEST, transport.identity.value.status)
        assertNull(transport.identity.value.accountId)
        // Neither presented nor signed out: nothing was sent for it, and it left the file.
        assertTrue(backend.seen.isEmpty())
        assertTrue(after.credentialStore.snapshot().records.isEmpty())
        assertTrue(CredentialFiles.store(context).readText().let { !it.contains(READER_ID) })

        signInAddAndSignOut(after)
        assertNoCredentialLogged()
    }

    /** Sign-in, add an account, then 退出登录, each through the transport. */
    private suspend fun signInAddAndSignOut(graph: AppGraph) {
        val transport = graph.sessionTransportHandle.value
        backend.answer(ME, 200, READER_JSON)
        assertEquals(
            SignInCompletion.SignedIn(reader, null),
            transport.completeSignIn(grant(SYNTHETIC_SESSION_VALUE, reader), SignInKind.ORDINARY, emptySet()),
        )
        assertTrue(transport.checkIdentity().await()!!.confirmed)

        val admission = transport.admitAddition()
        assertTrue(admission is AddAdmission.Admitted)
        assertEquals(
            SignInCompletion.SignedIn(other, READER_ID),
            transport.completeSignIn(grant(SYNTHETIC_OTHER_VALUE, other), SignInKind.ADD, emptySet()),
        )
        assertEquals(listOf(READER_ID), graph.credentialStore.snapshot().others.map { it.accountId })

        backend.answer(SIGN_OUT, 204, "")
        assertEquals(SignOutCurrentResult.SIGNED_OUT, transport.signOutCurrent(OTHER_ID))
        val signOut = backend.calls(SIGN_OUT).single()
        assertEquals("Bearer $SYNTHETIC_OTHER_VALUE", signOut.authorization)
        assertEquals(OTHER_ID, signOut.assertion)
        assertNull(graph.credentialStore.snapshot().current)
        assertEquals(listOf(READER_ID), graph.credentialStore.snapshot().others.map { it.accountId })
    }

    private fun assertNoCredentialLogged() {
        ShadowLog.getLogs().forEach { line ->
            assertFalse(line.msg, line.msg.orEmpty().contains("synthetic_"))
            assertFalse(line.msg, line.throwable?.toString().orEmpty().contains("synthetic_"))
        }
    }

    private companion object {
        const val OTHER_ID = "user-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}
