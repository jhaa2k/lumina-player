package com.lumina.player

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LuminaSettingsScreen(
    prefs: SharedPreferences,
    mode: Int, setMode: (Int) -> Unit,
    grid: Boolean, setGrid: (Boolean) -> Unit,
    incognito: Boolean, onIncognito: () -> Unit,
    appLockEnabled: Boolean, toggleLock: () -> Unit, lockNow: () -> Unit,
    onFolders: () -> Unit, onScan: () -> Unit, canScan: Boolean,
    onChanged: () -> Unit, onBack: () -> Unit,
) {
    var page by remember { mutableStateOf("") }
    var generation by remember { mutableIntStateOf(0) }
    fun refresh() { generation++; onChanged() }
    fun string(key: String, value: String) { prefs.edit().putString(key, value).apply(); refresh() }
    fun flag(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply(); refresh() }
    fun number(key: String, value: Int) { prefs.edit().putInt(key, value).apply(); refresh() }
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 660.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionMark(Mark.Back, "Back from settings", colors.onSurface, onBack)
                Text("Settings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Make Lumina yours", style = MaterialTheme.typography.headlineMedium)
                Text("Changes apply as you make them. Playback defaults apply the next time you open a video.", color = colors.onSurfaceVariant)
                key(generation) {
                    LuminaSettingCard("Appearance", Mark.Settings) {
                        LuminaChoices("Theme", listOf("System", "Light", "Dark"), mode, setMode)
                        val accents = listOf("Meadow", "Violet", "Ocean", "Amber")
                        LuminaChoices("Accent", accents, prefs.getInt("appearance_accent", 0)) { number("appearance_accent", it) }
                    }
                    LuminaSettingCard("Player", Mark.Play) {
                        val rotations = listOf(ProScreenMode.Auto, ProScreenMode.Portrait, ProScreenMode.LandscapeLeft, ProScreenMode.LandscapeRight)
                        LuminaChoices("Screen rotation default", rotations.map { it.label },
                            rotations.indexOfFirst { it.name == prefs.getString("screen_default", "Auto") }.coerceAtLeast(0)) {
                            string("screen_default", rotations[it].name)
                        }
                        val frames = ProFrameMode.values()
                        LuminaChoices("Video framing", frames.map { it.label },
                            frames.indexOfFirst { it.name == prefs.getString("player_fit", "Fit") }.coerceAtLeast(0)) {
                            string("player_fit", frames[it].name)
                        }
                        val seconds = listOf(2, 3, 5, 8)
                        LuminaChoices("Hide controls after", seconds.map { "$it s" },
                            seconds.indexOf(prefs.getInt("overlay_seconds", 3)).takeIf { it >= 0 } ?: 1) { number("overlay_seconds", seconds[it]) }
                        LuminaToggle("High contrast player controls", prefs.getBoolean("overlay_contrast", false)) { flag("overlay_contrast", it) }
                        val modes = listOf("Last", "Start", "Ask")
                        LuminaChoices("Resume", listOf("Last position", "Start over", "Ask"),
                            modes.indexOf(prefs.getString("pro_resume_mode", "Last")).coerceAtLeast(0)) { string("pro_resume_mode", modes[it]) }
                        val speeds = listOf(50, 75, 100, 125, 150, 200)
                        LuminaChoices("Default playback speed", listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"),
                            speeds.indexOf(prefs.getInt("player_speed", 100)).takeIf { it >= 0 } ?: 2) { number("player_speed", speeds[it]) }
                        LuminaToggle("Auto-play next", prefs.getBoolean("pro_autonext", true)) { flag("pro_autonext", it) }
                        LuminaToggle("Remember each video's angle", prefs.getBoolean("pro_remember_angle", true)) { flag("pro_remember_angle", it) }
                        LuminaSettingAction("Gestures & sensitivity") { page = "gestures" }
                    }
                    LuminaSettingCard("Audio", Mark.Equalizer) {
                        LuminaSettingAction("Equalizer") { page = "equalizer" }
                        LuminaToggle("Fade out with sleep timer", prefs.getBoolean("pro_sleep_fade", true)) { flag("pro_sleep_fade", it) }
                    }
                    LuminaSettingCard("Library & files", Mark.Folder) {
                        LuminaChoices("Layout", listOf("List", "Grid"), if (grid) 1 else 0) { setGrid(it == 1) }
                        val sorts = listOf("Recent", "Name", "Longest")
                        LuminaChoices("Default sort", listOf("Newest", "A to Z", "Longest"),
                            sorts.indexOf(prefs.getString("library_sort", "Recent")).coerceAtLeast(0)) { string("library_sort", sorts[it]) }
                        LuminaToggle("Show folder under file names", prefs.getBoolean("library_show_folder", true)) { flag("library_show_folder", it) }
                        LuminaToggle("Show file thumbnails", prefs.getBoolean("library_thumbnails", true)) { flag("library_thumbnails", it) }
                        LuminaSettingAction("Manage folders", onClick = onFolders)
                        if (canScan) LuminaSettingAction("Rescan device videos", onClick = onScan)
                    }
                    LuminaSettingCard("Captions & streaming", Mark.Captions) {
                        LuminaSettingAction("Subtitle appearance") { page = "captions" }
                        LuminaSettingAction("Stream buffer & retry") { page = "network" }
                    }
                    LuminaSettingCard("Privacy & data", Mark.Lock) {
                        LuminaToggle("Incognito", incognito) { onIncognito() }
                        LuminaSettingAction(if (appLockEnabled) "Turn off app lock" else "Set up app lock", onClick = toggleLock)
                        if (appLockEnabled) LuminaSettingAction("Lock app now", onClick = lockNow)
                        LuminaSettingAction("Settings backup and reset") { page = "backup" }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    when (page) {
        "gestures" -> ProGestureSettingsDialog(onDismiss = { page = "" }, onApplied = {}, queueAvailable = true)
        "equalizer" -> LuminaEqualizerSheet { page = "" }
        "backup" -> ProSettingsDialog(onDismiss = { page = "" }, onApplied = ::refresh)
        "network" -> LuminaNetworkPreferences { page = "" }
        "captions" -> LuminaCaptionPreferences { page = "" }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LuminaChoices(title: String, labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { index, label ->
            FilterChip(selected == index, { choose(index) }, { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
}

@Composable
private fun LuminaSettingCard(title: String, mark: Mark, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = colors.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LuminaMark(mark, colors.primary)
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            }
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}

@Composable
private fun LuminaToggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(value, onCheckedChange = null)
    }
}

@Composable
private fun LuminaSettingAction(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        LuminaMark(Mark.ChevronRight, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LuminaNetworkPreferences(onClose: () -> Unit) {
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("lumina_network_v1", 0)
    val buffers = listOf("AUTO", "LOW", "MEDIUM", "HIGH")
    var selected by remember { mutableIntStateOf(buffers.indexOf(prefs.getString("buffer", "AUTO")).coerceAtLeast(0)) }
    var retry by remember { mutableStateOf(prefs.getBoolean("retry", true)) }
    var history by remember { mutableStateOf(prefs.getBoolean("history", true)) }
    AlertDialog(onDismissRequest = onClose, title = { Text("Streaming") }, text = {
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            LuminaChoices("Buffer", listOf("Auto", "Low", "Medium", "High"), selected) {
                selected = it; prefs.edit().putString("buffer", buffers[it]).apply()
            }
            LuminaToggle("Retry temporary errors", retry) { retry = it; prefs.edit().putBoolean("retry", it).apply() }
            LuminaToggle("Remember secure streams", history) { history = it; prefs.edit().putBoolean("history", it).apply() }
        }
    }, confirmButton = { TextButton(onClose) { Text("Done") } })
}

@Composable
private fun LuminaCaptionPreferences(onClose: () -> Unit) {
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("lumina_subtitle_tools", 0)
    val colors = listOf("White", "Yellow", "Mint", "Cyan")
    val fonts = listOf("System", "Serif", "Mono")
    var color by remember { mutableIntStateOf(colors.indexOf(prefs.getString("color", "White")).coerceAtLeast(0)) }
    var font by remember { mutableIntStateOf(fonts.indexOf(prefs.getString("font", "System")).coerceAtLeast(0)) }
    var size by remember { mutableIntStateOf(prefs.getInt("scale", 100).coerceIn(50, 200)) }
    var background by remember { mutableIntStateOf(prefs.getInt("background", 35).coerceIn(0, 100)) }
    var outline by remember { mutableStateOf(prefs.getBoolean("outline", true)) }
    AlertDialog(onDismissRequest = onClose, title = { Text("Subtitle appearance") }, text = {
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
            LuminaChoices("Font", fonts, font) { font = it; prefs.edit().putString("font", fonts[it]).apply() }
            LuminaChoices("Color", colors, color) { color = it; prefs.edit().putString("color", colors[it]).apply() }
            Text("Text size · $size%")
            Slider(size.toFloat(), { size = it.toInt() }, valueRange = 50f..200f,
                onValueChangeFinished = { prefs.edit().putInt("scale", size).apply() })
            Text("Background · $background%")
            Slider(background.toFloat(), { background = it.toInt() }, valueRange = 0f..100f,
                onValueChangeFinished = { prefs.edit().putInt("background", background).apply() })
            LuminaToggle("Outline", outline) { outline = it; prefs.edit().putBoolean("outline", it).apply() }
        }
    }, confirmButton = { TextButton(onClose) { Text("Done") } })
}
