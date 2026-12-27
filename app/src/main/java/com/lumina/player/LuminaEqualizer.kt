package com.lumina.player

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.Equalizer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.ln
import kotlin.math.roundToInt

internal const val LuminaEqPrefs = "lumina_equalizer_v1"
internal const val LuminaEqPresetKey = "preset"
internal const val LuminaEqEnabledKey = "enabled"
internal fun luminaEqGainKey(index: Int) = "gain_$index"

private val frequencies = listOf(60, 230, 910, 3600, 14000)
private const val customPreset = "Custom"
private val curves = linkedMapOf(
    "Flat" to listOf(0, 0, 0, 0, 0),
    "Bass" to listOf(6, 3, 0, -1, -2),
    "Voice" to listOf(-4, -1, 3, 4, -2),
    "Cinema" to listOf(4, 1, -1, 3, 2),
    "Night" to listOf(-5, -2, 1, 2, -3),
    "Rock" to listOf(5, 2, -2, 3, 5),
    "Pop" to listOf(-1, 2, 4, 2, -1),
    "Jazz" to listOf(3, 1, -1, 2, 3),
    "Classical" to listOf(4, 1, 0, 2, 4),
    "Treble" to listOf(-2, -1, 0, 4, 6),
    "Podcast" to listOf(-5, -1, 4, 3, -2),
)
internal val luminaEqPresetNames: Set<String> = curves.keys + customPreset

internal data class LuminaEqProfile(
    val enabled: Boolean = false,
    val preset: String = "Flat",
    val gains: List<Int> = List(frequencies.size) { 0 },
)

internal fun validLuminaEqBackup(raw: String): Boolean = runCatching {
    if (raw.length > 12000) return@runCatching false
    val json = org.json.JSONObject(raw)
    json.length() <= 50 && json.keys().asSequence().all { key ->
        val a = json.optJSONArray(key)
        key.isNotBlank() && key.length <= 32 && luminaEqPresetNames.none { it.equals(key, true) } && a != null && a.length() == 5 && (0..4).all { i -> a.opt(i) is Int && a.optInt(i) in -10..10 }
    }
}.getOrDefault(false)

private fun userEqPresets(prefs: SharedPreferences): Map<String, List<Int>> = runCatching {
    val json = org.json.JSONObject(prefs.getString("user_presets", "{}") ?: "{}")
    json.keys().asSequence().take(50).mapNotNull { key ->
        val array = json.optJSONArray(key)
        if (key.isBlank() || key in luminaEqPresetNames || array == null || array.length() != frequencies.size) null
        else key to frequencies.indices.map { array.optInt(it).coerceIn(-10, 10) }
    }.toMap()
}.getOrDefault(emptyMap())

private fun saveUserEqPresets(prefs: SharedPreferences, values: Map<String, List<Int>>) {
    val json = org.json.JSONObject()
    values.forEach { (name, gains) -> json.put(name, org.json.JSONArray(gains)) }
    prefs.edit().putString("user_presets", json.toString()).apply()
}

private fun readEqProfile(prefs: SharedPreferences): LuminaEqProfile {
    val preset = runCatching { prefs.getString(LuminaEqPresetKey, "Flat") }.getOrNull()
        ?.takeIf { it in luminaEqPresetNames || it in userEqPresets(prefs) } ?: "Flat"
    return LuminaEqProfile(
        enabled = runCatching { prefs.getBoolean(LuminaEqEnabledKey, false) }.getOrDefault(false),
        preset = preset,
        gains = curves[preset] ?: userEqPresets(prefs)[preset] ?: frequencies.indices.map { index ->
            runCatching { prefs.getInt(luminaEqGainKey(index), 0) }.getOrDefault(0).coerceIn(-10, 10)
        },
    )
}

private fun writeEqProfile(prefs: SharedPreferences, profile: LuminaEqProfile, resetCustom: Boolean = false) {
    val editor = prefs.edit().putBoolean(LuminaEqEnabledKey, profile.enabled)
        .putString(LuminaEqPresetKey, profile.preset)
    if (profile.preset == customPreset || resetCustom) profile.gains.forEachIndexed { index, level ->
        editor.putInt(luminaEqGainKey(index), level.coerceIn(-10, 10))
    }
    editor.apply()
}

