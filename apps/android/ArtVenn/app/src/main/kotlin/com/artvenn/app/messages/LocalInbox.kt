package com.artvenn.app.messages

import android.app.KeyguardManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectMessage
import com.artvenn.model.DirectMessagePage
import com.artvenn.model.SendDirectMessageCommand
import com.artvenn.reading.account.CredentialCipher
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A local read never grants permission to send, advance a cursor or acknowledge delivery. */
internal class DraftRead(val value: UnsentText?)

internal class LocalRead<T>(val value: T, val until: Long, val generation: Long, val moreSaved: Boolean = false)

@Serializable
internal class UnsentText(val text: String, val command: SendDirectMessageCommand? = null)

@Serializable
internal data class ReadingStamp(val elapsed: Long, val wall: Long, val boot: Int) {
    fun remaining(now: ReadingStamp): Long {
        val age = now.elapsed - elapsed
        val clockAge = now.wall - wall
        if (boot < 0 || boot != now.boot || age !in 0L until DAY || clockAge !in 0L until DAY ||
            kotlin.math.abs(clockAge - age) > 60_000L) return 0
        return DAY - maxOf(age, clockAge)
    }

    companion object {
        const val DAY = 86_400_000L
    }
}

private fun List<DirectMessage>.continuous(id: String): Boolean =
    all { it.conversationId == id } && distinctBy { it.id }.size == size &&
        zipWithNext().all { (newer, older) -> newer.sequence == older.sequence + 1 }

internal fun DirectMessagePage.contiguous(before: Long?): Boolean =
    items.continuous(conversation.id) &&
        (before == null || items.firstOrNull()?.sequence == before - 1) &&
        (nextBefore == null || nextBefore == items.lastOrNull()?.sequence)

