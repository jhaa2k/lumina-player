package com.lumina.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Reuse a retriever through a drag; no disk cache or changes to playback state. */
internal class LuminaSeekFrameSession(private val context: Context, private val uri: Uri) {
    private val mutex = Mutex()
    private var reader: MediaMetadataRetriever? = null
    suspend fun frame(ms: Long, precise: Boolean): Bitmap? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!isLuminaLocalMedia(uri)) return@withContext null
            try {
                val retriever = reader ?: MediaMetadataRetriever().also {
                    reader = it
                    if (uri.scheme == "file") it.setDataSource(requireNotNull(uri.path))
                    else it.setDataSource(context, uri)
                }
                val timeUs = ms.coerceIn(0L, Long.MAX_VALUE / 1000) * 1000
                val option = if (precise) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                if (Build.VERSION.SDK_INT >= 27) {
                    runCatching { retriever.getScaledFrameAtTime(timeUs, option, 320, 180) }.getOrNull()
                        ?: runCatching { retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180) }.getOrNull()
                } else {
                    val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toLongOrNull() ?: 0
                    val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toLongOrNull() ?: 0
                    if (width <= 0 || height <= 0 || width * height > 8_400_000) null else
                        retriever.getFrameAtTime(timeUs, option)?.let { original ->
                            val ratio = minOf(320f / original.width, 180f / original.height, 1f)
                            val scaled = Bitmap.createScaledBitmap(original, (original.width * ratio).toInt().coerceAtLeast(1),
                                (original.height * ratio).toInt().coerceAtLeast(1), true)
                            if (scaled !== original) original.recycle()
                            scaled
                        }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { null }
        }
    }
    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        mutex.withLock { reader?.let { runCatching { it.release() } }; reader = null }
    }
}
