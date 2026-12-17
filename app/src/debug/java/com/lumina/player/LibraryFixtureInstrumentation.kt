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
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = runCatching {
            check(Build.VERSION.SDK_INT >= 29)
            val ctx = targetContext
            val resolver = ctx.contentResolver
            val storage = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            for ((shape, width, height) in listOf(Triple("landscape", 480, 270), Triple("portrait", 270, 480))) {
                val input = File(ctx.filesDir, "$shape.mp4")
                val row = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "library-$shape.mp4")
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Lumina-QA/")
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
            putString("stream", result.fold({ "\nPublished 2 fixture videos\n" }, { "\n${it.stackTraceToString()}\n" }))
        })
    }
}
