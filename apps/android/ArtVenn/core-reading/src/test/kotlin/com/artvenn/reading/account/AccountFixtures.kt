package com.artvenn.reading.account

import kotlinx.coroutines.CoroutineDispatcher

// Synthetic fixtures for the account tests. Credential values are SYNTHETIC_* constants of the
// contract's 43-character grammar.

const val SYNTHETIC_CREDENTIAL_A = "synthetic_credentialAaaaaaaaaaaaaaaaaaaaaaa"
const val SYNTHETIC_CREDENTIAL_B = "synthetic_credentialBbbbbbbbbbbbbbbbbbbbbbb"
const val SYNTHETIC_CREDENTIAL_C = "synthetic_credentialCcccccccccccccccccccccc"
const val SYNTHETIC_CREDENTIAL_D = "synthetic_credentialDdddddddddddddddddddddd"
const val SYNTHETIC_CREDENTIAL_E = "synthetic_credentialEeeeeeeeeeeeeeeeeeeeeee"
const val SYNTHETIC_CREDENTIAL_F = "synthetic_credentialFffffffffffffffffffffff"
const val SYNTHETIC_PROOF = "synthetic_proofPppppppppppppppppppppppppppp"
const val SYNTHETIC_HANDOFF = "synthetic_handoffHhhhhhhhhhhhhhhhhhhhhhhhhh"
const val SYNTHETIC_EXPIRES = "2026-12-10T00:00:00.000Z"

fun accountId(digit: Char): String = "user-" + digit.toString().repeat(32)

val ALICE = AccountProfile(accountId('a'), "alice", "甲读者")
val BOB = AccountProfile(accountId('b'), "bob-reader", "乙读者", "听雨斋")
val CAROL = AccountProfile(accountId('c'), "carol", "丙读者")
val DAVE = AccountProfile(accountId('d'), "dave", "丁读者")
val ERIN = AccountProfile(accountId('e'), "erin", "戊读者")

fun credential(value: String): SessionCredential = SessionCredential(value, SYNTHETIC_EXPIRES)

fun grant(profile: AccountProfile, value: String): SessionGrant = SessionGrant(credential(value), profile)

/**
 * A reversible cipher that never leaves the plain bytes in the sealed form and binds each payload
 * to its record, as the AES-GCM additional data does in `app` (A2b C4). [loseKey] stands for a
 * lost and regenerated Keystore key: nothing sealed before it opens any more (A2b C1).
 */
class FakeCipher : CredentialCipher {
    var decrypts = 0
    var encrypts = 0
    private var key: Byte = 1

    fun loseKey() {
        key++
    }

    override fun encrypt(plain: ByteArray, binding: ByteArray): ByteArray {
        encrypts++
        return byteArrayOf(MARKER, key, binding.size.toByte()) + binding + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }

    override fun decrypt(sealed: ByteArray, binding: ByteArray): ByteArray {
        decrypts++
        if (sealed.size < 3 || sealed[0] != MARKER || sealed[1] != key) throw CredentialPayloadUnreadable()
        val length = sealed[2].toInt()
        if (sealed.size < 3 + length || !sealed.copyOfRange(3, 3 + length).contentEquals(binding)) throw CredentialPayloadUnreadable()
        return sealed.drop(3 + length).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }

    private companion object {
        const val MARKER: Byte = 0x5A
    }
}

class MemoryPersistence(var bytes: ByteArray? = null) : CredentialPersistence {
    var writes = 0
    var failWrites = false
    var failReads = false

    /** The bytes last moved aside (A2b C1), one generation. */
    var quarantined: ByteArray? = null

    /** The next this-many writes fail, then writes succeed again. */
    var failNextWrites = 0

    override suspend fun read(): ByteArray? {
        if (failReads) throw java.io.IOException("synthetic read failure")
        return bytes
    }

    override suspend fun write(bytes: ByteArray) {
        if (failWrites) throw java.io.IOException("synthetic write failure")
        if (failNextWrites > 0) {
            failNextWrites--
            throw java.io.IOException("synthetic write failure")
        }
        writes++
        this.bytes = bytes.copyOf()
    }

    override suspend fun quarantine() {
        quarantined = bytes
        bytes = null
    }
}

/** A scripted Backend: identity answers per credential, sign-out answers queued per credential. */
class FakeGateway : SessionGateway {
    data class SignOutCall(val credential: String, val asserted: String?)

    val identity = mutableMapOf<String, IdentityAnswer>()
    val signOuts = mutableMapOf<String, ArrayDeque<SignOutAnswer>>()
    val identityCalls = mutableListOf<String>()
    val signOutCalls = mutableListOf<SignOutCall>()

    fun accepts(value: String, profile: AccountProfile) {
        identity[value] = IdentityAnswer.Accepted(profile)
    }

    fun refuses(value: String) {
        identity[value] = IdentityAnswer.Refused
    }

    fun unanswered(value: String) {
        identity[value] = IdentityAnswer.Unanswered
    }

    fun signOutAnswers(value: String, vararg answers: SignOutAnswer) {
        signOuts.getOrPut(value) { ArrayDeque() }.addAll(answers)
    }

    override suspend fun currentUser(credential: SessionCredential): IdentityAnswer {
        identityCalls += credential.value
        return identity[credential.value] ?: IdentityAnswer.Unanswered
    }

    override suspend fun signOut(credential: SessionCredential, assertedAccountId: String?): SignOutAnswer {
        signOutCalls += SignOutCall(credential.value, assertedAccountId)
        return signOuts[credential.value]?.removeFirstOrNull() ?: SignOutAnswer.Status(204)
    }
}

/** Sequential synthetic entry ids. */
class EntryIds {
    private var next = 0

    operator fun invoke(): String = "entry-${next++}"
}

/**
 * A store whose codec and cipher run on [dispatcher]. Tests pass the test dispatcher they also
 * give `runTest`, so the store's context switches share the test scheduler and keep its order.
 */
fun newStore(
    dispatcher: CoroutineDispatcher,
    persistence: MemoryPersistence = MemoryPersistence(),
    cipher: FakeCipher = FakeCipher(),
): CredentialStore = CredentialStore(persistence, cipher, EntryIds()::invoke, dispatcher)

val ENDED = SignOutAnswer.Status(204)
val UNAUTHENTICATED = SignOutAnswer.Status(401, "AUTH_UNAUTHENTICATED")
val SUSPENDED = SignOutAnswer.Status(401, "AUTH_ACCOUNT_SUSPENDED")
val MISMATCH = SignOutAnswer.Status(409, "AUTH_ACCOUNT_MISMATCH")
val UNAVAILABLE = SignOutAnswer.Status(503, "AUTH_NOT_CONFIGURED")
