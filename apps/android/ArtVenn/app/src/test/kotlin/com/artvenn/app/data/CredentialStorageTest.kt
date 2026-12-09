package com.artvenn.app.data

import android.app.Application
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.test.core.app.ApplicationProvider
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AccountSessions
import com.artvenn.reading.account.CredentialCipher
import com.artvenn.reading.account.CredentialPayloadUnreadable
import com.artvenn.reading.account.CredentialStore
import com.artvenn.reading.account.CredentialStoreException
import com.artvenn.reading.account.CredentialUnreadableException
import com.artvenn.reading.account.IdentityAnswer
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGateway
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.SignOutAnswer
import java.io.File
import java.security.InvalidKeyException
import java.security.UnrecoverableKeyException
import java.util.UUID
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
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
        val binding = "entry-1|$READER_ID".encodeToByteArray()
        val first = cipher.encrypt(plain, binding)
        val second = cipher.encrypt(plain, binding)
        // A version byte (2: bound to its record), a 12-byte IV, then the ciphertext with its 16-byte tag.
        assertEquals(2, first[0].toInt())
        assertEquals(1 + KeystoreCredentialCipher.IV_BYTES + plain.size + 16, first.size)
        assertFalse(first.copyOfRange(1, 13).contentEquals(second.copyOfRange(1, 13)))
        assertFalse(String(first, Charsets.ISO_8859_1).contains(SYNTHETIC_SESSION_VALUE))
        assertArrayEquals(plain, cipher.decrypt(first, binding))
        assertArrayEquals(plain, cipher.decrypt(second, binding))
        val tampered = first.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        // Each of these can never be opened: the store discards such a record (A2b C1).
        assertUnreadable { cipher.decrypt(tampered, binding) }
        assertUnreadable { KeystoreCredentialCipher { softwareKey() }.decrypt(first, binding) }
        assertUnreadable { cipher.decrypt(byteArrayOf(1) + first.copyOfRange(1, first.size), binding) }
        // A2b C4: another record's binding does not open it.
        assertUnreadable { cipher.decrypt(first, "entry-2|$READER_ID".encodeToByteArray()) }
    }

    // A2b C4: a version 1 payload (sealed before the binding) no longer opens.
    @Test
    fun aPayloadSealedWithoutItsBindingNoLongerOpens() {
        val key = softwareKey()
        val legacy = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").run {
            init(javax.crypto.Cipher.ENCRYPT_MODE, key)
            byteArrayOf(1) + iv + doFinal(SYNTHETIC_SESSION_VALUE.encodeToByteArray())
        }
        assertUnreadable { KeystoreCredentialCipher { key }.decrypt(legacy, "entry-1|$READER_ID".encodeToByteArray()) }
    }

    // A2b C1: AndroidKeyStore also throws a plain InvalidKeyException (cipher.init) or
    // UnrecoverableKeyException (getKey) for transient Keystore failures, so only a failed tag,
    // another version or a permanently invalidated key count as never openable.
    @Test
    fun onlyProvablyPermanentKeyFailuresMakeAPayloadUnreadable() {
        val key = softwareKey()
        val binding = "entry-1|$READER_ID".encodeToByteArray()
        val sealed = KeystoreCredentialCipher { key }.encrypt(SYNTHETIC_SESSION_VALUE.encodeToByteArray(), binding)
        assertThrowsExactly(InvalidKeyException::class.java) {
            KeystoreCredentialCipher { throw InvalidKeyException() }.decrypt(sealed, binding)
        }
        assertThrowsExactly(UnrecoverableKeyException::class.java) {
            KeystoreCredentialCipher { throw UnrecoverableKeyException() }.decrypt(sealed, binding)
        }
        // cipher.init itself refusing the key: an InvalidKeyException, kept as temporary.
        val unusable = SecretKeySpec(ByteArray(7), "AES")
        assertThrowsExactly(InvalidKeyException::class.java) {
            KeystoreCredentialCipher { unusable }.decrypt(sealed, binding)
        }
        assertUnreadable {
            KeystoreCredentialCipher { throw KeyPermanentlyInvalidatedException() }.decrypt(sealed, binding)
        }
    }

    @Test
    fun aTransientKeystoreFailureKeepsTheRecord() = runBlocking {
        val key = softwareKey()
        val persistence = FileCredentialPersistence({ file }, Dispatchers.IO)
        val store = CredentialStore(persistence, KeystoreCredentialCipher { key }, { UUID.randomUUID().toString() }, Dispatchers.Default)
        val grant = SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader)
        assertEquals(
            SignInCompletion.SignedIn(reader, null),
            AccountSessions(store, AcceptingGateway(reader)).completeSignIn(grant, SignInKind.ORDINARY),
        )
        val stored = file.readBytes()

        // A new process whose Keystore fails for a moment, then recovers.
        listOf<() -> SecretKey>(
            { throw InvalidKeyException() },
            { throw UnrecoverableKeyException() },
        ).forEach { failing ->
            val flaky = CredentialStore(persistence, KeystoreCredentialCipher(failing), { UUID.randomUUID().toString() }, Dispatchers.Default)
            val record = flaky.snapshot().current!!
            try {
                flaky.credentialOf(record)
                fail("expected a temporary store failure")
            } catch (temporary: CredentialStoreException) {
                assertFalse(temporary is CredentialUnreadableException)
                assertNull(temporary.cause)
            }
            assertEquals(record, flaky.snapshot().current)
            assertArrayEquals(stored, file.readBytes())
        }
        val recovered = CredentialStore(persistence, KeystoreCredentialCipher { key }, { UUID.randomUUID().toString() }, Dispatchers.Default)
        assertEquals(grant.credential, AccountSessions(recovered, AcceptingGateway(reader)).currentCredential()!!.second)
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

    private fun assertThrowsExactly(type: Class<out Throwable>, block: () -> Unit) {
        try {
            block()
            fail("expected ${type.simpleName}")
        } catch (thrown: Exception) {
            assertEquals(type, thrown.javaClass)
        }
    }

    private fun assertUnreadable(block: () -> Unit) {
        try {
            block()
            fail("expected an unreadable payload")
        } catch (refused: CredentialPayloadUnreadable) {
            assertNull(refused.message)
            assertNull(refused.cause)
        }
    }

    private class AcceptingGateway(private val profile: AccountProfile) : SessionGateway {
        override suspend fun currentUser(credential: SessionCredential): IdentityAnswer = IdentityAnswer.Accepted(profile)

        override suspend fun signOut(credential: SessionCredential, assertedAccountId: String?): SignOutAnswer = SignOutAnswer.Status(204)
    }

    private object ThrowingCipher : CredentialCipher {
        override fun encrypt(plain: ByteArray, binding: ByteArray): ByteArray = error("no cipher before the first frame")

        override fun decrypt(sealed: ByteArray, binding: ByteArray): ByteArray = error("no cipher before the first frame")
    }
}
