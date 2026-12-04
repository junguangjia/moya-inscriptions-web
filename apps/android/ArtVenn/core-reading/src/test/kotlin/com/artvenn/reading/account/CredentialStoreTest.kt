package com.artvenn.reading.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

/**
 * The credential store logic (r7 ruling 1, B09, criteria 4 and 5): the serialized writer, the
 * record layout with the public profile beside the sealed payload, and atomic snapshots. The Web
 * has no counterpart unit test (its credentials are HttpOnly cookies); the serialization cases
 * follow auth-client.test.ts "runs add-account, sign-in, factor-change and sign-out steps under
 * the account cookie lock".
 */
class CredentialStoreTest {
    private val dispatcher = StandardTestDispatcher()
    private val persistence = MemoryPersistence()
    private val cipher = FakeCipher()
    private val store = newStore(dispatcher, persistence, cipher)

    private suspend fun add(profile: AccountProfile, value: String, current: Boolean = true): CredentialRecord =
        store.serialized {
            val record = seal(profile, credential(value), CredentialRole.ACCOUNT)
            commit(snapshot.adding(record).let { if (current) it.withCurrent(record.entryId) else it })
            record
        }

    @Test
    fun keepsTheCredentialOnlyInTheSealedPayload() = runTest(dispatcher) {
        val record = add(ALICE, SYNTHETIC_CREDENTIAL_A)
        val bytes = persistence.bytes!!.decodeToString()
        assertFalse(bytes.contains(SYNTHETIC_CREDENTIAL_A))
        assertFalse(bytes.contains(SYNTHETIC_EXPIRES))
        assertTrue(bytes.contains(ALICE.id))
        assertTrue(bytes.contains(ALICE.displayName))
        assertEquals(credential(SYNTHETIC_CREDENTIAL_A), store.credentialOf(record))
        assertFalse(record.toString().contains("synthetic_"))
        assertFalse(store.snapshot().toString().contains("synthetic_"))
        assertEquals("SessionCredential(redacted)", credential(SYNTHETIC_CREDENTIAL_A).toString())
        assertFalse(grant(ALICE, SYNTHETIC_CREDENTIAL_A).toString().contains("synthetic_"))
    }

    // Criterion 5: before the first frame only the current account and its public profile are
    // read, without the cipher.
    @Test
    fun readsTheCurrentPublicProfileWithoutTheCipher() = runTest(dispatcher) {
        add(BOB, SYNTHETIC_CREDENTIAL_B)
        add(ALICE, SYNTHETIC_CREDENTIAL_A, current = false)
        val decrypts = cipher.decrypts
        assertEquals(PublicSessionState(BOB.id, BOB), CredentialStore.readPublic(persistence.bytes, dispatcher))
        assertEquals(decrypts, cipher.decrypts)
        assertEquals(PublicSessionState.SIGNED_OUT, CredentialStore.readPublic(null, dispatcher))
        assertEquals(PublicSessionState.SIGNED_OUT, CredentialStore.readPublic("not json".encodeToByteArray(), dispatcher))
    }

    @Test
    fun reloadsTheSameSnapshotFromItsBytes() = runTest(dispatcher) {
        add(ALICE, SYNTHETIC_CREDENTIAL_A)
        add(BOB, SYNTHETIC_CREDENTIAL_B, current = false)
        store.serialized { commit(snapshot.asPending(snapshot.others.single().entryId)) }
        val reopened = CredentialStore(MemoryPersistence(persistence.bytes), cipher, EntryIds()::invoke, dispatcher)
        val snapshot = reopened.snapshot()
        assertEquals(store.snapshot(), snapshot)
        assertEquals(ALICE.id, snapshot.current!!.accountId)
        assertEquals(listOf(BOB.id), snapshot.pending.map { it.accountId })
        assertEquals(credential(SYNTHETIC_CREDENTIAL_B), reopened.credentialOf(snapshot.pending.single()))
    }

    @Test
    fun startsEmptyWhenNothingWasWritten() = runTest(dispatcher) {
        assertEquals(CredentialSnapshot.EMPTY, store.snapshot())
        assertNull(store.snapshot().current)
    }

