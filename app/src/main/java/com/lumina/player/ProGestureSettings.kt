package com.lumina.player

import android.content.Context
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
import java.util.Locale
import kotlin.math.roundToInt

internal enum class ProGestureHold(val label: String) {
    Off("Off"),
    Lock("Lock controls"),
    DoubleSpeed("Hold for 2×"),
}

internal data class ProGestureSettings(
    val master: Boolean = true,
    val singleTap: Boolean = true,
    val doubleSides: Boolean = true,
    val doubleCenter: Boolean = true,
    val skipSeconds: Int = 10,
    val swipeSeek: Boolean = true,
    val seekSensitivity: Float = 1f,
    val swipeBrightness: Boolean = true,
    val brightnessSensitivity: Float = 1f,
    val swipeVolume: Boolean = true,
    val volumeSensitivity: Float = 1f,
    val pinch: Boolean = true,
    val pinchSensitivity: Float = 1f,
    val holdAction: ProGestureHold = ProGestureHold.DoubleSpeed,
    val holdMillis: Int = 500,
    val queueGesture: Boolean = false,
    val queueSensitivity: Float = 1f,
    val pipGesture: Boolean = false,
)

private const val GestureMasterKey = "player_gestures"
private const val GesturePrefix = "pro_gesture_"
private val GestureSkipSeconds = listOf(5, 10, 15, 30)

private fun gesturePreferences(context: Context): SharedPreferences =
    context.applicationContext.getSharedPreferences("lumina", Context.MODE_PRIVATE)

private fun readGesturePreferences(prefs: SharedPreferences): ProGestureSettings {
    fun flag(key: String, fallback: Boolean = true) =
        runCatching { prefs.getBoolean(key, fallback) }.getOrDefault(fallback)
    fun number(key: String, fallback: Int) =
        runCatching { prefs.getInt(key, fallback) }.getOrDefault(fallback)
    fun sensitivity(key: String) = number(GesturePrefix + key, 10).coerceIn(5, 20) / 10f

    val hold = runCatching { prefs.getString(GesturePrefix + "hold_action", null) }.getOrNull()
    return ProGestureSettings(
        master = flag(GestureMasterKey),
        singleTap = flag(GesturePrefix + "single_tap"),
        doubleSides = flag(GesturePrefix + "double_sides"),
        doubleCenter = flag(GesturePrefix + "double_center"),
        skipSeconds = number(GesturePrefix + "skip_seconds", 10).takeIf { it in GestureSkipSeconds } ?: 10,
        swipeSeek = flag(GesturePrefix + "swipe_seek"),
        seekSensitivity = sensitivity("seek_tenths"),
        swipeBrightness = flag(GesturePrefix + "swipe_brightness"),
        brightnessSensitivity = sensitivity("brightness_tenths"),
        swipeVolume = flag(GesturePrefix + "swipe_volume"),
        volumeSensitivity = sensitivity("volume_tenths"),
        pinch = flag(GesturePrefix + "pinch"),
        pinchSensitivity = sensitivity("pinch_tenths"),
        holdAction = ProGestureHold.values().firstOrNull { it.name == hold } ?: ProGestureHold.DoubleSpeed,
        holdMillis = number(GesturePrefix + "hold_millis", 500).takeIf { it in 350..800 && it % 50 == 0 } ?: 500,
        queueGesture = flag(GesturePrefix + "queue", false),
        queueSensitivity = sensitivity("queue_tenths"),
        pipGesture = flag(GesturePrefix + "pip", false),
    )
}

internal fun readProGestureSettings(context: Context): ProGestureSettings =
    readGesturePreferences(gesturePreferences(context))

