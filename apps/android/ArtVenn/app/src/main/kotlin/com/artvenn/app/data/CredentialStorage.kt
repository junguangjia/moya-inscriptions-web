package com.artvenn.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.artvenn.reading.account.CredentialCipher
import com.artvenn.reading.account.CredentialPersistence
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

// The platform half of the credential store (A2b r7 ruling 1, B09, criteria 4 and 5). The store
// logic, its serialized writer and the wire form live in core-reading
// (com.artvenn.reading.account.CredentialStore); this file gives it an Android Keystore AES-GCM
// cipher and an app-private file that backup and device transfer never see.

/**
 * Seals credential payloads with AES-256-GCM under a key from [aes]. In the app the key is a
 * non-exportable Android Keystore key ([AndroidKeystoreKey]); a JVM test passes a software key
 * through the same seam, since Robolectric has no AndroidKeyStore provider.
 *
 * Sealed form: one version byte, the 12-byte IV the provider chose for this encryption (a fresh
 * one each time: the Keystore key requires randomized encryption), then the ciphertext with its
 * 128-bit tag. Failures throw without a message or cause that could quote a payload; the store
 * reports them as `CredentialStoreException`.
 */
class KeystoreCredentialCipher(private val aes: () -> SecretKey) : CredentialCipher {
    constructor() : this(AndroidKeystoreKey::getOrCreate)

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, aes())
        val iv = cipher.iv
        if (iv == null || iv.size != IV_BYTES) throw SealFailure()
        val sealed = cipher.doFinal(plain)
        return byteArrayOf(VERSION) + iv + sealed
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        if (sealed.size <= 1 + IV_BYTES || sealed[0] != VERSION) throw SealFailure()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, aes(), GCMParameterSpec(TAG_BITS, sealed, 1, IV_BYTES))
        return cipher.doFinal(sealed, 1 + IV_BYTES, sealed.size - 1 - IV_BYTES)
    }

    /** A sealed payload that cannot be opened, or a provider that chose no usable IV. No message. */
    class SealFailure : Exception()

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val VERSION: Byte = 1
        const val IV_BYTES: Int = 12
        private const val TAG_BITS = 128
    }
}

/**
 * The credential key in the Android Keystore: AES-256, GCM only, randomized encryption required,
 * never exportable (Keystore keys have no extractable material). Created on first use, which is
 * never before the first frame (criterion 5): only opening or sealing a credential asks for it.
 */
object AndroidKeystoreKey {
    private const val PROVIDER = "AndroidKeyStore"
    const val ALIAS: String = "artvenn.credentials.v1"

    @Volatile
    private var cached: SecretKey? = null

    /** The key handle (not its material, which never leaves the Keystore), loaded once per process. */
    @Synchronized
    fun getOrCreate(): SecretKey {
        cached?.let { return it }
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { key ->
            cached = key
            return key
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey().also { cached = it }
    }
}

/**
 * The store's bytes in one app-private file, read and replaced on [io] (never the main thread).
 * A write goes to a temporary file in the same directory, is synced, then renamed over the old
 * file, so a reader sees the old bytes or the new ones, never a part.
 */
class FileCredentialPersistence(
    private val file: () -> File,
    private val io: CoroutineDispatcher,
) : CredentialPersistence {
    override suspend fun read(): ByteArray? = withContext(io) {
        val target = file()
        if (target.isFile) target.readBytes() else null
    }

    override suspend fun write(bytes: ByteArray) {
        withContext(io) {
            val target = file()
            val directory = target.parentFile ?: throw java.io.IOException()
            if (!directory.isDirectory && !directory.mkdirs()) throw java.io.IOException()
            val temporary = File(directory, "${target.name}.tmp")
            FileOutputStream(temporary).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            if (!temporary.renameTo(target)) {
                temporary.delete()
                throw java.io.IOException()
            }
        }
    }
}

/** Where the credential store lives. */
object CredentialFiles {
    private const val DIRECTORY = "credentials"
    private const val NAME = "accounts.json"

    /**
     * `noBackupFilesDir/credentials/accounts.json`: app-private, and outside every backup and
     * device transfer (the platform never backs up `no_backup`; the manifest also disables backup
     * and its rules exclude every domain).
     */
    fun store(context: Context): File = File(File(context.noBackupFilesDir, DIRECTORY), NAME)
}
