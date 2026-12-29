package com.lumina.player

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener

private const val ProSettingsMaxBytes = 2 * 1024 * 1024
private const val ProSettingsFormat = "com.lumina.player.settings"

internal data class ProSetting(
    val key: String,
    val label: String,
    val default: Any,
    val allowed: (Any) -> Boolean,
)

private fun flag(key: String, label: String, default: Boolean) =
    ProSetting(key, label, default) { it is Boolean }

private fun number(key: String, label: String, default: Int, range: IntRange) =
    ProSetting(key, label, default) { it is Int && it in range }

private fun choice(key: String, label: String, default: String, vararg others: String) =
    ProSetting(key, label, default) { it is String && (it == default || it in others) }

internal data class ProSettingsGroup(
    val id: String,
    val prefFile: String,
    val settings: List<ProSetting>,
)

// This is the entire export surface. Never enumerate arbitrary preference keys.
internal val proBackupGroups = listOf(
    ProSettingsGroup("player", "lumina", listOf(
        number("theme", "Appearance", 0, 0..3),
        flag("appearance_follow_player", "Match player & pop-ups to theme", true),
        choice("ui_motion", "UI transitions", "Smooth", "Fast", "Off"),
        ProSetting("appearance_accent", "Accent color", 0) { it is Int && (it in 0..3 || it < 0) },
        number("appearance_custom", "Custom accent", 0xFF8FE3FF.toInt(), Int.MIN_VALUE..-1),
        choice("screen_default", "Screen rotation", "Auto", "Device", "Portrait", "LandscapeLeft", "LandscapeRight"),
        ProSetting("overlay_seconds", "Hide controls after (seconds)", 3) { it in listOf(0, 2, 3, 5, 8, 12) },
        ProSetting(LUMINA_VOLUME_CAP_KEY, "Maximum video volume (%)", 200) { it is Int && it in luminaVolumeCaps },
        ProSetting("player_speed", "Default playback speed (%)", 100) { it in listOf(50, 75, 100, 125, 150, 200) },
        flag("overlay_ticks", "Tick marks", true),
        flag("overlay_compact", "Compact transport", false),
        flag("overlay_time", "Playback times", true),
        flag("overlay_buffered", "Buffered progress", true),
        flag("overlay_paused", "Keep controls visible while paused", true),
        flag("overlay_contrast", "High contrast controls", false),
        number("overlay_opacity", "Seek preview opacity", 80, 0..100),
        number("popup_opacity", "Pop-up opacity", 92, 0..100),
        number("popup_blur", "Pop-up blur", 0, 0..24),
        number("popup_dim", "Pop-up dim", 35, 0..100),
        number("popup_radius", "Pop-up corners", 20, 0..32),
        choice("popup_foreground", "Pop-up text and icons", "Auto", "Light", "Dark"),
        ProSetting("popup_tint", "Pop-up background color", 0) { it is Int && (it == 0 || it < 0) },
        ProSetting("overlay_accent", "Player accent", 0) { it is Int && (it in 0..3 || it < 0) },
        ProSetting("overlay_tint", "Overlay tint", 0) { it is Int && (it == 0 || it < 0) },
        number("overlay_radius", "Seek preview radius", 32, 0..40),
        number("overlay_line", "Timeline thickness", 2, 1..6),
        number("overlay_thumb", "Timeline handle", 4, 3..9),
        flag("overlay_skip", "Skip buttons", true), flag("overlay_remaining", "Remaining time", false), flag("overlay_title", "Video title", true),
        choice("overlay_quick", "Quick shortcut 1", "Off", *luminaQuickOptions.filter { it != "Off" }.toTypedArray()),
        choice("overlay_quick2", "Quick shortcut 2", "Off", *luminaQuickOptions.filter { it != "Off" }.toTypedArray()),
        choice("library_sort", "Library sort", VideoOrder.Recent.name, *VideoOrder.entries.filter { it != VideoOrder.Recent }.map { it.name }.toTypedArray()),
        flag("library_sort_desc", "Descending sort", true),
        number("library_folder_sort", "Folder sort", 0, luminaFolderSortLabels.indices),
        flag("library_compact", "Compact cards", false),
        flag("library_sizes", "File sizes", true),
        flag("library_duration", "Duration in details", true),
        flag("library_resolution", "Resolution in details", false),
        flag("library_duration_badge", "Duration on thumbnails", true),
        flag("library_queue", "Queue folder", true),
        flag("library_resume_card", "Continue watching card", true),
        flag("library_show_folder", "Show folder names", true),
        flag("library_thumbnails", "Show thumbnails", true),
        flag("library_show_hidden", "Show hidden folders", false),
        flag("pro_background_allowed", "Allow background audio", false),
        choice("subtitle_preferred_language", "Preferred subtitle language", "Auto", "en", "hi", "or", "es", "fr", "ja", "ko", "zh", "ar"),
        flag("library_grid", "Thumbnail grid", false),
        number("library_grid_columns", "Grid columns", 2, 2..4),
        flag("player_seek_previews", "Seek-bar previews", true),
        choice("player_fit", "Video framing", "Fit", "Fill", "Crop", "Stretch", "Wide", "Standard", "Cinema", "Original"),
        flag("player_gestures", "Player gestures", true),
        flag("pro_gesture_single_tap", "Single tap", true),
        flag("pro_gesture_double_sides", "Double-tap sides", true),
        flag("pro_gesture_double_center", "Double-tap center", true),
        ProSetting("pro_gesture_skip_seconds", "Skip interval (seconds)", 10) { it in listOf(5, 10, 15, 30) },
        flag("pro_gesture_swipe_seek", "Swipe seek", true),
        number("pro_gesture_seek_tenths", "Seek sensitivity", 10, 5..20),
        flag("pro_gesture_swipe_brightness", "Swipe brightness", true),
        number("pro_gesture_brightness_tenths", "Brightness sensitivity", 10, 5..20),
        flag("pro_gesture_swipe_volume", "Swipe volume", true),
        number("pro_gesture_volume_tenths", "Volume sensitivity", 10, 5..20),
        flag("pro_gesture_pinch", "Pinch zoom", true),
        number("pro_gesture_pinch_tenths", "Pinch sensitivity", 10, 5..20),
        choice("pro_gesture_hold_action", "Hold action", "DoubleSpeed", "Off", "Lock"),
        ProSetting("pro_gesture_hold_millis", "Hold threshold (ms)", 500) { it is Int && it in 350..800 && it % 50 == 0 },
        flag("pro_gesture_queue", "Queue edge swipe", false),
        number("pro_gesture_queue_tenths", "Queue swipe sensitivity", 10, 5..20),
        choice("pro_resume_mode", "Resume mode", "Last", "Start", "Ask"),
        flag("pro_autonext", "Auto-play next", true),
        choice("pro_repeat_mode", "Repeat mode", "Off", "Video", "Queue"),
        flag("pro_keep_awake_paused", "Keep screen awake while paused", false),
        flag("pro_remember_angle", "Remember angle per video", true),
        flag("pro_sleep_fade", "Sleep fade", true),
        flag("pro_pitch_lock", "Preserve pitch", true),
    ) + LibraryFacet.entries.map { facet ->
        number("library_facet_${facet.name}", "Filter: ${facet.label}", 0, facet.choices.indices)
    }),
    ProSettingsGroup("equalizer", LuminaEqPrefs, listOf(
        flag(LuminaEqEnabledKey, "Equalizer", false),
        ProSetting(LuminaEqPresetKey, "Equalizer preset", "Flat") { it is String && it.isNotBlank() && it.length <= 32 },
        ProSetting("user_presets", "Saved EQ presets", "{}") { it is String && validLuminaEqBackup(it) },
    ) + (0..4).map { number(luminaEqGainKey(it), "EQ band ${it + 1} (dB)", 0, -10..10) }),
    ProSettingsGroup("subtitles", "lumina_subtitle_tools", listOf(
        choice("font", "Subtitle font", "System", "Serif", "Mono", "Condensed", "Rounded", "Custom"),
        number("scale", "Subtitle size (%)", 100, 50..200),
        choice("color", "Subtitle color", "White", "Yellow", "Mint", "Cyan", "Custom"),
        number("custom_ink", "Subtitle custom text", -1, Int.MIN_VALUE..-1),
        number("custom_background", "Subtitle custom background", 0xFF000000.toInt(), Int.MIN_VALUE..-1),
        number("custom_edge", "Subtitle custom edge", 0xFF000000.toInt(), Int.MIN_VALUE..-1),
        choice("align", "Subtitle alignment", "Center", "Left", "Right"),
        number("text_opacity", "Subtitle opacity", 100, 10..100),
        number("background", "Subtitle background (%)", 35, 0..100),
        choice("anchor", "Subtitle position", "Bottom", "Top", "Custom"),
        number("fraction", "Custom subtitle position (%)", 78, 8..85),
        flag("outline", "Subtitle outline", true),
        flag("shadow", "Subtitle shadow", false),
        flag("bold", "Subtitle bold", false),
        flag("italic", "Subtitle italic", false),
    )),
)

