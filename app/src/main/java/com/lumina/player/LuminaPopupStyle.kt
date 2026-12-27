package com.lumina.player

import android.graphics.Bitmap
import android.view.TextureView
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.style.TextAlign
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalConfiguration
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
internal val LocalLuminaPlayerAccent = staticCompositionLocalOf<Color?> { null }
internal val LocalLuminaPopupStyle = staticCompositionLocalOf<LuminaPopupStyle?> { null }
internal class LuminaPopupHost {
    var openCount by mutableIntStateOf(0)
    var capture by mutableStateOf<LuminaPopupCapture?>(null)
}
internal data class LuminaPopupCapture(val texture: TextureView, val playing: Boolean)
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
private fun popupPalette(style: LuminaPopupStyle): LuminaOverlayPalette {
    val colors = MaterialTheme.colorScheme
    if (LocalLuminaAppearance.current.follow) return luminaThemeOverlay(colors, style.opacity / 100f, colors.surfaceContainerLow)
    val requested = LocalLuminaPlayerAccent.current ?: colors.primary
    if (style.tint == 0 && style.foreground == "Auto") return luminaThemeOverlay(colors.copy(primary = requested), style.opacity / 100f, colors.surfaceContainerLow)
    return luminaOverlayPalette(popupBackground(style), style.opacity / 100f, requested, style.foreground)
}

@Composable
private fun popupColors(style: LuminaPopupStyle): ColorScheme {
    val colors = MaterialTheme.colorScheme
    if (LocalLuminaAppearance.current.follow) return colors
    val palette = popupPalette(style)
    val ink = palette.ink
    val bg = palette.fill.copy(alpha = 1f)
    val dark = ink == Color.White
    val variant = androidx.compose.ui.graphics.lerp(bg, ink, .09f)
    val container = androidx.compose.ui.graphics.lerp(bg, ink, .06f)
    val error = luminaReadableAccent(colors.error, variant, 4.5f)
    val base = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        background = bg, onBackground = ink, surface = bg, onSurface = ink,
        surfaceVariant = variant, onSurfaceVariant = luminaReadableAccent(ink, variant),
        surfaceContainerLowest = bg, surfaceContainerLow = container, surfaceContainer = container,
        surfaceContainerHigh = variant, surfaceContainerHighest = variant,
        surfaceBright = variant, surfaceDim = bg, outline = luminaReadableAccent(ink, bg, 3f),
        outlineVariant = androidx.compose.ui.graphics.lerp(bg, ink, .25f),
        error = error, onError = luminaReadableInk(error))
    return luminaScheme(base, palette.accent, true)
}

@OptIn(ExperimentalLayoutApi::class)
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
    LuminaPopupPanel(onDismissRequest = onDismissRequest) {
        val ink = MaterialTheme.colorScheme.onSurface
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 2.dp, bottom = 6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).semantics { heading() }) {
                    ProvideTextStyle(MaterialTheme.typography.titleMedium) { title?.invoke() }
                }
                ActionMark(Mark.Close, "Close panel", ink, onDismissRequest)
            }
            if (text != null) {
                Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                }
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
}

