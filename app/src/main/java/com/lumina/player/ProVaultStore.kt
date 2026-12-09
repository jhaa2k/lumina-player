package com.lumina.player

import android.app.KeyguardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val CHUNK = 256 * 1024
private const val TAG = 16
private const val META_BYTES = 4096
private const val MAX_ENTRIES = 200
private const val MAX_BYTES = 32L * 1024 * 1024 * 1024
private const val KEY_ALIAS = "lumina.pro.vault.master.aes.v1"
private val MAGIC = "LUMVAULT".toByteArray(Charsets.US_ASCII)
private const val WRAPPED_BYTES = 32 + TAG
private const val VERSION: Byte = 1
private const val META_OFFSET = 8L + 1 + 16 + 12 + WRAPPED_BYTES
private const val BODY_OFFSET = META_OFFSET + META_BYTES + TAG
private const val TRANSFORMATION = "AES/GCM/NoPadding"

internal class ProVaultFailure(message: String, cause: Throwable? = null) : IOException(message, cause)

internal class ProVaultEntry(
    val id: UUID,
    val label: String,
    val size: Long,
    private val key: ByteArray,
    private val file: File,
) {
    fun dataSourceFactory(lease: ProVaultSession): DataSource.Factory = DataSource.Factory {
        val activeKey = synchronized(key) {
            if (lease.active.get()) SecretKeySpec(key, "AES") else null
        }
        ProVaultSource(id, file, size, activeKey, lease)
    }

    fun clear() = synchronized(key) { key.fill(0) }
}

internal class ProVaultSession internal constructor(
    entries: List<ProVaultEntry>,
    val unreadable: Int,
) {
    internal val active = AtomicBoolean(true)
    private val entries = entries.toMutableList()
    val items: List<ProVaultEntry> get() = synchronized(this) { entries.toList() }

    fun requireUnlocked() {
        if (!active.get()) throw ProVaultFailure("Vault is locked. Unlock and try again.")
    }

    @Synchronized
    fun commitImported(staging: File, destination: File, entry: ProVaultEntry) {
        requireUnlocked()
        if (!staging.renameTo(destination)) throw ProVaultFailure("The encrypted copy could not be saved.")
        entries.add(0, entry)
    }

    @Synchronized
    fun removeCopy(entry: ProVaultEntry, file: File) {
        requireUnlocked()
        if (!file.delete()) throw ProVaultFailure("Could not remove this encrypted copy.")
        entries.remove(entry)
        entry.clear()
    }

    @Synchronized
    fun lock() {
        if (active.getAndSet(false)) {
            entries.forEach(ProVaultEntry::clear)
            entries.clear()
        }
    }
}

/**
 * App-private/no-backup storage only. Metadata and every fixed-size chunk are
 * authenticated independently for random access without a plaintext file.
 */