private class ProSettingsProblem(message: String) : Exception(message)

internal data class ProSettingChange(val group: ProSettingsGroup, val key: ProSetting, val old: Any, val value: Any, val hadValue: Boolean = true)
internal data class ProSettingsPlan(val changes: List<ProSettingChange>, val ignored: Int = 0, val reset: Boolean = false)

private fun proCurrentSetting(context: Context, group: ProSettingsGroup, key: ProSetting): Any {
    val prefs = context.getSharedPreferences(group.prefFile, Context.MODE_PRIVATE)
    val value = when (val default = key.default) {
        is Boolean -> {
            val fallback = if (key.key == "library_sort_desc") {
                luminaVideoOrder(runCatching { prefs.getString("library_sort", "Recent") }.getOrNull()).defaultDescending
            } else default
            runCatching { prefs.getBoolean(key.key, fallback) }.getOrDefault(fallback)
        }
        is Int -> runCatching { prefs.getInt(key.key, default) }.getOrDefault(default)
        is String -> runCatching { prefs.getString(key.key, default) ?: default }.getOrDefault(default)
        else -> error("Invalid backup definition")
    }
    return proBackupValue(key, value)
}

internal fun proBackupValue(key: ProSetting, value: Any): Any = if (key.allowed(value)) value else key.default