    // Atomic snapshot semantics: a failed write changes nothing, in memory or on disk, and fails
    // as CredentialStoreException without a cause or any content.
    @Test
    fun leavesTheSnapshotAsItWasWhenAWriteFails() = runTest(dispatcher) {
        add(ALICE, SYNTHETIC_CREDENTIAL_A)
        val before = store.snapshot()
        val bytes = persistence.bytes!!.copyOf()
        persistence.failWrites = true
        val failure = assertFailsWith<CredentialStoreException> { add(BOB, SYNTHETIC_CREDENTIAL_B) }
        assertEquals("credential store unwritable", failure.message)
        assertNull(failure.cause)
        assertEquals(before, store.snapshot())
        assertEquals(before, store.snapshots.value)
        assertTrue(bytes.contentEquals(persistence.bytes!!))
    }

    @Test
    fun publishesEachCommittedSnapshot() = runTest(dispatcher) {
        val record = add(ALICE, SYNTHETIC_CREDENTIAL_A)
        assertEquals(record.entryId, store.snapshots.value!!.currentEntryId)
        store.serialized { commit(snapshot.without(record.entryId)) }
        assertTrue(store.snapshots.value!!.records.isEmpty())
    }

    @Test
    fun skipsAWriteWhenNothingChanged() = runTest(dispatcher) {
        add(ALICE, SYNTHETIC_CREDENTIAL_A)
        val writes = persistence.writes
        store.serialized { commit(snapshot) }
        assertEquals(writes, persistence.writes)
    }

