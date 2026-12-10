package com.lumina.player

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.DocumentsContract
import android.view.TextureView
import android.view.WindowManager
import android.content.ContextWrapper
import android.app.Activity
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import java.io.File
import java.nio.ByteBuffer
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProExportControls(val saveFrame: () -> Unit, val openClip: () -> Unit)

private const val MAX_CLIP_US = 60_000_000L
private const val MIN_CLIP_US = 1_000_000L
private const val MAX_CLIP_BYTES = 256L * 1024 * 1024
private const val MAX_SAMPLE_BYTES = 16 * 1024 * 1024

private data class ClipRequest(
    val uri: Uri,
    val startUs: Long,
    val endUs: Long,
    val durationUs: Long,
    val audio: Boolean,
)

private data class ClipPlan(
    val request: ClipRequest,
    val videoIndex: Int,
    val audioIndex: Int?,
    val startUs: Long,
    val endUs: Long,
)

private data class ExportOutput(val file: File, val name: String, val image: Boolean)
private class ExportProblem(message: String) : Exception(message)

@Composable
fun rememberProExportControls(
    player: Player,
    texture: () -> TextureView?,
    enabled: Boolean = true,
): ProExportControls {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val captureSurface by rememberUpdatedState(texture)
    val allowExport by rememberUpdatedState(enabled)
    var trimSource by remember { mutableStateOf<Uri?>(null) }
    var trimDurationMs by remember { mutableStateOf(0L) }
    var startText by remember { mutableStateOf("") }
    var endText by remember { mutableStateOf("") }
    var keepAudio by remember { mutableStateOf(true) }
    var plan by remember { mutableStateOf<ClipPlan?>(null) }
    var output by remember { mutableStateOf<ExportOutput?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }

    fun deleteStage() {
        output?.file?.delete()
        output = null
    }

    fun receiveDestination(uri: Uri?) {
        val staged = output ?: return
        if (uri == null) {
            deleteStage()
            return
        }
        working = "Saving…"
        job = scope.launch {
            var saved = false
            try {
                withContext(Dispatchers.IO) {
                    val destination = appContext.contentResolver.openOutputStream(uri, "w")
                        ?: throw ExportProblem("The selected location could not be opened.")
                    destination.use { stream -> staged.file.inputStream().use { it.copyTo(stream) } }
                }
                saved = true
                feedback = if (staged.image) "PNG frame saved." else "MP4 clip saved."
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                feedback = "Couldn't save to the selected location. Check free space or choose a different folder."
            } finally {
                if (!saved) {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                        runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, uri) }
                    }
                }
                deleteStage()
                working = null
            }
        }
    }

    val choosePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) {
        receiveDestination(it)
    }
    val chooseClip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) {
        receiveDestination(it)
    }

    fun beginWork(label: String, action: suspend () -> Unit) {
        if (working != null || output != null) return
        working = label
        job = scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: ExportProblem) {
                feedback = error.message
            } catch (_: Exception) {
                feedback = "Couldn't export this video. Check its format, file access, and available storage."
            } finally {
                working = null
            }
        }
    }

    fun exportBlocked(): Boolean {
        val item = player.currentMediaItem
        val isProtected = item?.localConfiguration?.drmConfiguration != null ||
            player.currentTracks.groups.any { group ->
                (0 until group.length).any { index -> group.getTrackFormat(index).drmInitData != null }
            } ||
            ((context.activityOrNull()?.window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (!allowExport || isProtected) {
            feedback = "Export isn't available for this private or protected video."
            return true
        }
        return false
    }

    fun frame() {
        if (working != null || output != null || exportBlocked()) return
        val surface = captureSurface()
        if (surface == null || !surface.isAvailable || surface.width <= 0 || surface.height <= 0 ||
            player.currentTracks.groups.none { it.type == androidx.media3.common.C.TRACK_TYPE_VIDEO && it.isSelected }
        ) {
            feedback = "No video frame is available yet. Start playback and try again."
            return
        }
        val snapshot = try {
            val scale = minOf(1f, 3840f / maxOf(surface.width, surface.height).toFloat())
            surface.getBitmap(maxOf(1, (surface.width * scale).toInt()), maxOf(1, (surface.height * scale).toInt()))
        } catch (_: RuntimeException) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
        if (snapshot == null) {
            feedback = "This video frame couldn't be captured."
            return
        }
        beginWork("Preparing PNG…") {
            val temporary = File.createTempFile("frame-", ".png", exportDirectory(appContext))
            try {
                withContext(Dispatchers.IO) {
                    temporary.outputStream().use {
                        if (!snapshot.compress(Bitmap.CompressFormat.PNG, 100, it)) {
                            throw ExportProblem("The video frame couldn't be encoded as PNG.")
                        }
                    }
                }
                output = ExportOutput(temporary, suggestedName("frame", "png"), image = true)
                choosePng.launch(output!!.name)
            } catch (error: Exception) {
                deleteStage()
                temporary.delete()
                throw error
            } finally {
                snapshot.recycle()
            }
        }
    }

    fun clip() {
        if (working != null || output != null || exportBlocked()) return
        val uri = player.currentMediaItem?.localConfiguration?.uri
        val duration = player.duration
        if (uri?.scheme !in setOf(ContentResolver.SCHEME_CONTENT, ContentResolver.SCHEME_FILE) ||
            !player.isCurrentMediaItemSeekable || duration < 1_000L
        ) {
            feedback = "Clips need a seekable local video at least 1 second long. Download streams first."
            return
        }
        val now = player.currentPosition.coerceIn(0L, duration)
        val proposedStart = now.coerceAtMost(duration - 1_000L)
        trimSource = uri
        trimDurationMs = duration
        startText = seconds(proposedStart * 1_000L)
        endText = seconds(minOf(duration, proposedStart + 10_000L) * 1_000L)
        keepAudio = true
        plan = null
    }

    DisposableEffect(Unit) {
        onDispose {
            job?.cancel()
            deleteStage()
        }
    }

    val source = trimSource
    if (source != null) {
        val start = parseSeconds(startText)
        val end = parseSeconds(endText)
        val valid = start != null && end != null && start >= 0 && end <= trimDurationMs * 1_000L &&
            end - start in MIN_CLIP_US..MAX_CLIP_US
        LuminaAlertDialog(
            onDismissRequest = { trimSource = null },
            title = { Text("Export MP4 clip") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Choose a range of 1–60 seconds. Fast trim copies H.264 video without re-encoding. Cuts may move to nearby keyframes.")
                    OutlinedTextField(
                        startText, { startText = it.take(14) }, Modifier.fillMaxWidth(),
                        singleLine = true, label = { Text("Start (seconds)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    OutlinedTextField(
                        endText, { endText = it.take(14) }, Modifier.fillMaxWidth(),
                        singleLine = true, label = { Text("End (seconds)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    Text("Video duration: ${seconds(trimDurationMs * 1_000L)} s")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = keepAudio, onCheckedChange = { keepAudio = it })
                        Text("Include first AAC audio track if present")
                    }
                    Text("Uses the first H.264 video track and its source orientation. Player zoom, subtitles and effects are not baked in.")
                    if (!valid) Text("Enter a valid range inside the video.")
                }
            },
            confirmButton = {
                Button(enabled = valid, onClick = {
                    val request = ClipRequest(source, start!!, end!!, trimDurationMs * 1_000L, keepAudio)
                    trimSource = null
                    beginWork("Checking clip range…") {
                        plan = withContext(Dispatchers.IO) { planClip(appContext, request) }
                    }
                }) { Text("Review cut") }
            },
            dismissButton = { TextButton(onClick = { trimSource = null }) { Text("Cancel") } },
        )
    }

    val reviewed = plan
    if (reviewed != null) {
        LuminaAlertDialog(
            onDismissRequest = { plan = null },
            title = { Text("Review keyframe cut") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Requested: ${seconds(reviewed.request.startUs)} – ${seconds(reviewed.request.endUs)} s")
                    Text("Actual cut: ${seconds(reviewed.startUs)} – ${seconds(reviewed.endUs)} s")
                    Text("Audio: ${if (reviewed.audioIndex != null) "First AAC track" else "None"}")
                }
            },
            confirmButton = {
                Button(onClick = {
                    plan = null
                    beginWork("Exporting MP4…") {
                        val temporary = File.createTempFile("clip-", ".mp4", exportDirectory(appContext))
                        try {
                            withContext(Dispatchers.IO) { writeClip(appContext, reviewed, temporary) }
                            output = ExportOutput(temporary, suggestedName("clip", "mp4"), image = false)
                            chooseClip.launch(output!!.name)
                        } catch (error: Exception) {
                            deleteStage()
                            temporary.delete()
                            throw error
                        }
                    }
                }) { Text("Save MP4") }
            },
            dismissButton = { TextButton(onClick = { plan = null }) { Text("Cancel") } },
        )
    }

    working?.let { label ->
        LuminaAlertDialog(
            onDismissRequest = {},
            title = { Text(label) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = {},
            dismissButton = if (label != "Saving…") {
                { TextButton(onClick = { job?.cancel() }) { Text("Cancel") } }
            } else null,
        )
    }

    feedback?.let { message ->
        LuminaAlertDialog(
            onDismissRequest = { feedback = null },
            title = { Text("Video export") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { feedback = null }) { Text("OK") } },
        )
    }
    return ProExportControls(saveFrame = { frame() }, openClip = { clip() })
}

private tailrec fun Context.activityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext !== this) baseContext.activityOrNull() else null
    else -> null
}

private fun suggestedName(kind: String, extension: String): String =
    "Lumina_${kind}_${DateFormat.format("yyyyMMdd_HHmmss", Date())}.${extension}"

private fun exportDirectory(context: Context): File =
    File(context.cacheDir, "pro-exports").apply { if (!isDirectory && !mkdirs()) throw ExportProblem("Couldn't create temporary export storage.") }

private fun seconds(us: Long): String = String.format(Locale.US, "%.3f", us / 1_000_000.0).trimEnd('0').trimEnd('.')

private fun parseSeconds(value: String): Long? =
    value.trim().replace(',', '.').takeIf { it.matches(Regex("[0-9]{1,8}(\\.[0-9]{1,3})?")) }
        ?.toBigDecimalOrNull()?.movePointRight(6)?.longValueExact()

private inline fun <T> withExtractor(context: Context, uri: Uri, block: (MediaExtractor) -> T): T {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        if (extractor.drmInitData != null) throw ExportProblem("Protected sources can't be exported.")
        return block(extractor)
    } finally {
        extractor.release()
    }
}

