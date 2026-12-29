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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LuminaSettingsScreen(
    prefs: SharedPreferences,
    mode: Int, setMode: (Int) -> Unit,
    incognito: Boolean, onIncognito: () -> Unit,
    appLockEnabled: Boolean, toggleLock: () -> Unit, lockNow: () -> Unit,
    onChanged: () -> Unit, onBack: () -> Unit, onLibrary: () -> Unit,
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
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (current != null) ActionMark(Mark.Back, "Back to settings", colors.onSurface, close)
                else Spacer(Modifier.width(8.dp))
                Text(current?.title ?: "Settings", color = colors.onBackground,
                    style = if (current == null) MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp) else MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).padding(end = 8.dp).semantics { heading() })
            }
            if (current != null) HorizontalDivider(color = colors.outlineVariant.copy(alpha = .6f))
            scrollStates.SaveableStateProvider(current?.name ?: "root") {
                Column(Modifier.fillMaxWidth().weight(1f).luminaEnter(current?.name ?: "root").verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    @Suppress("UNUSED_VARIABLE") val refreshToken = generation
                    when (current) {
                        null -> LuminaSettingsHub(mode, prefs, setMode, onChanged, onOpen = { category = it.name })

                        LuminaPage.Appearance -> LuminaSection {
                            LuminaChoices("Theme", listOf("System", "Light", "Dark", "AMOLED"), mode, setMode)
                            val motionModes = listOf("Smooth", "Fast", "Off")
                            LuminaChoices("UI transitions", motionModes, motionModes.indexOf(prefs.getString("ui_motion", "Smooth")).coerceAtLeast(0)) { string("ui_motion", motionModes[it]) }
                            Text("Fast reduces animation time; Off disables Lumina custom transitions.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            val accents = listOf("Lime", "Violet", "Ocean", "Amber", "Custom")
                            val selected = prefs.getInt("appearance_accent", 0)
                            LuminaChoices("Accent", accents, if (selected < 0) 4 else selected) {
                                number("appearance_accent", if (it == 4) prefs.getInt("appearance_custom", 0xFF8FE3FF.toInt()) else it)
                            }
                            LuminaToggle("Match player & pop-ups to theme", prefs.getBoolean("appearance_follow_player", true)) { flag("appearance_follow_player", it) }
                            Text("On by default. Custom player and panel colors are preserved when matching is off.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            if (selected < 0) LuminaColorEditor(selected) { value ->
                                prefs.edit().putInt("appearance_custom", value).putInt("appearance_accent", value).apply(); refresh()
                            }
                        }
                        LuminaPage.Playback -> LuminaSection {
                            val rotations = listOf(ProScreenMode.Auto, ProScreenMode.Device, ProScreenMode.Portrait, ProScreenMode.LandscapeLeft, ProScreenMode.LandscapeRight)
                            LuminaChoices("Screen rotation default", rotations.map { it.label },
                                rotations.indexOfFirst { it.name == prefs.getString("screen_default", "Auto") }.coerceAtLeast(0)) {
                                string("screen_default", rotations[it].name)
                            }
                            val modes = listOf("Last", "Start", "Ask")
                            LuminaChoices("Resume", listOf("Last position", "Start over", "Ask"),
                                modes.indexOf(prefs.getString("pro_resume_mode", "Last")).coerceAtLeast(0)) { string("pro_resume_mode", modes[it]) }
                            val speeds = listOf(50, 75, 100, 125, 150, 200)
                            LuminaChoices("Default playback speed", listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"),
                                speeds.indexOf(prefs.getInt("player_speed", 100)).takeIf { it >= 0 } ?: 2) { number("player_speed", speeds[it]) }
                            LuminaToggle("Seek-bar frame previews", prefs.getBoolean("player_seek_previews", true)) { flag("player_seek_previews", it) }
                            LuminaToggle("Auto-play next", prefs.getBoolean("pro_autonext", true)) { flag("pro_autonext", it) }
                            LuminaToggle("Keep screen awake while paused", prefs.getBoolean("pro_keep_awake_paused", false)) { flag("pro_keep_awake_paused", it) }
                            LuminaToggle("Remember each video's angle", prefs.getBoolean("pro_remember_angle", true)) { flag("pro_remember_angle", it) }
                        }
                        LuminaPage.Controls -> LuminaSection {
                            LuminaOverlaySettings(luminaControlOptions(prefs)) {
                                prefs.saveLuminaControls(it)
                                refresh()
                            }
                            LuminaSettingAction("Gestures & sensitivity") { sheet = "gestures" }
                        }
                        LuminaPage.Popups -> LuminaSection {
                            val options = luminaControlOptions(prefs)
                            LuminaPopupPreferences(options.popup) { prefs.saveLuminaControls(options.copy(popup = it)); refresh() }
                        }
                        LuminaPage.Audio -> LuminaSection {
                            LuminaSettingAction("Equalizer") { sheet = "equalizer" }
                            val cap = luminaVolumeCap(prefs.getInt(LUMINA_VOLUME_CAP_KEY, 200))
                            LuminaChoices("Maximum video volume", luminaVolumeCaps.map { if (it == 100) "100% · Off" else "$it%" },
                                luminaVolumeCaps.indexOf((cap * 100).toInt()).coerceAtLeast(0)) {
                                number(LUMINA_VOLUME_CAP_KEY, luminaVolumeCaps[it])
                            }
                            Text("Above 100% changes only this video. Use low volume with headphones; device audio limits still apply.",
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            LuminaToggle("Allow background audio", prefs.getBoolean("pro_background_allowed", false)) { flag("pro_background_allowed", it) }
                        }
                        LuminaPage.Library -> LuminaSection {
                            LuminaChoices("Grid columns", listOf("2", "3", "4"),
                                prefs.getInt("library_grid_columns", 2).coerceIn(2, 4) - 2) { number("library_grid_columns", it + 2) }
                            Text("Switch list/grid or change sort and filters directly in the library. Grid columns adapt to narrow screens and larger text.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            LuminaToggle("Compact cards", prefs.getBoolean("library_compact", false)) { flag("library_compact", it) }
                            LuminaToggle("Show folder under file names", prefs.getBoolean("library_show_folder", true)) { flag("library_show_folder", it) }
                            LuminaToggle("Show file thumbnails", prefs.getBoolean("library_thumbnails", true)) { flag("library_thumbnails", it) }
                            LuminaToggle("File sizes", prefs.getBoolean("library_sizes", true)) { flag("library_sizes", it) }
                            LuminaToggle("Duration in details when no thumbnail badge", prefs.getBoolean("library_duration", true)) { flag("library_duration", it) }
                            LuminaToggle("Resolution in details", prefs.getBoolean("library_resolution", false)) { flag("library_resolution", it) }
                            LuminaToggle("Duration on thumbnails", prefs.getBoolean("library_duration_badge", true)) { flag("library_duration_badge", it) }
                            LuminaToggle("Queue folder when opening a video", prefs.getBoolean("library_queue", true)) { flag("library_queue", it) }
                            LuminaToggle("Continue watching card", prefs.getBoolean("library_resume_card", true)) { flag("library_resume_card", it) }
                        }
                        LuminaPage.Captions -> LuminaSection {
                            val languages = listOf("Auto", "en", "hi", "or", "es", "fr", "ja", "ko", "zh", "ar")
                            LuminaChoices("Preferred subtitle language", listOf("Automatic","English","Hindi","Odia","Spanish","French","Japanese","Korean","Chinese","Arabic"),
                                languages.indexOf(prefs.getString("subtitle_preferred_language", "Auto")).coerceAtLeast(0)) { string("subtitle_preferred_language", languages[it]) }
                            Text("Applies to embedded subtitle tracks when available.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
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
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                HomeDock(selected = 2, onHome = onBack, onLibrary = onLibrary, onSettings = {})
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
    Playback("Playback", "Default rotation, speed and resume", Mark.Play),
    Controls("Player controls", "Timeline, transport and gestures", Mark.Settings),
    Popups("Player pop-ups", "Transparency, blur and panel colors", Mark.PictureInPicture),
    Audio("Audio", "Equalizer, volume and background audio", Mark.Equalizer),
    Library("Library & files", "Layout, thumbnails and folders", Mark.Folder),
    Captions("Captions", "Subtitle font and contrast", Mark.Captions),
    Privacy("Privacy & data", "App lock, incognito and backup", Mark.Lock),
}

@Composable
private fun LuminaSettingsHub(
    mode: Int,
    prefs: SharedPreferences,
    setMode: (Int) -> Unit,
    onChanged: () -> Unit,
    onOpen: (LuminaPage) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Text("Appearance", style = MaterialTheme.typography.titleLarge, color = colors.onSurface,
        modifier = Modifier.padding(top = 10.dp, bottom = 12.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Dark", "Light", "System").forEachIndexed { index, label ->
            val value = listOf(2, 1, 0)[index]
            val active = mode == value || (index == 0 && mode == 3)
            Box(Modifier.clip(RoundedCornerShape(28.dp))
                .background(if (active) Color.White else Color(0xFF1C1C24))
                .clickable { setMode(value) }) {
                Text(label, color = if (active) Color(0xFF111116) else colors.onSurface,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.titleSmall)
            }
        }
    }
    Text("Playback", style = MaterialTheme.typography.titleLarge, color = colors.onSurface,
        modifier = Modifier.padding(top = 24.dp, bottom = 10.dp))
    ReferenceSettingSwitch("Swipe gestures", "Volume and brightness", prefs.getBoolean("player_gestures", true)) {
        prefs.edit().putBoolean("player_gestures", it).apply(); onChanged()
    }
    ReferenceSettingSwitch("Resume playback", "Start where you left off", prefs.getString("pro_resume_mode", "Last") != "Start") {
        prefs.edit().putString("pro_resume_mode", if (it) "Last" else "Start").apply(); onChanged()
    }
    ReferenceSettingSwitch("Background play", "Keep audio running", prefs.getBoolean("pro_background_allowed", false)) {
        prefs.edit().putBoolean("pro_background_allowed", it).apply(); onChanged()
    }
    Text("Language and subtitles", style = MaterialTheme.typography.titleLarge, color = colors.onSurface,
        modifier = Modifier.padding(top = 24.dp, bottom = 10.dp))
    ReferenceSettingLink(Mark.Info, "App language", prefs.getString("app_language", "English") ?: "English") { onOpen(LuminaPage.Captions) }
    ReferenceSettingLink(Mark.Captions, "Subtitle style", "Size, color, background") { onOpen(LuminaPage.Captions) }
    Text("More settings", style = MaterialTheme.typography.titleLarge, color = colors.onSurface,
        modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
    listOf(
        LuminaPage.Library to "Folders, videos and library layout",
        LuminaPage.Playback to "Speed, skip, autoplay and rotation",
        LuminaPage.Audio to "Audio tracks and equalizer",
        LuminaPage.Controls to "Player controls and gesture sensitivity",
        LuminaPage.Popups to "Transparency, blur and panel styling",
        LuminaPage.Privacy to "App lock, history and data backup",
    ).forEach { (page, detail) -> LuminaCategoryTile(page, detail) { onOpen(page) } }
    Text("Changes save automatically · Offline", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(horizontal = 2.dp, vertical = 12.dp))
}

@Composable
private fun ReferenceSettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp)
        .toggleable(checked, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ReferenceSettingLink(mark: Mark, title: String, subtitle: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 82.dp).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainer),
            contentAlignment = Alignment.Center) {
            LuminaMark(mark, colors.primary, Modifier.size(25.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun LuminaCategoryTile(entry: LuminaPage, detail: String, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onOpen, modifier = Modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = entry.title
        role = Role.Button
        onClick { onOpen(); true }
    }, shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
        Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LuminaMark(entry.icon, colors.primary, Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(entry.title, color = colors.onSurface, style = MaterialTheme.typography.titleSmall)
                Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            LuminaMark(Mark.ChevronRight, colors.onSurfaceVariant, Modifier.size(18.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LuminaChoices(title: String, labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    LuminaPropertyDropdown(title, labels, selected, onSelect = choose)
}

@Composable
private fun LuminaSection(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun LuminaToggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
        .toggleable(value, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(value, onCheckedChange = null)
    }
}

@Composable
private fun LuminaSettingAction(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        LuminaMark(Mark.ChevronRight, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LuminaCaptionPreferences() {
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("lumina_subtitle_tools", 0)
    var style by remember { mutableStateOf(readLuminaSubtitleStyle(prefs)) }
    LuminaSubtitleAppearance(style) { style = it; writeLuminaSubtitleStyle(prefs, it) }
}
