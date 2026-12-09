package com.lumina.player

import android.graphics.Bitmap
import android.os.Build
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Optional low-res video-only snapshot for frosted top/bottom controls. Never persisted. */
@Composable
internal fun LuminaVideoBackdrop(texture: TextureView?, blur: Int, compact: Boolean, skip: Boolean, radius: Int, modifier: Modifier) {
    if (Build.VERSION.SDK_INT < 31 || texture == null || blur <= 0) return
    var frame by remember(texture) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(texture) {
        while (true) {
            if (texture.isAvailable && texture.width > 0 && texture.height > 0) {
                val width = minOf(240, texture.width)
                val height = (width.toDouble() * texture.height / texture.width).toInt().coerceIn(1, 320)
                frame = runCatching { texture.getBitmap(width, height) }.getOrNull()
            }
            delay(180)
        }
    }
    val bitmap = frame ?: return
    Image(bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillBounds,
        modifier = modifier.drawWithContent {
            val top = 52.dp.toPx()
            val bottom = (if (compact) 64 else 76).dp.toPx()
            clipRect(bottom = top.coerceAtMost(size.height)) { this@drawWithContent.drawContent() }
            clipRect(top = (size.height - bottom).coerceAtLeast(0f)) { this@drawWithContent.drawContent() }
        }.blur(blur.dp))
}
