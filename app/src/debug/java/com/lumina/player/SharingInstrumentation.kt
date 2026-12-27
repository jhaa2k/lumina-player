package com.lumina.player
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.ClipData
import android.net.Uri
import android.os.Bundle

class SharingInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = runCatching {
            val a = Uri.parse("content://media/external/video/media/1")
            val b = Uri.parse("content://media/external/video/media/2")
            val single = Intent(Intent.ACTION_SEND).apply { type = "video/mp4"; putExtra(Intent.EXTRA_STREAM, a) }
            check(luminaIncoming(single, 1)?.uris == listOf(a))
            val multiple = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "video/*"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(a,b,a))
                clipData = ClipData.newRawUri("video", b)
            }
            check(luminaIncoming(multiple, 2)?.uris == listOf(a,b))
            check(luminaIncoming(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_STREAM,a) },3)?.invalid == true)
            check(luminaIncoming(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/video.mp4")),4)?.invalid == true)
            val out = checkNotNull(luminaShareIntent(listOf(a,b)))
            check(out.action == Intent.ACTION_SEND_MULTIPLE && out.clipData?.itemCount == 2)
            check(out.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            check(luminaShareIntent(listOf(Uri.parse("file:///data/private.mp4"))) == null)
            check(targetContext.packageManager.queryIntentActivities(single, 0).any { it.activityInfo.packageName == targetContext.packageName })
        }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("stream", result.fold({ "\nVerified incoming single/multi share and outgoing read-only URI grants\n" }, { "\n${it.stackTraceToString()}\n" }))
        })
    }
}