internal fun proExportSettings(context: Context): ByteArray {
    val groups = JSONObject()
    for (group in proBackupGroups) {
        val data = JSONObject()
        for (key in group.settings) data.put(key.key, proCurrentSetting(context, group, key))
        groups.put(group.id, data)
    }
    return JSONObject().put("format", ProSettingsFormat).put("version", 1).put("settings", groups)
        .toString(2).toByteArray(Charsets.UTF_8)
}

private fun proReadSettingsCapped(input: InputStream): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var count = 0
    while (true) {
        val size = input.read(buffer)
        if (size < 0) break
        count += size
        if (count > ProSettingsMaxBytes) throw ProSettingsProblem("The settings file exceeds 2 MiB.")
        output.write(buffer, 0, size)
    }
    return Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(output.toByteArray()))
        .toString().removePrefix("\uFEFF")
}

internal fun proPreviewSettings(context: Context, json: String): ProSettingsPlan {
    val parser = JSONTokener(json)
    val root = try {
        parser.nextValue() as? JSONObject
    } catch (_: org.json.JSONException) { null }
    if (root == null || parser.nextClean() != '\u0000') throw ProSettingsProblem("This is not a valid settings JSON file.")
    if (root.opt("format") != ProSettingsFormat || root.opt("version") != 1) throw ProSettingsProblem("This backup format or version is not supported.")
    val data = root.optJSONObject("settings") ?: throw ProSettingsProblem("The backup has no settings object.")
    val changes = mutableListOf<ProSettingChange>()
    var found = 0
    var ignored = data.keys().asSequence().count { name -> proBackupGroups.none { it.id == name } }
    for (group in proBackupGroups) {
        if (!data.has(group.id)) continue
        val values = data.optJSONObject(group.id) ?: throw ProSettingsProblem("A settings group has the wrong format.")
        ignored += values.keys().asSequence().count { name -> group.settings.none { it.key == name } }
        for (key in group.settings) {
            if (!values.has(key.key)) continue
            found++
            val value = values.get(key.key)
            if (!key.allowed(value)) throw ProSettingsProblem("Invalid value for ${key.label}.")
            val old = proCurrentSetting(context, group, key)
            val hadValue = context.getSharedPreferences(group.prefFile, Context.MODE_PRIVATE).contains(key.key)
            // An absent direction inherits the sort's default, so persist an explicit imported
            // direction even if it equals the old default before changing the sort.
            if (old != value || (key.key == "library_sort_desc" && !hadValue))
                changes += ProSettingChange(group, key, old, value, hadValue)
        }
    }
    if (found == 0) throw ProSettingsProblem("No supported settings were found in this backup.")
    return ProSettingsPlan(changes, ignored)
}

private fun proPreviewReset(context: Context): ProSettingsPlan = ProSettingsPlan(
    proBackupGroups.flatMap { group ->
        group.settings.map { ProSettingChange(group, it, proCurrentSetting(context, group, it), it.default,
            context.getSharedPreferences(group.prefFile, Context.MODE_PRIVATE).contains(it.key)) }
    }.filter { it.old != it.value }, reset = true,
)