    // One writer: a second operation waits until the first, network calls included, has finished.
    @Test
    fun serializesEveryOperation() = runTest(dispatcher) {
        val order = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            store.serialized {
                order += "first:start"
                release.await()
                commit(snapshot.adding(seal(ALICE, credential(SYNTHETIC_CREDENTIAL_A), CredentialRole.ACCOUNT)))
                order += "first:end"
            }
        }
        yield()
        val second = async {
            store.serialized {
                order += "second:start:${snapshot.records.size}"
            }
        }
        yield()
        assertEquals(listOf("first:start"), order)
        release.complete(Unit)
        first.await()
        second.await()
        assertEquals(listOf("first:start", "first:end", "second:start:1"), order)
    }

    // A2b C1: bytes that cannot be decoded are moved aside (kept, not deleted) and the store
    // continues empty, so the device is a guest; nothing quotes them.
    @Test
    fun movesUndecodableBytesAsideAndContinuesEmpty() = runTest(dispatcher) {
        val damaged = "{\"v\":1,\"records\":[{\"oops\":true}]}".encodeToByteArray()
        val bytes = MemoryPersistence(damaged)
        val broken = CredentialStore(bytes, cipher, EntryIds()::invoke, dispatcher)
        assertEquals(CredentialSnapshot.EMPTY, broken.snapshot())
        assertTrue(damaged.contentEquals(bytes.quarantined!!))
        assertNull(bytes.bytes)
        // The store works again: a credential is stored and opens.
        val record = broken.serialized {
            val sealed = seal(ALICE, credential(SYNTHETIC_CREDENTIAL_A), CredentialRole.ACCOUNT)
            commit(snapshot.adding(sealed).withCurrent(sealed.entryId))
            sealed
        }
        assertEquals(credential(SYNTHETIC_CREDENTIAL_A), broken.credentialOf(record))
        assertTrue(damaged.contentEquals(bytes.quarantined!!))
    }

    @Test
    fun movesAsideAStoreOfAnotherVersion() = runTest(dispatcher) {
        val newer = MemoryPersistence("{\"v\":9,\"records\":[]}".encodeToByteArray())
        assertEquals(CredentialSnapshot.EMPTY, CredentialStore(newer, cipher, EntryIds()::invoke, dispatcher).snapshot())
        assertTrue(newer.quarantined != null)
    }

    // Bytes that could not be read at all are not decoded wrong: nothing is moved aside, and a
    // later call reads again rather than caching the failure.
    @Test
    fun refusesBytesThatCannotBeReadWithoutQuotingThem() = runTest(dispatcher) {
        val unreadable = MemoryPersistence(byteArrayOf(1)).apply { failReads = true }
        val broken = CredentialStore(unreadable, cipher, EntryIds()::invoke, dispatcher)
        val failure = assertFailsWith<CredentialStoreException> { broken.snapshot() }
        assertEquals("credential store unreadable", failure.message)
        assertNull(failure.cause)
        assertNull(unreadable.quarantined)
        assertFailsWith<CredentialStoreException> { broken.snapshot() }
        // Once the bytes can be read they are decoded (here as undecodable, so moved aside).
        unreadable.failReads = false
        assertEquals(CredentialSnapshot.EMPTY, broken.snapshot())
    }

    @Test
    fun movesAsideASnapshotWhoseCurrentEntryIsMissing() = runTest(dispatcher) {
        add(ALICE, SYNTHETIC_CREDENTIAL_A)
        val text = persistence.bytes!!.decodeToString()
        val dangling = MemoryPersistence(text.replace("\"current\":\"entry-0\"", "\"current\":\"entry-9\"").encodeToByteArray())
        assertEquals(CredentialSnapshot.EMPTY, CredentialStore(dangling, cipher, EntryIds()::invoke, dispatcher).snapshot())
        assertTrue(dangling.quarantined != null)
    }

    // A2b C1: a payload that can never be opened (here the key was lost and regenerated) is
    // discarded when it is opened; the failure quotes nothing and has no cause.
    @Test
    fun discardsAPayloadThatCanNeverBeOpened() = runTest(dispatcher) {
        val record = add(ALICE, SYNTHETIC_CREDENTIAL_A)
        add(BOB, SYNTHETIC_CREDENTIAL_B, current = false)
        cipher.loseKey()
        val failure = assertFailsWith<CredentialUnreadableException> { store.credentialOf(record) }
        assertNull(failure.cause)
        assertFalse(failure.message!!.contains("synthetic_"))
        assertNull(store.snapshot().current)
        assertEquals(listOf(BOB.id), store.snapshot().records.map { it.accountId })
        // The discard was written: a fresh store (a new process) no longer holds it.
        val reopened = CredentialStore(MemoryPersistence(persistence.bytes), cipher, EntryIds()::invoke, dispatcher)
        assertEquals(listOf(BOB.id), reopened.snapshot().records.map { it.accountId })
        // New credentials seal and open under the new key.
        val fresh = add(CAROL, SYNTHETIC_CREDENTIAL_C)
        assertEquals(credential(SYNTHETIC_CREDENTIAL_C), store.credentialOf(fresh))
    }

    // A2b C4: each payload is bound to its record: moved to another record it does not open.
    @Test
    fun aPayloadMovedToAnotherRecordDoesNotOpen() = runTest(dispatcher) {
        val alice = add(ALICE, SYNTHETIC_CREDENTIAL_A)
        val bob = add(BOB, SYNTHETIC_CREDENTIAL_B, current = false)
        val swapped = CredentialRecord(bob.entryId, bob.accountId, bob.publicProfile, bob.role, alice.encryptedPayload)
        store.serialized { commit(CredentialSnapshot(alice.entryId, listOf(alice, swapped))) }
        assertFailsWith<CredentialUnreadableException> { store.credentialOf(swapped) }
        assertEquals(listOf(ALICE.id), store.snapshot().records.map { it.accountId })
        assertEquals(credential(SYNTHETIC_CREDENTIAL_A), store.credentialOf(alice))
    }

    @Test
    fun failsToOpenAPayloadWithoutQuotingIt() = runTest(dispatcher) {
        val record = add(ALICE, SYNTHETIC_CREDENTIAL_A)
        val failing = object : CredentialCipher {
            override fun encrypt(plain: ByteArray, binding: ByteArray): ByteArray = cipher.encrypt(plain, binding)

            override fun decrypt(sealed: ByteArray, binding: ByteArray): ByteArray = throw IllegalStateException(SYNTHETIC_CREDENTIAL_A)
        }
        val temporary = CredentialStore(MemoryPersistence(persistence.bytes), failing, EntryIds()::invoke, dispatcher)
        val failure = assertFailsWith<CredentialStoreException> { temporary.credentialOf(record) }
        assertNull(failure.cause)
        assertFalse(failure.message!!.contains("synthetic_"))
        // A temporary failure is no unreadable payload: the record is kept for a retry.
        assertFalse(failure is CredentialUnreadableException)
        assertEquals(listOf(ALICE.id), temporary.snapshot().records.map { it.accountId })
    }

    // A2b C6: an operation runs to its end once it holds the writer, even when its caller is
    // cancelled, so the file and the in-memory snapshot never part.
    @Test
    fun aCancelledCallerLeavesTheFileAndTheSnapshotTogether() = runTest(dispatcher) {
        val release = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val caller = launch {
            store.serialized {
                started.complete(Unit)
                release.await()
                commit(snapshot.adding(seal(ALICE, credential(SYNTHETIC_CREDENTIAL_A), CredentialRole.ACCOUNT)))
                commit(snapshot.adding(seal(BOB, credential(SYNTHETIC_CREDENTIAL_B), CredentialRole.ACCOUNT)))
            }
        }
        started.await()
        caller.cancel()
        release.complete(Unit)
        caller.join()
        assertTrue(caller.isCancelled)
        val inMemory = store.snapshot()
        assertEquals(listOf(ALICE.id, BOB.id), inMemory.records.map { it.accountId })
        val onDisk = CredentialStore(MemoryPersistence(persistence.bytes), cipher, EntryIds()::invoke, dispatcher).snapshot()
        assertEquals(inMemory, onDisk)
    }

    @Test
    fun failsToSealACredentialWithoutQuotingIt() = runTest(dispatcher) {
        val failing = object : CredentialCipher {
            override fun encrypt(plain: ByteArray, binding: ByteArray): ByteArray = throw IllegalStateException(plain.decodeToString())

            override fun decrypt(sealed: ByteArray, binding: ByteArray): ByteArray = sealed
        }
        val sealing = CredentialStore(persistence, failing, EntryIds()::invoke, dispatcher)
        val failure = assertFailsWith<CredentialStoreException> {
            sealing.serialized { seal(ALICE, credential(SYNTHETIC_CREDENTIAL_A), CredentialRole.ACCOUNT) }
        }
        assertEquals("credential payload unsealable", failure.message)
        assertNull(failure.cause)
        assertNull(persistence.bytes)
    }

    @Test
    fun keepsTheOrderOfTheOthersMostRecentlyLeftFirst() = runTest(dispatcher) {
        val alice = add(ALICE, SYNTHETIC_CREDENTIAL_A)
        add(BOB, SYNTHETIC_CREDENTIAL_B, current = false)
        val carol = add(CAROL, SYNTHETIC_CREDENTIAL_C, current = false)
        store.serialized { commit(snapshot.withCurrent(carol.entryId).movedToFront(alice.entryId)) }
        assertEquals(listOf(ALICE.id, BOB.id), store.snapshot().others.map { it.accountId })
    }

    /** The thread's name without the coroutine suffix that test debug mode appends. */
    private fun threadName(): String = Thread.currentThread().name.substringBefore(" @")

    // No main-thread JSON (A1/A2a rule): the cipher, and the JSON codec around it, run on the
    // injected dispatcher whatever thread the caller is on.
    @Test
    fun runsTheCipherAndTheCodecOnTheInjectedDispatcher() {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "credential-codec") }
        try {
            val threads = mutableListOf<String>()
            val recording = object : CredentialCipher {
                override fun encrypt(plain: ByteArray, binding: ByteArray): ByteArray {
                    threads += "encrypt:" + threadName()
                    return cipher.encrypt(plain, binding)
                }

                override fun decrypt(sealed: ByteArray, binding: ByteArray): ByteArray {
                    threads += "decrypt:" + threadName()
                    return cipher.decrypt(sealed, binding)
                }
            }
            val bytes = MemoryPersistence()
            val onCodec = CredentialStore(bytes, recording, EntryIds()::invoke, executor.asCoroutineDispatcher())
            runBlocking {
                val record = onCodec.serialized {
                    val sealed = seal(ALICE, credential(SYNTHETIC_CREDENTIAL_A), CredentialRole.ACCOUNT)
                    commit(snapshot.adding(sealed).withCurrent(sealed.entryId))
                    sealed
                }
                assertEquals(credential(SYNTHETIC_CREDENTIAL_A), onCodec.credentialOf(record))
                assertEquals(PublicSessionState(ALICE.id, ALICE), CredentialStore.readPublic(bytes.bytes, executor.asCoroutineDispatcher()))
            }
            assertEquals(listOf("encrypt:credential-codec", "decrypt:credential-codec"), threads)
        } finally {
            executor.shutdownNow()
        }
    }
}
