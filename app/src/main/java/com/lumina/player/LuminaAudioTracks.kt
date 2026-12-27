package com.lumina.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale

@Composable
internal fun LuminaAudioTracks(player: ExoPlayer, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    LuminaAlertDialog(onDismissRequest = onClose, title = { Text("Audio tracks") }, text = {
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LuminaTrackOptions(player, C.TRACK_TYPE_AUDIO)
            HorizontalDivider()
            Text("Audio/video sync", style = MaterialTheme.typography.titleSmall)
            Text("If sound drifts after seeking or switching tracks, restart decoding at the current position. This does not change the file or apply a manual audio delay.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                val index = player.currentMediaItemIndex
                val position = player.currentPosition.coerceAtLeast(0L)
                val playing = player.playWhenReady
                // Reprepare flushes the audio/video renderers while retaining the local item and queue.
                player.stop()
                player.seekTo(index, position)
                player.prepare()
                player.playWhenReady = playing
                if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
                    android.util.Log.i("LuminaPlayback", "Audio/video resync requested")
                onClose()
            }, enabled = player.mediaItemCount > 0 && player.isCurrentMediaItemSeekable && player.playbackState == Player.STATE_READY,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Resync at current position") }
        }
    }, confirmButton = { TextButton(onClose) { Text("Done") } })
}

@Composable
internal fun LuminaTrackOptions(player: ExoPlayer, type: Int, onApplied: () -> Unit = {}) {
    var tracks by remember(player) { mutableStateOf(player.currentTracks) }
    DisposableEffect(player) {
        val watch = object : Player.Listener {
            override fun onTracksChanged(value: androidx.media3.common.Tracks) { tracks = value }
        }
        player.addListener(watch)
        onDispose { player.removeListener(watch) }
    }
    val groups = tracks.groups.filter { it.type == type }
    if (groups.isEmpty()) {
        Text(if (type == C.TRACK_TYPE_AUDIO) "This video has no audio track." else "No embedded subtitles.")
        return
    }
    TextButton(onClick = {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false).clearOverridesOfType(type).build()
        onApplied()
    }) { Text("Select automatically") }
    TextButton(onClick = {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, true).build()
        onApplied()
    }) { Text(if (type == C.TRACK_TYPE_AUDIO) "Audio off" else "Subtitles off") }
    var ordinal = 0
    groups.forEach { group ->
        for (index in 0 until group.length) {
            ordinal++
            val format = group.getTrackFormat(index)
            val label = format.label?.takeIf { it.isNotBlank() }
                ?: format.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage }?.takeIf { it.isNotBlank() }
                ?: "Track $ordinal"
            val supported = group.isTrackSupported(index)
            val selected = group.isTrackSelected(index)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                selected, enabled = supported, role = Role.RadioButton,
            ) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
                onApplied()
            }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected, onClick = null, enabled = supported)
                Spacer(Modifier.width(12.dp))
                Text(if (supported) label else "$label (unsupported)")
            }
        }
    }
}
