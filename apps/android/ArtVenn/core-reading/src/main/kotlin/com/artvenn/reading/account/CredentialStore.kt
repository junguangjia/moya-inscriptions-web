package com.artvenn.reading.account

import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The credential store logic (A2b r7 ruling 1, B09, criteria 4 and 5). The Android Keystore
// cipher and the app-private, backup-excluded file come later in `app`; here they are ports. One
// serialized writer makes every credential change and replaces the Web's cross-tab lock
// `yoyi-community-accounts` (apps/web/lib/public-api/community-accounts-client.ts:48-73).
// Every JSON encode or decode and every cipher call runs on the injected dispatcher (Default in
// the app), so no caller parses JSON or runs the cipher on the main thread (A1/A2a rule).

/**
 * Seals and opens credential payloads (AES-GCM with a non-exportable Keystore key in `app`). Each
 * payload is bound to its record: [binding] (the record's entry and account ids) is authenticated
 * with it (AES-GCM additional authenticated data), so a payload moved to another record no longer
 * opens.
 */
public interface CredentialCipher {
    public fun encrypt(plain: ByteArray, binding: ByteArray): ByteArray

    /**
     * Opens [sealed]. Throws [CredentialPayloadUnreadable] when the payload can never be opened
     * (another key, for example a lost and regenerated Keystore key; another payload version; a
     * tampered payload or another record's binding). Any other failure is taken as temporary:
     * the record is kept.
     */
    public fun decrypt(sealed: ByteArray, binding: ByteArray): ByteArray
}

/** A sealed payload that can never be opened. No message and no cause: nothing can quote it. */
public class CredentialPayloadUnreadable : Exception()

/** The store's bytes. [write] replaces them atomically (temp file and rename in `app`). */
public interface CredentialPersistence {
    /** The stored bytes, or null when nothing was ever written. */
    public suspend fun read(): ByteArray?

    public suspend fun write(bytes: ByteArray)

    /**
     * Moves bytes that cannot be decoded aside (kept, never deleted; one generation: an earlier
     * quarantined copy is replaced), so the store continues empty.
     */
    public suspend fun quarantine()
}

/**
 * The store could not be read or written, or a payload could not be opened or sealed. Messages
 * never carry content. No cause is attached: a parser or cipher message could quote a payload.
 */
public open class CredentialStoreException(message: String) : Exception(message)

/**
 * A stored credential can never be opened (A2b C1): it can be neither presented nor signed out,
 * so the store has already discarded its record locally. This is the one exception to the
 * keep-for-retry rule of rulings 3 and 7.
 */
public class CredentialUnreadableException : CredentialStoreException("credential payload unreadable")

/** A held account's credential, or a hidden one waiting for its sign-out to be confirmed. */
public enum class CredentialRole { ACCOUNT, PENDING_SIGN_OUT }

/**
 * One stored credential: `{accountId, publicProfile, encryptedPayload}` plus its entry id and
 * role. The public profile sits beside the sealed payload, so it is readable without the cipher.
 */
public class CredentialRecord(
    public val entryId: String,
    public val accountId: String,
    public val publicProfile: AccountProfile,
    public val role: CredentialRole,
    public val encryptedPayload: ByteArray,
) {
    public fun withRole(next: CredentialRole): CredentialRecord =
        CredentialRecord(entryId, accountId, publicProfile, next, encryptedPayload)

    public fun withProfile(next: AccountProfile): CredentialRecord =
        CredentialRecord(entryId, accountId, next, role, encryptedPayload)

    override fun equals(other: Any?): Boolean =
        other is CredentialRecord && other.entryId == entryId && other.accountId == accountId &&
            other.publicProfile == publicProfile && other.role == role &&
            other.encryptedPayload.contentEquals(encryptedPayload)

    override fun hashCode(): Int = entryId.hashCode()

    override fun toString(): String = "CredentialRecord(entry=$entryId, account=$accountId, role=$role)"
}

/**
 * An immutable store snapshot. Account records keep their order: the account most recently left
 * comes first among the others (B11). At most one account record per account.
 */
public data class CredentialSnapshot(val currentEntryId: String?, val records: List<CredentialRecord>) {
    public val current: CredentialRecord?
        get() = currentEntryId?.let { id -> records.firstOrNull { it.entryId == id && it.role == CredentialRole.ACCOUNT } }

    /** The held accounts other than the current one, most recently left first. */
    public val others: List<CredentialRecord>
        get() = records.filter { it.role == CredentialRole.ACCOUNT && it.entryId != currentEntryId }

