package com.lumina.player

import android.content.Context
import android.media.MediaExtractor
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLException
import kotlin.concurrent.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val DOWNLOAD_CAP = 512L * 1024L * 1024L
private const val DOWNLOAD_HEADROOM = 32L * 1024L * 1024L
private const val DOWNLOAD_KEY = "lumina-progressive-download-aes-v1"
private const val DOWNLOAD_FORMAT_NOTICE = "Use a direct, unprotected MP4 link. Playlists and signed query links aren't supported."
private val downloadIdPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

internal fun proDownloadAddress(raw: String): URI? {
    val value = raw.trim()
    if (value.isEmpty() || value.length > 4096 || value.any { it.isISOControl() || it == '\\' }) return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (uri.isOpaque || uri.scheme?.lowercase(Locale.ROOT) !in setOf("https", "http") ||
        uri.host.isNullOrBlank() || uri.rawUserInfo != null || uri.rawQuery != null ||
        uri.rawFragment != null || (uri.port !in 1..65535 && uri.port != -1) ||
        uri.rawAuthority?.endsWith(":") == true) return null
    return uri
}

private enum class ProDownloadStatus(val label: String) {
    QUEUED("Queued"), RUNNING("Downloading"), PAUSED("Paused"),
    ERROR("Needs attention"), DONE("Available offline"), DELETING("Removing")
}

private data class ProDownloadEntry(
    val id: String,
    val token: String,
    val title: String,
    val status: ProDownloadStatus,
    val bytes: Long,
    val total: Long,
    val unmetered: Boolean,
    val createdAt: Long,
    val message: String? = null,
)

private data class ProDownloadSecret(val url: String, val etag: String? = null)

private object ProDownloads {
    private val workerLocks = ConcurrentHashMap<String, ReentrantLock>()
    fun lock(id: String): ReentrantLock = workerLocks.getOrPut(id) { ReentrantLock() }

    fun root(context: Context) = File(context.noBackupFilesDir, "progressive-downloads-v1")
    private fun directory(context: Context, id: String): File {
        require(downloadIdPattern.matches(id))
        return File(root(context), id)
    }
    fun partial(context: Context, id: String) = File(directory(context, id), "video.part")
    fun finished(context: Context, id: String) = File(directory(context, id), "video.mp4")
    private fun meta(context: Context, id: String) = AtomicFile(File(directory(context, id), "meta.json"))
    private fun secretFile(context: Context, id: String) = AtomicFile(File(directory(context, id), "source.bin"))
    private fun atomic(file: AtomicFile, bytes: ByteArray) {
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }

    @Synchronized
    fun read(context: Context, id: String): ProDownloadEntry? = runCatching {
        val row = JSONObject(meta(context, id).readFully().toString(Charsets.UTF_8))
        ProDownloadEntry(
            id, row.getString("token"), row.getString("title"),
            ProDownloadStatus.valueOf(row.getString("status")),
            row.getLong("bytes"), row.getLong("total"), row.getBoolean("unmetered"),
            row.getLong("createdAt"), row.optString("message").takeIf(String::isNotBlank)
        )
    }.getOrNull()

    @Synchronized
    fun write(context: Context, item: ProDownloadEntry) {
        val json = JSONObject().put("token", item.token).put("title", item.title)
            .put("status", item.status.name).put("bytes", item.bytes).put("total", item.total)
            .put("unmetered", item.unmetered).put("createdAt", item.createdAt).put("message", item.message.orEmpty())
        atomic(meta(context, item.id), json.toString().toByteArray(Charsets.UTF_8))
    }

    @Synchronized
    fun change(context: Context, id: String, expectedToken: String, update: (ProDownloadEntry) -> ProDownloadEntry): Boolean {
        val old = read(context, id) ?: return false
        if (old.token != expectedToken) return false
        write(context, update(old))
        return true
    }

    fun entries(context: Context): List<ProDownloadEntry> = root(context).listFiles().orEmpty()
        .asSequence().map { it.name }.filter(downloadIdPattern::matches).mapNotNull { read(context, it) }
        .filter { it.status != ProDownloadStatus.DELETING }.sortedByDescending { it.createdAt }.toList()

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(DOWNLOAD_KEY, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(DOWNLOAD_KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    @Synchronized
    fun storeSecret(context: Context, id: String, secret: ProDownloadSecret) {
        val json = JSONObject().put("url", secret.url).put("etag", secret.etag.orEmpty())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        check(cipher.iv.size == 12)
        atomic(secretFile(context, id), byteArrayOf(1) + cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8)))
    }

