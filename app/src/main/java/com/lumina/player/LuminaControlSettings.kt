package com.lumina.player

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal data class LuminaControlOptions(
    val ticks: Boolean, val compact: Boolean, val time: Boolean,
    val buffered: Boolean, val paused: Boolean, val hideSeconds: Int,
    val contrast: Boolean,
    val opacity: Int = 80, val quick: String = "Off",
    val accent: Int = 0, val tint: Int = 0xFF171B1D.toInt(),
    val blur: Int = 0, val radius: Int = 32, val skip: Boolean = true,
    val remaining: Boolean = false, val title: Boolean = true,
    val timeline: Int = 2, val thumb: Int = 4, val quick2: String = "Off",
    val popup: LuminaPopupStyle = LuminaPopupStyle(),
)

internal fun luminaControlOptions(prefs: SharedPreferences) = LuminaControlOptions(
    prefs.getBoolean("overlay_ticks", true),
    prefs.getBoolean("overlay_compact", false),
    prefs.getBoolean("overlay_time", true),
    prefs.getBoolean("overlay_buffered", true),
    prefs.getBoolean("overlay_paused", true),
    prefs.getInt("overlay_seconds", 3).takeIf { it in listOf(0, 2, 3, 5, 8, 12) } ?: 3,
    prefs.getBoolean("overlay_contrast", false),
    prefs.getInt("overlay_opacity", 80).coerceIn(0, 100),
    prefs.getString("overlay_quick", "Off") ?: "Off",
    prefs.getInt("overlay_accent", 0), prefs.getInt("overlay_tint", 0xFF171B1D.toInt()),
    prefs.getInt("overlay_blur", 0).coerceIn(0, 24), prefs.getInt("overlay_radius", 32).coerceIn(0, 40),
    prefs.getBoolean("overlay_skip", true), prefs.getBoolean("overlay_remaining", false), prefs.getBoolean("overlay_title", true),
    prefs.getInt("overlay_line", 2).coerceIn(1, 6), prefs.getInt("overlay_thumb", 4).coerceIn(3, 9),
    prefs.getString("overlay_quick2", "Off") ?: "Off",
    LuminaPopupStyle(prefs.getInt("popup_opacity", 92).coerceIn(0, 100), prefs.getInt("popup_blur", 0).coerceIn(0, 24),
        prefs.getInt("popup_dim", 35).coerceIn(0, 100), prefs.getInt("popup_radius", 20).coerceIn(0, 32), prefs.getInt("popup_tint", 0),
        prefs.getString("popup_foreground", "Auto")?.takeIf { it in listOf("Auto", "Light", "Dark") } ?: "Auto"),
)

