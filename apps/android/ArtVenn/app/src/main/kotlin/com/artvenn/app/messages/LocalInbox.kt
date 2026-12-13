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

internal class LocalRead<T>(val value: T, val until: Long, val generation: Long)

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
    @Serializable
    private class Snapshot(
        val stamp: ReadingStamp,
        val accountCheck: ReadingStamp,
        val inbox: DirectConversationPage? = null,
        val history: DirectMessagePage? = null,
    )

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
        return SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.disableWriteAheadLogging()
            check(db.setMaximumSize(MAX_DATABASE) <= MAX_DATABASE)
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
        val blob = cipher.encrypt(Json.encodeToString(Snapshot.serializer(), data).encodeToByteArray(), slot.encodeToByteArray())
        check(blob.size <= MAX_PAGE)
        // A bounded page count and a payload budget leave space for the b-tree, rollback journal
        // and atomic replacement. Only slot hashes and insertion order are visible to SQLite.
        db.execSQL("DELETE FROM pages WHERE slot=?", arrayOf(slot))
        var used = db.rawQuery("SELECT coalesce(sum(length(payload)),0), count(*) FROM pages", null).use {
            it.moveToFirst()
            it.getLong(0) to it.getInt(1)
        }
        while (used.first + blob.size > MAX_PAYLOAD || used.second >= MAX_PAGES) {
            val oldest = db.rawQuery("SELECT rowid,length(payload) FROM pages ORDER BY rowid LIMIT 1", null).use {
                check(it.moveToFirst())
                it.getLong(0) to it.getLong(1)
            }
            db.execSQL("DELETE FROM pages WHERE rowid=?", arrayOf(oldest.first))
            used = used.first - oldest.second to used.second - 1
        }
        db.execSQL("INSERT INTO pages(slot,payload) VALUES(?,?)", arrayOf(slot, blob))
    }

    suspend fun restore(account: String, conversation: String?): LocalRead<*>? = access(null) {
        val login = session(account) ?: return@access null
        if (suspended || !unlocked() || !database.isFile || invalidMarker.exists()) return@access null
        val snapshot = open { read(it, slot(account, login, conversation)) } ?: return@access null
        val now = clock()
        val remaining = minOf(snapshot.stamp.remaining(now), snapshot.accountCheck.remaining(now))
        if (remaining <= 0 || suspended || session(account) != login || !unlocked()) return@access null
        val value = if (conversation == null) snapshot.inbox else snapshot.history?.takeIf {
            it.conversation.id == conversation && it.conversation.previewable() && it.matchesSummary()
        }
        value?.let { LocalRead(it, now.elapsed + remaining, changes.value) }
    }

    /** Never give an old page a new lifetime just because the list was opened again. */
    suspend fun save(
        account: String,
        checked: ReadingStamp,
        inbox: DirectConversationPage? = null,
        history: DirectMessagePage? = null,
        started: Long = startRead(),
        current: () -> Boolean,
    ) = access(Unit) {
        val login = session(account) ?: return@access
        val now = clock()
        if (started < acceptedOrder || suspended || !unlocked() || checked.remaining(now) <= 0 || !current()) return@access
        if (invalidMarker.exists() && !deletePages()) return@access
        val list = slot(account, login, null)
        open { db ->
            db.beginTransaction()
            try {
                if (inbox != null) {
                    val rows = inbox.items.filter { it.previewable() }
                    val priorList = read(db, list)
                    val old = priorList?.inbox
                    old?.items?.forEach { prior ->
                        val row = rows.find { it.id == prior.id }
                        if (row == null || row.participant.id != prior.participant.id ||
                            row.lastMessage != prior.lastMessage || row.canSend != prior.canSend) {
                            db.execSQL("DELETE FROM pages WHERE slot=?", arrayOf(slot(account, login, prior.id)))
                        }
                    }
                    if (priorList == null || old?.items != rows || priorList.stamp.remaining(now) <= ReadingStamp.DAY - 300_000 ||
                        priorList.accountCheck.remaining(now) <= 300_000) {
                        write(db, list, Snapshot(now, checked, inbox = DirectConversationPage(rows, null)))
                    }
                } else if (history != null) {
                    val row = history.conversation
                    val target = slot(account, login, row.id)
                    val savedList = read(db, list)
                    val old = savedList?.inbox?.items?.find { it.id == row.id }
                    val eligible = row.previewable() && history.matchesSummary()
                    if (savedList?.inbox != null && old != null && (old != row || !eligible)) {
                        // Update only this summary. Other rows keep their original verification time.
                        val rows = savedList.inbox.items.mapNotNull {
                            if (it.id != row.id) it else row.takeIf { eligible && old.participant.id == row.participant.id }
                        }
                        write(db, list, Snapshot(savedList.stamp, savedList.accountCheck, inbox = DirectConversationPage(rows, null)))
                    }
                    if (eligible) {
                        val last = read(db, target)
                        val page = history.copy(nextBefore = null)
                        if (last == null || last.history != page || last.stamp.remaining(now) <= ReadingStamp.DAY - 300_000 ||
                            last.accountCheck.remaining(now) <= 300_000) {
                            write(db, target, Snapshot(now, checked, history = page))
                        }
                    } else {
                        db.execSQL("DELETE FROM pages WHERE slot=?", arrayOf(target))
                    }
                }
                if (current() && !suspended) {
                    db.setTransactionSuccessful()
                    acceptedOrder = started
                }
            } finally {
                db.endTransaction()
            }
        }
    }

    private val invalidMarker get() = File(home, "local-inbox/revoked")

    private fun deletePages(): Boolean {
        val file = database
        if (file.exists()) SQLiteDatabase.deleteDatabase(file)
        if (file.exists()) return false
        return !invalidMarker.exists() || invalidMarker.delete()
    }

    fun invalidate(): Long = synchronized(this) {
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

    suspend fun readDraft(account: String, peer: String): DraftRead? = access(null) {
        if (session(account) == null || !unlocked()) return@access null
        val file = draftPath(account, peer)
        if (!file.exists()) return@access DraftRead(null)
        if (file.length() !in 1..MAX_PAGE) return@access null
        val bytes = drafts.decrypt(AtomicFile(file).readFully(), file.name.encodeToByteArray())
        DraftRead(Json.decodeFromString(UnsentText.serializer(), bytes.decodeToString()))
    }

    suspend fun putDraft(account: String, peer: String, value: UnsentText, current: () -> Boolean): Boolean = access(false) {
        if (!current() || session(account) == null || !current()) return@access false
        val path = draftPath(account, peer)
        val file = AtomicFile(path)
        if (value.text.isEmpty() && value.command == null) {
            file.delete()
            return@access !path.exists()
        }
        val blob = drafts.encrypt(Json.encodeToString(UnsentText.serializer(), value).encodeToByteArray(), path.name.encodeToByteArray())
        check(blob.size <= MAX_PAGE)
        if (!path.exists() && draftRoot.walkTopDown().filter(File::isFile).sumOf(File::length) + blob.size > MAX_DRAFTS) {
            return@access false
        }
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

    suspend fun eraseDeleted(account: String): Boolean {
        val cleared = clear()
        return access(false) { draftDirectory(account).deleteRecursively() && cleared }
    }

    companion object {
        private const val MAX_DATABASE = 28L * 1024 * 1024
        private const val MAX_PAYLOAD = 23L * 1024 * 1024
        private const val MAX_PAGE = 768L * 1024
        private const val MAX_PAGES = 256
        private const val MAX_DRAFTS = 16L * 1024 * 1024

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

        private fun secret(alias: String): SecretKey {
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
