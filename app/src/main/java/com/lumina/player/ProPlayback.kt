package com.lumina.player

import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private enum class ProSleep { Off, Countdown, EndOfVideo }

private fun playbackClock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000
    return if (seconds >= 3600) String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
}

/**
 * Mount once for the player's lifetime, even while [visible] is false.
 * The player remains owned and released by its caller.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProPlaybackControls(player: ExoPlayer, visible: Boolean, hasQueue: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val visibleNow by rememberUpdatedState(visible)
    val settings = remember(context) { context.getSharedPreferences("lumina", 0) }
    var preservePitch by remember(settings) { mutableStateOf(settings.getBoolean("pro_pitch_lock", true)) }
    var speed by remember(player) { mutableFloatStateOf(player.playbackParameters.speed) }
    var sliderSpeed by remember(player) { mutableFloatStateOf(Float.NaN) }
    var markerA by remember(player) { mutableStateOf<Long?>(null) }
    var markerB by remember(player) { mutableStateOf<Long?>(null) }
    var sleep by remember(player) { mutableStateOf(ProSleep.Off) }
    var presetMinutes by remember(player) { mutableIntStateOf(0) }
    var deadline by remember(player) { mutableLongStateOf(0L) }
    var countdownMs by remember(player) { mutableLongStateOf(0L) }
    var canSetMarks by remember(player) { mutableStateOf(false) }
    var canSleepAtEnd by remember(player) { mutableStateOf(false) }
    var canSetSpeed by remember(player) { mutableStateOf(player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) }
    var repeat by remember(player) { mutableStateOf(settings.getString("pro_repeat_mode", "Off") ?: "Off") }
    var showCustom by remember(player) { mutableStateOf(false) }
    var custom by remember(player) { mutableStateOf("") }
    var fade by remember(settings) { mutableStateOf(settings.getBoolean("pro_sleep_fade", true)) }
    var fadeVolume by remember(player) { mutableStateOf<Float?>(null) }
    var previousPauseAtEnd by remember(player) { mutableStateOf<Boolean?>(null) }
    var previousRepeat by remember(player) { mutableStateOf<Int?>(null) }
    var pendingLoopSeekUntil by remember(player) { mutableLongStateOf(0L) }

    fun debug(event: String) {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) Log.d("LuminaPlayback", event)
    }

    fun updateAvailability() {
        val finite = !player.isCurrentMediaItemLive && player.duration > 0
        canSetMarks = finite && player.isCurrentMediaItemSeekable && player.playbackState == Player.STATE_READY
        canSleepAtEnd = finite && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
        canSetSpeed = player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)
    }

    fun restoreGain() {
        val restore = fadeVolume ?: return
        fadeVolume = null
        player.volume = restore
    }

    fun disarmSleep(pause: Boolean) {
        sleep = ProSleep.Off
        if (pause) player.pause()
        presetMinutes = 0
        deadline = 0L
        countdownMs = 0L
        restoreGain()
        val pauseAtEnd = previousPauseAtEnd
        val repeatBefore = previousRepeat
        previousPauseAtEnd = null
        previousRepeat = null
        if (pauseAtEnd != null) player.setPauseAtEndOfMediaItems(pauseAtEnd)
        if (repeatBefore != null) player.repeatMode = repeatBefore
        if (pause) {
            Toast.makeText(context, "Sleep timer paused playback", Toast.LENGTH_SHORT).show()
            debug("Pro sleep paused")
        }
    }

    fun startSleep(mode: ProSleep, minutes: Int = 0) {
        if (sleep != ProSleep.Off) disarmSleep(false)
        if (mode == ProSleep.EndOfVideo && !canSleepAtEnd) return
        sleep = mode
        presetMinutes = minutes
        if (mode == ProSleep.Countdown) {
            countdownMs = minutes * 60_000L
            deadline = SystemClock.elapsedRealtime() + countdownMs
            debug("Pro sleep armed")
        } else if (mode == ProSleep.EndOfVideo) {
            previousRepeat = player.repeatMode
            previousPauseAtEnd = player.getPauseAtEndOfMediaItems()
            player.repeatMode = Player.REPEAT_MODE_OFF
            player.setPauseAtEndOfMediaItems(true)
            debug("Pro sleep armed at end")
        }
    }

    fun applySpeed(chosen: Float) {
        if (!canSetSpeed) return
        val requested = ((chosen * 20f).roundToInt() / 20f).coerceIn(.25f, 4f)
        player.playbackParameters = PlaybackParameters(requested, if (preservePitch) 1f else requested)
        debug("Pro speed applied")
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(engine: Player, events: Player.Events) {
                updateAvailability()
                if (events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) speed = engine.playbackParameters.speed
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && engine.playbackState == Player.STATE_ENDED) {
                    if (sleep == ProSleep.EndOfVideo) disarmSleep(true)
                    else if (markerB != null && engine.playWhenReady) markerA?.let { engine.seekTo(it) }
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (sleep == ProSleep.EndOfVideo && !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    disarmSleep(true)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                markerA = null
                markerB = null
                pendingLoopSeekUntil = 0L
                if (sleep == ProSleep.EndOfVideo) disarmSleep(reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (newPosition.positionMs < (markerB ?: Long.MIN_VALUE)) pendingLoopSeekUntil = 0L
            }
        }
        player.addListener(listener)
        updateAvailability()
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player, sleep, markerA, markerB) {
        val a = markerA
        val b = markerB
        if (sleep == ProSleep.Off && (a == null || b == null)) return@LaunchedEffect
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (sleep == ProSleep.Countdown && now >= deadline) {
                disarmSleep(true)
                break
            }

            val remaining = when (sleep) {
                ProSleep.Off -> null
                ProSleep.Countdown -> (deadline - now).coerceAtLeast(0L)
                ProSleep.EndOfVideo -> {
                    if (player.duration <= 0L || player.isCurrentMediaItemLive) null
                    else ((player.duration - player.currentPosition).coerceAtLeast(0L) / player.playbackParameters.speed.toDouble()).toLong()
                }
            }
            if (visibleNow && sleep == ProSleep.Countdown && remaining != null && countdownMs / 1000 != remaining / 1000) {
                countdownMs = remaining
            }
            if (fade && remaining != null && remaining <= 10_000L && player.isPlaying) {
                val original = fadeVolume ?: player.volume.also { fadeVolume = it }
                player.volume = original * (remaining / 10_000f).coerceIn(0f, 1f)
            } else {
                restoreGain()
            }

            if (sleep != ProSleep.EndOfVideo && a != null && b != null && player.isPlaying &&
                player.isCurrentMediaItemSeekable && player.currentPosition >= b && now >= pendingLoopSeekUntil
            ) {
                pendingLoopSeekUntil = now + 350
                player.seekTo(a)
            }
            delay(if (a != null && b != null) 50L else 200L)
        }
    }

    if (!visible) return
    val customMinutes = custom.toIntOrNull()?.takeIf { it in 1..720 }
    val scrubbed = sliderSpeed.takeUnless { it.isNaN() } ?: speed
    LuminaAlertDialog(
        onDismissRequest = { showCustom = false; sliderSpeed = Float.NaN; onDismiss() },
        title = { Text("Playback tools") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Speed: " + String.format(Locale.US, "%.2f×", scrubbed), style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Preserve pitch", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = preservePitch, enabled = canSetSpeed, onCheckedChange = { enabled ->
                        preservePitch = enabled
                        settings.edit().putBoolean("pro_pitch_lock", enabled).apply()
                        applySpeed(player.playbackParameters.speed)
                    })
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (value in listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)) {
                        FilterChip(selected = speed == value, onClick = { applySpeed(value) }, enabled = canSetSpeed, label = { Text(value.toString().trimEnd('0').trimEnd('.') + "×") })
                    }
                }
                LuminaRulerSlider(
                    value = scrubbed.coerceIn(.25f, 4f),
                    onValueChange = { sliderSpeed = (it * 20f).roundToInt() / 20f },
                    onValueChangeFinished = {
                        sliderSpeed.takeUnless { it.isNaN() }?.let(::applySpeed)
                        sliderSpeed = Float.NaN
                    },
                    valueRange = .25f..4f,
                    steps = 74,
                    enabled = canSetSpeed,
                )
                if (!canSetSpeed) Text("Speed control isn’t available for this source.")

                HorizontalDivider()
                Text("Repeat", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Off", "Video", "Queue").forEach { option ->
                        FilterChip(
                            selected = option == if (!hasQueue && repeat == "Queue") "Off" else repeat,
                            onClick = {
                                repeat = option
                                settings.edit().putString("pro_repeat_mode", option).apply()
                                player.repeatMode = if (option == "Video") Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                            },
                            enabled = sleep != ProSleep.EndOfVideo && (option != "Queue" || hasQueue),
                            label = { Text(option) },
                        )
                    }
                }
                Text("A–B loop", style = MaterialTheme.typography.titleSmall)
                val a = markerA
                val b = markerB
                Text(
                    when {
                        sleep == ProSleep.EndOfVideo -> "A–B is suspended while End of video is armed."
                        !canSetMarks -> "Markers need a seekable video."
                        a == null -> "Seek where you want the loop to begin, then set A."
                        b == null -> "A " + playbackClock(a) + " • B must be at least 250 ms later."
                        else -> playbackClock(a) + " → " + playbackClock(b)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = canSetMarks && sleep != ProSleep.EndOfVideo, onClick = {
                        markerA = player.currentPosition
                        markerB = null
                        pendingLoopSeekUntil = 0L
                    }) { Text("Set A") }
                    TextButton(enabled = canSetMarks && a != null && sleep != ProSleep.EndOfVideo, onClick = {
                        val start = markerA ?: return@TextButton
                        val end = player.currentPosition
                        if (end >= start + 250 && end <= player.duration) {
                            markerB = end
                            pendingLoopSeekUntil = 0L
                            player.seekTo(start)
                            debug("Pro AB loop enabled")
                        } else {
                            Toast.makeText(context, "Set B at least 250 ms after A", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Set B") }
                    TextButton(enabled = a != null, onClick = {
                        markerA = null
                        markerB = null
                        pendingLoopSeekUntil = 0L
                    }) { Text("Clear markers") }
                }

                HorizontalDivider()
                Text("Sleep timer", style = MaterialTheme.typography.titleSmall)
                Text(
                    when (sleep) {
                        ProSleep.Off -> "Off"
                        ProSleep.Countdown -> "Pauses playback after " + playbackClock(countdownMs)
                        ProSleep.EndOfVideo -> "Pauses at the end of this video. Looping is suspended."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = sleep == ProSleep.Off, onClick = { disarmSleep(false); showCustom = false }, label = { Text("Off") })
                    for (minutes in listOf(15, 30, 45, 60)) {
                        FilterChip(
                            selected = sleep == ProSleep.Countdown && presetMinutes == minutes,
                            onClick = { startSleep(ProSleep.Countdown, minutes); showCustom = false },
                            label = { Text(minutes.toString() + " min") },
                        )
                    }
                    FilterChip(
                        selected = sleep == ProSleep.EndOfVideo,
                        enabled = canSleepAtEnd,
                        onClick = { startSleep(ProSleep.EndOfVideo); showCustom = false },
                        label = { Text("End of video") },
                    )
                    FilterChip(selected = showCustom || (sleep == ProSleep.Countdown && presetMinutes !in listOf(15, 30, 45, 60)),
                        onClick = { showCustom = !showCustom }, label = { Text("Custom") })
                }
                if (showCustom) {
                    OutlinedTextField(
                        value = custom,
                        onValueChange = { value -> custom = value.filter { it in '0'..'9' }.take(3) },
                        label = { Text("Minutes") },
                        supportingText = { Text("1–720 minutes") },
                        isError = custom.isNotEmpty() && customMinutes == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    TextButton(enabled = customMinutes != null, onClick = {
                        customMinutes?.let { startSleep(ProSleep.Countdown, it) }
                        showCustom = false
                    }) { Text("Start timer") }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Fade out during the final 10 seconds", Modifier.weight(1f))
                    Switch(checked = fade, onCheckedChange = {
                        fade = it
                        settings.edit().putBoolean("pro_sleep_fade", it).apply()
                        if (!it) restoreGain()
                    })
                }
            }
        },
        confirmButton = { TextButton(onClick = { showCustom = false; sliderSpeed = Float.NaN; onDismiss() }) { Text("Done") } },
    )
}