internal class ProVaultStore(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.noBackupFilesDir, "lumina-vault-v1")
    private val lock = app.getSystemService(KeyguardManager::class.java)

    fun isDeviceSecure(): Boolean = lock?.isDeviceSecure == true

    fun credentialIntent(): android.content.Intent? {
        @Suppress("DEPRECATION")
        return lock?.createConfirmDeviceCredentialIntent("Unlock Lumina Vault", "Confirm your device screen lock.")
    }

    suspend fun unlock(): ProVaultSession = withContext(Dispatchers.IO) {
        requireDirectory()
        val files = dir.listFiles { f -> f.isFile && f.extension == "lv1" }.orEmpty()
            .sortedByDescending(File::lastModified).take(MAX_ENTRIES)
        val key = masterKey(mayCreate = files.isEmpty())
        try {
            // Validate auth even for an empty vault.
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
        } catch (e: UserNotAuthenticatedException) {
            throw ProVaultFailure("Device verification expired. Unlock again.", e)
        }
        val items = mutableListOf<ProVaultEntry>()
        try {
            var unreadable = 0
            for (file in files) {
                ensureActive()
                try {
                    items += readEntry(file, key)
                } catch (e: UserNotAuthenticatedException) {
                    throw ProVaultFailure("Device verification expired. Unlock again.", e)
                } catch (_: IOException) {
                    unreadable++
                } catch (_: java.security.GeneralSecurityException) {
                    unreadable++
                }
            }
            ProVaultSession(items.toList(), unreadable)
        } catch (e: Throwable) {
            items.forEach(ProVaultEntry::clear)
            throw e
        }
    }

    fun label(uri: Uri): String {
        val name = runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return (name ?: "Imported video").filter { !Character.isISOControl(it) }
            .take(200).trim().ifEmpty { "Imported video" }
    }

    suspend fun importVideo(uri: Uri, name: String, session: ProVaultSession): Unit = withContext(Dispatchers.IO) {
        requireDirectory()
        session.requireUnlocked()
        if (uri.scheme != "content") throw ProVaultFailure("Choose a video using the Android file picker.")
        if (dir.listFiles { f -> f.isFile && f.extension == "lv1" }.orEmpty().size >= MAX_ENTRIES) {
            throw ProVaultFailure("Vault has reached its 200-video limit.")
        }
        if (dir.usableSpace < CHUNK * 2L) throw ProVaultFailure("Not enough private storage.")
        val id = UUID.randomUUID()
        val staging = File(dir, "${id}.part")
        val destination = File(dir, "${id}.lv1")
        val dataKey = ByteArray(32).also(SecureRandom()::nextBytes)
        val plain = ByteArray(CHUNK)
        try {
            val wrap = try {
                Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.ENCRYPT_MODE, masterKey(mayCreate = false))
                    updateAAD(vaultAad(id, Long.MIN_VALUE))
                }
            } catch (e: UserNotAuthenticatedException) {
                throw ProVaultFailure("Device verification expired. Lock Vault and unlock it again.", e)
            }
            if (wrap.iv.size != 12) throw ProVaultFailure("Unexpected device encryption format.")
            val encryptedKey = wrap.doFinal(dataKey)
            if (encryptedKey.size != WRAPPED_BYTES) throw ProVaultFailure("Unexpected device encryption format.")
            val length = RandomAccessFile(staging, "rw").use { out ->
                out.write(MAGIC)
                out.writeByte(VERSION.toInt())
                out.writeLong(id.mostSignificantBits)
                out.writeLong(id.leastSignificantBits)
                out.write(wrap.iv)
                out.write(encryptedKey)
                out.write(ByteArray(META_BYTES + TAG))
                val input = app.contentResolver.openInputStream(uri)
                    ?: throw ProVaultFailure("Android could not open the selected video.")
                var total = 0L
                var index = 0L
                val secret = SecretKeySpec(dataKey, "AES")
                input.use {
                    while (true) {
                        ensureActive()
                        session.requireUnlocked()
                        var n = 0
                        while (n < plain.size) {
                            ensureActive()
                            val read = it.read(plain, n, plain.size - n)
                            if (read < 0) break
                            if (read == 0) throw ProVaultFailure("File provider returned an empty read.")
                            n += read
                        }
                        if (n == 0) break
                        if (total + n > MAX_BYTES) throw ProVaultFailure("This video exceeds the 32 GiB Vault limit.")
                        out.write(vaultCipher(Cipher.ENCRYPT_MODE, secret, id, index).doFinal(plain, 0, n))
                        plain.fill(0, 0, n)
                        total += n
                        index++
                        if (n < plain.size) break
                    }
                }
                if (total == 0L) throw ProVaultFailure("The selected video is empty.")
                val chars = name.take(200).toByteArray(Charsets.UTF_8)
                val meta = ByteBuffer.allocate(META_BYTES).putLong(total).putInt(chars.size).put(chars).array()
                try {
                    out.seek(META_OFFSET)
                    out.write(vaultCipher(Cipher.ENCRYPT_MODE, secret, id, -1).doFinal(meta))
                } finally {
                    meta.fill(0)
                }
                out.fd.sync()
                total
            }
            ensureActive()
            val imported = ProVaultEntry(id, name, length, dataKey.copyOf(), destination)
            try { session.commitImported(staging, destination, imported) }
            catch (e: Throwable) { imported.clear(); throw e }
        } finally {
            dataKey.fill(0)
            plain.fill(0)
            staging.delete()
        }
    }

    suspend fun remove(entry: ProVaultEntry, session: ProVaultSession) = withContext(Dispatchers.IO) {
        session.removeCopy(entry, File(dir, "${entry.id}.lv1"))
    }

    private fun requireDirectory() {
        if (!dir.isDirectory && !dir.mkdirs()) throw ProVaultFailure("Private storage is unavailable.")
    }

    @Synchronized
    private fun masterKey(mayCreate: Boolean): SecretKey {
        if (!isDeviceSecure()) throw ProVaultFailure("Set a device PIN, pattern, or password before using Vault.")
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        if (!mayCreate) throw ProVaultFailure("The Vault encryption key is unavailable. Existing files were kept.")
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val builder = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(true)
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setUserAuthenticationParameters(45, KeyProperties.AUTH_DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(45)
        }
        generator.init(builder.build())
        return generator.generateKey()
    }

    private fun readEntry(file: File, master: SecretKey): ProVaultEntry = RandomAccessFile(file, "r").use { input ->
        val magic = ByteArray(MAGIC.size).also(input::readFully)
        if (!magic.contentEquals(MAGIC) || input.readByte() != VERSION) throw ProVaultFailure("Unknown Vault format.")
        val id = UUID(input.readLong(), input.readLong())
        if (file.nameWithoutExtension != id.toString()) throw ProVaultFailure("Vault ID does not match its encrypted file.")
        val iv = ByteArray(12).also(input::readFully)
        val encryptedKey = ByteArray(WRAPPED_BYTES).also(input::readFully)
        val key = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, iv))
            updateAAD(vaultAad(id, Long.MIN_VALUE))
        }.doFinal(encryptedKey)
        try {
            if (key.size != 32) throw ProVaultFailure("Invalid Vault key.")
            val meta = vaultCipher(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), id, -1)
                .doFinal(ByteArray(META_BYTES + TAG).also(input::readFully))
            try {
                val buffer = ByteBuffer.wrap(meta)
                val length = buffer.long
                val nameBytes = buffer.int
                if (length <= 0 || length > MAX_BYTES || nameBytes !in 1..800 ||
                    input.length() != BODY_OFFSET + length + ((length + CHUNK - 1) / CHUNK) * TAG) {
                    throw ProVaultFailure("Invalid or incomplete Vault entry.")
                }
                val name = ByteArray(nameBytes).also { buffer.get(it) }.toString(Charsets.UTF_8)
                ProVaultEntry(id, name, length, key.copyOf(), file)
            } finally { meta.fill(0) }
        } finally { key.fill(0) }
    }
}

