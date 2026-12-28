package com.lumina.player

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

internal fun luminaRename(original: String, newStem: String): String? {
    val stem = newStem.trim()
    if (stem.isEmpty() || stem == "." || stem == ".." ||
        stem.any { it == '/' || it == '\\' || it == '\u0000' || it.isISOControl() }) return null
    val extension = original.substringAfterLast('.', "").takeIf { original.lastIndexOf('.') > 0 && it.isNotBlank() }
    val full = if (extension == null) stem else "$stem.$extension"
    return full.takeIf { it.toByteArray(Charsets.UTF_8).size <= 255 && it != original }
}

internal fun luminaVideoStem(name: String): String = if (name.lastIndexOf('.') > 0) name.substringBeforeLast('.') else name

internal fun luminaWatchFraction(position: Long, duration: Long): Float =
    if (duration <= 0 || position <= 0) 0f else (position.toDouble() / duration).toFloat().coerceIn(0f, 1f)

internal fun luminaIsNew(addedSeconds: Long, nowSeconds: Long): Boolean =
    addedSeconds > 0 && nowSeconds >= addedSeconds && nowSeconds - addedSeconds < 7L * 24 * 60 * 60

internal fun luminaPanFocus(initial: Float, deltaPixels: Float, viewport: Int, zoom: Float): Float =
    if (zoom <= 1.01f || viewport <= 0) .5f else
        (initial - deltaPixels / (viewport * (zoom - 1f))).coerceIn(0f, 1f)

internal data class LuminaCopyResult(val completed: List<Video>, val failed: Int)

/** Copies to a user-selected document tree. Never removes sources; an Android
 * delete request is a separate, deliberate step after a completely verified move copy. */
internal suspend fun luminaCopyVideos(context: Context, targetTree: Uri, videos: List<Video>): LuminaCopyResult =
    withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(targetTree, DocumentsContract.getTreeDocumentId(targetTree))
        val complete = mutableListOf<Video>()
        var failed = 0
        for (video in videos) {
            coroutineContext.ensureActive()
            var created: Uri? = null
            try {
                val mime = resolver.getType(video.uri)?.takeIf { it.startsWith("video/") } ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(video.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)) ?: "application/octet-stream"
                val destination = DocumentsContract.createDocument(resolver, parent, mime, video.name)
                    ?: throw IOException("Destination unavailable")
                created = destination
                val sourceDigest = java.security.MessageDigest.getInstance("SHA-256")
                val count = resolver.openInputStream(video.uri)?.use { input ->
                    java.security.DigestInputStream(input, sourceDigest).use { digestInput ->
                        resolver.openOutputStream(destination, "w")?.use { output ->
                            val buffer = ByteArray(128 * 1024)
                            var total = 0L
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = digestInput.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue
                                output.write(buffer, 0, read)
                                total += read
                            }
                            total
                        }
                    }
                } ?: throw IOException("Unable to copy video")
                if (count <= 0L || (video.size > 0L && count != video.size)) throw IOException("Incomplete copy")
                // Verify the destination can be reopened, and its bytes are intact.
                val destinationDigest = java.security.MessageDigest.getInstance("SHA-256")
                val written = resolver.openInputStream(destination)?.use { input ->
                    val buffer = ByteArray(128 * 1024)
                    var total = 0L
                    while (true) { coroutineContext.ensureActive(); val read = input.read(buffer); if (read < 0) break; if (read == 0) continue; destinationDigest.update(buffer, 0, read); total += read }
                    total
                } ?: throw IOException("Cannot verify copy")
                if (written != count || !sourceDigest.digest().contentEquals(destinationDigest.digest())) throw IOException("Copy verification failed")
                complete += video
            } catch (cancelled: CancellationException) {
                created?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
                throw cancelled
            } catch (_: Exception) {
                created?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
                failed++
            }
        }
        LuminaCopyResult(complete, failed)
    }
