package com.lumina.player

import android.graphics.Bitmap
import android.view.TextureView
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class LuminaPopupStyle(
    val opacity: Int = 92, val blur: Int = 0, val dim: Int = 35,
    val radius: Int = 20, val tint: Int = 0,
    val foreground: String = "Auto",
)
internal val LocalLuminaPopupStyle = staticCompositionLocalOf<LuminaPopupStyle?> { null }
internal class LuminaPopupHost {
    var openCount by mutableIntStateOf(0)
}
internal val LocalLuminaPopupHost = staticCompositionLocalOf<LuminaPopupHost?> { null }
internal val LocalLuminaPopupImmersive = staticCompositionLocalOf { false }

@Composable
private fun PopupLifecycle() {
    val host = LocalLuminaPopupHost.current
    val style = LocalLuminaPopupStyle.current
    val view = LocalView.current
    val immersive = LocalLuminaPopupImmersive.current
    DisposableEffect(host) {
        if (host != null) host.openCount++
        onDispose { if (host != null) host.openCount = (host.openCount - 1).coerceAtLeast(0) }
    }
    SideEffect {
        if (style != null) {
            val window = (view.parent as? DialogWindowProvider)?.window
            window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window?.setDimAmount(style.dim / 100f)
            if (immersive && window != null) {
                WindowInsetsControllerCompat(window, window.decorView).apply {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }
}

@Composable
private fun popupBackground(style: LuminaPopupStyle): Color =
    (if (style.tint == 0) MaterialTheme.colorScheme.surface else Color(style.tint))

@Composable
private fun popupInk(style: LuminaPopupStyle): Color {
    val bg = popupBackground(style)
    return when (style.foreground) {
        "Light" -> Color.White
        "Dark" -> Color.Black
        else -> if (style.opacity >= 65) luminaReadableInk(bg) else Color.White
    }
}

@Composable
private fun popupColors(style: LuminaPopupStyle): ColorScheme {
    val colors = MaterialTheme.colorScheme
    val ink = popupInk(style)
    val bg = if (style.opacity >= 65) popupBackground(style) else Color(0xFF202521)
    val accent = luminaReadableAccent(colors.primary, bg, 4.5f)
    return colors.copy(onSurface = ink, onSurfaceVariant = ink.copy(alpha = .90f), primary = accent,
        onPrimary = luminaReadableInk(accent), outline = ink.copy(alpha = .60f),
        outlineVariant = ink.copy(alpha = .22f))
}

@Composable
internal fun LuminaAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    val style = LocalLuminaPopupStyle.current
    if (style == null) {
        AlertDialog(onDismissRequest = onDismissRequest, confirmButton = confirmButton,
            title = title, text = text, dismissButton = dismissButton)
        return
    }
    val ink = popupInk(style)
    MaterialTheme(colorScheme = popupColors(style)) {
        AlertDialog(
            onDismissRequest = onDismissRequest, confirmButton = confirmButton,
            title = title,
            text = { PopupLifecycle(); text?.invoke() },
            dismissButton = dismissButton,
            shape = RoundedCornerShape(style.radius.dp),
            containerColor = popupBackground(style).copy(alpha = style.opacity / 100f),
            titleContentColor = ink, textContentColor = ink,
            tonalElevation = 0.dp,
        )
    }
}

/** The equalizer stays centered; the playback grid docks without resizing the video. */
@Composable
internal fun LuminaPopupPanel(
    onDismissRequest: () -> Unit,
    dockedLandscape: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val style = LocalLuminaPopupStyle.current
    val colors = MaterialTheme.colorScheme
    val ink = if (style == null) colors.onSurface else popupInk(style)
    val panelColors = if (style == null) colors else popupColors(style)
    val side = dockedLandscape == true
    val placement = when (dockedLandscape) {
        true -> Alignment.CenterEnd
        false -> Alignment.BottomCenter
        null -> Alignment.Center
    }
    val dismiss by rememberUpdatedState(onDismissRequest)
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PopupLifecycle()
        val shell = if (dockedLandscape == null) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
        Box(shell) {
            if (dockedLandscape != null) {
                Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            }
            BoxWithConstraints(
                shell.safeDrawingPadding().padding(horizontal = if (side) 12.dp else 8.dp, vertical = 8.dp),
                contentAlignment = placement,
            ) {
                val panelHeight = when (dockedLandscape) {
                    true -> maxHeight.coerceAtMost(700.dp)
                    false -> (maxHeight * .72f).coerceAtMost(620.dp)
                    null -> maxHeight
                }
                val panelWidth = if (side) (maxWidth * .56f).coerceIn(232.dp, 384.dp) else 600.dp
                Surface(
                    Modifier.widthIn(max = panelWidth).fillMaxWidth().heightIn(max = panelHeight).luminaEnter(Unit),
                    shape = RoundedCornerShape((style?.radius ?: 20).dp),
                    color = if (style == null) colors.surface else popupBackground(style).copy(alpha = style.opacity / 100f),
                    contentColor = ink, tonalElevation = 0.dp,
                ) {
                    MaterialTheme(colorScheme = panelColors) { content() }
                }
            }
        }
    }
}

/** Two-pass separable box blur. Small transient frames keep this usable below Android 12. */
internal fun luminaBlurPixels(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
    require(width > 0 && height > 0 && pixels.size == width * height)
    val r = radius.coerceIn(0, 32)
    if (r == 0) return pixels.copyOf()
    val tmp = IntArray(pixels.size)
    val out = IntArray(pixels.size)
    fun pass(src: IntArray, dst: IntArray, horizontal: Boolean) {
        val lines = if (horizontal) height else width
        val length = if (horizontal) width else height
        val count = 2 * r + 1
        for (line in 0 until lines) {
            fun index(n: Int): Int = if (horizontal) line * width + n.coerceIn(0, length - 1) else n.coerceIn(0, length - 1) * width + line
            var a = 0; var red = 0; var g = 0; var b = 0
            fun add(c: Int, sign: Int) {
                a += (c ushr 24) * sign; red += ((c ushr 16) and 255) * sign
                g += ((c ushr 8) and 255) * sign; b += (c and 255) * sign
            }
            for (j in -r..r) add(src[index(j)], 1)
            for (n in 0 until length) {
                dst[index(n)] = ((a / count) shl 24) or ((red / count) shl 16) or ((g / count) shl 8) or (b / count)
                add(src[index(n - r)], -1); add(src[index(n + r + 1)], 1)
            }
        }
    }
    pass(pixels, tmp, true); pass(tmp, out, false)
    return out
}

/** Only the video backdrop is blurred. Dialog text, controls and input remain sharp.
 * Nothing is saved to disk, and callers disable snapshots in private/locked sessions.
 */
@Composable
internal fun LuminaPopupBackdrop(texture: TextureView?, amount: Int, playing: Boolean, modifier: Modifier) {
    if (texture == null || amount <= 0) return
    val density = LocalDensity.current.density
    var frame by remember(texture) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(texture, amount, density, playing) {
        while (true) {
            if (texture.isAvailable && texture.width > 0 && texture.height > 0) {
                val w = minOf(192, texture.width)
                val h = (w.toDouble() * texture.height / texture.width).toInt().coerceIn(1, 256)
                val bitmap = runCatching { texture.getBitmap(w, h) }.getOrNull()
                if (bitmap != null) {
                    val pixels = IntArray(w * h)
                    try { bitmap.getPixels(pixels, 0, w, 0, 0, w, h) } finally { bitmap.recycle() }
                    val r = (amount * density * w / texture.width).roundToInt().coerceIn(1, 32)
                    frame = withContext(Dispatchers.Default) {
                        val blurred = luminaBlurPixels(luminaBlurPixels(pixels, w, h, r), w, h, r)
                        Bitmap.createBitmap(blurred, w, h, Bitmap.Config.ARGB_8888)
                    }
                }
            }
            if (!playing && frame != null) break
            delay(220)
        }
    }
    frame?.let { Image(remember(it) { it.asImageBitmap() }, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = modifier) }
}

/** Shared tile padding keeps short labels and TalkBack targets usable at large text sizes. */
internal fun LazyGridScope.playbackTile(
    mark: Mark,
    label: String,
    enabled: Boolean = true,
    selected: Boolean? = null,
    onClick: () -> Unit,
) {
    item(key = label) {
        val colors = MaterialTheme.colorScheme
        val ink = colors.onSurface.copy(alpha = if (enabled) 1f else .38f)
        val emphasized = selected == true
        val action = if (selected == null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            else Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(13.dp),
            color = if (emphasized) colors.primary.copy(alpha = .18f) else ink.copy(alpha = .075f),
            border = BorderStroke(1.dp, if (emphasized) colors.primary else ink.copy(alpha = .14f)),
        ) {
            Column(
                Modifier.heightIn(min = 62.dp).then(action).padding(horizontal = 9.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LuminaMark(mark, if (emphasized) colors.primary else ink, Modifier.size(18.dp))
                Text(label, color = ink, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

internal fun LazyGridScope.playbackHeading(label: String) {
    item(key = "section:$label", span = { GridItemSpan(maxLineSpan) }) {
        Text(label, Modifier.padding(top = 5.dp).semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    }
}