    public val pending: List<CredentialRecord> get() = records.filter { it.role == CredentialRole.PENDING_SIGN_OUT }

    public fun accountRecord(accountId: String): CredentialRecord? =
        records.firstOrNull { it.role == CredentialRole.ACCOUNT && it.accountId == accountId }

    public fun record(entryId: String): CredentialRecord? = records.firstOrNull { it.entryId == entryId }

    public fun without(entryId: String): CredentialSnapshot =
        CredentialSnapshot(currentEntryId.takeUnless { it == entryId }, records.filterNot { it.entryId == entryId })

    /** Hides a credential for a retried sign-out; a current one stops being current. */
    public fun asPending(entryId: String): CredentialSnapshot = CredentialSnapshot(
        currentEntryId.takeUnless { it == entryId },
        records.map { if (it.entryId == entryId) it.withRole(CredentialRole.PENDING_SIGN_OUT) else it },
    )

    public fun withCurrent(entryId: String?): CredentialSnapshot = copy(currentEntryId = entryId)

    public fun movedToFront(entryId: String): CredentialSnapshot {
        val record = record(entryId) ?: return this
        return copy(records = listOf(record) + records.filterNot { it.entryId == entryId })
    }

    public fun adding(record: CredentialRecord): CredentialSnapshot = copy(records = records + record)

    public fun withProfile(entryId: String, profile: AccountProfile): CredentialSnapshot =
        copy(records = records.map { if (it.entryId == entryId) it.withProfile(profile) else it })

    public companion object {
        public val EMPTY: CredentialSnapshot = CredentialSnapshot(null, emptyList())
    }
}

/** What the first frame may read: the current account and its public profile (criterion 5). */
public data class PublicSessionState(val currentAccountId: String?, val currentProfile: AccountProfile?) {
    public companion object {
        public val SIGNED_OUT: PublicSessionState = PublicSessionState(null, null)
    }
}

/** The scope of one serialized operation. Each [commit] persists atomically. */
public interface CredentialWriter {
    /** The snapshot as of the last commit. */
    public val snapshot: CredentialSnapshot

    /**
     * Persists [next]. When the write fails the snapshot stays as it was, in memory and on disk,
     * and [CredentialStoreException] is thrown.
     */
    public suspend fun commit(next: CredentialSnapshot)

    /** Seals a credential into a new record. Throws [CredentialStoreException] when the cipher fails. */
    public suspend fun seal(profile: AccountProfile, credential: SessionCredential, role: CredentialRole): CredentialRecord

    /** Opens a record's credential. */
    public suspend fun credentialOf(record: CredentialRecord): SessionCredential
}

/**
 * The credential store. One mutex serializes every change and every operation that may change
 * the set (sign-in, add, switch, remove, sign-outs, factor replacement, pending sign-outs).
 * Readers see whole snapshots only.
 *
 * Each operation runs to its end once it holds the writer, even when its caller is cancelled
 * (A2b C6): a cancelled caller can never leave the file and the in-memory snapshot apart.
 *
 * Stored bytes that cannot be decoded are moved aside ([CredentialPersistence.quarantine]) and
 * the store continues empty, so the device continues as a guest. A credential that can never be
 * opened is discarded when it is first opened ([CredentialUnreadableException]). Neither logs
 * anything.
 */
