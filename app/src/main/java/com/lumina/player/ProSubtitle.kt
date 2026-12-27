package com.lumina.player

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Color as NativeColor
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.text.Html
import android.text.Layout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material3.FilterChip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import kotlin.math.roundToInt

private const val PRO_SUBTITLE_MAX_BYTES = 4 * 1024 * 1024
internal const val PRO_SUBTITLE_MAX_OFFSET = 60_000
internal val luminaSubtitleSyncRanges = listOf(2_000, 10_000, PRO_SUBTITLE_MAX_OFFSET)
internal fun luminaSubtitleRange(offset: Int, preferred: Int): Int =
    luminaSubtitleSyncRanges.firstOrNull { it >= kotlin.math.abs(offset.coerceIn(-PRO_SUBTITLE_MAX_OFFSET, PRO_SUBTITLE_MAX_OFFSET)) && it >= preferred }
        ?: PRO_SUBTITLE_MAX_OFFSET
internal fun luminaSubtitleStep(range: Int): Int = when (range) { 2_000 -> 25; 10_000 -> 50; else -> 250 }

private val proSubtitleEncodings = listOf("Auto", "UTF-8", "UTF-16LE", "UTF-16BE", "windows-1252", "ISO-8859-1", "Shift_JIS", "GB18030")
private val proSubtitleFonts = listOf("System", "Serif", "Mono", "Condensed", "Rounded", "Custom")
private val proSubtitleColors = listOf("White", "Yellow", "Mint", "Cyan", "Custom")
private val proSubtitleAnchors = listOf("Bottom", "Top", "Custom")

private data class ProSubtitleLoad(val document: Uri, val charset: String, val delay: Int)
internal data class ProSubtitleStyle(
    val font: String = "System",
    val scale: Int = 100,
    val color: String = "White",
    val background: Int = 35,
    val anchor: String = "Bottom",
    val fraction: Int = 78,
    val outline: Boolean = true,
    val shadow: Boolean = false,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val customInk: Int = NativeColor.WHITE,
    val customBackground: Int = NativeColor.BLACK,
    val customEdge: Int = NativeColor.BLACK,
    val align: String = "Center", val textOpacity: Int = 100,
) {
    fun captionStyle(customTypeface: Typeface? = null): CaptionStyleCompat {
        val typeface = when (font) { "Serif" -> Typeface.SERIF; "Mono" -> Typeface.MONOSPACE; "Condensed" -> Typeface.create("sans-serif-condensed", 0); "Rounded" -> Typeface.create("sans-serif", 0); "Custom" -> customTypeface ?: Typeface.DEFAULT; else -> Typeface.DEFAULT }
        val weight = (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0)
        val ink = when (color) {
            "Yellow" -> 0xFFFFEB93.toInt()
            "Mint" -> 0xFFBFFFE0.toInt()
            "Cyan" -> 0xFFAEEEFF.toInt()
            "Custom" -> customInk
            else -> NativeColor.WHITE
        }
        return CaptionStyleCompat(
            (ink and 0xffffff) or ((textOpacity * 255 / 100) shl 24), (customBackground and 0xffffff) or ((background * 255 / 100) shl 24), NativeColor.TRANSPARENT,
            when { outline -> CaptionStyleCompat.EDGE_TYPE_OUTLINE; shadow -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW; else -> CaptionStyleCompat.EDGE_TYPE_NONE },
            customEdge, Typeface.create(typeface, weight),
        )
    }
}

private suspend fun proSubtitleRead(context: Context, uri: Uri, charset: String): ProSubtitleTrack = withContext(Dispatchers.IO) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Open a subtitle from the file picker." }
    val scope = currentCoroutineContext()
    val name = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "External subtitle"
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val output = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            scope.ensureActive()
            val count = input.read(chunk)
            if (count < 0) break
            require(output.size() + count <= PRO_SUBTITLE_MAX_BYTES) { "Subtitle files must be 4 MiB or smaller." }
            if (count > 0) output.write(chunk, 0, count)
        }
        output.toByteArray()
    } ?: error("The subtitle file is no longer available.")
    val detected = when {
        bytes.size >= 3 && bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte() -> "UTF-8"
        bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> "UTF-16LE"
        bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> "UTF-16BE"
        else -> "UTF-8"
    }
    val body = try {
        Charset.forName(if (charset == "Auto") detected else charset).newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    } catch (_: java.nio.charset.CharacterCodingException) {
        error("This file can't be read with $charset encoding. Choose another encoding and try again.")
    }
    proSubtitleParse(name, body, { text -> Html.fromHtml(text.replace("\n", "<br>"), Html.FROM_HTML_MODE_LEGACY).toString() }) { scope.ensureActive() }
}

