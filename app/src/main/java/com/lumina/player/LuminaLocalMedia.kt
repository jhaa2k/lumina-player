package com.lumina.player

import android.net.Uri

/** Only Android-granted content or an absolute path to a device file. Reject remote file authorities. */
internal fun isLuminaLocalMedia(uri: Uri): Boolean = when (uri.scheme) {
    "content" -> uri.isHierarchical && !uri.authority.isNullOrBlank()
    "file" -> uri.isHierarchical && uri.authority.isNullOrEmpty() && uri.path?.startsWith('/') == true
    else -> false
}
