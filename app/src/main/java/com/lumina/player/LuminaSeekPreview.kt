package com.lumina.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Only one retriever at a time; a seek preview never seeks or interrupts playback. */
private val frameMutex = Mutex()

internal suspend fun luminaSeekFrame(context: Context, uri: Uri, ms: Long): Bitmap? =
    frameMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!isLuminaLocalMedia(uri)) return@withContext null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val timeUs = ms.coerceIn(0L, Long.MAX_VALUE / 1000) * 1000
                if (Build.VERSION.SDK_INT >= 27) {
                    retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
                } else {
                    val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toLongOrNull() ?: 0
                    val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toLongOrNull() ?: 0
                    if (width <= 0 || height <= 0 || width * height > 2_100_000) null else
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { original ->
                            val ratio = minOf(320f / original.width, 180f / original.height, 1f)
                            val scaled = Bitmap.createScaledBitmap(original, (original.width * ratio).toInt().coerceAtLeast(1),
                                (original.height * ratio).toInt().coerceAtLeast(1), true)
                            if (scaled !== original) original.recycle()
                            scaled
                        }
                }
            } catch (_: Exception) { null }
            finally { runCatching { retriever.release() } }
        }
    }