public class CredentialStore(
    private val persistence: CredentialPersistence,
    private val cipher: CredentialCipher,
    private val newEntryId: () -> String,
    /** Runs the JSON codec and the cipher; never the main thread. */
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val beforeCurrentChange: suspend () -> Unit = {},
) {
    private val mutex = Mutex()
    private val state = MutableStateFlow<CredentialSnapshot?>(null)

    /** The latest committed snapshot, or null before the first load. */
    public val snapshots: StateFlow<CredentialSnapshot?> = state.asStateFlow()

    /** The current snapshot, loading it once. Throws [CredentialStoreException] when unreadable. */
    public suspend fun snapshot(): CredentialSnapshot =
        state.value ?: mutex.withLock { toTheEnd { loadLocked() } }

    /**
     * Runs [block] as the one writer, to its end even when the caller is cancelled. Nested calls
     * deadlock: use the given writer instead.
     */
    public suspend fun <T> serialized(block: suspend CredentialWriter.() -> T): T = mutex.withLock {
        toTheEnd { Writer(loadLocked()).block() }
    }

    /**
     * Opens a record's credential (the cipher runs; never before the first frame). A credential
     * that can never be opened is discarded through the writer and
     * [CredentialUnreadableException] is thrown. Never call it inside [serialized]: use the
     * writer's own [CredentialWriter.credentialOf].
     */
    public suspend fun credentialOf(record: CredentialRecord): SessionCredential = try {
        open(record)
    } catch (unreadable: CredentialUnreadableException) {
        mutex.withLock { toTheEnd { Writer(loadLocked()).forget(record) } }
        throw unreadable
    }

    private suspend fun open(record: CredentialRecord): SessionCredential =
        onCodec(dispatcher) { CredentialCodec.open(cipher, record) }

    private suspend fun loadLocked(): CredentialSnapshot {
        state.value?.let { return it }
        val bytes = try {
            persistence.read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The bytes could not be read at all (not decoded wrong): nothing is moved aside, and
            // a later call reads again.
            throw CredentialStoreException("credential store unreadable")
        }
        val snapshot = if (bytes == null) {
            CredentialSnapshot.EMPTY
        } else {
            try {
                onCodec(dispatcher) { CredentialCodec.decode(bytes) }
            } catch (_: CredentialStoreException) {
                // A2b C1: bytes that cannot be decoded (damaged, or another store version) are
                // moved aside, and the store continues empty: the device is a guest.
                try {
                    persistence.quarantine()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    throw CredentialStoreException("credential store unreadable")
                }
                CredentialSnapshot.EMPTY
            }
        }
        state.value = snapshot
        return snapshot
    }

    private inner class Writer(start: CredentialSnapshot) : CredentialWriter {
        override var snapshot: CredentialSnapshot = start
            private set

        override suspend fun commit(next: CredentialSnapshot) {
            if (next == snapshot) return
            val bytes = onCodec(dispatcher) { CredentialCodec.encode(next) }
            try {
                if (next.current?.entryId != snapshot.current?.entryId) beforeCurrentChange()
                persistence.write(bytes)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw CredentialStoreException("credential store unwritable")
            }
            snapshot = next
            state.value = next
        }

        override suspend fun seal(profile: AccountProfile, credential: SessionCredential, role: CredentialRole): CredentialRecord {
            val entryId = newEntryId()
            val sealed = onCodec(dispatcher) { CredentialCodec.seal(cipher, credential, entryId, profile.id) }
            return CredentialRecord(entryId, profile.id, profile, role, sealed)
        }

        override suspend fun credentialOf(record: CredentialRecord): SessionCredential = try {
            open(record)
        } catch (unreadable: CredentialUnreadableException) {
            forget(record)
            throw unreadable
        }

        /**
         * Discards a record whose credential can never be opened. It leaves memory even when the
         * file cannot be written: it is unusable either way, and the next commit writes its
         * absence.
         */
        suspend fun forget(record: CredentialRecord) {
            if (snapshot.record(record.entryId) == null) return
            val next = snapshot.without(record.entryId)
            try {
                commit(next)
            } catch (_: CredentialStoreException) {
                snapshot = next
                state.value = next
            }
        }
    }

    public companion object {
        /**
         * Reads the current account and its public profile without the cipher (criterion 5), so
         * the first frame needs no Keystore key. The JSON is parsed on [dispatcher]. Unreadable
         * bytes read as signed out; they never fail the first frame.
         */
        public suspend fun readPublic(
            bytes: ByteArray?,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): PublicSessionState {
            if (bytes == null) return PublicSessionState.SIGNED_OUT
            val snapshot = try {
                onCodec(dispatcher) { CredentialCodec.decode(bytes) }
            } catch (_: CredentialStoreException) {
                return PublicSessionState.SIGNED_OUT
            }
            val current = snapshot.current ?: return PublicSessionState.SIGNED_OUT
            return PublicSessionState(current.accountId, current.publicProfile)
        }
    }
}

/**
 * Runs [block] to its end even when the caller is cancelled (A2b C6). What it throws comes back
 * as a value and is thrown on the caller's side, so coroutine stack-trace recovery never wraps a
 * [CredentialStoreException] in a copy whose cause would break the no-cause rule.
 */
private suspend fun <T> toTheEnd(block: suspend () -> T): T = withContext(NonCancellable) {
    try {
        Result.success(block())
    } catch (failure: Throwable) {
        Result.failure(failure)
    }
}.getOrThrow()

/**
 * Runs codec or cipher work on [dispatcher]. A [CredentialStoreException] comes back as a value
 * and is thrown on the caller's side, so coroutine stack-trace recovery never wraps it in a copy
 * whose cause would break the no-cause rule.
 */
