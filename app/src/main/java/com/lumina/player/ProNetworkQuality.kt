package com.lumina.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import java.text.NumberFormat

private data class ProNetworkRendition(val group: TrackGroup, val index: Int, val format: Format, val active: Boolean)

private fun proNetworkRenditions(tracks: Tracks): List<ProNetworkRendition> =
    tracks.groups.flatMap { group ->
        if (group.type != C.TRACK_TYPE_VIDEO) return@flatMap emptyList()
        (0 until group.length).mapNotNull { index ->
            if (!group.isTrackSupported(index)) return@mapNotNull null
            val format = group.getTrackFormat(index)
            // Don't offer trick-play / I-frame-only tracks as full-quality playback options.
            if (format.roleFlags and C.ROLE_FLAG_TRICK_PLAY != 0) null
            else ProNetworkRendition(group.mediaTrackGroup, index, format, group.isTrackSelected(index))
        }
    }.sortedWith(compareByDescending<ProNetworkRendition> { it.format.height }.thenByDescending { it.format.bitrate })

fun proNetworkCanChooseQuality(player: Player): Boolean = proNetworkRenditions(player.currentTracks).size > 1

private fun ProNetworkRendition.label(locale: java.util.Locale): String {
    val formatLabel = format.label?.takeIf { it.isNotBlank() }
    val dimensions = if (format.width > 0 && format.height > 0) {
        val shortEdge = minOf(format.width, format.height)
        "${shortEdge}p (${format.width} × ${format.height})"
    } else null
    val rate = if (format.bitrate > 0) {
        if (format.bitrate < 1_000_000) "${format.bitrate / 1000} kbps"
        else NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }
            .format(format.bitrate / 1_000_000.0) + " Mbps"
    } else null
    return listOfNotNull(dimensions ?: formatLabel, rate).joinToString(" · ").ifBlank { "Video track ${index + 1}" }
}

@Composable
fun ProNetworkQualityDialog(player: Player, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    var tracks by remember(player) { mutableStateOf(player.currentTracks) }
    var settings by remember(player) { mutableStateOf(player.trackSelectionParameters) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(value: Tracks) { tracks = value }
            override fun onTrackSelectionParametersChanged(value: TrackSelectionParameters) { settings = value }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val choices = remember(tracks) { proNetworkRenditions(tracks) }
    val active = choices.filter { it.active }
    val selection = settings.overrides.values.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
    val selectedChoice = choices.firstOrNull { it.group == selection?.mediaTrackGroup && selection?.trackIndices == listOf(it.index) }
    fun choose(item: ProNetworkRendition?) {
        val builder = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        if (item != null) builder.setOverrideForType(TrackSelectionOverride(item.group, item.index))
        player.trackSelectionParameters = builder.build()
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Video quality") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val autoSelected = selectedChoice == null
                val hasStaleSelection = autoSelected && selection != null
                ListItem(
                    headlineContent = { Text("Auto") },
                    supportingContent = { Text(when {
                        hasStaleSelection -> "Previous quality is unavailable. Choose Auto to clear it."
                        active.size == 1 -> "Selected track: ${active.first().label(locale)}"
                        active.size > 1 -> "Adapts to connection and device."
                        else -> "Use the stream’s supported quality."
                    }) },
                    leadingContent = { RadioButton(selected = autoSelected, onClick = null) },
                    modifier = Modifier.fillMaxWidth().selectable(selected = autoSelected, onClick = { choose(null) }, role = Role.RadioButton),
                )
                if (choices.size <= 1) {
                    Text("This stream does not offer alternative video qualities.",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall)
                } else choices.forEach { choice ->
                    val selected = choice == selectedChoice
                    ListItem(
                        headlineContent = { Text(choice.label(locale)) },
                        supportingContent = { choice.format.codecs?.let { Text(it) } },
                        leadingContent = { RadioButton(selected = selected, onClick = null) },
                        modifier = Modifier.fillMaxWidth().selectable(
                            selected = selected,
                            onClick = { choose(choice) },
                            role = Role.RadioButton,
                        ),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