    @Synchronized
    fun getSecret(context: Context, id: String): ProDownloadSecret {
        val encrypted = secretFile(context, id).readFully()
        check(encrypted.size >= 29 && encrypted[0].toInt() == 1)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, encrypted.copyOfRange(1, 13)))
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        val json = JSONObject(cipher.doFinal(encrypted, 13, encrypted.size - 13).toString(Charsets.UTF_8))
        return ProDownloadSecret(json.getString("url"), json.optString("etag").takeIf(String::isNotBlank))
    }

    @Synchronized
    fun publish(context: Context, id: String, token: String, size: Long): Boolean {
        val current = read(context, id) ?: return false
        if (current.token != token) return false
        check(partial(context, id).renameTo(finished(context, id)))
        write(context, current.copy(status = ProDownloadStatus.DONE, bytes = size, total = size, message = null))
        // A completed local item never needs its source again.
        secretFile(context, id).delete()
        return true
    }

    private fun enqueue(context: Context, item: ProDownloadEntry) {
        val request = OneTimeWorkRequestBuilder<ProDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(
                if (item.unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED
            ).setRequiresStorageNotLow(true).build())
            .setInputData(workDataOf("id" to item.id, "token" to item.token))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("lumina-progressive-${item.id}", ExistingWorkPolicy.REPLACE, request)
    }

    fun create(context: Context, address: URI, title: String, unmetered: Boolean) {
        val id = UUID.randomUUID().toString()
        val dir = directory(context, id)
        check(dir.mkdirs())
        val entry = ProDownloadEntry(id, UUID.randomUUID().toString(), title, ProDownloadStatus.QUEUED,
            0, 0, unmetered, System.currentTimeMillis())
        try {
            storeSecret(context, id, ProDownloadSecret(address.toASCIIString()))
            write(context, entry)
            enqueue(context, entry)
        } catch (failure: Throwable) {
            dir.deleteRecursively()
            throw failure
        }
    }

    fun pause(context: Context, entry: ProDownloadEntry) {
        if (change(context, entry.id, entry.token) {
                it.copy(token = UUID.randomUUID().toString(), status = ProDownloadStatus.PAUSED, message = null)
            }) WorkManager.getInstance(context).cancelUniqueWork("lumina-progressive-${entry.id}")
    }

    fun resume(context: Context, entry: ProDownloadEntry) {
        val next = entry.copy(token = UUID.randomUUID().toString(), status = ProDownloadStatus.QUEUED, message = null)
        if (change(context, entry.id, entry.token) {
                it.copy(token = next.token, status = next.status, message = null)
            }) enqueue(context, next)
    }

    fun remove(context: Context, entry: ProDownloadEntry) {
        if (change(context, entry.id, entry.token) {
                it.copy(token = UUID.randomUUID().toString(), status = ProDownloadStatus.DELETING)
            }) {
            WorkManager.getInstance(context).cancelUniqueWork("lumina-progressive-${entry.id}")
            lock(entry.id).withLock { directory(context, entry.id).deleteRecursively() }
        }
    }

    fun recover(context: Context) {
        root(context).listFiles().orEmpty().filter { downloadIdPattern.matches(it.name) }.forEach { dir ->
            val entry = read(context, dir.name) ?: return@forEach
            if (entry.status == ProDownloadStatus.DELETING) {
                val jobLock = lock(entry.id)
                if (jobLock.tryLock()) try { dir.deleteRecursively() } finally { jobLock.unlock() }
            }
        }
    }
}

private class ProDownloadProblem(val safeText: String, val retryable: Boolean = false) : IOException()

private data class ProDownloadConnection(val connection: HttpURLConnection, val code: Int)

