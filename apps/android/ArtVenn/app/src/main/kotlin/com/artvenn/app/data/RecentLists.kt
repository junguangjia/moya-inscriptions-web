package com.artvenn.app.data

import android.util.AtomicFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.messages.ReadingStamp
import com.artvenn.app.messages.canOpenActivity
import com.artvenn.app.storage.MIN_FREE
import com.artvenn.model.AuthorPerson
import com.artvenn.model.AuthorWorkCard
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTargetType
import com.artvenn.model.NotificationFilter
import com.artvenn.model.NotificationItem
import com.artvenn.model.NotificationReason
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.CredentialCipher
import com.artvenn.reading.account.IdentityState
import java.io.File
import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal suspend fun <T> RecentLists?.rememberFirstPage(
    slot: ListSlot?, account: String, page: Long, project: (T) -> ListPreview, call: suspend () -> T,
): T = if (this == null || slot == null) call() else fetch(slot, account, project, first = page == 1L, call = call)

internal val LocalRecentLists = staticCompositionLocalOf<Lazy<RecentLists>?> { null }

internal enum class ListSlot {
    WORKS, FAVORITES, LIKES, FOLLOWING, FOLLOWERS, REACTIONS, COMMENTS, MENTIONS;

    companion object {
        fun activity(filter: NotificationFilter?) = when (filter) {
            NotificationFilter.LIKES -> REACTIONS
            NotificationFilter.COMMENTS -> COMMENTS
            NotificationFilter.MENTIONS -> MENTIONS
            else -> null
        }
    }
}

/** No observation, navigation target, cursor, author id or control is synthesized from disk. */
@Serializable
internal class ActivityLine(val name: String, val reason: NotificationReason, val text: String, val time: String)

@Serializable
internal class ListPreview(
    val cards: List<ContentCard> = emptyList(),
    val people: List<AuthorPerson> = emptyList(),
    val activity: List<ActivityLine> = emptyList(),
) {
    companion object {
        // Never persist the owner transport, restricted media or a gallery. Even an
        // apparently public card can contain the author's edits, so this stays encrypted.
        fun works(account: String, rows: List<AuthorWorkCard>) = cards(rows.mapNotNull { row ->
            val card = row.card
            if (card.target.type != ContentTargetType.WORK || card.authorId != account) return@mapNotNull null
            val publicCover = !row.ownerVersion && row.available && row.visibility == PublishingVisibility.PUBLIC &&
                row.publiclyVisible == true
            card.copy(media = card.media.takeIf { publicCover }, mediaCount = row.mediaCount.takeIf { it > 0 })
        })

        fun cards(items: List<ContentCard>) = ListPreview(cards = items.asSequence()
            .filter { it.target.type != ContentTargetType.UNKNOWN }
            .distinctBy { it.target }.take(12).map { item ->
                val media = item.media?.takeIf { stable(it.src) }?.let { cover ->
                    cover.copy(renditions = cover.renditions?.filter { stable(it.src) }?.ifEmpty { null })
                }
                item.copy(media = media, gallery = null, live = null)
            }.toList())

        private fun stable(path: String): Boolean = try {
            val url = URI(path)
            (path.startsWith("/api/community/") || (url.scheme == "https" && !url.host.isNullOrBlank())) &&
                url.rawUserInfo == null && url.rawQuery == null && url.rawFragment == null
        } catch (_: java.net.URISyntaxException) {
            false
        }

        fun people(items: List<AuthorPerson>) = ListPreview(people = items.distinctBy { it.id }.take(20)
            .map { it.copy(avatar = it.avatar.preview(avatar = true)) })

        fun activity(items: List<NotificationItem>) = ListPreview(activity = items.take(20).filter { it.canOpenActivity() }
            .map { ActivityLine(it.actors.firstOrNull()?.displayName.orEmpty(), it.reason, it.text, it.createdAt) })
    }
}

/** Eight fixed first pages in total. Even one concurrent replacement fits under two MiB.
 * These are presentation-only snapshots of the current user's own lists. Only a live,
 * verified login can read them; a private message's offline exception does not apply. */