// Use an octave/log scale rather than assuming every phone's audio effect has the same bands.
internal fun luminaEqMillibels(gains: List<Int>, hz: Double): Int {
    if (hz <= frequencies.first()) return gains.first() * 100
    if (hz >= frequencies.last()) return gains.last() * 100
    val right = frequencies.indexOfFirst { hz <= it }
    val from = frequencies[right - 1].toDouble()
    val to = frequencies[right].toDouble()
    val progress = ln(hz / from) / ln(to / from)
    return ((gains[right - 1] + (gains[right] - gains[right - 1]) * progress) * 100).roundToInt()
}

internal enum class LuminaEqStatus { Waiting, Available, Unsupported }

/** Main-thread owner. Use one instance for each engine; never attach to global session 0. */
internal class LuminaEqSession(context: Context) : AutoCloseable {
    private val prefs = context.applicationContext.getSharedPreferences(LuminaEqPrefs, Context.MODE_PRIVATE)
    private var effect: Equalizer? = null
    private var sessionId = 0
    private var closed = false
    var status by mutableStateOf(LuminaEqStatus.Waiting)
        private set
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (!closed && sessionId > 0) update(readEqProfile(prefs), retry = true)
    }

    init { prefs.registerOnSharedPreferenceChangeListener(listener) }

    fun attach(id: Int) {
        if (closed || (id == sessionId && effect != null)) return
        disposeEffect()
        sessionId = id
        status = LuminaEqStatus.Waiting
        if (id > 0) update(readEqProfile(prefs), retry = true)
    }

    fun preview(profile: LuminaEqProfile) {
        if (!closed && sessionId > 0) update(profile, retry = false)
    }

    private fun update(profile: LuminaEqProfile, retry: Boolean) {
        val device = effect ?: if (retry) {
            runCatching { Equalizer(0, sessionId) }.getOrNull()?.also { effect = it }
        } else null
        if (device == null) {
            status = LuminaEqStatus.Unsupported
            return
        }
        val applied = runCatching {
            check(device.hasControl())
            check(device.numberOfBands > 0)
            if (profile.enabled) {
                val range = device.bandLevelRange
                for (index in 0 until device.numberOfBands.toInt()) {
                    val band = index.toShort()
                    val level = luminaEqMillibels(profile.gains, device.getCenterFreq(band) / 1000.0)
                    device.setBandLevel(band, level.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
                }
            }
            check(device.setEnabled(profile.enabled) == 0)
        }.isSuccess
        status = if (applied) LuminaEqStatus.Available else LuminaEqStatus.Unsupported
        if (!applied) disposeEffect()
    }

    private fun disposeEffect() {
        effect?.let { runCatching { it.release() } }
        effect = null
    }

    override fun close() {
        if (closed) return
        closed = true
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        disposeEffect()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun LuminaEqualizerSheet(session: LuminaEqSession? = null, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(LuminaEqPrefs, Context.MODE_PRIVATE) }
    var profile by remember(prefs) { mutableStateOf(readEqProfile(prefs)) }
    var pending by remember(prefs) { mutableStateOf(false) }
    var saved by remember(prefs) { mutableStateOf(userEqPresets(prefs)) }
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    fun commit(value: LuminaEqProfile, resetCustom: Boolean = false) {
        pending = false
        profile = value
        writeEqProfile(prefs, value, resetCustom)
    }
    // If a drag ends by Back, surface dismissal, or player recreation, don't lose the edit.
    val latestProfile by rememberUpdatedState(profile)
    val latestPending by rememberUpdatedState(pending)
    DisposableEffect(prefs) { onDispose { if (latestPending) writeEqProfile(prefs, latestProfile) } }
    LuminaPopupPanel(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Equalizer", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                ActionMark(Mark.Close, "Close equalizer", MaterialTheme.colorScheme.onSurface, onClose)
            }
            Text(
                when (session?.status) {
                    LuminaEqStatus.Available -> "Applies live to this video. Your profile is saved."
                    LuminaEqStatus.Unsupported -> "This device or audio output doesn't expose an equalizer for this stream. Profile changes are saved."
                    else -> "Your profile applies when a compatible audio session starts."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Enable equalizer", Modifier.weight(1f))
                Switch(
                    checked = profile.enabled,
                    onCheckedChange = { commit(profile.copy(enabled = it)) },
                    modifier = Modifier.semantics { contentDescription = "Enable equalizer" },
                )
            }
            var showSaved by remember { mutableStateOf(false) }
            val visiblePresets = curves.keys.toList() + customPreset + (if (showSaved) saved.keys else emptySet())
            LuminaPanelGrid(visiblePresets.map { preset ->
                LuminaPanelOption(luminaEqMark(preset), preset, selected = profile.preset == preset) {
                    val values = if (preset == customPreset) frequencies.indices.map { index ->
                        runCatching { prefs.getInt(luminaEqGainKey(index), 0) }.getOrDefault(0).coerceIn(-10, 10)
                    } else curves[preset] ?: saved[preset] ?: profile.gains
                    commit(profile.copy(preset = preset, gains = values))
                }
            })
            if (saved.isNotEmpty()) TextButton(onClick = { showSaved = !showSaved }) {
                Text(if (showSaved) "Hide saved presets" else "Show saved presets (${saved.size})")
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { name = ""; naming = true }, enabled = saved.size < 50) { Text("Save preset") }
                TextButton(onClick = { deleting = true }, enabled = profile.preset in saved) { Text("Delete preset") }
            }
            for ((index, frequency) in frequencies.withIndex()) {
                val label = when (index) { 3 -> "3.6 kHz"; 4 -> "14 kHz"; else -> "$frequency Hz" }
                val level = profile.gains[index]
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val stack = maxWidth < 285.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
                    val slider: @Composable (Modifier) -> Unit = { mod ->
                        LuminaRulerSlider(
                            value = level.toFloat(),
                            onValueChange = { f ->
                                profile = profile.copy(preset = customPreset,
                                    gains = profile.gains.toMutableList().apply { this[index] = f.roundToInt() })
                                pending = true
                                session?.preview(profile)
                            },
                            onValueChangeFinished = { commit(profile) },
                            valueRange = -10f..10f, steps = 19, unit = " dB",
                            modifier = mod.semantics { contentDescription = "$label gain" },
                        )
                    }
                    if (stack) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.labelMedium)
                        }
                        slider(Modifier.fillMaxWidth())
                    } else Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(64.dp))
                        slider(Modifier.weight(1f))
                    }
                }

            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = {
                    val reset = profile.copy(preset = "Flat", gains = curves.getValue("Flat"))
                    commit(reset, resetCustom = true)
                }) { Text("Reset bands") }
                FilledTonalButton(onClick = onClose) { Text("Done") }
            }
        }
    }
    if (naming) {
        val clean = name.trim()
        val valid = clean.isNotEmpty() && clean.length <= 32 && (curves.keys + customPreset + saved.keys).none { it.equals(clean, true) }
        LuminaAlertDialog(onDismissRequest = { naming = false }, title = { Text("Save equalizer preset") },
            text = { OutlinedTextField(name, { if (it.length <= 32) name = it }, label = { Text("Unique preset name") }, singleLine = true, isError = clean.isNotEmpty() && !valid) },
            confirmButton = { TextButton(enabled = valid, onClick = {
                saved = saved + (clean to profile.gains.toList())
                saveUserEqPresets(prefs, saved)
                commit(profile.copy(preset = clean))
                naming = false
            }) { Text("Save") } }, dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } })
    }
    if (deleting) LuminaAlertDialog(onDismissRequest = { deleting = false }, title = { Text("Delete preset?") },
        text = { Text("Remove ${profile.preset}? Current gains will remain as Custom.") },
        confirmButton = { TextButton(onClick = {
            val removed = profile.preset
            commit(profile.copy(preset = customPreset))
            saved = saved - removed
            saveUserEqPresets(prefs, saved)
            deleting = false
        }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } })

}

internal fun luminaEqMark(name: String): Mark = when (name) {
    "Flat" -> Mark.EqFlat; "Bass" -> Mark.EqBass; "Voice" -> Mark.EqVoice
    "Cinema" -> Mark.EqCinema; "Night" -> Mark.Moon; "Rock" -> Mark.EqRock
    "Pop" -> Mark.EqPop; "Jazz" -> Mark.EqJazz; "Classical" -> Mark.EqClassical
    "Treble" -> Mark.EqTreble; "Podcast" -> Mark.Headphones; "Custom" -> Mark.Equalizer
    else -> Mark.Heart
}