private fun proDownloadOpen(start: URI, offset: Long, etag: String?): ProDownloadConnection {
    var uri = start
    val originPort = if (start.port != -1) start.port else if (start.scheme.equals("https", true)) 443 else 80
    repeat(6) {
        val http = URL(uri.toASCIIString()).openConnection() as? HttpURLConnection
            ?: throw ProDownloadProblem("Unsupported connection.")
        try {
            http.instanceFollowRedirects = false
            http.connectTimeout = 10_000
            http.readTimeout = 15_000
            http.setRequestProperty("Accept-Encoding", "identity")
            if (offset > 0 && etag != null) {
                http.setRequestProperty("Range", "bytes=$offset-")
                http.setRequestProperty("If-Range", etag)
            }
            val code = http.responseCode
            if (code !in setOf(301, 302, 303, 307, 308)) return ProDownloadConnection(http, code)
            val destination = runCatching { uri.resolve(http.getHeaderField("Location")) }.getOrNull()
                ?.toASCIIString()?.let(::proDownloadAddress)
                ?: throw ProDownloadProblem("Server sent an unsupported redirect.")
            val port = if (destination.port != -1) destination.port else if (destination.scheme.equals("https", true)) 443 else 80
            if (!start.scheme.equals(destination.scheme, true) || !start.host.equals(destination.host, true) || port != originPort) {
                throw ProDownloadProblem("Redirect to a different server or protocol was blocked.")
            }
            http.disconnect()
            uri = destination
        } catch (failure: Throwable) {
            http.disconnect()
            throw failure
        }
    }
    throw ProDownloadProblem("Too many redirects.")
}

private val proContentRange = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")

private data class ProDownloadRange(val offset: Long, val total: Long, val finalForResponse: Long)

private fun proDownloadRange(http: HttpURLConnection, status: Int, expectedOffset: Long, validator: String?): ProDownloadRange {
    val length = http.getHeaderField("Content-Length")?.toLongOrNull()?.takeIf { it >= 0 }
    if (status == 200) return ProDownloadRange(0, length ?: 0L, length ?: 0L)
    if (status != 206 || expectedOffset <= 0 || validator == null || validator != http.getHeaderField("ETag")) {
        throw ProDownloadProblem("The server changed the file. Retry from the beginning.", true)
    }
    val parts = proContentRange.matchEntire(http.getHeaderField("Content-Range").orEmpty())?.groupValues
        ?: throw ProDownloadProblem("Server returned an invalid download range.")
    val start = parts[1].toLongOrNull()
    val end = parts[2].toLongOrNull()
    val total = parts[3].toLongOrNull()
    if (start == null || end == null || total == null || start != expectedOffset || end < start ||
        total <= end || (length != null && length != end - start + 1)) {
        throw ProDownloadProblem("Server returned a mismatched download range.")
    }
    return ProDownloadRange(start, total, end + 1)
}

private fun proDownloadCheckResponse(http: HttpURLConnection, code: Int) {
    when {
        code == 401 || code == 403 -> throw ProDownloadProblem("The source requires access. Use a public, non-DRM file link.")
        code == 408 || code in 500..599 -> throw ProDownloadProblem("The server is temporarily unavailable.", true)
        code == 429 -> throw ProDownloadProblem("The server is limiting downloads. Try again later.")
        code == 404 -> throw ProDownloadProblem("The MP4 was not found.")
        code != 200 && code != 206 -> throw ProDownloadProblem("The server refused the download (HTTP $code).")
    }
    val contentType = http.getHeaderField("Content-Type").orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
    if (contentType !in setOf("", "video/mp4", "application/mp4", "application/octet-stream", "binary/octet-stream")) {
        throw ProDownloadProblem(DOWNLOAD_FORMAT_NOTICE)
    }
    val encoding = http.getHeaderField("Content-Encoding").orEmpty().trim()
    if (encoding.isNotEmpty() && !encoding.equals("identity", true)) throw ProDownloadProblem("Server sent an unsupported compressed response.")
}

