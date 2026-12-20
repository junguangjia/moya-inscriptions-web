package com.artvenn.app.article

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.app.messages.DraftBudget
import com.artvenn.app.messages.DraftWrite
import com.artvenn.reading.account.CredentialCipher
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext


/** The account-specific local-drafts/articles-v1 format. Only this subdirectory is
 * enumerated or erased. The budget includes other drafts without reading their content. */
internal class ArticleDraftFiles(
    private val home: File,
    private val environment: String,
    private val session: suspend (String) -> String?,
    private val unlocked: () -> Boolean,
    private val drafts: CredentialCipher,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Mutex()
    private val draftRoot get() = File(home, "local-drafts")

    private fun key(vararg values: String): String =
        MessageDigest.getInstance("SHA-256").digest(values.joinToString("\u0000").encodeToByteArray())
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    private suspend fun <T> access(default: T, block: suspend () -> T): T = try {
        withContext(io) { lock.withLock { block() } }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        default // No private values, I/O or decoder messages in diagnostics.
    }

    private fun draftDirectory(account: String) = File(draftRoot, key("draft-v1", environment, account))

    private fun readDraftBytes(file: File, limit: Long): ByteArray? {
        val atomic = AtomicFile(file)
        if (!file.exists() && !File(file.path + ".bak").exists()) return null
        return atomic.openRead().use { stream ->
            check(stream.channel.size() in 1..limit)
            drafts.decrypt(stream.readBytes(), file.name.encodeToByteArray())
        }
    }

    private fun articleDirectory(account: String) = File(draftDirectory(account), "articles-v1")
    private fun articleName(account: String, id: String) = key("article-v1", environment, account, id)

    suspend fun <T> readArticleDrafts(
        account: String, idOf: (T) -> String, decode: (ByteArray) -> T,
    ): List<T>? = access(null) {
        val login = session(account) ?: return@access null
        if (!unlocked()) return@access null
        val directory = articleDirectory(account)
        val names = if (directory.exists()) checkNotNull(directory.list()).toList() else emptyList()
        // An interrupted AtomicFile write can leave a backup without its base file.
        val result = names.asSequence().filterNot { it.endsWith(".new") }.map { it.removeSuffix(".bak") }
            .distinct().map { name ->
                val value = decode(checkNotNull(readDraftBytes(File(directory, name), MAX_ARTICLE_FILE)))
                check(name == articleName(account, idOf(value)))
                value
            }.toList()
        if (session(account) == login && unlocked()) result else null
    }

    suspend fun writeArticleDraft(
        account: String, id: String, replaces: (ByteArray?) -> Boolean, encode: () -> ByteArray?, current: () -> Boolean,
    ): DraftWrite = writeDraftFile(
        account, { File(articleDirectory(account), articleName(account, id)) }, MAX_ARTICLE_FILE,
        pending = false, replaces = replaces, encode = encode, current = current,
    )

    /** [replaces] sees the stored copy in the same locked step, so a check and its write cannot interleave. */
    private suspend fun writeDraftFile(
        account: String, location: () -> File, limit: Long, pending: Boolean,
        replaces: (ByteArray?) -> Boolean, encode: () -> ByteArray?, current: () -> Boolean,
    ): DraftWrite =
        access(DraftWrite.Failed) {
            val login = session(account) ?: return@access DraftWrite.Failed
            if (!current() || !unlocked()) return@access DraftWrite.Failed
            val path = location()
            // Never replace a corrupt or unreadable unique copy (decoding throws: Failed).
            if (!replaces(readDraftBytes(path, limit))) return@access DraftWrite.Conflict
            val file = AtomicFile(path)
            val blob = encode()?.let { bytes ->
                drafts.encrypt(bytes, path.name.encodeToByteArray()).also { check(it.size <= limit) }
            }
            if (!current() || session(account) != login || !unlocked()) return@access DraftWrite.Failed
            DraftBudget.write(home, path, blob?.size ?: 0, pending) {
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

    suspend fun eraseDeleted(account: String): Boolean = access(false) {
        articleDirectory(account).deleteRecursively()
    }

    companion object {
        private const val MAX_ARTICLE_FILE = 4L * 1024 * 1024 + 33 * 1024

        fun create(context: Context, origin: String, session: suspend (String) -> String?): ArticleDraftFiles {
            val app = context.applicationContext
            val input by lazy { secret("artvenn.unsent.v1") }
            return ArticleDraftFiles(
                app.noBackupFilesDir, origin, session,
                { app.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false },
                KeystoreCredentialCipher { input },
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
