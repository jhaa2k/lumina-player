package com.lumina.player

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
    val accent: Int = 0, val tint: Int = 0,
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
    prefs.getInt("overlay_accent", 0), prefs.getInt("overlay_tint", 0).let { if (it == 0xFF171B1D.toInt()) 0 else it },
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
    val delays = listOf(0, 2, 3, 5, 8, 12)
    LuminaPropertyDropdown("Auto-hide delay", delays.map { if (it == 0) "Never" else "$it s" }, delays.indexOf(options.hideSeconds)) {
        onChange(options.copy(hideSeconds = delays[it]))
    }
    ControlSwitch("Tick marks on sliders", options.ticks) { onChange(options.copy(ticks = it)) }
    ControlSwitch("Compact transport", options.compact) { onChange(options.copy(compact = it)) }
    ControlSwitch("Show playback times", options.time) { onChange(options.copy(time = it)) }
    ControlSwitch("Show buffered timeline", options.buffered) { onChange(options.copy(buffered = it)) }
    ControlSwitch("Keep controls visible while paused", options.paused) { onChange(options.copy(paused = it)) }
    ControlSwitch("High contrast overlay", options.contrast) { onChange(options.copy(contrast = it)) }
    Text("Seek preview opacity (%)")
    Text("Playback icons and sliders float directly on video. This opacity is for the seek thumbnail and time preview.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LuminaRulerSlider(options.opacity.toFloat(), { onChange(options.copy(opacity = it.toInt())) }, valueRange = 0f..100f)
    ControlSwitch("Show skip buttons", options.skip) { onChange(options.copy(skip = it)) }
    ControlSwitch("Show remaining time", options.remaining) { onChange(options.copy(remaining = it)) }
    ControlSwitch("Show video filename", options.title) { onChange(options.copy(title = it)) }
    HorizontalDivider()
    Text("Seek preview corner radius (dp)")
    LuminaRulerSlider(options.radius.toFloat(), { onChange(options.copy(radius = it.toInt())) }, valueRange = 0f..40f)
    Text("Timeline thickness (dp)")
    LuminaRulerSlider(options.timeline.toFloat(), { onChange(options.copy(timeline = it.toInt())) }, valueRange = 1f..6f, steps = 4)
    Text("Timeline handle (dp)")
    LuminaRulerSlider(options.thumb.toFloat(), { onChange(options.copy(thumb = it.toInt())) }, valueRange = 3f..9f, steps = 5)
    if (LocalLuminaAppearance.current.follow) {
        Text("Player colors follow Appearance. Turn off theme matching there for independent colors.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
    val accentLabels = listOf("App theme", "Violet", "Ocean", "Amber", "Custom")
    LuminaPropertyDropdown("Player accent", accentLabels, if (options.accent < 0) 4 else options.accent) { i ->
        onChange(options.copy(accent = if (i == 4) options.accent.takeIf { it < 0 } ?: 0xFF8FE3FF.toInt() else i))
    }
    if (options.accent < 0) LuminaColorEditor(options.accent) { onChange(options.copy(accent = it)) }
    LuminaPropertyDropdown("Seek preview background", listOf("App theme", "Custom color"), if (options.tint == 0) 0 else 1) {
        onChange(options.copy(tint = if (it == 0) 0 else options.tint.takeIf { it != 0 } ?: 0xFF202539.toInt()))
    }
    if (options.tint != 0) LuminaColorEditor(options.tint) { onChange(options.copy(tint = it)) }
    }
    HorizontalDivider()
    LuminaPropertyDropdown("Quick launch shortcut 1", luminaQuickOptions.map(::luminaQuickLabel), luminaQuickOptions.indexOf(options.quick)) { i ->
        val label = luminaQuickOptions[i]
        onChange(options.copy(quick = label, quick2 = if (options.quick2 == label) "Off" else options.quick2))
    }
    LuminaPropertyDropdown("Quick launch shortcut 2", luminaQuickOptions.map(::luminaQuickLabel), luminaQuickOptions.indexOf(options.quick2),
        optionEnabled = { luminaQuickOptions[it] == "Off" || luminaQuickOptions[it] != options.quick }) {
        onChange(options.copy(quick2 = luminaQuickOptions[it]))
    }
    TextButton(onClick = { onChange(LuminaControlOptions(true, false, true, true, true, 3, false, popup = options.popup)) }) { Text("Reset player controls") }
}

internal val luminaQuickOptions = listOf("Off", "Captions", "Equalizer", "Audio", "Playback", "Picture", "Go to time", "Video info")

// Existing backup and preference IDs stay unchanged, but every entry point uses the same visible name.
internal fun luminaQuickLabel(key: String): String = when (key) {
    "Captions" -> "Subtitle tools"
    "Audio" -> "Audio tracks"
    "Playback" -> "Playback tools"
    "Picture" -> "Brightness and volume"
    "Video info" -> "Video information"
    else -> key
}
internal fun luminaActiveQuickTools(first: String, second: String): List<String> =
    listOf(first, second).distinct().filter { it in luminaQuickOptions && it != "Off" }

@Composable
private fun ControlSwitch(label: String, enabled: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(enabled, role = Role.Switch, onValueChange = update),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(enabled, onCheckedChange = null)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LuminaOverlayDialog(options: LuminaControlOptions, onChange: (LuminaControlOptions) -> Unit, onClose: () -> Unit) {
    var panel by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    LaunchedEffect(panel) { scroll.scrollTo(0) }
    LuminaAlertDialog(onDismissRequest = onClose, title = { Text("Customize player") }, text = {
        Column(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Controls", "Pop-ups").forEachIndexed { i, label -> FilterChip(panel == i, { panel = i }, { Text(label) }, modifier = Modifier.heightIn(min = 48.dp), border = null, colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, selectedContainerColor = MaterialTheme.colorScheme.primaryContainer)) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (panel == 0) LuminaOverlaySettings(options, onChange) else LuminaPopupPreferences(options.popup) { onChange(options.copy(popup = it)) }
            }
        }
    }, confirmButton = { TextButton(onClose) { Text("Done") } })
}

@Composable
internal fun LuminaPopupPreferences(style: LuminaPopupStyle, onChange: (LuminaPopupStyle) -> Unit) {
    Text("Player pop-up appearance", style = MaterialTheme.typography.titleMedium)
    Text("Applies to settings, subtitles, equalizer, audio tracks, rotation, playback tools and other player dialogs. Independent of the video controls.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val presets = listOf("Default" to LuminaPopupStyle(), "Glass" to LuminaPopupStyle(58, 16, 18, 20, 0xFF171B1D.toInt()),
        "Cinema" to LuminaPopupStyle(80, 8, 55, 16, 0xFF101512.toInt()), "Solid" to LuminaPopupStyle(100, 0, 35, 12, 0),
        "Clear" to LuminaPopupStyle(20, 0, 45, 12, 0xFF101512.toInt()))
    LuminaPropertyDropdown("Appearance presets", presets.map { it.first }, presets.indexOfFirst { it.second == style }) {
        onChange(presets[it].second)
    }
    Text("Panel opacity (%)")
    LuminaRulerSlider(style.opacity.toFloat(), { onChange(style.copy(opacity = it.toInt())) }, valueRange = 0f..100f)
    Text("Video backdrop blur (dp)")
    LuminaRulerSlider(style.blur.toFloat(), { onChange(style.copy(blur = it.toInt())) }, valueRange = 0f..24f)
    Text("Blur stays inside the pop-up. The rest of the video stays sharp. No frames are saved; off in private or locked sessions.", style = MaterialTheme.typography.bodySmall)
    Text("Background dim (%)")
    LuminaRulerSlider(style.dim.toFloat(), { onChange(style.copy(dim = it.toInt())) }, valueRange = 0f..100f)
    Text("Panel corner radius (dp)")
    LuminaRulerSlider(style.radius.toFloat(), { onChange(style.copy(radius = it.toInt())) }, valueRange = 0f..32f)
    if (LocalLuminaAppearance.current.follow) {
        Text("Pop-up colors follow Appearance. Turn off theme matching there for independent colors.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
    LuminaPropertyDropdown("Panel background", listOf("App theme", "Custom color"), if (style.tint == 0) 0 else 1) {
        onChange(style.copy(tint = if (it == 0) 0 else if (style.tint == 0) 0xFF171B1D.toInt() else style.tint))
    }
    if (style.tint != 0) LuminaColorEditor(style.tint) { onChange(style.copy(tint = it)) }
    val foregrounds = listOf("Auto", "Light", "Dark")
    LuminaPropertyDropdown("Text and icon color", foregrounds, foregrounds.indexOf(style.foreground)) {
        onChange(style.copy(foreground = foregrounds[it]))
    }
    }
    Text("Auto balances text and icon contrast. Very transparent overlays gain a readability scrim.", style = MaterialTheme.typography.bodySmall)
    var preview by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { preview = true }, modifier = Modifier.fillMaxWidth()) { Text("Preview pop-up") }
    if (preview) CompositionLocalProvider(LocalLuminaPopupStyle provides style) {
        LuminaAlertDialog(onDismissRequest = { preview = false }, title = { Text("Pop-up preview") },
            text = { Text("Panel opacity ${style.opacity}% · Blur ${style.blur} dp. Blur is visible inside the panel during playback.") },
            confirmButton = { TextButton(onClick = { preview = false }) { Text("Done") } })
    }
    TextButton(onClick = { onChange(LuminaPopupStyle()) }) { Text("Reset pop-up appearance") }
}