private suspend fun <T> onCodec(dispatcher: CoroutineDispatcher, block: () -> T): T = withContext(dispatcher) {
    try {
        Result.success(block())
    } catch (failure: CredentialStoreException) {
        Result.failure(failure)
    }
}.getOrThrow()

/** The store's wire form. Payloads stay sealed; only the cipher opens them. */
internal object CredentialCodec {
    private val json = Json { ignoreUnknownKeys = true }
    private const val VERSION = 1

    @Serializable
    private data class StoredProfile(
        val id: String,
        val handle: String,
        val displayName: String,
        val studioName: String? = null,
    )

    @Serializable
    private data class StoredRecord(
        val entry: String,
        val account: String,
        val profile: StoredProfile,
        val role: String,
        val payload: String,
    )

    @Serializable
    private data class StoredSnapshot(val v: Int, val current: String? = null, val records: List<StoredRecord>)

    @Serializable
    private class SealedPayload(
        @SerialName("credential") val value: String,
        val expiresAt: String,
    )

    fun encode(snapshot: CredentialSnapshot): ByteArray = json.encodeToString(
        StoredSnapshot.serializer(),
        StoredSnapshot(
            VERSION,
            snapshot.currentEntryId,
            snapshot.records.map { record ->
                StoredRecord(
                    record.entryId,
                    record.accountId,
                    record.publicProfile.let { StoredProfile(it.id, it.handle, it.displayName, it.studioName) },
                    if (record.role == CredentialRole.ACCOUNT) "account" else "pending_sign_out",
                    Base64.getEncoder().encodeToString(record.encryptedPayload),
                )
            },
        ),
    ).encodeToByteArray()

    fun decode(bytes: ByteArray): CredentialSnapshot {
        val stored = try {
            json.decodeFromString(StoredSnapshot.serializer(), bytes.decodeToString())
        } catch (_: Exception) {
            throw CredentialStoreException("credential store unreadable")
        }
        if (stored.v != VERSION) throw CredentialStoreException("credential store version unsupported")
        val records = stored.records.map { record ->
            val role = when (record.role) {
                "account" -> CredentialRole.ACCOUNT
                "pending_sign_out" -> CredentialRole.PENDING_SIGN_OUT
                else -> throw CredentialStoreException("credential store unreadable")
            }
            val payload = try {
                Base64.getDecoder().decode(record.payload)
            } catch (_: IllegalArgumentException) {
                throw CredentialStoreException("credential store unreadable")
            }
            val profile = record.profile.let { AccountProfile(it.id, it.handle, it.displayName, it.studioName) }
            if (profile.id != record.account) throw CredentialStoreException("credential store unreadable")
            CredentialRecord(record.entry, record.account, profile, role, payload)
        }
        val accounts = records.filter { it.role == CredentialRole.ACCOUNT }
        if (records.map { it.entryId }.toSet().size != records.size ||
            accounts.map { it.accountId }.toSet().size != accounts.size ||
            (stored.current != null && accounts.none { it.entryId == stored.current })
        ) {
            throw CredentialStoreException("credential store unreadable")
        }
        return CredentialSnapshot(stored.current, records)
    }

    /** A payload's binding to its record (A2b C4): `entryId|accountId`. */
    fun binding(entryId: String, accountId: String): ByteArray = "$entryId|$accountId".encodeToByteArray()

    fun seal(cipher: CredentialCipher, credential: SessionCredential, entryId: String, accountId: String): ByteArray {
        val plain = json.encodeToString(SealedPayload.serializer(), SealedPayload(credential.value, credential.expiresAt))
        return try {
            cipher.encrypt(plain.encodeToByteArray(), binding(entryId, accountId))
        } catch (_: Exception) {
            throw CredentialStoreException("credential payload unsealable")
        }
    }

    fun open(cipher: CredentialCipher, record: CredentialRecord): SessionCredential {
        val plain = try {
            cipher.decrypt(record.encryptedPayload, binding(record.entryId, record.accountId))
        } catch (_: CredentialPayloadUnreadable) {
            throw CredentialUnreadableException()
        } catch (_: Exception) {
            throw CredentialStoreException("credential payload unavailable")
        }
        val payload = try {
            json.decodeFromString(SealedPayload.serializer(), plain.decodeToString())
        } catch (_: Exception) {
            // It opened but holds no payload of this version: it never will.
            throw CredentialUnreadableException()
        }
        return SessionCredential(payload.value, payload.expiresAt)
    }
}
