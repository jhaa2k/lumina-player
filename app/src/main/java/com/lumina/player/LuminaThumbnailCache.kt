package com.lumina.player

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Bounded RAM-only thumbnail cache. Never persists video imagery. */
internal object LuminaThumbnailCache {
    private val entries = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val permits = Semaphore(2)
    suspend fun load(context: Context, video: Video): Bitmap? = withContext(Dispatchers.IO) {
        val key = "${video.uri}|${video.size}|${video.durationMs}|${video.modified}"
        entries.get(key)?.let { return@withContext it }
        permits.withPermit {
            entries.get(key) ?: runCatching {
                if (Build.VERSION.SDK_INT >= 29) context.contentResolver.loadThumbnail(video.uri, Size(400, 250), null)
                else @Suppress("DEPRECATION") MediaStore.Video.Thumbnails.getThumbnail(
                    context.contentResolver, video.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
            }.getOrNull()?.also { entries.put(key, it) }
        }
    }
}
