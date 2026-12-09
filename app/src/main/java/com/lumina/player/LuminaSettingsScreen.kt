package com.lumina.player

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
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
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf("") }
    var generation by remember { mutableIntStateOf(0) }
    val current = LuminaPage.values().firstOrNull { it.name == category }
    fun refresh() { generation++; onChanged() }
    fun string(key: String, value: String) { prefs.edit().putString(key, value).apply(); refresh() }
    fun flag(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply(); refresh() }
    fun number(key: String, value: Int) { prefs.edit().putInt(key, value).apply(); refresh() }
    val close = { if (current == null) onBack() else category = null }
    BackHandler(onBack = close)
    val colors = MaterialTheme.colorScheme
    val scrollStates = rememberSaveableStateHolder()
    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 800.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionMark(Mark.Back, if (current == null) "Back from settings" else "Back to settings", colors.onSurface, close)
                Text(current?.title ?: "Settings", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).padding(end = 8.dp).semantics { heading() })
            }
            scrollStates.SaveableStateProvider(current?.name ?: "root") {
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    @Suppress("UNUSED_VARIABLE") val refreshToken = generation
                    when (current) {
                        null -> LuminaSettingsHub { category = it.name }

                        LuminaPage.Appearance -> LuminaSection {
                            LuminaChoices("Theme", listOf("System", "Light", "Dark"), mode, setMode)
                            val accents = listOf("Meadow", "Violet", "Ocean", "Amber")
                            LuminaChoices("Accent", accents, prefs.getInt("appearance_accent", 0)) { number("appearance_accent", it) }
                        }
                        LuminaPage.Playback -> LuminaSection {
                            val rotations = listOf(ProScreenMode.Auto, ProScreenMode.Device, ProScreenMode.Portrait, ProScreenMode.LandscapeLeft, ProScreenMode.LandscapeRight)
                            LuminaChoices("Screen rotation default", rotations.map { it.label },
                                rotations.indexOfFirst { it.name == prefs.getString("screen_default", "Auto") }.coerceAtLeast(0)) {
                                string("screen_default", rotations[it].name)
                            }
                            val frames = ProFrameMode.values()
                            LuminaChoices("Video framing", frames.map { it.label },
                                frames.indexOfFirst { it.name == prefs.getString("player_fit", "Fit") }.coerceAtLeast(0)) {
                                string("player_fit", frames[it].name)
                            }
                            val modes = listOf("Last", "Start", "Ask")
                            LuminaChoices("Resume", listOf("Last position", "Start over", "Ask"),
                                modes.indexOf(prefs.getString("pro_resume_mode", "Last")).coerceAtLeast(0)) { string("pro_resume_mode", modes[it]) }
                            val speeds = listOf(50, 75, 100, 125, 150, 200)
                            LuminaChoices("Default playback speed", listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"),
                                speeds.indexOf(prefs.getInt("player_speed", 100)).takeIf { it >= 0 } ?: 2) { number("player_speed", speeds[it]) }
                            LuminaToggle("Auto-play next", prefs.getBoolean("pro_autonext", true)) { flag("pro_autonext", it) }
                            LuminaToggle("Remember each video's angle", prefs.getBoolean("pro_remember_angle", true)) { flag("pro_remember_angle", it) }
                        }
                        LuminaPage.Controls -> LuminaSection {
                            LuminaOverlaySettings(luminaControlOptions(prefs)) {
                                prefs.saveLuminaControls(it)
                                refresh()
                            }
                            LuminaSettingAction("Gestures & sensitivity") { sheet = "gestures" }
                        }
                        LuminaPage.Audio -> LuminaSection {
                            LuminaSettingAction("Equalizer") { sheet = "equalizer" }
                            LuminaToggle("Fade out with sleep timer", prefs.getBoolean("pro_sleep_fade", true)) { flag("pro_sleep_fade", it) }
                        }
                        LuminaPage.Library -> LuminaSection {
                            LuminaChoices("Layout", listOf("List", "Grid"), if (grid) 1 else 0) { setGrid(it == 1) }
                            val sorts = listOf("Recent", "Name", "Longest")
                            LuminaChoices("Default sort", listOf("Newest", "A to Z", "Longest"),
                                sorts.indexOf(prefs.getString("library_sort", "Recent")).coerceAtLeast(0)) { string("library_sort", sorts[it]) }
                            LuminaToggle("Show folder under file names", prefs.getBoolean("library_show_folder", true)) { flag("library_show_folder", it) }
                            LuminaToggle("Show file thumbnails", prefs.getBoolean("library_thumbnails", true)) { flag("library_thumbnails", it) }
                            LuminaSettingAction("Manage folders", onClick = onFolders)
                            if (canScan) LuminaSettingAction("Rescan device videos", onClick = onScan)
                        }
                        LuminaPage.Captions -> LuminaSection {
                            LuminaCaptionPreferences()
                        }
                        LuminaPage.Privacy -> LuminaSection {
                            LuminaToggle("Incognito", incognito) { onIncognito() }
                            LuminaSettingAction(if (appLockEnabled) "Turn off app lock" else "Set up app lock", onClick = toggleLock)
                            if (appLockEnabled) LuminaSettingAction("Lock app now", onClick = lockNow)
                            LuminaSettingAction("Settings backup and reset") { sheet = "backup" }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
    when (sheet) {
        "gestures" -> ProGestureSettingsDialog(onDismiss = { sheet = "" }, onApplied = {}, queueAvailable = true)
        "equalizer" -> LuminaEqualizerSheet { sheet = "" }
        "backup" -> ProSettingsDialog(onDismiss = { sheet = "" }, onApplied = ::refresh)
    }
}

private enum class LuminaPage(val title: String, val detail: String, val icon: Mark) {
    Appearance("Appearance", "Theme and accent colors", Mark.Brightness),
    Playback("Playback", "Rotation, fit and resume", Mark.Play),
    Controls("Player controls", "Timeline, overlay and gestures", Mark.Settings),
    Audio("Audio", "Equalizer and sleep fade", Mark.Equalizer),
    Library("Library & files", "Layout, thumbnails and folders", Mark.Folder),
    Captions("Captions", "Subtitle font and contrast", Mark.Captions),
    Privacy("Privacy & data", "App lock, incognito and backup", Mark.Lock),
}

@Composable
private fun LuminaSettingsHub(onOpen: (LuminaPage) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(22.dp), color = colors.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("LUMINA  /  OFFLINE", style = MaterialTheme.typography.labelMedium, color = colors.onPrimaryContainer)
            Text("Make Lumina yours", style = MaterialTheme.typography.headlineMedium, color = colors.onPrimaryContainer)
            Text("Pick a category. Changes save as you go.", style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Two cards only when there is enough room for their labels; larger text stays single-column.
        val twoColumns = maxWidth >= 590.dp && LocalDensity.current.fontScale <= 1.25f
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (twoColumns) {
                LuminaPage.values().toList().chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        pair.forEach { entry ->
                            LuminaCategoryTile(entry, Modifier.weight(1f)) { onOpen(entry) }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else LuminaPage.values().forEach { entry ->
                LuminaCategoryTile(entry, Modifier.fillMaxWidth()) { onOpen(entry) }
            }
        }
    }
}

@Composable
private fun LuminaCategoryTile(entry: LuminaPage, modifier: Modifier, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen, modifier = modifier.clearAndSetSemantics {
            contentDescription = entry.title
            role = Role.Button
            onClick { onOpen(); true }
        },
        color = colors.surface, shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(Modifier.heightIn(min = 76.dp).padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(shape = RoundedCornerShape(12.dp), color = colors.primaryContainer) {
                Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                    LuminaMark(entry.icon, colors.onPrimaryContainer)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium)
                Text(entry.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            LuminaMark(Mark.ChevronRight, colors.onSurfaceVariant, Modifier.size(16.dp))
        }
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
private fun LuminaSection(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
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
private fun LuminaCaptionPreferences() {
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("lumina_subtitle_tools", 0)
    val colors = listOf("White", "Yellow", "Mint", "Cyan")
    val fonts = listOf("System", "Serif", "Mono")
    var color by remember { mutableIntStateOf(colors.indexOf(prefs.getString("color", "White")).coerceAtLeast(0)) }
    var font by remember { mutableIntStateOf(fonts.indexOf(prefs.getString("font", "System")).coerceAtLeast(0)) }
    var size by remember { mutableIntStateOf(prefs.getInt("scale", 100).coerceIn(50, 200)) }
    var background by remember { mutableIntStateOf(prefs.getInt("background", 35).coerceIn(0, 100)) }
    var outline by remember { mutableStateOf(prefs.getBoolean("outline", true)) }
    Text("Subtitle appearance", style = MaterialTheme.typography.titleMedium)
            LuminaChoices("Font", fonts, font) { font = it; prefs.edit().putString("font", fonts[it]).apply() }
            LuminaChoices("Color", colors, color) { color = it; prefs.edit().putString("color", colors[it]).apply() }
            Text("Text size · $size%")
            LuminaRulerSlider(size.toFloat(), { size = it.toInt() }, valueRange = 50f..200f,
                onValueChangeFinished = { prefs.edit().putInt("scale", size).apply() })
            Text("Background · $background%")
            LuminaRulerSlider(background.toFloat(), { background = it.toInt() }, valueRange = 0f..100f,
                onValueChangeFinished = { prefs.edit().putInt("background", background).apply() })
            LuminaToggle("Outline", outline) { outline = it; prefs.edit().putBoolean("outline", it).apply() }
}