internal fun SharedPreferences.saveLuminaControls(options: LuminaControlOptions) {
    edit().putBoolean("overlay_ticks", options.ticks).putBoolean("overlay_compact", options.compact)
        .putBoolean("overlay_time", options.time).putBoolean("overlay_buffered", options.buffered)
        .putBoolean("overlay_paused", options.paused).putInt("overlay_seconds", options.hideSeconds)
        .putBoolean("overlay_contrast", options.contrast).putInt("overlay_opacity", options.opacity).putString("overlay_quick", options.quick)
        .putInt("overlay_accent", options.accent).putInt("overlay_tint", options.tint)
        .putInt("overlay_blur", options.blur).putInt("overlay_radius", options.radius)
        .putBoolean("overlay_skip", options.skip).putBoolean("overlay_remaining", options.remaining).putBoolean("overlay_title", options.title)
        .putInt("overlay_line", options.timeline).putInt("overlay_thumb", options.thumb).putString("overlay_quick2", options.quick2)
        .putInt("popup_opacity", options.popup.opacity).putInt("popup_blur", options.popup.blur).putInt("popup_dim", options.popup.dim)
        .putInt("popup_radius", options.popup.radius).putInt("popup_tint", options.popup.tint).putString("popup_foreground", options.popup.foreground).apply()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LuminaOverlaySettings(
    options: LuminaControlOptions,
    onChange: (LuminaControlOptions) -> Unit,
) {
    Text("Player controls", style = MaterialTheme.typography.titleMedium)
    Text("Auto-hide delay", style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0, 2, 3, 5, 8, 12).forEach { n ->
            FilterChip(options.hideSeconds == n, { onChange(options.copy(hideSeconds = n)) }, { Text(if (n == 0) "Never" else "$n s") })
        }
    }
    ControlSwitch("Tick marks on sliders", options.ticks) { onChange(options.copy(ticks = it)) }
    ControlSwitch("Compact transport", options.compact) { onChange(options.copy(compact = it)) }
    ControlSwitch("Show playback times", options.time) { onChange(options.copy(time = it)) }
    ControlSwitch("Show buffered timeline", options.buffered) { onChange(options.copy(buffered = it)) }
    ControlSwitch("Keep controls visible while paused", options.paused) { onChange(options.copy(paused = it)) }
    ControlSwitch("High contrast overlay", options.contrast) { onChange(options.copy(contrast = it)) }
    Text("Overlay opacity · ${options.opacity}%")
    LuminaRulerSlider(options.opacity.toFloat(), { onChange(options.copy(opacity = it.toInt())) }, valueRange = 0f..100f)
    ControlSwitch("Show skip buttons", options.skip) { onChange(options.copy(skip = it)) }
    ControlSwitch("Show remaining time", options.remaining) { onChange(options.copy(remaining = it)) }
    ControlSwitch("Show video filename", options.title) { onChange(options.copy(title = it)) }
    HorizontalDivider()
    Text("Transport corner radius · ${options.radius} dp")
    LuminaRulerSlider(options.radius.toFloat(), { onChange(options.copy(radius = it.toInt())) }, valueRange = 0f..40f)
    Text("Timeline thickness · ${options.timeline} dp")
    LuminaRulerSlider(options.timeline.toFloat(), { onChange(options.copy(timeline = it.toInt())) }, valueRange = 1f..6f, steps = 4)
    Text("Timeline handle · ${options.thumb} dp")
    LuminaRulerSlider(options.thumb.toFloat(), { onChange(options.copy(thumb = it.toInt())) }, valueRange = 3f..9f, steps = 5)
    Text("Backdrop blur · ${options.blur} dp")
    if (android.os.Build.VERSION.SDK_INT >= 31) {
        LuminaRulerSlider(options.blur.toFloat(), { onChange(options.copy(blur = it.toInt())) }, valueRange = 0f..24f)
        Text("Experimental, low-resolution video backdrop. Off in private or locked sessions and high-contrast mode.", style = MaterialTheme.typography.bodySmall)
    } else Text("Backdrop blur requires Android 12+. Transparency still works.", style = MaterialTheme.typography.bodySmall)
    Text("Player accent")
    val accentLabels = listOf("App theme", "Violet", "Ocean", "Amber", "Custom")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        accentLabels.forEachIndexed { i, label ->
            FilterChip((if (options.accent < 0) 4 else options.accent) == i, { onChange(options.copy(accent = if (i == 4) options.accent.takeIf { it < 0 } ?: 0xFFC7F4A8.toInt() else i)) }, { Text(label) })
        }
    }
    if (options.accent < 0) LuminaColorEditor(options.accent) { onChange(options.copy(accent = it)) }
    var editTint by remember { mutableStateOf(false) }
    TextButton(onClick = { editTint = !editTint }) { Text(if (editTint) "Close overlay color" else "Overlay background color") }
    if (editTint) LuminaColorEditor(options.tint) { onChange(options.copy(tint = it)) }
    HorizontalDivider()
    Text("Quick launch shortcut 1")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        luminaQuickOptions.forEach { label ->
            FilterChip(options.quick == label, { onChange(options.copy(quick = label, quick2 = if (options.quick2 == label) "Off" else options.quick2)) }, { Text(label) })
        }
    }
    Text("Quick launch shortcut 2")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        luminaQuickOptions.forEach { label -> FilterChip(options.quick2 == label, { onChange(options.copy(quick2 = label)) }, { Text(label) }, enabled = label == "Off" || label != options.quick) }
    }
    TextButton(onClick = { onChange(LuminaControlOptions(true, false, true, true, true, 3, false, popup = options.popup)) }) { Text("Reset player controls") }
}

internal val luminaQuickOptions = listOf("Off", "Captions", "Equalizer", "Audio", "Playback", "Picture", "Go to time", "Video info")

