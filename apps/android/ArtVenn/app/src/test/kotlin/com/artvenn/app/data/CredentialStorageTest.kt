package com.artvenn.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AccountSessions
import com.artvenn.reading.account.CredentialCipher
import com.artvenn.reading.account.CredentialStore
import com.artvenn.reading.account.IdentityAnswer
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGateway
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.SignOutAnswer
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The credential store on the device (A2b ruling 1, B09, criteria 4 and 5): the AES-GCM cipher
 * through its key seam (Robolectric has no AndroidKeyStore provider, so a software key stands in
 * for the Keystore key), the atomic app-private file, the sealed payload and the public profile
 * read without the cipher.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CredentialStorageTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val file = CredentialFiles.store(context)
    private val reader = AccountProfile(READER_ID, "reader", "读者甲")

    @Before
    fun setUp() {
        file.parentFile?.deleteRecursively()
    }

    @Test
    fun theCipherSealsWithAFreshIvAndOpensOnlyItsOwnPayload() {
        val key = softwareKey()
        val cipher = KeystoreCredentialCipher { key }
        val plain = SYNTHETIC_SESSION_VALUE.encodeToByteArray()
        val first = cipher.encrypt(plain)
        val second = cipher.encrypt(plain)
        // A version byte, a 12-byte IV, then the ciphertext with its 16-byte tag.
        assertEquals(1 + KeystoreCredentialCipher.IV_BYTES + plain.size + 16, first.size)
        assertFalse(first.copyOfRange(1, 13).contentEquals(second.copyOfRange(1, 13)))
        assertFalse(String(first, Charsets.ISO_8859_1).contains(SYNTHETIC_SESSION_VALUE))
        assertArrayEquals(plain, cipher.decrypt(first))
        assertArrayEquals(plain, cipher.decrypt(second))
        val tampered = first.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertRefused { cipher.decrypt(tampered) }
        assertRefused { KeystoreCredentialCipher { softwareKey() }.decrypt(first) }
        assertRefused { cipher.decrypt(byteArrayOf(2) + first.copyOfRange(1, first.size)) }
    }

    @Test
    fun theStoreLivesOutsideBackupAndIsReplacedAtomically() = runBlocking {
        assertEquals(File(context.noBackupFilesDir, "credentials/accounts.json"), file)
        val persistence = FileCredentialPersistence({ file }, Dispatchers.IO)
        assertNull(persistence.read())
        persistence.write(byteArrayOf(1, 2, 3))
        persistence.write(byteArrayOf(4, 5))
        assertArrayEquals(byteArrayOf(4, 5), persistence.read())
        assertEquals(listOf("accounts.json"), file.parentFile!!.list()!!.toList())
    }

    @Test
    fun aStoredGrantIsSealedAndItsPublicProfileReadsWithoutTheCipher() = runBlocking {
        val key = softwareKey()
        val persistence = FileCredentialPersistence({ file }, Dispatchers.IO)
        val store = CredentialStore(persistence, KeystoreCredentialCipher { key }, { UUID.randomUUID().toString() }, Dispatchers.Default)
        val sessions = AccountSessions(store, AcceptingGateway(reader))
        val grant = SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader)
        assertEquals(SignInCompletion.SignedIn(reader, null), sessions.completeSignIn(grant, SignInKind.ORDINARY))

        val bytes = file.readBytes()
        val text = String(bytes, Charsets.UTF_8)
        assertFalse(text.contains(SYNTHETIC_SESSION_VALUE))
        assertTrue(text.contains(reader.handle))
        // Criterion 5: the first frame reads the account and its public profile with no cipher.
        val public = CredentialStore.readPublic(bytes, Dispatchers.Default)
        assertEquals(reader.id, public.currentAccountId)
        assertEquals(reader, public.currentProfile)
        // A fresh store (a new process) opens the credential with the same Keystore key.
        val reopened = CredentialStore(persistence, KeystoreCredentialCipher { key }, { UUID.randomUUID().toString() }, Dispatchers.Default)
        assertEquals(grant.credential, AccountSessions(reopened, AcceptingGateway(reader)).currentCredential()!!.second)
    }

    @Test
    fun theGraphReadsThePublicSessionBeforeAnyCipherExists() = runBlocking {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        val grant = SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader)
        graph.accountSessions.completeSignIn(grant, SignInKind.ORDINARY)

        var ciphers = 0
        val fresh = com.artvenn.app.graph.AppGraph(
            context,
            com.artvenn.app.graph.NetworkConfig(backendOrigin = SESSION_BACKEND, allowCleartext = false, interceptors = listOf(backend)),
            credentialCipher = { ciphers++; ThrowingCipher },
        )
        val public = fresh.publicSession.await()
        assertEquals(reader, public.currentProfile)
        assertEquals(0, ciphers)
        assertTrue(backend.seen.isEmpty())
    }

    @Test
    fun aGrantPrintsNoCredential() {
        val grant = SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader)
        listOf(grant.toString(), grant.credential.toString(), AuthResult.Done(grant).toString()).forEach { printed ->
            assertFalse(printed, printed.contains(SYNTHETIC_SESSION_VALUE))
        }
        assertNotEquals(SYNTHETIC_SESSION_VALUE.hashCode(), grant.credential.hashCode())
    }

    private fun assertRefused(block: () -> Unit) {
        try {
            block()
            fail("expected a refusal")
        } catch (refused: Exception) {
            // No message may quote a payload.
            assertFalse(refused.message.orEmpty().contains(SYNTHETIC_SESSION_VALUE))
        }
    }

    private class AcceptingGateway(private val profile: AccountProfile) : SessionGateway {
        override suspend fun currentUser(credential: SessionCredential): IdentityAnswer = IdentityAnswer.Accepted(profile)

        override suspend fun signOut(credential: SessionCredential, assertedAccountId: String?): SignOutAnswer = SignOutAnswer.Status(204)
    }

    private object ThrowingCipher : CredentialCipher {
        override fun encrypt(plain: ByteArray): ByteArray = error("no cipher before the first frame")

        override fun decrypt(sealed: ByteArray): ByteArray = error("no cipher before the first frame")
    }
}
