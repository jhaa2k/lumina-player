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
)

internal fun luminaControlOptions(prefs: SharedPreferences) = LuminaControlOptions(
    prefs.getBoolean("overlay_ticks", true),
    prefs.getBoolean("overlay_compact", false),
    prefs.getBoolean("overlay_time", true),
    prefs.getBoolean("overlay_buffered", true),
    prefs.getBoolean("overlay_paused", true),
    prefs.getInt("overlay_seconds", 3).coerceIn(2, 8),
    prefs.getBoolean("overlay_contrast", false),
    prefs.getInt("overlay_opacity", 80).coerceIn(0, 100),
    prefs.getString("overlay_quick", "Off") ?: "Off",
)

internal fun SharedPreferences.saveLuminaControls(options: LuminaControlOptions) {
    edit().putBoolean("overlay_ticks", options.ticks).putBoolean("overlay_compact", options.compact)
        .putBoolean("overlay_time", options.time).putBoolean("overlay_buffered", options.buffered)
        .putBoolean("overlay_paused", options.paused).putInt("overlay_seconds", options.hideSeconds)
        .putBoolean("overlay_contrast", options.contrast).putInt("overlay_opacity", options.opacity).putString("overlay_quick", options.quick).apply()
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
        listOf(2, 3, 5, 8).forEach { n ->
            FilterChip(options.hideSeconds == n, { onChange(options.copy(hideSeconds = n)) }, { Text("$n s") })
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
    Text("Quick launch shortcut")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Off", "Captions", "Equalizer", "Audio", "Playback").forEach { label ->
            FilterChip(options.quick == label, { onChange(options.copy(quick = label)) }, { Text(label) })
        }
    }
}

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