internal fun proApplySettings(context: Context, plan: ProSettingsPlan) {
    fun write(group: ProSettingsGroup, changes: List<ProSettingChange>, restore: Boolean): Boolean {
        val edit = context.getSharedPreferences(group.prefFile, Context.MODE_PRIVATE).edit()
        for (change in changes) {
            if (restore && !change.hadValue) { edit.remove(change.key.key); continue }
            when (val value = if (restore) change.old else change.value) {
                is Int -> edit.putInt(change.key.key, value)
                is Boolean -> edit.putBoolean(change.key.key, value)
                is String -> edit.putString(change.key.key, value)
            }
        }
        return edit.commit()
    }
    val changed = mutableListOf<Pair<ProSettingsGroup, List<ProSettingChange>>>()
    for ((group, settings) in plan.changes.groupBy { it.group }) {
        changed += group to settings
        if (!write(group, settings, restore = false)) {
            val restored = changed.map { (done, values) -> write(done, values, restore = true) }.all { it }
            throw ProSettingsProblem(if (restored) "Settings could not be saved. Previous values were restored."
                else "Settings could not be saved completely. Review and reapply your preferences.")
        }
    }
}

private fun proDisplayValue(key: ProSetting, value: Any): String = when {
    key.key == "library_sort" -> luminaVideoOrder(value as String).label
    key.key == "library_folder_sort" -> luminaFolderSortLabels[value as Int]
    key.key == "library_sort_desc" -> if (value == true) "Descending" else "Ascending"
    key.key == "theme" -> listOf("System", "Light", "Dark", "AMOLED")[value as Int]
    key.key == "pro_resume_mode" -> when (value) { "Last" -> "Last position"; "Start" -> "Start over"; else -> "Ask" }
    key.key == "buffer" -> (value as String).lowercase().replaceFirstChar { it.uppercase() }
    value is Boolean -> if (value) "On" else "Off"
    else -> value.toString()
}

@Composable
fun ProSettingsDialog(onDismiss: () -> Unit, onApplied: () -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<ProSettingsPlan?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun runIo(fallback: String, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProSettingsProblem) {
                message = e.message ?: fallback
            } catch (_: Exception) {
                message = fallback
            } finally {
                busy = false
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runIo("Could not write the backup. Choose a writable location.") {
            withContext(Dispatchers.IO) {
                val stream = context.contentResolver.openOutputStream(uri, "wt")
                    ?: throw java.io.IOException("Unavailable output")
                stream.use { it.write(proExportSettings(context)) }
            }
            message = "Settings backup saved."
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runIo("Could not read the backup. Choose a valid UTF-8 settings file.") {
            preview = withContext(Dispatchers.IO) {
                val stream = context.contentResolver.openInputStream(uri)
                    ?: throw java.io.IOException("Unavailable input")
                stream.use { proPreviewSettings(context, proReadSettingsCapped(it)) }
            }
        }
    }
    val proposed = preview
    if (proposed != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) preview = null },
            title = { Text(if (proposed.reset) "Reset preferences?" else "Preview settings import") },
            text = {
                Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("No media, history, playlists, network links, private-mode settings or credentials will change.")
                    if (proposed.ignored > 0) Text("${proposed.ignored} unrecognized entries will be skipped.")
                    if (proposed.changes.isEmpty()) Text("Your settings already match.")
                    for (change in proposed.changes) {
                        Text("${change.key.label}: ${proDisplayValue(change.key, change.old)} → ${proDisplayValue(change.key, change.value)}")
                    }
                    message?.let { Text(it) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    if (proposed.changes.isEmpty()) preview = null else runIo("Could not apply the settings.") {
                        withContext(Dispatchers.IO) { proApplySettings(context, proposed) }
                        preview = null
                        message = if (proposed.reset) "Defaults restored." else "Settings restored."
                        onApplied()
                    }
                }) { Text(if (proposed.changes.isEmpty()) "Done" else if (proposed.reset) "Restore defaults" else "Apply changes") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { preview = null; message = null }) { Text("Cancel") } },
        )
    } else {
        AlertDialog(
            onDismissRequest = { if (!busy) onDismiss() },
            title = { Text("Settings backup & reset") },
            text = {
                Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Back up appearance, playback, gestures, library filters and display, equalizer and subtitle preferences. Video files, imported font files, history, playlists, URLs and credentials are never included.")
                    OutlinedButton(enabled = !busy, onClick = { save.launch("Lumina-settings.json") }) { Text("Export settings") }
                    OutlinedButton(enabled = !busy, onClick = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("Import settings") }
                    TextButton(enabled = !busy, onClick = { preview = proPreviewReset(context); message = null }) { Text("Reset preferences") }
                    if (busy) LinearProgressIndicator()
                    message?.let { Text(it) }
                }
            },
            confirmButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Done") } },
        )
    }
}