/** One bounded database of disposable, encrypted pages. Drafts have an independent key and lifetime. */
internal class LocalInbox(
    private val home: File,
    private val environment: String,
    private val session: suspend (String) -> String?,
    private val unlocked: () -> Boolean,
    private val clock: () -> ReadingStamp,
    private val cipher: CredentialCipher,
    private val drafts: CredentialCipher,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val destroyReadKey: () -> Unit = {},
) {
    // One canonical copy per sequence. A moving head can split an old page, so keep
    // its verification stamps with its rows instead of renewing the whole window.
    @Serializable
    private data class SavedRow(val item: DirectMessage, val stamp: ReadingStamp, val accountCheck: ReadingStamp) {
        fun remaining(now: ReadingStamp) = minOf(stamp.remaining(now), accountCheck.remaining(now))
    }

    @Serializable
    private data class Snapshot(
        val stamp: ReadingStamp,
        val accountCheck: ReadingStamp,
        val inbox: DirectConversationPage? = null,
        val history: DirectMessagePage? = null,
        val older: List<SavedRow> = emptyList(),
    ) {
        fun rows() = history?.items.orEmpty().map { SavedRow(it, stamp, accountCheck) } + older
    }

    // The digest of the last page each active slot already holds, with the stored stamps. An
    // unchanged poll before the five-minute refresh point then skips the open and the decrypts.
    // Only a hash stays in memory; any change to the pages or a new generation retires it.
    private class Saved(val digest: String, val generation: Long, val stamp: ReadingStamp, val accountCheck: ReadingStamp) {
        fun unchanged(digest: String, generation: Long, now: ReadingStamp) =
            digest == this.digest && generation == this.generation &&
                stamp.remaining(now) > ReadingStamp.DAY - 300_000 && accountCheck.remaining(now) > 300_000
    }
    private val saved = HashMap<String, Saved>()

    @Volatile var onCacheWrite: () -> Unit = {}
    @Volatile var mayWriteCache: () -> Boolean = { true }
    private var activeList = ""
    private var activeChat = ""

    // Re-entering the same explicitly opened conversation should not pay for a second
    // database open and page decryption before its first draw. No prefetch or timer.
    private class Front(val owner: MessageActor, val sequence: Long, val at: Long, val page: LocalRead<DirectMessagePage>)
    @Volatile private var front: Front? = null

    fun leaveForeground() { front = null }

    internal fun alreadyOpened(
        actor: MessageActor, sequence: Long, conversation: String, now: Long,
    ): LocalRead<DirectMessagePage>? {
        val cached = front ?: return null
        return cached.page.takeIf {
            !suspended && it.generation == changes.value && cached.owner == actor && cached.sequence == sequence &&
                now - cached.at in 0L until 20_000L && now < it.until && it.value.conversation.id == conversation
        }
    }

    internal fun keepOpened(actor: MessageActor, sequence: Long, at: Long, page: DirectMessagePage, saved: LocalRead<*>) {
        if (!suspended && saved.generation == changes.value && at < saved.until) {
            front = Front(actor, sequence, at, LocalRead(page, saved.until, saved.generation, saved.moreSaved))
        }
    }

    fun receivedAt(): ReadingStamp? = runCatching { clock() }.getOrNull()

    @Volatile private var confirmed: Pair<String, ReadingStamp>? = null

    fun confirm(account: String) {
        confirmed = runCatching { account to clock() }.getOrNull()
    }

    fun confirmedAt(account: String): ReadingStamp? = confirmed?.takeIf { it.first == account }?.second

    suspend fun forgetLogin() {
        confirmed = null
        clear()
    }

    private val order = java.util.concurrent.atomic.AtomicLong()
    private var acceptedOrder = 0L
    fun startRead(): Long = order.incrementAndGet()

    private val lock = Mutex()
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    private val denied = MutableStateFlow(0L)
    val refusals = denied.asStateFlow()

    suspend fun deny() {
        val version = invalidate()
        denied.value = version
        clear(version)
    }

    private val database get() = File(home, "local-inbox/reading.db")
    private val draftRoot get() = File(home, "local-drafts")
    @Volatile private var suspended = false

    private fun key(vararg values: String): String =
        MessageDigest.getInstance("SHA-256").digest(values.joinToString("\u0000").encodeToByteArray())
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    private suspend fun <T> access(default: T, block: suspend () -> T): T = try {
        withContext(io) { lock.withLock { block() } }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        default // No private values, SQL or decoder messages in diagnostics.
    }

    private fun <T> open(block: (SQLiteDatabase) -> T): T {
        val file = database
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        val fresh = !file.exists()
        return SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.disableWriteAheadLogging()
            // Enable page reclamation before the first table. Existing v1 files
            // keep their own mode, without a full database rewrite on upgrade.
            if (fresh) db.execSQL("PRAGMA auto_vacuum=FULL")
            // Existing larger v1 files remain readable. Never grow them during upgrade.
            db.setMaximumSize(MAX_DATABASE)
            db.execSQL("CREATE TABLE IF NOT EXISTS pages (slot TEXT UNIQUE NOT NULL, payload BLOB NOT NULL)")
            block(db)
        }
    }

    private fun slot(account: String, login: String, id: String?) =
        key("read-v1", environment, account, login, id ?: "list")

    private fun read(db: SQLiteDatabase, slot: String): Snapshot? =
        db.rawQuery("SELECT payload FROM pages WHERE slot=?", arrayOf(slot)).use { cursor ->
            if (!cursor.moveToFirst()) null else Json.decodeFromString(
                Snapshot.serializer(),
                cipher.decrypt(cursor.getBlob(0), slot.encodeToByteArray()).decodeToString(),
            )
        }

    private fun write(db: SQLiteDatabase, slot: String, data: Snapshot) {
        var bounded = data
        var bytes = Json.encodeToString(Snapshot.serializer(), bounded).encodeToByteArray()
        while (bytes.size > MAX_PAGE - 64 && bounded.older.isNotEmpty()) {
            bounded = bounded.copy(older = bounded.older.dropLast(PAGE_SIZE))
            bytes = Json.encodeToString(Snapshot.serializer(), bounded).encodeToByteArray()
        }
        val blob = cipher.encrypt(bytes, slot.encodeToByteArray())
        check(blob.size <= MAX_PAGE)
        // A bounded page count and a payload budget leave space for the b-tree, rollback journal
        // and atomic replacement. Only slot hashes and insertion order are visible to SQLite.
        db.execSQL("DELETE FROM pages WHERE slot=?", arrayOf(slot))
        var used = db.rawQuery("SELECT coalesce(sum(length(payload)),0), count(*) FROM pages", null).use {
            it.moveToFirst()
            it.getLong(0) to it.getInt(1)
        }
        while (used.first + blob.size > MAX_PAYLOAD || used.second >= MAX_PAGES) {
            val oldest = db.rawQuery(
                "SELECT rowid,length(payload) FROM pages ORDER BY (slot IN (?,?)), rowid LIMIT 1",
                arrayOf(activeList, activeChat),
            ).use {
                check(it.moveToFirst())
                it.getLong(0) to it.getLong(1)
            }
            db.execSQL("DELETE FROM pages WHERE rowid=?", arrayOf(oldest.first))
            used = used.first - oldest.second to used.second - 1
        }
        db.execSQL("INSERT INTO pages(slot,payload) VALUES(?,?)", arrayOf(slot, blob))
    }

    /** Drop cold disposable envelopes, never individual removals, revocations or drafts. */
    suspend fun reclaim(): Boolean = access(false) {
        if (suspended || invalidMarker.exists() || !database.isFile ||
            database.length() > MAX_DATABASE || home.usableSpace < MAX_DATABASE) return@access false
        saved.clear()
        open { db ->
            db.execSQL(
                "DELETE FROM pages WHERE rowid IN (SELECT rowid FROM pages WHERE slot NOT IN (?,?) ORDER BY rowid LIMIT 8)",
                arrayOf(activeList, activeChat),
            )
            // Measure the actual files after the handle closes. A legacy database
            // may only reuse its freed pages, so row counts are never a byte claim.
        }
        true
    }

    suspend fun restore(account: String, conversation: String?, before: Long? = null): LocalRead<*>? = access(null) {
        val version = changes.value
        val login = session(account) ?: return@access null
        if (suspended || !unlocked() || !database.isFile || invalidMarker.exists()) return@access null
        val target = slot(account, login, conversation)
        val snapshot = open { read(it, target) } ?: return@access null
        if (session(account) != login || !unlocked() || suspended || version != changes.value) return@access null
        val now = clock()
        var remaining = minOf(snapshot.stamp.remaining(now), snapshot.accountCheck.remaining(now))
        if (remaining <= 0) return@access null
        if (conversation == null) {
            if (before != null) return@access null
            activeList = target
            return@access snapshot.inbox?.let { LocalRead(it, now.elapsed + remaining, version) }
        }
        val head = snapshot.history?.takeIf {
            it.conversation.id == conversation && it.conversation.previewable() && it.matchesSummary() &&
                it.contiguous(null)
        } ?: return@access null
        activeChat = target
        val rows = snapshot.rows()
        val start = if (before == null) 0 else rows.indexOfFirst { it.item.sequence == before } + 1
        if (before != null && (start == 0 || start >= rows.size)) return@access null
        val end = if (before == null) head.items.size else minOf(start + PAGE_SIZE, rows.size)
        // A gap, invalid clock, or expired intermediate row closes the entire older suffix.
        val visible = rows.take(end)
        remaining = minOf(remaining, visible.minOfOrNull { it.remaining(now) } ?: remaining)
        if (remaining <= 0 || !visible.map { it.item }.continuous(conversation)) return@access null
        val page = head.copy(items = visible.drop(start).map { it.item }, nextBefore = null)
        val more = rows.getOrNull(end)?.let {
            it.remaining(now) > 0 && it.item.sequence + 1 == visible.lastOrNull()?.item?.sequence
        } == true
        LocalRead(page, now.elapsed + remaining, version, more)
    }

    /** Keep only the contiguous, already opened suffix. Rechecks may straddle page
     * boundaries after an insertion. Position and ID must agree before reusing a row. */
    private fun window(
        previous: Snapshot?, page: DirectMessagePage, before: Long?, stamp: ReadingStamp, checked: ReadingStamp,
    ): Snapshot? {
        val head = previous?.history
        val samePeer = head?.conversation?.participant?.id == page.conversation.participant.id
        if (!page.contiguous(before) || !page.conversation.previewable()) return null
        if (before == null && !page.matchesSummary()) return null
        if (before != null && (!samePeer || head == null || head.conversation.lastMessage != page.conversation.lastMessage ||
            head.conversation.canSend != page.conversation.canSend)) return null
        val old = previous?.takeIf { samePeer }?.rows().orEmpty()
        val prior = old.associateBy { it.item.sequence }
        val fresh = page.items.map { item ->
            val known = prior[item.sequence]
            if (known != null && known.item.id != item.id) return null
            // Polling an unchanged visible page need not rewrite the envelope every ten seconds.
            if (known != null && (known.item.removed || known.item == item) &&
                known.stamp.remaining(stamp) > ReadingStamp.DAY - 300_000 &&
                known.accountCheck.remaining(stamp) > 300_000) known
            else SavedRow(known?.item?.takeIf { it.removed } ?: item, stamp, checked)
        }
        if (before == null) {
            val first = fresh.firstOrNull()?.item
            val summary = page.conversation.lastMessage
            val row = if (first?.removed == true && summary != null && !summary.removed) {
                page.conversation.copy(lastMessage = summary.copy(removed = true, text = null))
            } else page.conversation
            val verified = page.copy(conversation = row, items = fresh.map { it.item }, nextBefore = null)
            if (!verified.matchesSummary()) return null
            val tail = page.nextBefore?.let { boundary ->
                old.dropWhile { it.item.sequence >= boundary }.takeIf { it.firstOrNull()?.item?.sequence == boundary - 1 }
            }.orEmpty()
            return Snapshot(stamp, checked, history = verified, older = tail.take(MAX_OLDER))
        }
        val anchor = old.indexOfFirst { it.item.sequence == before }
        if (anchor == -1) return previous // An unopened gap, or a page beyond the retained window.
        val existing = checkNotNull(previous)
        val first = checkNotNull(head)
        val tail = if (page.nextBefore == null) emptyList() else old.drop(anchor + 1 + fresh.size)
        val rows = (old.take(anchor + 1) + fresh + tail).take(first.items.size + MAX_OLDER)
        if (rows.size < first.items.size || !rows.map { it.item }.continuous(page.conversation.id)) return null
        val updated = first.copy(items = rows.take(first.items.size).map { it.item })
        if (!updated.matchesSummary()) return null
        // A later recheck can remove an item from the head, never extend its deadline.
        return existing.copy(history = updated, older = rows.drop(first.items.size))
    }

    /** Never give an old page a new lifetime just because the list was opened again. */
    suspend fun save(
        account: String,
        checked: ReadingStamp,
        inbox: DirectConversationPage? = null,
        history: DirectMessagePage? = null,
        started: Long = startRead(),
        before: Long? = null,
        received: ReadingStamp? = receivedAt(),
        current: () -> Boolean,
    ) {
        val safe = access(false) {
            val login = session(account) ?: return@access true
            if (suspended || !current()) return@access true
            val now = clock()
            val stamp = received ?: return@access false
            if (!unlocked() || checked.remaining(now) <= 0 || stamp.remaining(now) <= 0) return@access false
            front = null
            val stale = started < acceptedOrder
            // An unrelated history read can finish ahead of an inbox request. A late
            // removal is still authoritative. Never let a refused growth reservation
            // preserve a superseded, empty, or no-longer-visible inbox across restart.
            val withdrawn = inbox != null && (inbox.items.isEmpty() ||
                inbox.items.any { !it.previewable() || it.lastMessage?.removed == true })
            val admitted = mayWriteCache()
            if (inbox != null && (stale || !admitted)) {
                if (withdrawn) return@access false
                if (!database.exists()) return@access true
                // A first page without an explicit tombstone may still omit a private
                // conversation. Only an unchanged, still-visible projection can survive
                // an out-of-order response or a refused replacement. Never refresh its age.
                val prior = open { read(it, slot(account, login, null)) }?.inbox
                return@access prior != null && prior.items.all { old ->
                    val row = inbox.items.firstOrNull { it.id == old.id }
                    row != null && row.participant == old.participant &&
                        row.lastMessage == old.lastMessage && row.canSend == old.canSend
                }
            }
            if (stale && history?.conversation?.previewable() == false) return@access false
            if (stale && history?.items?.any { it.removed } != true) return@access true
            if (!admitted) return@access history?.items?.any { it.removed } != true &&
                history?.conversation?.previewable() != false
            if (invalidMarker.exists() && !deletePages()) return@access false
            val list = slot(account, login, null)
            if (database.length() > MAX_DATABASE || home.usableSpace < MAX_DATABASE * 2) return@access false
            // Only a current head page or list can repeat. Older pages and late withdrawals always reconcile.
            val memo = when {
                stale -> null
                inbox != null -> list to key("saved-v1", "list", Json.encodeToString(DirectConversationPage.serializer(), inbox))
                history != null && before == null -> slot(account, login, history.conversation.id) to
                    key("saved-v1", "history", Json.encodeToString(DirectMessagePage.serializer(), history))
                else -> null
            }
            val generation = changes.value
            if (memo != null && saved[memo.first]?.unchanged(memo.second, generation, now) == true) {
                if (inbox != null) activeList = memo.first else activeChat = memo.first
                if (current() && !suspended) acceptedOrder = maxOf(started, acceptedOrder)
                return@access true
            }
            var committed = false
            var wrote = false // An unchanged page or list is not growth: no pressure signal.
            var deleted = false
            var listChanged = false
            var kept: Snapshot? = null
            open { db ->
                db.beginTransaction()
                try {
                    if (inbox != null) {
                        activeList = list
                        val rows = inbox.items.filter { it.previewable() }
                        val priorList = read(db, list)
                        val old = priorList?.inbox
                        old?.items?.forEach { prior ->
                            val row = rows.find { it.id == prior.id }
                            if (row == null || row.participant.id != prior.participant.id ||
                                row.lastMessage != prior.lastMessage || row.canSend != prior.canSend) {
                                db.execSQL("DELETE FROM pages WHERE slot=?", arrayOf(slot(account, login, prior.id)))
                                deleted = true
                            }
                        }
                        kept = priorList
                        if (priorList == null || old?.items != rows || priorList.stamp.remaining(now) <= ReadingStamp.DAY - 300_000 ||
                            priorList.accountCheck.remaining(now) <= 300_000) {
                            val replaced = Snapshot(stamp, checked, inbox = DirectConversationPage(rows, null))
                            write(db, list, replaced)
                            wrote = true
                            kept = replaced
                        }
                    } else if (history != null) {
                        val row = history.conversation
                        val target = slot(account, login, row.id)
                        activeChat = target
                        val last = read(db, target)
                        val next = if (stale) {
                            val removed = history.items.filter { it.removed }.associateBy { it.id }
                            last?.copy(
                                history = last.history?.let { page ->
                                    page.copy(items = page.items.map { removed[it.id] ?: it })
                                },
                                older = last.older.map { saved ->
                                    removed[saved.item.id]?.let { saved.copy(item = it) } ?: saved
                                },
                            )?.takeIf { it.history?.matchesSummary() == true }
                        } else window(last, history, before, stamp, checked)
                        val savedList = read(db, list)
                        val old = savedList?.inbox?.items?.find { it.id == row.id }
                        val verified = if (before == null) next?.history?.conversation else row.takeIf { next != null }
                        if (savedList?.inbox != null && old != null && old != verified &&
                            (!stale || history.items.any { it.removed && it.sequence == old.lastMessage?.sequence })) {
                            val rows = savedList.inbox.items.mapNotNull {
                                if (it.id != row.id) it else verified?.takeIf {
                                    !stale && old.participant.id == row.participant.id
                                }
                            }
                            write(db, list, Snapshot(savedList.stamp, savedList.accountCheck, inbox = DirectConversationPage(rows, null)))
                            wrote = true
                            listChanged = true // Its budget may have moved this page out.
                        }
                        kept = last
                        if (next == null) {
                            db.execSQL("DELETE FROM pages WHERE slot=?", arrayOf(target))
                            deleted = true
                            kept = null
                        } else if (last == null || last.history != next.history || last.older != next.older ||
                            last.stamp.remaining(now) <= ReadingStamp.DAY - 300_000 || last.accountCheck.remaining(now) <= 300_000) {
                            write(db, target, next)
                            wrote = true
                            kept = next
                        }
                    }
                    if (current() && !suspended) {
                        db.setTransactionSuccessful()
                        acceptedOrder = maxOf(started, acceptedOrder)
                        committed = true
                    }
                } finally {
                    db.endTransaction()
                }
            }
            if (committed) {
                if (wrote || deleted) saved.clear()
                val held = kept
                if (memo != null && held != null && !listChanged) {
                    saved[memo.first] = Saved(memo.second, generation, held.stamp, held.accountCheck)
                    saved.keys.retainAll(setOf(activeList, activeChat))
                }
            }
            if (committed && wrote) onCacheWrite()
            true
        }
        // A failed replacement must not leave a known withdrawal readable on restart.
        // Revoke only the disposable database, using the existing durable failure path.
        if (!safe && current() && !suspended) clear()
    }

    private val invalidMarker get() = File(home, "local-inbox/revoked")

    private fun deletePages(): Boolean {
        saved.clear()
        val file = database
        if (file.exists()) SQLiteDatabase.deleteDatabase(file)
        if (file.exists()) return false
        return !invalidMarker.exists() || invalidMarker.delete()
    }

    fun invalidate(): Long = synchronized(this) {
        front = null
        suspended = true
        (revision.value + 1).also { revision.value = it }
    }

    suspend fun clear(generation: Long = invalidate()): Boolean = access(false) {
        if (generation != changes.value) return@access false
        val marked = !database.exists() || runCatching {
            invalidMarker.outputStream().use { it.fd.sync() }
        }.isSuccess
        val removed = runCatching { deletePages() }.getOrDefault(false)
        // A full filesystem may refuse both a marker and a deletion. Revoke the disposable
        // key in that case. Drafts and login use different keys and remain recoverable.
        if (!removed && !marked) destroyReadKey()
        synchronized(this) {
            if (generation == changes.value && removed) suspended = false
        }
        removed
    }

    private fun draftDirectory(account: String) = File(draftRoot, key("draft-v1", environment, account))

    private fun draftPath(account: String, peer: String) = File(draftDirectory(account), key(environment, account, peer))

    private fun decodeDraft(file: File): UnsentText? {
        val atomic = AtomicFile(file)
        if (!file.exists() && !File(file.path + ".bak").exists()) return null
        val bytes = atomic.openRead().use { stream ->
            check(stream.channel.size() in 1..MAX_PAGE)
            drafts.decrypt(stream.readBytes(), file.name.encodeToByteArray())
        }
        return Json.decodeFromString(UnsentText.serializer(), bytes.decodeToString())
    }

    suspend fun readDraft(account: String, peer: String): DraftRead? = access(null) {
        val login = session(account) ?: return@access null
        if (!unlocked()) return@access null
        val value = decodeDraft(draftPath(account, peer))
        if (session(account) == login && unlocked()) DraftRead(value) else null
    }

    /** [replaces] sees the stored copy in the same locked step, so a check and its write cannot interleave. */
    suspend fun writeDraft(
        account: String,
        peer: String,
        value: UnsentText,
        replaces: (UnsentText?) -> Boolean = { true },
        current: () -> Boolean,
    ): DraftWrite =
        access(DraftWrite.Failed) {
            val login = session(account) ?: return@access DraftWrite.Failed
            if (!current() || !unlocked()) return@access DraftWrite.Failed
            val path = draftPath(account, peer)
            // Never replace a corrupt or unreadable unique copy (decoding throws: Failed).
            if (!replaces(decodeDraft(path))) return@access DraftWrite.Conflict
            val file = AtomicFile(path)
            val blob = if (value.text.isEmpty() && value.command == null) null else {
                val bytes = Json.encodeToString(UnsentText.serializer(), value).encodeToByteArray()
                drafts.encrypt(bytes, path.name.encodeToByteArray()).also { check(it.size <= MAX_PAGE) }
            }
            if (!current() || session(account) != login || !unlocked()) return@access DraftWrite.Failed
            DraftBudget.write(home, path, blob?.size ?: 0, value.command != null) {
                check(current())
                if (blob == null) {
                    file.delete()
                    !path.exists() && !File(path.path + ".bak").exists()
                } else {
                    val stream = file.startWrite()
                    try {
                        stream.write(blob)
                        check(current())
                        file.finishWrite(stream)
                    } catch (failure: Exception) {
                        file.failWrite(stream)
                        throw failure
                    }
                    file.readFully().contentEquals(blob)
                }
            }
        }

    /**
     * Under [lock]: the stored copy itself cannot be decrypted or decoded, or its decoded content is
     * [invalid] for its owner (not a locked device or a missing session).
     */
    private suspend fun unreadable(account: String, path: File, invalid: (UnsentText) -> Boolean = { false }): Boolean {
        val login = session(account) ?: return false
        if (!unlocked()) return false
        val read = runCatching { decodeDraft(path) }
        if (read.isSuccess && read.getOrNull()?.let(invalid) != true) return false
        return session(account) == login && unlocked()
    }

    /** Whether [peer]'s stored draft is what made [readDraft] fail, so only then is discarding it offered. */
    suspend fun draftUnreadable(account: String, peer: String): Boolean =
        access(false) { unreadable(account, draftPath(account, peer)) }

    /**
     * Deletes [peer]'s stored draft only while it cannot be decrypted or decoded, or its owner finds
     * the decoded content [invalid], after the reader confirmed. [invalid] must never accept a
     * pending send's command: a readable command is never discarded this way.
     */
    suspend fun discardUnreadableDraft(
        account: String, peer: String, invalid: (UnsentText) -> Boolean = { false },
    ): Boolean = access(false) {
        val path = draftPath(account, peer)
        if (!unreadable(account, path, invalid)) return@access false
        DraftBudget.write(home, path, 0, false) {
            AtomicFile(path).delete()
            !path.exists() && !File(path.path + ".bak").exists()
        }.saved
    }

    suspend fun eraseDeleted(account: String): Boolean {
        val cleared = clear()
        return access(false) { draftDirectory(account).deleteRecursively() && cleared }
    }

    companion object {
        private const val MAX_DATABASE = 14L * 1024 * 1024
        private const val MAX_PAYLOAD = 11L * 1024 * 1024
        private const val MAX_PAGE = 768L * 1024
        private const val MAX_PAGES = 256
        private const val PAGE_SIZE = 30
        private const val MAX_OLDER = 3 * PAGE_SIZE

        fun time(context: Context) = ReadingStamp(
            SystemClock.elapsedRealtime(), System.currentTimeMillis(),
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1),
        )

        fun create(context: Context, origin: String, session: suspend (String) -> String?): LocalInbox {
            val app = context.applicationContext
            val pages by lazy { secret("artvenn.local-pages.v1") }
            val input by lazy { secret("artvenn.unsent.v1") }
            return LocalInbox(
                app.noBackupFilesDir, origin, session,
                { app.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false },
                { time(app) }, KeystoreCredentialCipher { pages }, KeystoreCredentialCipher { input },
                destroyReadKey = {
                    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("artvenn.local-pages.v1")
                },
            )
        }

        // Article and inbox drafts share a key. Serialize the first lookup and creation.
        @Synchronized
        internal fun secret(alias: String): SecretKey {
            val provider = "AndroidKeyStore"
            val existing = KeyStore.getInstance(provider).apply { load(null) }.getKey(alias, null)
            if (existing is SecretKey) return existing
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, provider)
            generator.init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            return generator.generateKey()
        }
    }
}