@Composable
private fun ControlSwitch(label: String, enabled: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(enabled, role = Role.Switch, onValueChange = update),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(enabled, onCheckedChange = null)
    }
}

@Composable
internal fun LuminaOverlayDialog(options: LuminaControlOptions, onChange: (LuminaControlOptions) -> Unit, onClose: () -> Unit) {
    var panel by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    LaunchedEffect(panel) { scroll.scrollTo(0) }
    LuminaAlertDialog(onDismissRequest = onClose, title = { Text("Customize player") }, text = {
        Column(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Controls", "Pop-ups").forEachIndexed { i, label -> FilterChip(panel == i, { panel = i }, { Text(label) }) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (panel == 0) LuminaOverlaySettings(options, onChange) else LuminaPopupPreferences(options.popup) { onChange(options.copy(popup = it)) }
            }
        }
    }, confirmButton = { TextButton(onClose) { Text("Done") } })
}

@Composable
internal fun LuminaPopupPreferences(style: LuminaPopupStyle, onChange: (LuminaPopupStyle) -> Unit) {
    Text("Player pop-up appearance", style = MaterialTheme.typography.titleMedium)
    Text("Applies to settings, subtitles, equalizer, audio tracks, rotation, playback tools and other player dialogs. Independent of the video controls.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("Appearance presets", style = MaterialTheme.typography.labelLarge)
    val presets = listOf("Default" to LuminaPopupStyle(), "Glass" to LuminaPopupStyle(58, 16, 18, 20, 0xFF171B1D.toInt()),
        "Cinema" to LuminaPopupStyle(80, 8, 55, 16, 0xFF101512.toInt()), "Solid" to LuminaPopupStyle(100, 0, 35, 12, 0),
        "Clear" to LuminaPopupStyle(20, 0, 45, 12, 0xFF101512.toInt()))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEach { (label, preset) -> FilterChip(style == preset, { onChange(preset) }, { Text(label) }) }
    }
    Text("Panel opacity · ${style.opacity}%")
    LuminaRulerSlider(style.opacity.toFloat(), { onChange(style.copy(opacity = it.toInt())) }, valueRange = 0f..100f)
    Text("Video backdrop blur · ${style.blur} dp")
    LuminaRulerSlider(style.blur.toFloat(), { onChange(style.copy(blur = it.toInt())) }, valueRange = 0f..24f)
    Text("Low-resolution live video blur; off during incognito or app lock. No video frames are saved.", style = MaterialTheme.typography.bodySmall)
    Text("Background dim · ${style.dim}%")
    LuminaRulerSlider(style.dim.toFloat(), { onChange(style.copy(dim = it.toInt())) }, valueRange = 0f..100f)
    Text("Panel corner radius · ${style.radius} dp")
    LuminaRulerSlider(style.radius.toFloat(), { onChange(style.copy(radius = it.toInt())) }, valueRange = 0f..32f)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(style.tint == 0, { onChange(style.copy(tint = 0)) }, { Text("App theme") })
        FilterChip(style.tint != 0, { onChange(style.copy(tint = if (style.tint == 0) 0xFF171B1D.toInt() else style.tint)) }, { Text("Custom color") })
    }
    if (style.tint != 0) LuminaColorEditor(style.tint) { onChange(style.copy(tint = it)) }
    Text("Text and icon color", style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Auto", "Light", "Dark").forEach { mode -> FilterChip(style.foreground == mode, { onChange(style.copy(foreground = mode)) }, { Text(mode) }) }
    }
    Text("Auto adjusts to solid panel colors. For transparent panels choose a readable text color.", style = MaterialTheme.typography.bodySmall)
    var preview by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { preview = true }, modifier = Modifier.fillMaxWidth()) { Text("Preview pop-up") }
    if (preview) CompositionLocalProvider(LocalLuminaPopupStyle provides style) {
        LuminaAlertDialog(onDismissRequest = { preview = false }, title = { Text("Pop-up preview") },
            text = { Text("Panel opacity ${style.opacity}% · Blur ${style.blur} dp. Video blur is visible during playback.") },
            confirmButton = { TextButton(onClick = { preview = false }) { Text("Done") } })
    }
    TextButton(onClick = { onChange(LuminaPopupStyle()) }) { Text("Reset pop-up appearance") }
}