private fun vaultAad(id: UUID, index: Long): ByteArray = ByteBuffer.allocate(8 + 1 + 16 + 8)
    .put(MAGIC).put(VERSION).putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).putLong(index).array()

internal fun vaultCipher(mode: Int, key: SecretKey, id: UUID, index: Long): Cipher {
    // Every file has its own random key; negative indexes are reserved for metadata.
    val nonce = ByteBuffer.allocate(12).putInt(0).putLong(index).array()
    return Cipher.getInstance(TRANSFORMATION).apply {
        init(mode, key, GCMParameterSpec(128, nonce))
        updateAAD(vaultAad(id, index))
    }
}

private class ProVaultSource(
    val id: UUID, val file: File, val size: Long,
    val key: SecretKey?, val session: ProVaultSession,
) : BaseDataSource(false) {
    private var input: RandomAccessFile? = null
    private var activeUri: Uri? = null
    private var position = 0L
    private var end = 0L
    private var bufferedIndex = -1L
    private var buffered: ByteArray? = null

    override fun open(dataSpec: DataSpec): Long {
        session.requireUnlocked()
        if (key == null || dataSpec.uri.scheme != "lumina-vault" || dataSpec.uri.lastPathSegment != id.toString())
            throw ProVaultFailure("Vault stream is unavailable.")
        transferInitializing(dataSpec)
        if (dataSpec.position !in 0..size) throw ProVaultFailure("Seek outside this Vault video.")
        position = dataSpec.position
        end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size else position + minOf(size - position, dataSpec.length)
        input = RandomAccessFile(file, "r")
        activeUri = dataSpec.uri
        transferStarted(dataSpec)
        return end - position
    }

    override fun getUri(): Uri? = activeUri

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        session.requireUnlocked()
        if (position >= end) return C.RESULT_END_OF_INPUT
        val index = position / CHUNK
        val within = (position % CHUNK).toInt()
        if (index != bufferedIndex) {
            buffered?.fill(0)
            val payload = minOf(CHUNK.toLong(), size - index * CHUNK).toInt()
            val cipherText = ByteArray(payload + TAG)
            val source = input ?: throw ProVaultFailure("Vault stream is closed.")
            source.seek(BODY_OFFSET + index * (CHUNK + TAG))
            source.readFully(cipherText)
            buffered = try {
                val activeKey = key ?: throw ProVaultFailure("Vault is locked.")
                vaultCipher(Cipher.DECRYPT_MODE, activeKey, id, index).doFinal(cipherText)
            } catch (e: java.security.GeneralSecurityException) {
                throw ProVaultFailure("Vault authentication failed. The protected file may be damaged.", e)
            }
            bufferedIndex = index
        }
        val plain = buffered ?: throw ProVaultFailure("Vault chunk is unavailable.")
        session.requireUnlocked()
        val count = minOf(length.toLong(), end - position, (plain.size - within).toLong()).toInt()
        plain.copyInto(target, offset, within, within + count)
        position += count
        bytesTransferred(count)
        return count
    }

    override fun close() {
        try { input?.close() } finally {
            input = null
            buffered?.fill(0)
            buffered = null
            bufferedIndex = -1L
            if (activeUri != null) {
                activeUri = null
                transferEnded()
            }
        }
    }
}