class RecentLists internal constructor(
    private val root: File,
    private val origin: String,
    private val identity: () -> IdentityState,
    private val login: () -> String?,
    private val available: () -> Boolean,
    private val clock: () -> ReadingStamp,
    private val cipher: CredentialCipher,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val onWrite: () -> Unit = {},
    private val canStore: () -> Boolean = { true },
    private val eraseKey: () -> Unit = {},
) {
    @Serializable
    private class Stored(val time: ReadingStamp, val rows: ListPreview)
    internal class Hit(val rows: ListPreview, val remaining: Long)
    private val lock = Mutex()
    private val generation = MutableStateFlow(0L)
    internal val changes: kotlinx.coroutines.flow.StateFlow<Long> get() = generation
    private val requests = ListSlot.entries.associateWith { AtomicLong() }
    private val denied = java.util.concurrent.ConcurrentHashMap.newKeySet<ListSlot>()
    private class Written(val account: String, val entry: String, val digest: ByteArray, val time: ReadingStamp)
    private val written = java.util.concurrent.ConcurrentHashMap<ListSlot, Written>()
    private fun path(slot: ListSlot) = File(root, slot.name.lowercase())
    private fun binding(slot: ListSlot, account: String, entry: String) =
        "r8-list-1\u0000$origin\u0000$account\u0000$entry\u0000${slot.name}".encodeToByteArray()

    // The UI observes the account and invalidation flows. Check the synchronous
    // authority too while an observed transition is still reaching the UI.
    internal fun permits(slot: ListSlot, owner: IdentityState, version: Long): Boolean =
        owner.confirmedAccountId != null && owner == identity() &&
            generation.value == version && slot !in denied

    internal suspend fun read(slot: ListSlot, owner: IdentityState, version: Long): Hit? = withContext(io) {
        val account = owner.confirmedAccountId ?: return@withContext null
        val entry = login() ?: return@withContext null
        fun valid() = permits(slot, owner, version) && entry == login() && available()
        lock.withLock {
            val file = path(slot)
            if (!valid() || !file.isFile || file.length() !in 1..MAX_BYTES) return@withLock null
            try {
                val plaintext = cipher.decrypt(AtomicFile(file).readFully(), binding(slot, account, entry))
                val stored = Json.decodeFromString(Stored.serializer(), plaintext.decodeToString())
                val left = stored.time.remaining(clock()) - (ReadingStamp.DAY - LIFE)
                if (left <= 0 || !valid()) null else Hit(stored.rows, left)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }

    internal suspend fun <T> fetch(
        slot: ListSlot?, account: String, project: (T) -> ListPreview, first: Boolean = true, call: suspend () -> T,
    ): T {
        val owner = identity()
        if (slot == null || owner.confirmedAccountId != account) return call()
        val entry = login() ?: return call()
        val counter = requests.getValue(slot)
        val ticket = if (first) counter.incrementAndGet() else counter.get()
        fun current() = ticket == counter.get() && owner == identity() && entry == login()
        val result = try {
            call()
        } catch (failure: Exception) {
            val status = (failure as? ReadingRequestException)?.status ?: (failure as? PublicApiFailure)?.status
            if ((status in setOf(401, 403, 404, 410) ||
                    (failure is ReadingRequestException && failure.failure == com.artvenn.reading.ReadingFailure.NOT_FOUND)) &&
                owner == identity() && entry == login()) {
                deny(slot)
            }
            throw failure
        }
        if (!first || !current()) return result
        val replacement = withContext(NonCancellable + io) {
            val rows = try {
                project(result)
            } catch (_: Exception) {
                null
            }
            val digest = rows?.let(::digest)
            lock.withLock {
                // A recently stamped, identical page keeps its file: no delete, rewrite or charge.
                if (!current() || (digest != null && kept(slot, account, entry, digest))) return@withLock null
                // Retire the obsolete version before exposing a newer, possibly empty answer.
                // A failed low-space replacement must not bring back older content on restart.
                denied.add(slot)
                discard(slot)
                if (rows == null || digest == null) null else rows to digest
            }
        }
        val (rows, digest) = replacement ?: return result
        scope.launch(io) {
            lock.withLock {
                if (!current()) return@withLock
                val file = path(slot)
                val out = AtomicFile(file)
                try {
                    if (!canStore() || !available() || root.parentFile!!.parentFile!!.usableSpace < MIN_FREE + MAX_BYTES) {
                        discard(slot)
                        return@withLock
                    }
                    val time = clock()
                    val bytes = Json.encodeToString(Stored.serializer(), Stored(time, rows)).encodeToByteArray()
                    val blob = cipher.encrypt(bytes, binding(slot, account, entry))
                    if (blob.size > MAX_BYTES) {
                        discard(slot)
                        return@withLock
                    }
                    val stream = out.startWrite()
                    try {
                        stream.write(blob)
                        if (current()) out.finishWrite(stream) else out.failWrite(stream)
                    } catch (failure: Exception) {
                        out.failWrite(stream)
                        throw failure
                    }
                    val verified = out.readFully().contentEquals(blob)
                    val published = synchronized(this@RecentLists) {
                        verified && current() && denied.remove(slot)
                    }
                    if (published) {
                        written[slot] = Written(account, entry, digest, time)
                        onWrite()
                    } else discard(slot)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    discard(slot)
                }
            }
        }
        return result
    }

    internal suspend fun deny(slot: ListSlot) {
        invalidateNow(listOf(slot))
        withContext(NonCancellable) { remove(listOf(slot)) }
    }

    internal suspend fun denyProfile() {
        val slots = listOf(ListSlot.WORKS, ListSlot.FAVORITES, ListSlot.LIKES, ListSlot.FOLLOWERS, ListSlot.FOLLOWING)
        invalidateNow(slots)
        withContext(NonCancellable) { remove(slots) }
    }

    /** Retire the changed collection synchronously without dropping a pending write to another slot. */
    fun invalidateCollection(favorites: Boolean) {
        invalidateSlots(listOf(if (favorites) ListSlot.FAVORITES else ListSlot.LIKES))
    }

    // Only these previews contain work cards. People and activity are independent.
    fun invalidateWorkLists() = invalidateSlots(listOf(ListSlot.WORKS, ListSlot.FAVORITES, ListSlot.LIKES))

    private fun invalidateSlots(slots: List<ListSlot>) {
        invalidateNow(slots)
        scope.launch { remove(slots) }
    }

    // Called under [lock]. Only the in-memory digest of this process's last write counts.
    private fun kept(slot: ListSlot, account: String, entry: String, digest: ByteArray): Boolean {
        val last = written[slot] ?: return false
        // A refused admission (storage pressure, locked or background) still takes the discard path.
        return slot !in denied && canStore() && available() && last.account == account && last.entry == entry &&
            last.digest.contentEquals(digest) && last.time.remaining(clock()) > ReadingStamp.DAY - RENEW && path(slot).isFile
    }

    private fun digest(rows: ListPreview): ByteArray = java.security.MessageDigest.getInstance("SHA-256")
        .digest(Json.encodeToString(ListPreview.serializer(), rows).encodeToByteArray())

    private fun discard(slot: ListSlot): Boolean = runCatching {
        written.remove(slot)
        val file = path(slot)
        AtomicFile(file).delete()
        if (file.exists()) file.outputStream().use { it.fd.sync() }
        !file.exists() || file.length() == 0L
    }.getOrDefault(false).also { removed ->
        if (!removed) {
            written.clear()
            denied.addAll(ListSlot.entries)
            runCatching { eraseKey() }
        }
    }

    fun invalidate() = invalidateSlots(ListSlot.entries)

    @Synchronized
    private fun invalidateNow(slots: List<ListSlot> = ListSlot.entries) {
        slots.forEach { requests.getValue(it).incrementAndGet() }
        denied.addAll(slots)
        generation.update { it + 1 }
    }

    suspend fun clear(): Boolean {
        invalidateNow()
        return remove()
    }

    private suspend fun remove(slots: List<ListSlot> = ListSlot.entries): Boolean = withContext(io) {
        lock.withLock {
            slots.map { if (it in denied) discard(it) else true }.all { it }
        }
    }

    private companion object {
        const val LIFE = 30L * 60 * 1000
        const val MAX_BYTES = 224L * 1024
        // Same renewal rule as LocalInbox: an unchanged page is rewritten only after five minutes.
        const val RENEW = 300_000L
    }
}

/** Only substitute rows while waiting for a live first page. The server still owns paging and actions. */
@Composable
internal fun recentList(slot: ListSlot?, waiting: Boolean): ListPreview? {
    if (!waiting || slot == null) return null
    val identity = LocalSessionIdentity.current ?: return null
    val owner by identity.collectAsStateWithLifecycle()
    if (owner.confirmedAccountId == null) return null
    val store = LocalRecentLists.current?.value ?: return null
    val version by store.changes.collectAsStateWithLifecycle()
    var rows by remember(store, owner, version, slot) { mutableStateOf<ListPreview?>(null) }
    LaunchedEffect(store, owner, version, slot) {
        val hit = store.read(slot, owner, version) ?: return@LaunchedEffect
        rows = hit.rows
        delay(hit.remaining)
        rows = null
    }
    return rows.takeIf { store.permits(slot, owner, version) }
}
