package com.artvenn.app.data

import com.artvenn.app.storage.MIN_FREE
import com.artvenn.app.storage.PORTRAIT_FILE
import com.artvenn.model.AuthorProfile
import com.artvenn.model.AuthorBadge
import com.artvenn.model.badge
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.app.media.ProfileImages
import java.lang.ref.WeakReference
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** One reader at a time. The disk projection cannot supply an AuthorProfile or an owner action. */
class DisplayProfiles(
    private val files: () -> File,
    private val reader: () -> String,
    private val identity: () -> IdentityState,
    private val environment: String,
    private val io: CoroutineDispatcher,
    private val revision: () -> Long = { 0L },
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + io),
) {
    private data class Owner(val id: String, val revision: Long)
    private data class Request(val owner: Owner, val check: Long, val revision: Long, val id: String)
    private class Response(val badge: AuthorBadge, val profile: AuthorProfile? = null)
    private class Flight(val full: Boolean, val call: Deferred<Result<Response>>, var consumers: Int = 0) {
        var upgraded: Flight? = null
    }
    /** [savedAt] is when [rows] last matched the file, or null when they never came from it. */
    private class Loaded(val owner: Owner, val rows: Map<String, DisplayProfile>, val savedAt: Long? = null)

    @Serializable
    private class Page(val scope: String, val rows: List<DisplayProfile>)

    private val disk = Mutex()
    private val state = MutableStateFlow<Loaded?>(null)
    private val pending = mutableMapOf<String, Pair<Request, Flight>>()
    private var epoch = 0L
    private val verified = LinkedHashMap<String, Pair<Request, WeakReference<AuthorProfile>>>()
    private val withdrawn = LinkedHashMap<Pair<Owner, String>, Long>()

    @Synchronized
    internal fun matches(profile: AuthorProfile): Boolean {
        val (stamp, source) = verified[profile.id] ?: return false
        return source.get() === profile && request(profile.id) == stamp && now(profile.id) != null
    }

    @Synchronized
    internal fun header(id: String): PostAuthor.Known? {
        val stored = now(id) ?: return null
        val live = verified[id]?.second?.get()?.takeIf { matches(it) } ?: return stored.header()
        return PostAuthor.Known(live.displayName, live.studioName, live.avatar?.let(ProfileImages::avatarThumb))
    }

    private fun owner(): Owner? {
        val session = identity()
        val id = session.accountId ?: "guest"
        if (id != reader() || (id != "guest" && !CommunityIdentifiers.isAuthorId(id))) return null
        return Owner(id, session.revision)
    }

    private fun request(id: String): Request? {
        val user = owner() ?: return null
        val session = identity()
        if (session.status != IdentityStatus.GUEST && session.confirmedAccountId != user.id) return null
        return Request(user, session.sequence, revision(), id)
    }

    @Synchronized
    internal fun now(id: String): DisplayProfile? {
        val page = state.value ?: return null
        if (page.owner != owner() || (page.owner to id) in withdrawn) return null
        return page.rows[id]?.takeIf { it.usable(clock()) }
    }

    /** Initial disk lookup races the live request. A published newer version always wins. */
    internal suspend fun prime() {
        val user = owner() ?: return
        if (state.value?.owner == user) return
        val generation = synchronized(this) { epoch }
        withContext(io) {
            disk.withLock {
                if (state.value?.owner == user) return@withLock
                val rows = load(user)
                synchronized(this@DisplayProfiles) {
                    if (user == owner() && generation == epoch) state.value = Loaded(user, rows, clock())
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun observe(id: String): Flow<DisplayProfile?> =
        state.onStart { prime() }.map { now(id) }.distinctUntilChanged().transformLatest { profile ->
            emit(profile)
            if (profile != null) {
                delay((DISPLAY_LIFETIME - (clock() - profile.fetched)).coerceIn(0, DISPLAY_LIFETIME))
                emit(null)
            }
        }

    internal suspend fun author(id: String, remote: suspend () -> AuthorProfile): AuthorProfile =
        checkNotNull(shared(id, full = true) { remote().let { Response(it.badge(), it) } }.profile)

    internal suspend fun badge(id: String, remote: suspend () -> AuthorBadge): AuthorBadge =
        shared(id, full = false) { Response(remote()) }.badge

    /** A badge can share a profile in flight, but cannot authorize the full profile.
     * The last departing screen cancels its request. */
    private suspend fun shared(id: String, full: Boolean, remote: suspend () -> Response): Response {
        val key = request(id) ?: return remote()
        val flight = synchronized(this) {
            val prior = pending[id]
            val found = if (prior?.first == key && (!full || prior.second.full)) prior.second else {
                lateinit var next: Flight
                next = Flight(full, scope.async(start = CoroutineStart.LAZY) {
                    try {
                        Result.success(resolve(key, next, remote))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        // A failed shared read belongs to its callers, not the parent cache scope.
                        Result.failure(failure)
                    }
                })
                pending[id] = key to next
                if (prior?.first == key) {
                    // The badge's waiters now wait for this read and keep it alive until they leave.
                    prior.second.upgraded = next
                    next.consumers += prior.second.consumers
                    prior.second.consumers = 0
                }
                prior?.second?.call?.cancel()
                next
            }
            found.consumers++
            found
        }
        return try {
            val result = try {
                flight.call.await().getOrThrow()
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                val upgrade = synchronized(this) { flight.upgraded } ?: throw cancelled
                upgrade.call.await().getOrThrow()
            }
            synchronized(this) {
                val completed = flight.upgraded ?: flight
                if (!current(key, completed) &&
                    !(completed !== flight && result.profile?.let(::matches) == true)
                ) throw CancellationException()
            }
            result
        } finally {
            synchronized(this) {
                val joined = flight.upgraded ?: flight
                if (--joined.consumers == 0) {
                    if (pending[id]?.second === joined) pending.remove(id)
                    joined.call.cancel()
                }
            }
        }
    }

    private fun current(key: Request, flight: Flight): Boolean =
        pending[key.id]?.second === flight && key == request(key.id)

    private suspend fun resolve(key: Request, flight: Flight, remote: suspend () -> Response): Response {
        if (synchronized(this) { !current(key, flight) }) throw CancellationException()
        val answer = try {
            remote()
        } catch (failure: ReadingRequestException) {
            if (failure.status in setOf(401, 403, 404, 410) || failure.failure == ReadingFailure.NOT_FOUND) {
                apply(key, flight, null)
            }
            throw failure
        }
        val profile = answer.profile
        if (answer.badge.id != key.id || (profile != null && profile.isOwner != (key.owner.id == key.id))) {
            apply(key, flight, null)
            throw ReadingRequestException(ReadingFailure.INVALID_RESPONSE)
        }
        apply(key, flight, answer)
        return answer
    }

    private suspend fun apply(key: Request, flight: Flight, answer: Response?) = withContext(io) {
        val profile = answer?.profile
        val value = (profile?.displayOnly(clock()) ?: answer?.badge?.let {
            DisplayProfile(it.id, it.displayName, it.studioName, it.avatar.preview(avatar = true), null, clock())
        })?.takeIf(DisplayProfile::safe)
        disk.withLock {
            val user = key.owner
            val now = clock()
            // This is the file's only writer. Read it again only if it was never loaded or was
            // removed underneath (clearing or reclaim), so that cleared rows do not come back.
            val kept = state.value?.takeIf { it.owner == user && it.savedAt != null && path(user).isFile }
            val rows = (kept?.rows?.filterValues { it.usable(now) } ?: load(user)).toMutableMap()
            val old = rows.remove(key.id)
            if (value != null) rows[value.id] = value
            while (rows.size > CAPACITY) rows.remove(rows.keys.first())
            // Same name, studio and pictures: renew the fetch time in memory and keep the file
            // until it is REWRITE_MS old, so a cold start loses at most that much lifetime.
            val savedAt = kept?.savedAt?.takeIf {
                value != null && old?.copy(fetched = value.fetched) == value && now - it in 0L until REWRITE_MS
            }
            currentCoroutineContext().ensureActive()
            val generation = synchronized(this@DisplayProfiles) {
                if (!current(key, flight)) throw CancellationException()
                verified.remove(key.id)
                if (value != null) {
                    withdrawn.remove(user to key.id)
                    if (profile != null) verified[key.id] = key to WeakReference(profile)
                    if (verified.size > CAPACITY) verified.remove(verified.keys.first())
                } else ban(user, key.id)
                rows.keys.removeAll { (user to it) in withdrawn }
                state.value = Loaded(user, rows, savedAt ?: now)
                ++epoch
            }
            if (savedAt == null) store(user, rows.values) { generation == epoch && current(key, flight) }
        }
    }

    private fun ban(user: Owner, id: String) {
        withdrawn[user to id] = ++epoch
        if (withdrawn.size > CAPACITY) withdrawn.remove(withdrawn.keys.first())
    }

    /** Hide synchronously. Reconcile the one disposable file on IO, even if no profile had opened. */
    internal fun forget(id: String) {
        val user = owner() ?: return
        synchronized(this) {
            pending.remove(id)?.second?.call?.cancel()
            verified.remove(id)
            ban(user, id)
            val old = state.value?.takeIf { it.owner == user }
            state.value = Loaded(user, old?.rows.orEmpty() - id, old?.savedAt)
            epoch++
        }
        scope.launch(io) {
            disk.withLock {
                val rows = load(user).toMutableMap()
                if (rows.remove(id) == null) return@withLock
                store(user, rows.values) { (user to id) in withdrawn }
            }
        }
    }

    @Synchronized
    internal fun reset() {
        epoch++
        state.value = null
        verified.clear()
        val old = pending.values.toList()
        pending.clear()
        old.forEach { (_, flight) -> flight.call.cancel() }
    }

    private fun path(user: Owner): File = File(ReaderSnapshotStore.directory(files(), user.id), PORTRAIT_FILE)

    private fun fingerprint(user: Owner): String =
        MessageDigest.getInstance("SHA-256").digest(("$environment\u0000" + user.id).toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun safeRoot(file: File): Boolean {
        val folder = file.parentFile ?: return false
        return !Files.isSymbolicLink(folder.parentFile!!.toPath()) && !Files.isSymbolicLink(folder.toPath()) &&
            !Files.isSymbolicLink(file.toPath())
    }

    private fun load(user: Owner): Map<String, DisplayProfile> {
        val file = path(user)
        if (!safeRoot(file) || !file.isFile || file.length() !in 1L..MAX_BYTES) return emptyMap()
        // The process may have died while replacing an avatar. Do not revive the old page.
        if (file.resolveSibling(PORTRAIT_FILE + "1.tmp").exists()) return emptyMap()
        return try {
            val saved = Json.decodeFromString(Page.serializer(), file.readText())
            if (saved.scope != fingerprint(user) || saved.rows.size > CAPACITY) return emptyMap()
            val now = clock()
            saved.rows.filter { it.usable(now) && it.safe() }.associateBy(DisplayProfile::id)
        } catch (_: IOException) {
            emptyMap()
        } catch (_: SerializationException) {
            emptyMap()
        } catch (_: IllegalArgumentException) {
            emptyMap()
        }
    }

    private fun discard(file: File) {
        if (!file.delete() && file.isFile) runCatching { FileOutputStream(file).use { it.fd.sync() } }
    }

    private fun store(user: Owner, entries: Collection<DisplayProfile>, current: () -> Boolean) {
        val file = path(user)
        val tmp = file.resolveSibling(PORTRAIT_FILE + "1.tmp")
        if (!safeRoot(file) || !safeRoot(tmp)) return
        try {
            if (entries.isEmpty() || files().usableSpace < MIN_FREE + MAX_BYTES) {
                synchronized(this) { if (current()) discard(file) }
                return
            }
            val rows = entries.toMutableList()
            val prefix = fingerprint(user)
            var bytes = Json.encodeToString(Page.serializer(), Page(prefix, rows)).encodeToByteArray()
            while (bytes.size > MAX_BYTES && rows.isNotEmpty()) {
                repeat(minOf(8, rows.size)) { rows.removeAt(0) }
                bytes = Json.encodeToString(Page.serializer(), Page(prefix, rows)).encodeToByteArray()
            }
            val directory = file.parentFile ?: return
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException()
            FileOutputStream(tmp).use { out -> out.write(bytes); out.fd.sync() }
            synchronized(this) {
                if (current()) Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: IOException) {
            // A rejected replacement must never leave an obsolete avatar as the next cold start.
            synchronized(this) { if (current()) discard(file) }
        } finally {
            tmp.delete()
        }
    }

    private companion object {
        const val CAPACITY = 96
        // One committed projection plus a simultaneous atomic rewrite fit within 256 KiB.
        const val MAX_BYTES = 128L * 1024
        const val REWRITE_MS = 30L * 60 * 1000
    }
}
