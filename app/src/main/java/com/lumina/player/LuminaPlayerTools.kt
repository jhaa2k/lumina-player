package com.lumina.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

internal fun luminaParseTime(value: String): Long? {
    val parts = value.trim().split(':')
    if (parts.size !in 1..3 || parts.any { it.isEmpty() || it.length > 6 || it.any { c -> !c.isDigit() } }) return null
    val numbers = parts.map { it.toLongOrNull() ?: return null }
    if (numbers.drop(1).any { it >= 60 }) return null
    return numbers.fold(0L) { a, n -> a * 60 + n } * 1000L
}

@Composable
internal fun LuminaGoToDialog(player: ExoPlayer, onClose: () -> Unit, onSeek: (Long) -> Unit) {
    var input by remember { mutableStateOf("") }
    val target = luminaParseTime(input)
    val duration = player.duration
    val valid = target != null && target < duration && player.isCurrentMediaItemSeekable
    LuminaAlertDialog(onDismissRequest = onClose, title = { Text("Go to time") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Enter seconds, MM:SS or HH:MM:SS.")
            OutlinedTextField(input, { if (it.length <= 18) input = it }, singleLine = true,
                label = { Text("00:00:00") }, isError = input.isNotBlank() && !valid, modifier = Modifier.fillMaxWidth())
            if (!player.isCurrentMediaItemSeekable) Text("This video cannot be seeked.")
        }
    }, confirmButton = { TextButton(enabled = valid, onClick = { target?.let(onSeek) }) { Text("Go") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } })
}

@Composable
internal fun LuminaVideoInfoDialog(player: ExoPlayer, title: String, onClose: () -> Unit) {
    val size = player.videoSize
    val format = player.videoFormat
    val audio = player.audioFormat
    fun row(label: String, value: String?) = label to (value ?: "Unavailable")
    val rows = listOf(
        row("File", title),
        row("Resolution", if (size.width > 0 && size.height > 0) "${size.width} × ${size.height}" else null),
        row("Video MIME", format?.sampleMimeType),
        row("Video codec", format?.codecs),
        row("Frame rate", format?.frameRate?.takeIf { it > 0 }?.let { "$it fps" }),
        row("Audio MIME", audio?.sampleMimeType),
        row("Channels", audio?.channelCount?.takeIf { it > 0 }?.toString()),
        row("Sample rate", audio?.sampleRate?.takeIf { it > 0 }?.let { "$it Hz" }),
        row("Duration", player.duration.takeIf { it > 0 }?.let { "${it / 1000} s" }),
        row("Seekable", if (player.isCurrentMediaItemSeekable) "Yes" else "No"),
    )
    LuminaAlertDialog(onDismissRequest = onClose, title = { Text("Video information") }, text = {
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { (label, value) -> Column { Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value, style = MaterialTheme.typography.bodyMedium) } }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("Done") } })
}