// Conservative MP4 checks. Reject common protection markers even if a decoder would accept the file.
private fun proDownloadValidate(file: File) {
    val deny = setOf("pssh", "sinf", "encv", "enca", "tenc", "senc", "schm")
    val markerBytes = deny.map { ByteBuffer.wrap(it.toByteArray(Charsets.US_ASCII)).int }.toSet()
    fun rejectProtection(): Nothing = throw ProDownloadProblem("Protected MP4 files cannot be saved for offline playback.")
    RandomAccessFile(file, "r").use { input ->
        var ftyp = false
        var media = false
        var metadata = false
        while (input.filePointer + 8 <= input.length()) {
            val start = input.filePointer
            var size = input.readInt().toLong() and 0xffffffffL
            val code = input.readInt()
            val tag = ByteBuffer.allocate(4).putInt(code).array().toString(Charsets.US_ASCII)
            if (size == 1L) {
                if (input.length() - input.filePointer < 8) throw ProDownloadProblem("This MP4 is incomplete.")
                size = input.readLong()
            } else if (size == 0L) size = input.length() - start
            val payload = input.filePointer
            if (size < payload - start || size > input.length() - start) throw ProDownloadProblem("This MP4 is incomplete.")
            val boxEnd = start + size
            if (code in markerBytes) rejectProtection()
            if (tag == "ftyp") ftyp = true
            if (tag == "mdat") media = true
            if (tag == "moov" || tag == "moof") {
                if (tag == "moov") metadata = true
                var rolling = 0
                var remaining = boxEnd - payload
                val buffer = ByteArray(64 * 1024)
                while (remaining > 0) {
                    val amount = minOf(remaining, buffer.size.toLong()).toInt()
                    input.readFully(buffer, 0, amount)
                    for (index in 0 until amount) {
                        rolling = (rolling shl 8) or (buffer[index].toInt() and 0xff)
                        if (rolling in markerBytes) rejectProtection()
                    }
                    remaining -= amount
                }
            }
            input.seek(boxEnd)
        }
        if (!ftyp || !media || !metadata || input.filePointer != input.length()) {
            throw ProDownloadProblem("The response is not a complete MP4 video.")
        }
    }
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        if (extractor.drmInitData != null || !extractor.psshInfo.isNullOrEmpty()) rejectProtection()
        if ((0 until extractor.trackCount).none { extractor.getTrackFormat(it).getString("mime")?.startsWith("video/") == true }) {
            throw ProDownloadProblem("The file has no video track.")
        }
    } finally { extractor.release() }
}

class ProDownloadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString("id").orEmpty()
        val token = inputData.getString("token").orEmpty()
        if (!downloadIdPattern.matches(id) || !downloadIdPattern.matches(token)) return@withContext Result.failure()
        ProDownloads.lock(id).withLock { transfer(id, token) }
    }

    private fun transfer(id: String, token: String): Result {
        val context = applicationContext
        val entry = ProDownloads.read(context, id) ?: return Result.success()
        if (entry.token != token || entry.status !in setOf(ProDownloadStatus.QUEUED, ProDownloadStatus.RUNNING)) {
            return Result.success()
        }
        val part = ProDownloads.partial(context, id)
        fun stillCurrent() = !isStopped && ProDownloads.read(context, id)?.token == token
        try {
            val secret = runCatching { ProDownloads.getSecret(context, id) }.getOrElse {
                throw ProDownloadProblem("The saved source could not be opened securely. Remove this job and add the link again.")
            }
            val address = proDownloadAddress(secret.url) ?: throw ProDownloadProblem("The saved link is not a direct MP4 address.")
            val prior = part.length().takeIf { secret.etag != null && it in 1..DOWNLOAD_CAP } ?: 0L
            val opened = proDownloadOpen(address, prior, secret.etag)
            opened.connection.useDownloadConnection { http ->
                if (opened.code == 416 && prior > 0) {
                    part.delete()
                    ProDownloads.storeSecret(context, id, secret.copy(etag = null))
                    throw ProDownloadProblem("The existing partial file could not be resumed. Retrying from the beginning.", true)
                }
                proDownloadCheckResponse(http, opened.code)
                val range = try { proDownloadRange(http, opened.code, prior, secret.etag) }
                    catch (problem: ProDownloadProblem) {
                        part.delete()
                        ProDownloads.storeSecret(context, id, secret.copy(etag = null))
                        throw problem
                    }
                if (range.total > DOWNLOAD_CAP) throw ProDownloadProblem("This file exceeds the 512 MB download limit.")
                if (ProDownloads.root(context).usableSpace < DOWNLOAD_HEADROOM + (range.total - range.offset).coerceAtLeast(0L)) {
                    throw ProDownloadProblem("Not enough space to download this file.")
                }
                val etag = http.getHeaderField("ETag")?.takeIf {
                    it.length in 2..512 && it.first() == '"' && it.last() == '"' && it.none(Char::isISOControl)
                }
                if (!stillCurrent()) return Result.success()
                ProDownloads.storeSecret(context, id, secret.copy(etag = etag))
                ProDownloads.change(context, id, token) { it.copy(
                    status = ProDownloadStatus.RUNNING, bytes = range.offset, total = range.total, message = null
                ) }
                var bytes = range.offset
                var lastReported = android.os.SystemClock.elapsedRealtime()
                var lastChecked = lastReported
                val started = lastReported
                http.inputStream.use { input ->
                    FileOutputStream(part, range.offset > 0).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (isStopped) return Result.success()
                            if (now - lastChecked >= 400) {
                                if (!stillCurrent()) return Result.success()
                                lastChecked = now
                            }
                            if (now - started > 8 * 60_000L) throw ProDownloadProblem("Download paused after a long connection. Continuing shortly.", true)
                            val amount = input.read(buffer)
                            if (amount < 0) break
                            bytes += amount
                            if (bytes > DOWNLOAD_CAP || (range.finalForResponse > 0 && bytes > range.finalForResponse)) {
                                throw ProDownloadProblem("The response exceeded the permitted download size.")
                            }
                            if (now - lastReported >= 800) {
                                if (ProDownloads.root(context).usableSpace < DOWNLOAD_HEADROOM) throw ProDownloadProblem("Storage is full.")
                                ProDownloads.change(context, id, token) { it.copy(bytes = bytes - amount) }
                                lastReported = now
                            }
                            output.write(buffer, 0, amount)
                        }
                        output.fd.sync()
                    }
                }
                if (!stillCurrent()) return Result.success()
                if (range.finalForResponse > 0 && bytes != range.finalForResponse || range.total > 0 && bytes != range.total) {
                    throw ProDownloadProblem("The download was interrupted. Retrying.", true)
                }
                try { proDownloadValidate(part) } catch (problem: ProDownloadProblem) {
                    part.delete()
                    throw problem
                } catch (_: Exception) {
                    part.delete()
                    throw ProDownloadProblem("The download is not a playable, unprotected MP4.")
                }
                ProDownloads.publish(context, id, token, bytes)
                return Result.success()
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (!stillCurrent()) return Result.success()
            val problem = when (failure) {
                is ProDownloadProblem -> failure
                is SSLException -> ProDownloadProblem("The server’s security certificate could not be verified.")
                is java.net.UnknownHostException -> ProDownloadProblem("Server address could not be reached.", true)
                is IOException -> ProDownloadProblem("The connection or local storage interrupted the download.", true)
                else -> ProDownloadProblem("Could not save this download.")
            }
            val automatic = problem.retryable && runAttemptCount < 2
            ProDownloads.change(context, id, token) { it.copy(
                status = if (automatic) ProDownloadStatus.QUEUED else ProDownloadStatus.ERROR,
                bytes = part.length(), message = problem.safeText
            ) }
            return if (automatic) Result.retry() else Result.failure()
        }
    }
}

private inline fun <T> HttpURLConnection.useDownloadConnection(block: (HttpURLConnection) -> T): T =
    try { block(this) } finally { disconnect() }
 