private fun planClip(context: Context, request: ClipRequest): ClipPlan =
    withExtractor(context, request.uri) { input ->
        val formats = (0 until input.trackCount).associateWith { input.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
        val video = formats.entries.firstOrNull { it.value == "video/avc" }?.key
            ?: throw ExportProblem("Fast trim currently supports local H.264 videos.")
        val audio = if (request.audio) formats.entries.firstOrNull { it.value == "audio/mp4a-latm" }?.key else null
        input.selectTrack(video)
        input.seekTo(request.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val start = input.sampleTime.takeIf { it >= 0 && input.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0 }
            ?: throw ExportProblem("Couldn't find a playable start keyframe.")
        val duration = input.getTrackFormat(video).let {
            if (it.containsKey(MediaFormat.KEY_DURATION)) minOf(request.durationUs, it.getLong(MediaFormat.KEY_DURATION))
            else request.durationUs
        }
        val end = if (request.endUs >= duration) duration else {
            input.seekTo(request.endUs, MediaExtractor.SEEK_TO_NEXT_SYNC)
            input.sampleTime.takeIf { it >= request.endUs && it < duration } ?: duration
        }
        if (end - start !in MIN_CLIP_US..MAX_CLIP_US) {
            throw ExportProblem("The nearest keyframes make this cut shorter than 1 second or longer than 60 seconds. Choose a smaller or different range.")
        }
        ClipPlan(request, video, audio, start, end)
    }

private suspend fun writeClip(context: Context, plan: ClipPlan, output: File) {
    val coroutine = currentCoroutineContext()
    withExtractor(context, plan.request.uri) { input ->
        val mux = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            val tracks = listOfNotNull(plan.videoIndex, plan.audioIndex)
            val outputs = tracks.associateWith { mux.addTrack(input.getTrackFormat(it)) }
            val rotation = MediaMetadataRetriever().let { retriever ->
                try {
                    retriever.setDataSource(context, plan.request.uri)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
                } finally {
                    retriever.release()
                }
            }
            if (rotation in listOf(0, 90, 180, 270)) mux.setOrientationHint(rotation!!)
            mux.start()
            started = true
            val buffer = ByteBuffer.allocateDirect(MAX_SAMPLE_BYTES)
            val info = MediaCodec.BufferInfo()
            var wroteVideo = false
            var written = 0L
            for (track in tracks) {
                input.selectTrack(track)
                input.seekTo(plan.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (input.sampleTrackIndex == track) {
                    coroutine.ensureActive()
                    val time = input.sampleTime
                    val flags = input.sampleFlags
                    if (flags and (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                        throw ExportProblem("This clip contains encrypted or incomplete samples and can't be exported.")
                    }
                    if (track == plan.videoIndex && time >= plan.endUs && flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) break
                    if (track != plan.videoIndex && time >= plan.endUs) break
                    // Entire video GOPs are copied before the following sync frame so B-frame decode dependencies survive.
                    if (time >= plan.startUs) {
                        buffer.clear()
                        val length = input.readSampleData(buffer, 0)
                        if (length < 0) break
                        if (length > buffer.capacity()) throw ExportProblem("A video frame is too large for fast export.")
                        written += length
                        if (written > MAX_CLIP_BYTES) throw ExportProblem("This clip exceeds the 256 MiB fast-export limit.")
                        buffer.position(0)
                        buffer.limit(length)
                        val sampleKey = if (flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        info.set(0, length, time - plan.startUs, sampleKey)
                        mux.writeSampleData(outputs.getValue(track), buffer, info)
                        if (track == plan.videoIndex) wroteVideo = true
                    }
                    if (!input.advance()) break
                }
                input.unselectTrack(track)
            }
            if (!wroteVideo) throw ExportProblem("No video frames were available in that range.")
            mux.stop()
            started = false
            verifyClipOutput(output, expectAudio = plan.audioIndex != null)
        } finally {
            if (started) runCatching { mux.stop() }
            mux.release()
        }
    }
}

private fun verifyClipOutput(output: File, expectAudio: Boolean) {
    if (output.length() <= 0L) throw ExportProblem("No playable MP4 was produced.")
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(output.path)
        val candidates = (0 until extractor.trackCount).associateWith {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)
        }
        val video = candidates.entries.firstOrNull { it.value == "video/avc" }?.key
            ?: throw ExportProblem("The exported MP4 did not contain video.")
        if (expectAudio && "audio/mp4a-latm" !in candidates.values) {
            throw ExportProblem("The requested AAC track could not be saved.")
        }
        extractor.selectTrack(video)
        if (extractor.sampleTime < 0 || extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC == 0) {
            throw ExportProblem("The clip did not start on a readable keyframe.")
        }
    } finally {
        extractor.release()
    }
}
