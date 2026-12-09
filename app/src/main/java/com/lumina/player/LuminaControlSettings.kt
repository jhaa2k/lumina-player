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
)

internal fun SharedPreferences.saveLuminaControls(options: LuminaControlOptions) {
    edit().putBoolean("overlay_ticks", options.ticks).putBoolean("overlay_compact", options.compact)
        .putBoolean("overlay_time", options.time).putBoolean("overlay_buffered", options.buffered)
        .putBoolean("overlay_paused", options.paused).putInt("overlay_seconds", options.hideSeconds)
        .putBoolean("overlay_contrast", options.contrast).putInt("overlay_opacity", options.opacity).putString("overlay_quick", options.quick)
        .putInt("overlay_accent", options.accent).putInt("overlay_tint", options.tint)
        .putInt("overlay_blur", options.blur).putInt("overlay_radius", options.radius)
        .putBoolean("overlay_skip", options.skip).putBoolean("overlay_remaining", options.remaining).putBoolean("overlay_title", options.title)
        .putInt("overlay_line", options.timeline).putInt("overlay_thumb", options.thumb).putString("overlay_quick2", options.quick2).apply()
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
            FilterChip((if (options.accent < 0) 4 else options.accent) == i, { onChange(options.copy(accent = if (i == 4) 0xFFC7F4A8.toInt() else i)) }, { Text(label) })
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
    TextButton(onClick = { onChange(LuminaControlOptions(true, false, true, true, true, 3, false)) }) { Text("Reset player controls") }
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
    AlertDialog(onDismissRequest = onClose, title = { Text("Customize player") }, text = {
        Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
            LuminaOverlaySettings(options, onChange)
        }
    }, confirmButton = { TextButton(onClose) { Text("Done") } })
}