/** All player panels dock on the right in landscape and at the bottom in portrait. */
@Composable
internal fun LuminaPopupPanel(
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    val style = LocalLuminaPopupStyle.current
    val colors = MaterialTheme.colorScheme
    val ink = if (style == null) colors.onSurface else popupPalette(style).ink
    val panelColors = if (style == null) colors else popupColors(style)
    val context = LocalContext.current
    val appearance = LocalLuminaAppearance.current
    if (style != null) LaunchedEffect(panelColors.primary, appearance) {
        playerDebug(context, "Theme popup mode=${appearance.mode} follow=${appearance.follow} app=${colors.primary.toArgb()} popup=${panelColors.primary.toArgb()}")
    }
    val side = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val placement = if (style == null) Alignment.Center else if (side) Alignment.CenterEnd else Alignment.BottomCenter
    val dismiss by rememberUpdatedState(onDismissRequest)
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PopupLifecycle()
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        LuminaSystemBars(dialogWindow, panelColors.background)
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            BoxWithConstraints(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = if (side) 12.dp else 8.dp, vertical = 8.dp),
                contentAlignment = placement,
            ) {
                val panelHeight = if (side || style == null) maxHeight.coerceAtMost(700.dp) else (maxHeight * .72f).coerceAtMost(620.dp)
                val largeText = LocalDensity.current.fontScale > 1.25f
                val panelWidth = if (side && style != null) {
                    (maxWidth * (if (largeText) .62f else .53f))
                        .coerceIn(232.dp, if (largeText) 440.dp else 360.dp).coerceAtMost(maxWidth)
                } else 600.dp.coerceAtMost(maxWidth)
                val tint = if (style == null) colors.surface else popupPalette(style).fill
                Surface(
                    Modifier.widthIn(max = panelWidth).fillMaxWidth().heightIn(max = panelHeight).luminaEnter(Unit),
                    shape = RoundedCornerShape((style?.radius ?: 20).dp),
                    color = Color.Transparent, contentColor = ink, tonalElevation = 0.dp,
                ) {
                    Box {
                        val capture = LocalLuminaPopupHost.current?.capture
                        if (style != null && capture != null && style.blur > 0 && style.opacity < 100) {
                            LuminaPopupBackdrop(capture.texture, style.blur, capture.playing, Modifier.matchParentSize())
                        }
                        Box(Modifier.matchParentSize().background(tint))
                        MaterialTheme(colorScheme = panelColors) {
                            CompositionLocalProvider(LocalContentColor provides ink) { content() }
                        }
                    }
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

/** A small video sample is drawn only inside the panel's rounded clip.
 * Nothing is saved to disk, and callers disable snapshots in private/locked sessions.
 */
@Composable
private fun LuminaPopupBackdrop(texture: TextureView?, amount: Int, playing: Boolean, modifier: Modifier) {
    if (texture == null || amount <= 0) return
    val density = LocalDensity.current.density
    var frame by remember(texture) { mutableStateOf<Bitmap?>(null) }
    var panelPosition by remember { mutableStateOf(Offset.Zero) }
    val view = LocalView.current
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
    val bitmap = frame
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    Canvas(modifier.onGloballyPositioned { panelPosition = it.positionInWindow() }) {
        if (image == null || texture.width <= 0 || texture.height <= 0) return@Canvas
        // Dialog and TextureView sit in different windows, so compare physical screen coordinates.
        val dialogScreen = IntArray(2).also(view::getLocationOnScreen)
        val dialogWindow = IntArray(2).also(view::getLocationInWindow)
        val videoScreen = IntArray(2).also(texture::getLocationOnScreen)
        val left = videoScreen[0] - (dialogScreen[0] - dialogWindow[0] + panelPosition.x)
        val top = videoScreen[1] - (dialogScreen[1] - dialogWindow[1] + panelPosition.y)
        drawImage(image, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize(texture.width, texture.height))
    }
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
        LuminaPanelTile(mark, label, enabled, selected, onClick = onClick)
    }
}

@Composable
internal fun LuminaPanelTile(
    mark: Mark,
    label: String,
    enabled: Boolean = true,
    selected: Boolean? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ink = colors.onSurface.copy(alpha = if (enabled) 1f else .38f)
    val emphasized = selected == true
    val action = if (selected == null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(13.dp),
        color = if (emphasized) colors.primaryContainer else colors.surfaceVariant,
    ) {
        Column(
            Modifier.heightIn(min = luminaTileHeight()).then(action).padding(horizontal = 6.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LuminaMark(mark, if (emphasized) colors.onPrimaryContainer else ink, Modifier.size(19.dp))
            Spacer(Modifier.height(3.dp))
            Text(label, color = if (emphasized && enabled) colors.onPrimaryContainer else ink, style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center)
        }
    }
}

internal fun LazyGridScope.playbackHeading(label: String) {
    item(key = "section:$label", span = { GridItemSpan(maxLineSpan) }) {
        Text(label, Modifier.padding(top = 5.dp).semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun luminaTileHeight() = (58f + (LocalConfiguration.current.fontScale - 1f).coerceAtLeast(0f) * 48f).dp

internal data class LuminaPanelOption(val mark: Mark, val label: String, val enabled: Boolean = true,
                                     val selected: Boolean? = null, val action: () -> Unit)

/** Balanced full-width rows: never reserve empty tile slots. Large text uses fewer columns. */
internal fun luminaPanelRowSizes(count: Int, maxColumns: Int): List<Int> {
    if (count <= 0) return emptyList()
    val columns = maxColumns.coerceIn(1, 4)
    val rows = (count + columns - 1) / columns
    val base = count / rows
    val extra = count % rows
    return List(rows) { index -> base + if (index < extra) 1 else 0 }
}

internal fun luminaPanelColumns(widthDp: Float, fontScale: Float): Int =
    ((widthDp + 6f) / (99f * fontScale.coerceAtLeast(1f) + 6f)).toInt().coerceIn(1, 4)

@Composable
internal fun LuminaPanelGrid(options: List<LuminaPanelOption>, modifier: Modifier = Modifier) {
    if (options.isEmpty()) return
    val fontScale = LocalConfiguration.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = luminaPanelColumns(maxWidth.value, fontScale)
        val rows = luminaPanelRowSizes(options.size, columns)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            var offset = 0
            for (size in rows) {
                val items = options.subList(offset, offset + size)
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (item in items) LuminaPanelTile(item.mark, item.label, item.enabled, item.selected,
                        modifier = Modifier.weight(1f).fillMaxHeight(), onClick = item.action)
                }
                offset += size
            }
        }
    }
}

@Composable
internal fun LuminaPanelSection(label: String, options: List<LuminaPanelOption>) {
    if (options.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Text(label, Modifier.padding(start = 10.dp, top = 6.dp, bottom = 1.dp).semantics { heading() },
        color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    // A single full-width row avoids squeezed icon/label stacks, especially in the
    // narrow landscape panel. Keep icons decorative and the complete row clickable.
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { option ->
            val selected = option.selected == true
            val ink = (if (selected) colors.onPrimaryContainer else colors.onSurface)
                .copy(alpha = if (option.enabled) 1f else .38f)
            val action = if (option.selected == null)
                Modifier.clickable(enabled = option.enabled, role = Role.Button, onClick = option.action)
            else Modifier.selectable(selected, enabled = option.enabled, role = Role.RadioButton, onClick = option.action)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .background(if (selected) colors.primaryContainer else Color.Transparent)
                .then(action).padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LuminaMark(option.mark, if (selected) ink else colors.primary.copy(alpha = if (option.enabled) 1f else .38f), Modifier.size(22.dp))
                Text(option.label, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.bodyMedium)
                if (selected) LuminaMark(Mark.Check, ink, Modifier.size(18.dp))
            }
        }
    }
}
