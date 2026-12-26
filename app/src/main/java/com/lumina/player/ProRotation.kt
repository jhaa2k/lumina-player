package com.lumina.player

import android.content.pm.ActivityInfo
import android.graphics.Matrix
import android.net.Uri
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.VideoSize
import androidx.media3.ui.PlayerView
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

internal enum class ProScreenMode(val label: String, val request: Int?) {
    Auto("Auto (match video)", ActivityInfo.SCREEN_ORIENTATION_FULL_USER),
    Device("Follow device", ActivityInfo.SCREEN_ORIENTATION_FULL_USER),
    Portrait("Portrait", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT),
    LandscapeLeft("Landscape left", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE),
    LandscapeRight("Landscape right", ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE),
    Locked("Lock current orientation", ActivityInfo.SCREEN_ORIENTATION_LOCKED);
}

internal enum class ProFrameMode(val label: String) {
    Fit("Fit"), Fill("Fill"), Crop("Fill (crop)"), Stretch("Stretch"),
    Wide("16:9"), Standard("4:3"), Cinema("21:9"), Original("Original");
}

internal fun autoLuminaScreen(width: Int, height: Int, pixelAspect: Float, degrees: Int): ProScreenMode {
    if (width <= 0 || height <= 0) return ProScreenMode.Device
    val pixel = pixelAspect.takeIf { it.isFinite() && it > 0f } ?: 1f
    val raw = width.toDouble() * pixel / height
    val rotate = ((degrees % 360) + 360) % 360
    val ratio = if (rotate == 90 || rotate == 270) 1.0 / raw else raw
    return when {
        ratio >= 1.12 -> ProScreenMode.LandscapeLeft
        ratio <= 1.0 / 1.12 -> ProScreenMode.Portrait
        else -> ProScreenMode.Device
    }
}

internal fun rotationKey(uri: Uri): String =
    "video_angle_" + MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

internal fun canRequestScreenMode(activity: ComponentActivity?): Boolean =
    activity != null && !activity.isInMultiWindowMode && !activity.isInPictureInPictureMode &&
        activity.resources.configuration.smallestScreenWidthDp < 600

internal fun requestProScreen(activity: ComponentActivity, mode: ProScreenMode, original: Int): Boolean {
    val fallback = mode == ProScreenMode.Auto || mode == ProScreenMode.Device
    if (!fallback && !canRequestScreenMode(activity)) return false
    return runCatching {
        activity.requestedOrientation = if (fallback && !canRequestScreenMode(activity)) original else mode.request ?: original
    }.isSuccess
}

// Apply only to the decoded video texture. Media3's controller and subtitle layers
// are siblings, so rotation never affects touches or the caption baseline.
internal fun transformProVideo(view: PlayerView, size: VideoSize, angle: Int, mode: ProFrameMode,
                               zoom: Float = 1f, focusX: Float = .5f, focusY: Float = .5f) {
    val texture = view.videoSurfaceView as? TextureView ?: return
    if (texture.width == 0 || texture.height == 0 || size.width <= 0 || size.height <= 0) return
    val w = texture.width.toFloat()
    val h = texture.height.toFloat()
    val rawW = size.width * size.pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f }.orDefault()
    val rawH = size.height.toFloat()
    val degrees = (size.unappliedRotationDegrees + angle + 360) % 360
    val swapped = degrees == 90 || degrees == 270
    val videoW = if (swapped) rawH else rawW
    val videoH = if (swapped) rawW else rawH
    val targetAspect = when (mode) { ProFrameMode.Wide -> 16f/9; ProFrameMode.Standard -> 4f/3; ProFrameMode.Cinema -> 21f/9; else -> null }
    val boundW = targetAspect?.let { min(w, h * it) } ?: w
    val boundH = targetAspect?.let { min(h, w / it) } ?: h
    val scaleX = boundW / videoW
    val scaleY = boundH / videoH
    val scale = when (mode) {
        ProFrameMode.Fill, ProFrameMode.Crop -> max(scaleX, scaleY)
        ProFrameMode.Original -> min(1f, min(scaleX, scaleY))
        else -> min(scaleX, scaleY)
    }
    val magnify = zoom.coerceIn(1f, 4f)
    val scaledWidth = videoW * (if (mode == ProFrameMode.Stretch) scaleX else scale) * magnify
    val scaledHeight = videoH * (if (mode == ProFrameMode.Stretch) scaleY else scale) * magnify
    val maxPanX = ((scaledWidth - w) / 2f).coerceAtLeast(0f)
    val maxPanY = ((scaledHeight - h) / 2f).coerceAtLeast(0f)
    val panX = ((w / 2f - w * focusX) * (magnify - 1f)).coerceIn(-maxPanX, maxPanX)
    val panY = ((h / 2f - h * focusY) * (magnify - 1f)).coerceIn(-maxPanY, maxPanY)
    val matrix = Matrix().apply {
        setScale(rawW / w, rawH / h)
        postTranslate(-rawW / 2f, -rawH / 2f)
        postRotate(degrees.toFloat())
        postScale(
            (if (mode == ProFrameMode.Stretch) scaleX else scale) * magnify,
            (if (mode == ProFrameMode.Stretch) scaleY else scale) * magnify,
        )
        postTranslate(w / 2f + panX, h / 2f + panY)
    }
    texture.setTransform(matrix)
    if (angle != 0 && texture.tag != angle &&
        view.context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
        android.util.Log.d("LuminaPlayback", "Applied video texture angle $angle")
    }
    texture.tag = angle
}

private fun Float?.orDefault(): Float = this ?: 1f

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProRotationDialog(
    screenMode: ProScreenMode,
    videoAngle: Int,
    screenAvailable: Boolean,
    onScreenMode: (ProScreenMode) -> Unit,
    onAngle: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    LuminaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rotate") },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Text("Screen orientation", style = MaterialTheme.typography.titleMedium)
                if (!screenAvailable) Text("Android controls screen orientation in this window. Video rotation still works.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
                ProScreenMode.values().forEach { mode ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = screenMode == mode, enabled = mode == ProScreenMode.Auto || mode == ProScreenMode.Device || screenAvailable,
                            onClick = { onScreenMode(mode) })
                        TextButton(onClick = { onScreenMode(mode) }, enabled = mode == ProScreenMode.Auto || mode == ProScreenMode.Device || screenAvailable) { Text(mode.label) }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                Text("Video angle", style = MaterialTheme.typography.titleMedium)
                Text("Controls and subtitles stay upright.", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (angle in listOf(0, 90, 180, 270)) {
                        FilterChip(selected = angle == videoAngle, onClick = { onAngle(angle) },
                            label = { Text("$angle°") }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