private fun proSubtitleMediaKey(mediaUri: Uri?): String? {
    if (mediaUri == null) return null
    return "media_" + MessageDigest.getInstance("SHA-256").digest(mediaUri.toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProSubtitleControls(
    player: ExoPlayer,
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    mediaUri: Uri? = null,
    controlsAreVisible: Boolean = false,
    rememberTrack: Boolean = true,
    embeddedView: SubtitleView? = null,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("lumina_subtitle_tools", Context.MODE_PRIVATE) }
    val itemKey = remember(mediaUri, rememberTrack) { proSubtitleMediaKey(mediaUri).takeIf { rememberTrack } }
    var style by remember(prefs) { mutableStateOf(readLuminaSubtitleStyle(prefs)) }
    fun applyStyle(value: ProSubtitleStyle) {
        style = value
        writeLuminaSubtitleStyle(prefs, value)
    }
    var track by remember(player) { mutableStateOf<ProSubtitleTrack?>(null) }
    var document by remember(player) { mutableStateOf<Uri?>(null) }
    var candidate by remember(player) { mutableStateOf<Uri?>(null) }
    var encoding by remember(player) { mutableStateOf("Auto") }
    var documentEncoding by remember(player) { mutableStateOf("Auto") }
    var delayMs by remember(player) { mutableIntStateOf(0) }
    var delayInput by remember(player) { mutableStateOf("0") }
    var syncRange by remember(player) { mutableIntStateOf(2_000) }
    var pending by remember(player) { mutableStateOf<ProSubtitleLoad?>(null) }
    var loadIssue by remember(player) { mutableStateOf<String?>(null) }
    var persistIssue by remember(player) { mutableStateOf(false) }
    var position by remember(player) { mutableLongStateOf(player.currentPosition.coerceAtLeast(0)) }
    val active = track != null
    fun rememberDocument() {
        val selected = document ?: return
        val key = itemKey ?: return
        val granted = context.contentResolver.persistedUriPermissions.any { it.uri == selected && it.isReadPermission }
        persistIssue = !granted
        if (granted) prefs.edit().putString("${key}_uri", selected.toString())
            .putString("${key}_encoding", documentEncoding).putInt("${key}_delay", delayMs).apply()
    }
    fun setDelay(value: Int) {
        delayMs = value.coerceIn(-PRO_SUBTITLE_MAX_OFFSET, PRO_SUBTITLE_MAX_OFFSET)
        delayInput = delayMs.toString()
        syncRange = luminaSubtitleRange(delayMs, syncRange)
        rememberDocument()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            if (itemKey != null) runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            candidate = uri
            loadIssue = null
            pending = ProSubtitleLoad(uri, encoding, if (document == uri) delayMs else 0)
        }
    }
    LaunchedEffect(player, itemKey) {
        val key = itemKey ?: return@LaunchedEffect
        val saved = prefs.getString("${key}_uri", null)?.let(Uri::parse) ?: return@LaunchedEffect
        val charset = prefs.getString("${key}_encoding", "Auto").takeIf { it in proSubtitleEncodings } ?: "Auto"
        val offset = prefs.getInt("${key}_delay", 0).coerceIn(-PRO_SUBTITLE_MAX_OFFSET, PRO_SUBTITLE_MAX_OFFSET)
        candidate = saved
        pending = ProSubtitleLoad(saved, charset, offset)
    }
    LaunchedEffect(pending) {
        val job = pending ?: return@LaunchedEffect
        try {
            val parsed = proSubtitleRead(context, job.document, job.charset)
            if (pending != job) return@LaunchedEffect
            track = parsed
            document = job.document
            candidate = job.document
            encoding = job.charset
            documentEncoding = job.charset
            delayMs = job.delay
            syncRange = luminaSubtitleRange(delayMs, 2_000)
            delayInput = delayMs.toString()
            loadIssue = null
            rememberDocument()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: SecurityException) {
            loadIssue = "Lumina can't read this subtitle anymore. Reopen it from your files."
        } catch (invalid: IllegalArgumentException) {
            loadIssue = invalid.message ?: "This subtitle is not supported."
        } catch (invalid: IllegalStateException) {
            loadIssue = invalid.message ?: "This subtitle is not supported."
        } catch (_: Exception) {
            loadIssue = "Could not open the subtitle. Check the file or choose it again."
        }
        if (pending == job) pending = null
    }
    DisposableEffect(player, active) {
        if (!active) return@DisposableEffect onDispose {}
        val priorDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                position = player.currentPosition.coerceAtLeast(0)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            if (!priorDisabled) runCatching {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
            }
        }
    }
    LaunchedEffect(player, active) {
        if (!active) return@LaunchedEffect
        while (true) {
            if (player.isPlaying) position = player.currentPosition.coerceAtLeast(0)
            delay(if (player.isPlaying) 50L else 250L)
        }
    }
    val matched by remember(player) { derivedStateOf { track?.at(position - delayMs).orEmpty() } }
    val fontScale = LocalDensity.current.fontScale
    val customTypeface = rememberLuminaSubtitleTypeface(style.font)
    var embeddedCues by remember(player) { mutableStateOf(player.currentCues.cues) }
    DisposableEffect(player) {
        val listener = object : Player.Listener { override fun onCues(cueGroup: CueGroup) { embeddedCues = cueGroup.cues } }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val customEmbedded = !active && embeddedCues.isNotEmpty() && embeddedCues.all { it.text != null && it.bitmap == null }
    val replaceEmbedded = customEmbedded && (style.anchor != "Bottom" || style.align != "Center")
    DisposableEffect(embeddedView, active, replaceEmbedded) {
        val old = embeddedView?.visibility
        if (active || replaceEmbedded) embeddedView?.visibility = android.view.View.INVISIBLE
        onDispose { if (old != null) embeddedView?.visibility = old }
    }
    SideEffect {
        embeddedView?.let {
            it.setApplyEmbeddedStyles(false)
            it.setStyle(style.captionStyle(customTypeface))
            it.setFractionalTextSize((.047f * fontScale * style.scale / 100f).coerceIn(.016f, .16f))
            it.setBottomPaddingFraction(if (controlsAreVisible) .20f else .08f)
        }
    }
    if (active || replaceEmbedded) {
        val line = when (style.anchor) { "Top" -> .10f; "Custom" -> style.fraction / 100f; else -> if (controlsAreVisible) .72f else .92f }
        val text = if (active) matched else embeddedCues.joinToString("\n") { it.text.toString() }
        val cue = remember(text, line, style.anchor, style.align) {
            if (text.isEmpty()) emptyList()
            else listOf(Cue.Builder().setText(text).setTextAlignment(when (style.align) { "Left" -> Layout.Alignment.ALIGN_NORMAL; "Right" -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_CENTER })
                .setPosition(.5f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE).setSize(.90f)
                .setLine(line, Cue.LINE_TYPE_FRACTION)
                .setLineAnchor(if (style.anchor == "Top") Cue.ANCHOR_TYPE_START else Cue.ANCHOR_TYPE_END).build())
        }
        AndroidView(
            factory = { SubtitleView(it).apply { isClickable = false; isFocusable = false } },
            update = {
                it.setStyle(style.captionStyle(customTypeface))
                it.setFractionalTextSize((.047f * fontScale * style.scale / 100f).coerceIn(.016f, .16f))
                it.setCues(cue)
            },
            modifier = modifier.fillMaxSize().safeDrawingPadding(),
        )
    }

    if (visible) LuminaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Subtitle tools") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text("Local SRT, WebVTT, ASS and SSA. ASS/SSA uses Lumina styles; authored layout and animations aren’t retained. To use an embedded track, remove the external file first.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled = pending == null, onClick = {
                    picker.launch(arrayOf("*/*"))
                }) { Text("Choose subtitle file") }
                if (pending != null) Text("Reading subtitle…")
                track?.let { Text(it.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (persistIssue) Text("This file provider did not allow Lumina to remember the subtitle.", style = MaterialTheme.typography.bodySmall)
                loadIssue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (track != null || candidate != null) TextButton(onClick = {
                    track = null
                    document = null
                    candidate = null
                    pending = null
                    delayMs = 0
                    syncRange = 2_000
                    delayInput = "0"
                    persistIssue = false
                    loadIssue = null
                    itemKey?.let { key -> prefs.edit().remove("${key}_uri").remove("${key}_encoding").remove("${key}_delay").apply() }
                }) { Text("Remove external subtitles") }

                if (!active) {
                    Text("Embedded tracks", style = MaterialTheme.typography.titleSmall)
                    LuminaTrackOptions(player, C.TRACK_TYPE_TEXT)
                    HorizontalDivider()
                }
                ProSubtitleOptions("Encoding", encoding, proSubtitleEncodings) { selected ->
                    val chosen = candidate ?: document
                    encoding = selected
                    if (chosen != null) pending = ProSubtitleLoad(chosen, selected, delayMs)
                }
                Text("Subtitle timing", style = MaterialTheme.typography.titleSmall)
                if (!active) Text("Choose an external subtitle to adjust its timing. Embedded tracks keep their original timing.", style = MaterialTheme.typography.bodySmall)
                Text("Offset: ${if (delayMs > 0) "+" else ""}${delayMs} ms · positive shows captions later", style = MaterialTheme.typography.bodyMedium)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (amount in listOf(-250, -50, 50, 250)) {
                        TextButton(enabled = active, onClick = { setDelay(delayMs + amount) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (amount < 0) "−${-amount} ms" else "+$amount ms")
                        }
                    }
                    TextButton(enabled = active, onClick = { setDelay(0); syncRange = 2_000 }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Reset sync") }
                }
                Text("Adjustment range", style = MaterialTheme.typography.labelLarge)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    luminaSubtitleSyncRanges.forEach { range ->
                        FilterChip(selected = syncRange == range, onClick = { syncRange = range },
                            enabled = active && kotlin.math.abs(delayMs) <= range, label = { Text("±${range / 1000}s") },
                            modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                LuminaRulerSlider(
                    value = delayMs.toFloat(),
                    onValueChange = { val step = luminaSubtitleStep(syncRange); setDelay((it / step).roundToInt() * step) },
                    valueRange = -syncRange.toFloat()..syncRange.toFloat(), enabled = active,
                )
                val invalidOffset = delayInput.toIntOrNull()?.let { it !in -PRO_SUBTITLE_MAX_OFFSET..PRO_SUBTITLE_MAX_OFFSET } ?: true
                OutlinedTextField(
                    value = delayInput, onValueChange = { input ->
                        if (input.length <= 6) delayInput = input.filter { it.isDigit() || it == '-' }
                    }, enabled = active, singleLine = true,
                    label = { Text("Exact offset in ms") },
                    supportingText = { Text(if (invalidOffset) "Enter −60,000 to 60,000 ms" else "1 ms precision · −60,000 to 60,000") },
                    isError = active && invalidOffset,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(enabled = active && !invalidOffset && delayInput.toIntOrNull() != delayMs,
                    onClick = { delayInput.toIntOrNull()?.let { setDelay(it) } }) { Text("Apply exact offset") }
                if (active) Text(
                    if (matched.isEmpty()) "Preview: no cue at this time" else "Preview: $matched",
                    maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                )

                LuminaSubtitleAppearance(style, ::applyStyle)
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Done") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProSubtitleOptions(label: String, value: String, options: List<String>, onSelect: (String) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { option -> FilterChip(value == option, { onSelect(option) }, { Text(option) }, modifier = Modifier.heightIn(min = 48.dp)) }
    }
}

@Composable
private fun ProSubtitleSwitch(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

internal fun readLuminaSubtitleStyle(prefs: android.content.SharedPreferences): ProSubtitleStyle = ProSubtitleStyle(
            font = prefs.getString("font", "System").takeIf { it in proSubtitleFonts } ?: "System",
            scale = prefs.getInt("scale", 100).coerceIn(50, 200),
            color = prefs.getString("color", "White").takeIf { it in proSubtitleColors } ?: "White",
            background = prefs.getInt("background", 35).coerceIn(0, 100),
            anchor = prefs.getString("anchor", "Bottom").takeIf { it in proSubtitleAnchors } ?: "Bottom",
            fraction = prefs.getInt("fraction", 78).coerceIn(8, 85),
            outline = prefs.getBoolean("outline", true),
            shadow = prefs.getBoolean("shadow", false),
            bold = prefs.getBoolean("bold", false),
            italic = prefs.getBoolean("italic", false),
            customInk = prefs.getInt("custom_ink", NativeColor.WHITE),
            customBackground = prefs.getInt("custom_background", NativeColor.BLACK),
            customEdge = prefs.getInt("custom_edge", NativeColor.BLACK),
            align = prefs.getString("align", "Center")?.takeIf { it in listOf("Left", "Center", "Right") } ?: "Center",
            textOpacity = prefs.getInt("text_opacity", 100).coerceIn(10, 100),
        )

internal fun writeLuminaSubtitleStyle(prefs: android.content.SharedPreferences, value: ProSubtitleStyle) {
    prefs.edit().putString("font", value.font).putInt("scale", value.scale)
        .putString("color", value.color).putInt("background", value.background)
        .putString("anchor", value.anchor).putInt("fraction", value.fraction)
        .putBoolean("outline", value.outline).putBoolean("shadow", value.shadow)
        .putBoolean("bold", value.bold).putBoolean("italic", value.italic)
        .putInt("custom_ink", value.customInk).putInt("custom_background", value.customBackground)
        .putInt("custom_edge", value.customEdge).putString("align", value.align).putInt("text_opacity", value.textOpacity).apply()
}

@Composable
internal fun LuminaSubtitleAppearance(style: ProSubtitleStyle, onStyle: (ProSubtitleStyle) -> Unit) {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                val customTypeface = rememberLuminaSubtitleTypeface(style.font)
                var fontMessage by remember { mutableStateOf<String?>(null) }
                var importingFont by remember { mutableStateOf(false) }
                val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) scope.launch {
                        importingFont = true
                        try {
                            val name = importLuminaSubtitleFont(context, uri)
                            fontMessage = "Imported: $name"
                            onStyle(style.copy(font = "Custom"))
                        } catch (e: Exception) { fontMessage = e.message ?: "Unable to open font" }
                        finally { importingFont = false }
                    }
                }
                Text("Appearance", style = MaterialTheme.typography.titleSmall)
                AndroidView(factory = { SubtitleView(it) }, update = { preview ->
                    preview.setStyle(style.captionStyle(customTypeface))
                    preview.setFractionalTextSize((.15f * style.scale / 100f).coerceIn(.075f, .30f))
                    preview.setCues(listOf(Cue.Builder().setText("Lumina • Subtitle preview").setTextAlignment(when (style.align) { "Left" -> Layout.Alignment.ALIGN_NORMAL; "Right" -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_CENTER }).setSize(.90f).build()))
                }, modifier = Modifier.fillMaxWidth().height(100.dp).background(Color(0xFF29352E)))
                ProSubtitleOptions("Font", style.font, proSubtitleFonts) { onStyle(style.copy(font = it)) }
                TextButton(enabled = !importingFont, onClick = { fontPicker.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-opentype", "application/octet-stream")) }) { Text(if (importingFont) "Importing font…" else "Import custom TTF / OTF font") }
                fontMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (style.font == "Custom" && customTypeface == null) Text("Choose a local font file to use Custom.", style = MaterialTheme.typography.bodySmall)
                ProSubtitleOptions("Text color", style.color, proSubtitleColors) { onStyle(style.copy(color = it)) }
                if (style.color == "Custom") LuminaColorEditor(style.customInk) { onStyle(style.copy(customInk = it)) }
                var colorTarget by remember { mutableStateOf("") }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Background", "Edge").forEach { target -> FilterChip(colorTarget == target, { colorTarget = if (colorTarget == target) "" else target }, { Text(target + " color") }) }
                }
                if (colorTarget.isNotEmpty()) androidx.compose.runtime.key(colorTarget) {
                    LuminaColorEditor(if (colorTarget == "Background") style.customBackground else style.customEdge) {
                        onStyle(if (colorTarget == "Background") style.copy(customBackground = it) else style.copy(customEdge = it))
                    }
                }
                ProSubtitleOptions("Position", style.anchor, proSubtitleAnchors) { onStyle(style.copy(anchor = it)) }
                if (style.anchor == "Custom") {
                    Text("Position ${style.fraction}% from top")
                    LuminaRulerSlider(value = style.fraction.toFloat(), onValueChange = { onStyle(style.copy(fraction = it.roundToInt())) }, valueRange = 8f..85f)
                }
                ProSubtitleOptions("Alignment", style.align, listOf("Left", "Center", "Right")) { onStyle(style.copy(align = it)) }
                Text("Text opacity ${style.textOpacity}%")
                LuminaRulerSlider(style.textOpacity.toFloat(), { onStyle(style.copy(textOpacity = it.toInt())) }, valueRange = 10f..100f)
                Text("Size ${style.scale}%")
                LuminaRulerSlider(value = style.scale.toFloat(), onValueChange = {
                    onStyle(style.copy(scale = (it / 5).roundToInt() * 5))
                }, valueRange = 50f..200f, steps = 29)
                Text("Background ${style.background}%")
                LuminaRulerSlider(value = style.background.toFloat(), onValueChange = { onStyle(style.copy(background = it.roundToInt())) }, valueRange = 0f..100f)
                ProSubtitleSwitch("Bold", style.bold) { onStyle(style.copy(bold = it)) }
                ProSubtitleSwitch("Italic", style.italic) { onStyle(style.copy(italic = it)) }
                ProSubtitleSwitch("Outline", style.outline) { onStyle(style.copy(outline = it, shadow = if (it) false else style.shadow)) }
                ProSubtitleSwitch("Shadow", style.shadow) { onStyle(style.copy(shadow = it, outline = if (it) false else style.outline)) }
                TextButton(onClick = { onStyle(ProSubtitleStyle()) }) { Text("Reset appearance") }
}