/** Preferences remain configured when the master switch or a device capability is off. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProGestureSettingsDialog(
    onDismiss: () -> Unit,
    onApplied: (ProGestureSettings) -> Unit = {},
    queueAvailable: Boolean = false,
    pipAvailable: Boolean = false,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(context.applicationContext) { gesturePreferences(context) }
    var state by remember(prefs) { mutableStateOf(readGesturePreferences(prefs)) }

    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == GestureMasterKey || key.startsWith(GesturePrefix)) {
                state = readGesturePreferences(prefs)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        // Cover a write between first composition and listener registration.
        state = readGesturePreferences(prefs)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    fun update(edit: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(edit).apply()
        val next = readGesturePreferences(prefs)
        state = next
        onApplied(next)
    }
    fun setFlag(key: String, value: Boolean) = update { putBoolean(GesturePrefix + key, value) }
    fun setSensitivity(key: String, value: Float) =
        update { putInt(GesturePrefix + key, (value * 10f).roundToInt().coerceIn(5, 20)) }

    LuminaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playback gestures") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ProGestureSwitch("Enable gestures", "On-screen controls remain available when gestures are off.",
                    state.master, true) { update { putBoolean(GestureMasterKey, it) } }
                HorizontalDivider()
                Text("Taps", style = MaterialTheme.typography.titleSmall)
                ProGestureSwitch("Single tap", "Show or hide the player controls.", state.singleTap, state.master) {
                    setFlag("single_tap", it)
                }
                ProGestureSwitch("Double-tap sides", "Skip back on the left or forward on the right.",
                    state.doubleSides, state.master) { setFlag("double_sides", it) }
                Text("Skip interval", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (seconds in GestureSkipSeconds) FilterChip(
                        selected = state.skipSeconds == seconds,
                        enabled = state.master && state.doubleSides,
                        onClick = { update { putInt(GesturePrefix + "skip_seconds", seconds) } },
                        label = { Text("$seconds s") },
                    )
                }
                ProGestureSwitch("Double-tap center", "Play or pause.", state.doubleCenter, state.master) {
                    setFlag("double_center", it)
                }
                HorizontalDivider()
                Text("Swipes & zoom", style = MaterialTheme.typography.titleSmall)
                ProGestureSwitch("Horizontal swipe", "Preview a seek, then jump on release.", state.swipeSeek, state.master) {
                    setFlag("swipe_seek", it)
                }
                ProGestureSensitivity("Seek sensitivity", state.seekSensitivity, state.master && state.swipeSeek) {
                    setSensitivity("seek_tenths", it)
                }
                ProGestureSwitch("Left vertical swipe", "Adjust brightness in the player window.",
                    state.swipeBrightness, state.master) { setFlag("swipe_brightness", it) }
                ProGestureSensitivity("Brightness sensitivity", state.brightnessSensitivity, state.master && state.swipeBrightness) {
                    setSensitivity("brightness_tenths", it)
                }
                ProGestureSwitch("Right vertical swipe", "Adjust player volume.",
                    state.swipeVolume, state.master) { setFlag("swipe_volume", it) }
                ProGestureSensitivity("Volume sensitivity", state.volumeSensitivity, state.master && state.swipeVolume) {
                    setSensitivity("volume_tenths", it)
                }
                ProGestureSwitch("Pinch to zoom", "Keep the chosen video aspect ratio.",
                    state.pinch, state.master) { setFlag("pinch", it) }
                ProGestureSensitivity("Pinch sensitivity", state.pinchSensitivity, state.master && state.pinch) {
                    setSensitivity("pinch_tenths", it)
                }

                HorizontalDivider()
                Text("Hold on the video", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (hold in ProGestureHold.values()) FilterChip(
                        selected = state.holdAction == hold,
                        enabled = state.master,
                        onClick = { update { putString(GesturePrefix + "hold_action", hold.name) } },
                        label = { Text(hold.label) },
                    )
                }
                Text("Hold threshold: " + state.holdMillis + " ms", style = MaterialTheme.typography.labelLarge)
                LuminaRulerSlider(
                    value = state.holdMillis.toFloat(),
                    onValueChange = {
                        val rounded = (it / 50f).roundToInt().coerceIn(7, 16) * 50
                        if (rounded != state.holdMillis) update { putInt(GesturePrefix + "hold_millis", rounded) }
                    },
                    enabled = state.master && state.holdAction != ProGestureHold.Off,
                    valueRange = 350f..800f,
                    steps = 8,
                )

                HorizontalDivider()
                Text("Queue & picture-in-picture", style = MaterialTheme.typography.titleSmall)
                ProGestureSwitch("Left-edge swipe", if (queueAvailable) "Open the active queue." else "Requires an active queue.",
                    state.queueGesture, state.master && queueAvailable) { setFlag("queue", it) }
                ProGestureSensitivity("Queue swipe sensitivity", state.queueSensitivity, state.master && queueAvailable && state.queueGesture) {
                    setSensitivity("queue_tenths", it)
                }
                ProGestureSwitch("Three-finger swipe down",
                    if (pipAvailable) "Open picture-in-picture." else "Picture-in-picture is not available here.",
                    state.pipGesture, state.master && pipAvailable) { setFlag("pip", it) }
                TextButton(onClick = {
                    update {
                        remove(GestureMasterKey)
                        remove(GesturePrefix + "single_tap")
                        remove(GesturePrefix + "double_sides")
                        remove(GesturePrefix + "double_center")
                        remove(GesturePrefix + "skip_seconds")
                        remove(GesturePrefix + "swipe_seek")
                        remove(GesturePrefix + "seek_tenths")
                        remove(GesturePrefix + "swipe_brightness")
                        remove(GesturePrefix + "brightness_tenths")
                        remove(GesturePrefix + "swipe_volume")
                        remove(GesturePrefix + "volume_tenths")
                        remove(GesturePrefix + "pinch")
                        remove(GesturePrefix + "pinch_tenths")
                        remove(GesturePrefix + "hold_action")
                        remove(GesturePrefix + "hold_millis")
                        remove(GesturePrefix + "queue")
                        remove(GesturePrefix + "queue_tenths")
                        remove(GesturePrefix + "pip")
                    }
                }) { Text("Reset gestures to defaults") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun ProGestureSwitch(
    label: String,
    note: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(note, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

@Composable
private fun ProGestureSensitivity(label: String, value: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    val labelWithValue = label + ": " + String.format(Locale.ROOT, "%.1f×", value)
    Text(labelWithValue, style = MaterialTheme.typography.labelLarge)
    LuminaRulerSlider(
        value = value,
        onValueChange = {
            val snapped = (it * 10f).roundToInt().coerceIn(5, 20) / 10f
            if (snapped != value) onChange(snapped)
        },
        enabled = enabled,
        valueRange = .5f..2f,
        steps = 14,
    )
}
