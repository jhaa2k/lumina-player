package com.lumina.player

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

internal const val LUMINA_SHARE_VIDEO = "Share video"
internal const val LUMINA_SHARE_VIDEOS = "Share videos"

/** A fresh request for each Android Open with or Share delivery, including warm launches. */
internal data class LuminaOpenRequest(val uris: List<Uri>, val received: Long, val invalid: Boolean = false)

internal fun luminaIncoming(intent: Intent?, serial: Long): LuminaOpenRequest? {
    if (intent == null) return null
    val action = intent.action
    if (action != Intent.ACTION_VIEW && action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
    val candidates = mutableListOf<Uri>()
    if (action == Intent.ACTION_VIEW) {
        intent.data?.let(candidates::add)
    } else {
        if (intent.type?.startsWith("video/") != true) return LuminaOpenRequest(emptyList(), serial, true)
        @Suppress("DEPRECATION")
        if (action == Intent.ACTION_SEND_MULTIPLE) {
            runCatching { intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull()?.let(candidates::addAll)
        } else {
            @Suppress("DEPRECATION")
            runCatching { intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull()?.let(candidates::add)
        }
        intent.clipData?.let { clip -> for (i in 0 until minOf(clip.itemCount, 200)) clip.getItemAt(i).uri?.let(candidates::add) }
    }
    val accepted = candidates.filter(::isLuminaLocalMedia).distinct().take(200)
    return LuminaOpenRequest(accepted, serial, accepted.isEmpty())
}

/** No network, no recipient auto-selection, no broad filesystem sharing. Android grants only the selected URI. */
internal fun luminaShareIntent(items: List<Uri>): Intent? {
    val uris = items.filter { it.scheme == "content" && isLuminaLocalMedia(it) }.distinct().take(200)
    if (uris.isEmpty() || uris.size != items.distinct().size) return null
    return Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        type = "video/*"
        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        clipData = ClipData.newRawUri("Lumina video", uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

internal fun luminaShareVideos(context: Context, uris: List<Uri>): Boolean {
    val send = luminaShareIntent(uris) ?: return false
    // System chooser exposes available Quick Share, Bluetooth and other recipients.
    return runCatching {
        context.startActivity(Intent.createChooser(send, if (uris.distinct().size == 1) LUMINA_SHARE_VIDEO else LUMINA_SHARE_VIDEOS))
        true
    }.getOrDefault(false)
}