@Composable
fun ProDownloadDialog(
    onDismiss: () -> Unit,
    onPlay: (Uri, String) -> Unit,
    initialUrl: String? = null,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(initialUrl.orEmpty()) }
    var title by remember { mutableStateOf("") }
    var unmetered by remember { mutableStateOf(true) }
    var allowHttp by remember { mutableStateOf(false) }
    var tried by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf(emptyList<ProDownloadEntry>()) }
    var delete by remember { mutableStateOf<ProDownloadEntry?>(null) }
    val validAddress = remember(url) { proDownloadAddress(url) }
    val cleartext = validAddress?.scheme.equals("http", ignoreCase = true)
    suspend fun refresh() { entries = withContext(Dispatchers.IO) { ProDownloads.entries(context) } }
    fun change(update: () -> Unit) {
        scope.launch {
            val success = withContext(Dispatchers.IO) { runCatching(update).isSuccess }
            if (!success) notice = "Could not update this download."
            refresh()
        }
    }
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) { ProDownloads.recover(context) }
        while (true) { refresh(); delay(750) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Offline downloads") },
        text = {
            Column(Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(DOWNLOAD_FORMAT_NOTICE + " Up to 512 MB per video.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = url,
                    onValueChange = { if (it.length <= 4096) { url = it; allowHttp = false } },
                    label = { Text("Direct MP4 URL") },
                    placeholder = { Text("https://example.com/video.mp4") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    isError = tried && validAddress == null,
                    supportingText = if (tried && validAddress == null) {{
                        Text("Enter a valid HTTP or HTTPS link with no query, fragment, username, or password.")
                    }} else null,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { if (it.length <= 80 && it.none(Char::isISOControl)) title = it },
                    label = { Text("Name (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                ProDownloadCheck("Wi-Fi or unmetered network only", unmetered) { unmetered = it }
                if (cleartext) ProDownloadCheck("Allow this unencrypted HTTP link", allowHttp) { allowHttp = it }
                Button(
                    onClick = {
                        tried = true
                        notice = null
                        val address = validAddress
                        if (address == null) return@Button
                        if (cleartext && !allowHttp) { notice = "Confirm the unencrypted connection first."; return@Button }
                        if (entries.size >= 50) { notice = "Remove a download first. The list limit is 50."; return@Button }
                        busy = true
                        val label = title.trim().ifBlank { "Offline video" }
                        val unmeteredOnly = unmetered
                        scope.launch {
                            val success = withContext(Dispatchers.IO) {
                                runCatching { ProDownloads.create(context, address, label, unmeteredOnly) }.isSuccess
                            }
                            notice = if (success) "Download queued." else "Could not queue the download securely."
                            if (success) { url = ""; title = ""; tried = false; allowHttp = false }
                            busy = false
                            refresh()
                        }
                    },
                    enabled = !busy,
                ) { Text(if (busy) "Queuing…" else "Queue download") }
                notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider()
                Text("Your downloads", style = MaterialTheme.typography.titleSmall)
                if (entries.isEmpty()) Text("Nothing saved offline yet.", style = MaterialTheme.typography.bodySmall)
                entries.forEach { item ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall)
                        val bytes = android.text.format.Formatter.formatShortFileSize(context, item.bytes)
                        val total = item.total.takeIf { it > 0L }?.let { android.text.format.Formatter.formatShortFileSize(context, it) }
                        val status = if (item.status == ProDownloadStatus.QUEUED && item.unmetered) "Queued · unmetered only" else item.status.label
                        Text("$status · $bytes" + (total?.let { " / $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                        if (item.status == ProDownloadStatus.RUNNING) {
                            if (item.total > 0L) LinearProgressIndicator(
                                progress = { (item.bytes.toFloat() / item.total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            ) else LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        item.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            when (item.status) {
                                ProDownloadStatus.RUNNING, ProDownloadStatus.QUEUED ->
                                    TextButton(onClick = { change { ProDownloads.pause(context, item) } }) { Text("Pause") }
                                ProDownloadStatus.PAUSED, ProDownloadStatus.ERROR ->
                                    TextButton(onClick = { change { ProDownloads.resume(context, item) } }) {
                                        Text(if (item.status == ProDownloadStatus.ERROR) "Retry" else "Resume")
                                    }
                                ProDownloadStatus.DONE ->
                                    TextButton(onClick = {
                                        scope.launch {
                                            val file = withContext(Dispatchers.IO) {
                                                ProDownloads.finished(context, item.id).takeIf { it.isFile && it.length() > 0L }
                                            }
                                            if (file != null) onPlay(Uri.fromFile(file), item.title)
                                            else notice = "The saved video is no longer on this device."
                                        }
                                    }) { Text("Play offline") }
                                ProDownloadStatus.DELETING -> Unit
                            }
                            TextButton(onClick = { delete = item }) { Text("Remove") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
    delete?.let { item ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("Remove offline video?") },
            text = { Text("This stops any transfer and deletes only Lumina’s offline copy.") },
            confirmButton = { TextButton(onClick = { delete = null; change { ProDownloads.remove(context, item) } }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun ProDownloadCheck(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
