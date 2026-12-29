package com.lumina.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import android.net.Uri
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

/**
 * Draws on top of the video without becoming a hit target itself. Only buttons
 * and the timeline receive pointer input; gaps still reach the video gestures.
 * Instantiate while controls are visible so the progress sampler stops when hidden.
 */
@Composable
internal fun LuminaTransport(
    player: ExoPlayer,
    skipSeconds: Int,
    showTicks: Boolean,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = Color(0xFF8FE3FF),
    highContrast: Boolean = false,
    showSkip: Boolean = true,
    compact: Boolean = false,
    showTime: Boolean = true,
    showBuffered: Boolean = true,
    onScrubbingChanged: (Boolean) -> Unit = {},
    opacity: Float = .8f,
    tint: Color = Color(0xFF171B1D), chrome: LuminaOverlayPalette? = null, radius: Int = 32,
    remaining: Boolean = false, onToggleTime: () -> Unit = {}, lineDp: Int = 2, thumbDp: Int = 4,
    mediaUri: Uri? = null, seekPreviewEnabled: Boolean = true,
    qualityLabel: String = "Auto", onQuickAction: (String) -> Unit = {},
) {
    var playing by remember(player) { mutableStateOf(false) }
    var position by remember(player) { mutableLongStateOf(player.currentPosition.coerceAtLeast(0L)) }
    var buffered by remember(player) { mutableLongStateOf(player.bufferedPosition.coerceAtLeast(0L)) }
    var duration by remember(player) { mutableLongStateOf(player.duration.coerceAtLeast(0L)) }
    var seekable by remember(player) { mutableStateOf(false) }
    var dragFraction by remember(player) { mutableStateOf<Float?>(null) }
    var dragOrigin by remember(player) { mutableLongStateOf(0L) }
    val context = LocalContext.current.applicationContext
    var previewFrame by remember(player, mediaUri) { mutableStateOf<Bitmap?>(null) }
    val dragging = dragFraction != null
    LaunchedEffect(player, mediaUri, dragging, seekPreviewEnabled) {
        previewFrame = null
        val uri = mediaUri ?: return@LaunchedEffect
        if (!dragging || !seekPreviewEnabled) return@LaunchedEffect
        val session = LuminaSeekFrameSession(context, uri)
        var requested = -1L
        var refined = false
        try {
            while (dragFraction != null) {
                val target = ((duration * (dragFraction ?: 0f)).toLong().coerceIn(0L, (duration - 1).coerceAtLeast(0L)) / 500L) * 500L
                val precise = target == requested
                if (target != requested || !refined) {
                    requested = target
                    refined = precise
                    val frame = session.frame(target, precise)
                    if (dragFraction != null && frame != null) {
                        previewFrame = frame
                        playerDebug(context, "Timeline preview decoded")
                    }
                }
                delay(if (refined) 80L else 45L)
            }
        } finally { session.close() }
    }
    val reportActivity by rememberUpdatedState(onInteraction)
    val reportScrub by rememberUpdatedState(onScrubbingChanged)
    fun sample() {
        playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        duration = player.duration.coerceAtLeast(0L)
        position = player.currentPosition.coerceAtLeast(0L)
        buffered = if (showBuffered) player.bufferedPosition.coerceAtLeast(0L) else 0L
        seekable = duration > 0L && player.isCurrentMediaItemSeekable &&
            player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
    }
    DisposableEffect(player, showBuffered) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = sample()
        }
        player.addListener(listener)
        sample()
        onDispose {
            player.removeListener(listener)
        }
    }
    DisposableEffect(player) {
        onDispose { if (dragFraction != null) reportScrub(false) }
    }
    LaunchedEffect(player, showBuffered, playing) {
        if (playing) while (true) {
            sample()
            delay(200L)
        }
    }
    fun seek(target: Long): Boolean {
        if (!player.isCurrentMediaItemSeekable || player.duration <= 0L ||
            !player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return false
        val bounded = target.coerceIn(0L, player.duration)
        player.seekTo(bounded)
        position = bounded
        reportActivity()
        return true
    }
    val interval = skipSeconds.coerceIn(1, 120) * 1000L
    val palette = chrome ?: luminaOverlayPalette(if (highContrast) Color.Black else tint, if (highContrast) .96f else opacity, accent)
    val pill = palette.fill
    val foreground = palette.ink
    val centerAccent = palette.accent
    val timelineAccent = centerAccent
    Box(modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.Center)
                .padding(horizontal = if (compact) 4.dp else 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showSkip) LuminaSkipControl(Mark.SeekBack, (interval / 1000).toString(), "Back ${interval / 1000} seconds", seekable, foreground) {
                seek(player.currentPosition - interval)
            }
            LuminaTransportButton(
                if (playing) Mark.Pause else Mark.Play,
                if (playing) "Pause" else "Play",
                player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE),
                if (compact) 48.dp else 56.dp, centerAccent,
            ) {
                if (playing) player.pause() else {
                    if (player.playbackState == Player.STATE_ENDED &&
                        player.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)) {
                        player.seekToDefaultPosition()
                    }
                    player.play()
                }
                reportActivity()
            }
            if (showSkip) LuminaSkipControl(Mark.SeekForward, (interval / 1000).toString(), "Forward ${interval / 1000} seconds", seekable, foreground) {
                seek(player.currentPosition + interval)
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = if (compact) 14.dp else 22.dp, vertical = if (compact) 2.dp else 6.dp),
        ) {
            val progress = if (duration > 0) (position.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
            val buffer = if (duration > 0) (buffered.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
            val preview = dragFraction?.let { (duration * it.toDouble()).roundToLong() } ?: position
            dragFraction?.let { drag ->
                // Position follows the actual thumb, keeping the complete preview on screen.
                BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 5.dp)) {
                    val cardWidth = (if (compact) 120.dp else 160.dp).coerceAtMost(maxWidth)
                    val offset = luminaPreviewOffset(maxWidth.value, cardWidth.value, drag, luminaTimelineInset(thumbDp)).dp
                    Column(Modifier.absoluteOffset(x = offset).width(cardWidth)
                        .clip(RoundedCornerShape(radius.coerceIn(0, 40).dp)).background(pill).padding(5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (seekPreviewEnabled) {
                            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9)
                                .clip(RoundedCornerShape(9.dp)).background(pill.copy(alpha = 1f)),
                                contentAlignment = Alignment.Center) {
                                val frame = previewFrame
                                if (frame != null) {
                                    LaunchedEffect(frame) { playerDebug(context, "Timeline thumbnail displayed") }
                                    Image(frame.asImageBitmap(), contentDescription = "Seek frame preview",
                                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                                }
                                else LuminaMark(Mark.Clock, foreground, Modifier.size(20.dp))
                            }
                        }
                        Text(luminaTransportTime(preview), color = foreground,
                            style = MaterialTheme.typography.labelMedium, modifier = Modifier.semantics { contentDescription = "Seek preview time" })
                        val delta = preview - dragOrigin
                        Text((if (delta < 0) "−" else "+") + luminaTransportTime(kotlin.math.abs(delta)),
                            color = centerAccent, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.semantics { contentDescription = "Seek time difference" })
                    }
                }
            }
            Column(Modifier.fillMaxWidth()) {
            if (showTime) Row(
                Modifier.fillMaxWidth().padding(horizontal = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(luminaTransportTime(preview), color = foreground,
                    modifier = Modifier.background(pill.copy(alpha = .92f), RoundedCornerShape(24.dp)).padding(horizontal = 12.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium.luminaVideoShadow(foreground))
                Text(if (duration <= 0) "--:--" else if (remaining) "−" + luminaTransportTime((duration - preview).coerceAtLeast(0)) else luminaTransportTime(duration), color = foreground,
                    modifier = Modifier.clickable(enabled = duration > 0, role = Role.Button,
                        onClickLabel = if (remaining) "Show total duration" else "Show remaining time") {
                        onToggleTime(); reportActivity()
                    }.sizeIn(minWidth = 48.dp, minHeight = if (compact) 40.dp else 48.dp).wrapContentSize(Alignment.CenterEnd),
                    style = MaterialTheme.typography.labelMedium.luminaVideoShadow(foreground), textAlign = TextAlign.End)
            }
            LuminaSeekTimeline(
                fraction = dragFraction ?: progress,
                buffer = buffer,
                enabled = seekable,
                ticks = showTicks, dragging = dragging,
                accent = timelineAccent, ink = foreground, lineDp = lineDp, thumbDp = thumbDp,
                stateText = if (duration > 0) "${luminaTransportTime(preview)} of ${luminaTransportTime(duration)}" else "Unavailable",
                onStart = { value ->
                    dragOrigin = player.currentPosition.coerceAtLeast(0L)
                    dragFraction = value
                    reportScrub(true)
                    reportActivity()
                },
                onMove = { value -> dragFraction = value; reportActivity() },
                onEnd = { value, commit ->
                    dragFraction = null
                    if (commit && seek((duration * value.toDouble()).roundToLong())) {
                        playerDebug(context, "Timeline seek committed: " + (duration * value.toDouble()).roundToLong())
                    }
                    reportScrub(false)
                    reportActivity()
                },
                onAccessibilitySet = { value -> seek((duration * value.toDouble()).roundToLong()) },
                onKeyboardStep = { direction -> seek(player.currentPosition + direction * interval) },
            )
            }
            Surface(
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 2.dp),
                shape = RoundedCornerShape(32.dp),
                color = Color(0xFF17171D).copy(alpha = .94f),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .12f)),
            ) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf("Zoom", "Speed", "Subs", "Audio", qualityLabel).forEach { label ->
                        Row(
                            Modifier.clickable { onQuickAction(label); reportActivity() }.padding(horizontal = 3.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val mark = when (label) {
                                "Zoom" -> Mark.Expand
                                "Speed" -> Mark.Clock
                                "Subs" -> Mark.Captions
                                "Audio" -> Mark.Sound
                                else -> Mark.Info
                            }
                            LuminaMark(mark, Color.White, Modifier.size(19.dp))
                            Text(
                                if (label == "Speed") "${player.playbackParameters.speed}x" else label,
                                color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LuminaSkipControl(mark: Mark, seconds: String, label: String, enabled: Boolean, tint: Color, onClick: () -> Unit) {
    Row(
        Modifier.clickable(enabled = enabled, onClickLabel = label, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LuminaVideoMark(mark, tint.copy(alpha = if (enabled) 1f else .37f), Modifier.size(29.dp))
        Text(seconds, color = tint.copy(alpha = if (enabled) 1f else .37f),
            style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun LuminaTransportButton(
    mark: Mark, label: String, enabled: Boolean, target: Dp, tint: Color, onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(target).semantics { contentDescription = label },
    ) { LuminaVideoMark(mark, tint.copy(alpha = if (enabled) 1f else .37f), Modifier.size(if (target > 48.dp) 30.dp else 22.dp)) }
}

@Composable
private fun LuminaSeekTimeline(
    fraction: Float,
    buffer: Float,
    enabled: Boolean,
    ticks: Boolean,
    dragging: Boolean,
    accent: Color,
    ink: Color,
    stateText: String,
    lineDp: Int, thumbDp: Int,
    onStart: (Float) -> Unit,
    onMove: (Float) -> Unit,
    onEnd: (Float, Boolean) -> Unit,
    onAccessibilitySet: (Float) -> Boolean,
    onKeyboardStep: (Int) -> Boolean,
) {
    val startScrub by rememberUpdatedState(onStart)
    val moveScrub by rememberUpdatedState(onMove)
    val endScrub by rememberUpdatedState(onEnd)
    val inset = luminaTimelineInset(thumbDp).dp
    val input = if (!enabled) Modifier else Modifier
        .onKeyEvent {
            if (it.type != KeyEventType.KeyDown) false
            else when (it.key) {
                Key.DirectionLeft -> onKeyboardStep(-1)
                Key.DirectionRight -> onKeyboardStep(1)
                else -> false
            }
        }
        .focusable()
        .pointerInput(enabled) {
            fun normalized(px: Float): Float {
                val pad = inset.toPx()
                return ((px - pad) / (size.width - pad * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
            }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                down.consume()
                var latest = normalized(down.position.x)
                var commit = false
                startScrub(latest)
                try {
                    while (true) {
                        val e = awaitPointerEvent()
                        val change = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || e.changes.any { it.id != down.id && it.pressed }) break
                        latest = normalized(change.position.x)
                        change.consume()
                        if (!change.pressed) { commit = true; break }
                        moveScrub(latest)
                    }
                } finally {
                    endScrub(latest, commit)
                }
            }
        }
    Canvas(Modifier.fillMaxWidth().height(48.dp).then(input).semantics {
        contentDescription = "Seek timeline"
        stateDescription = stateText
        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        if (enabled) setProgress { onAccessibilitySet(it.coerceIn(0f, 1f)) }
    }) {
        val left = inset.toPx()
        val right = (size.width - left).coerceAtLeast(left)
        val centerY = size.height * .42f
        val lineWidth = lineDp.dp.toPx()
        fun point(progress: Float) = Offset(left + (right - left) * progress, centerY)
        drawLine(ink.copy(alpha = .55f), point(0f), point(1f), lineWidth, StrokeCap.Round)
        if (buffer > 0f) drawLine(ink.copy(alpha = .72f), point(0f), point(buffer), lineWidth, StrokeCap.Round)
        if (enabled && fraction > 0f) drawLine(accent, point(0f), point(fraction), lineWidth, StrokeCap.Round)
        if (ticks && enabled) {
            val count = if (size.width > 540.dp.toPx()) 16 else 8
            for (index in 0..count) {
                val unit = index / count.toFloat()
                val x = point(unit).x
                val tickStart = centerY + 5.dp.toPx()
                val tickEnd = tickStart + (if (index % 4 == 0) 5.dp else 3.dp).toPx()
                drawLine(
                    if (unit <= fraction) accent.copy(alpha = .70f) else ink.copy(alpha = .55f),
                    Offset(x, tickStart), Offset(x, tickEnd), 1.dp.toPx(), StrokeCap.Round,
                )
            }
        }
        if (enabled) drawCircle(accent, radius = (thumbDp + if (dragging) 2 else 0).dp.toPx(), center = point(fraction))
    }
}

private fun luminaTransportTime(ms: Long): String {
    val total = ms.coerceAtLeast(0L) / 1000
    val hours = total / 3600
    val minutes = (total / 60) % 60
    val seconds = total % 60
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
}

/** Dragged knob grows by 2dp. Reserve that diameter's radius even at both ends. */
internal fun luminaTimelineInset(thumbDp: Int): Float = maxOf(9f, thumbDp.coerceIn(3, 9) + 2f)

/** Left edge of the preview, in the same coordinate space as the seek canvas. */
internal fun luminaPreviewOffset(width: Float, cardWidth: Float, fraction: Float, inset: Float): Float {
    val safeWidth = width.coerceAtLeast(0f)
    val card = cardWidth.coerceIn(0f, safeWidth)
    val pad = inset.coerceIn(0f, safeWidth / 2f)
    return (pad + (safeWidth - 2f * pad) * fraction.coerceIn(0f, 1f) - card / 2f)
        .coerceIn(0f, safeWidth - card)
}
