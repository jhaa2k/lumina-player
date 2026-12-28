package com.lumina.player

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Debug-only. Publishes the CI's offline video fixtures through scoped MediaStore. */
class LibraryFixtureInstrumentation : Instrumentation() {
    private var extra = false
    override fun onCreate(arguments: Bundle?) {
        extra = arguments?.getString("homePreview") == "true"
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = runCatching {
            check(Build.VERSION.SDK_INT >= 29)
            val ctx = targetContext
            val resolver = ctx.contentResolver
            val storage = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val clips = if (extra) listOf("Camera", "Travel", "Downloads").map { it to Triple("landscape",480,270) }
                else listOf("Lumina-QA" to Triple("landscape",480,270), "Lumina-QA" to Triple("portrait",270,480))
            for ((folder, clip) in clips) {
                val (shape, width, height) = clip
                val input = File(ctx.filesDir, "$shape.mp4")
                val row = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, if (extra) "preview-$folder.mp4" else "library-$shape.mp4")
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$folder/")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                    put(MediaStore.MediaColumns.WIDTH, width)
                    put(MediaStore.MediaColumns.HEIGHT, height)
                }
                val uri = checkNotNull(resolver.insert(storage, row))
                try {
                    input.inputStream().use { source ->
                        checkNotNull(resolver.openOutputStream(uri)).use { output -> source.copyTo(output) }
                    }
                    check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
                    if (extra && folder == "Travel") check(ctx.getSharedPreferences("lumina", 0).edit()
                        .putString("recent_uri", uri.toString()).putString("recent_title", "preview-Travel.mp4")
                        .putLong("recent_position", 24_000L).putLong("recent_duration",65_000L)
                        .putBoolean("library_resume_card", true).putBoolean("library_thumbnails", true)
                        .putBoolean("pro_incognito", false).commit())
                    resolver.query(uri, arrayOf(MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT), null, null, null).use {
                        check(it != null && it.moveToFirst() && it.getInt(0) == width && it.getInt(1) == height)
                    }
                } catch (error: Exception) {
                    resolver.delete(uri, null, null)
                    throw error
                }
            }
        }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("stream", result.fold({ if (extra) "\nPublished 3 preview folders\n" else "\nPublished 2 fixture videos\n" }, { "\n${it.stackTraceToString()}\n" }))
        })
    }
}
