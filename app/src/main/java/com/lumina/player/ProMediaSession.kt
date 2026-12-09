package com.lumina.player

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

internal data class ProAudioState(
    val title: String,
    val playing: Boolean,
    val loading: Boolean,
    val failure: Boolean = false,
    val timerRemainingMs: Long? = null,
    val sleepAtEnd: Boolean = false,
)

internal data class ProAudioReturn(val uri: Uri, val title: String, val positionMs: Long)

internal data class ProAudioRequest(
    val mediaItem: MediaItem,
    val title: String,
    val positionMs: Long,
    val parameters: PlaybackParameters,
    val tracks: TrackSelectionParameters,
    val volume: Float,
)

/** Owns audio, the MediaSession, foreground notification and timer after a user-approved handoff. */
class ProMediaSessionService : MediaSessionService() {
    private val handler = Handler(Looper.getMainLooper())
    private val local = LocalBinder()
    private val models = MutableStateFlow<ProAudioState?>(null)
    internal val status: StateFlow<ProAudioState?> get() = models
    private lateinit var equalizer: LuminaEqSession
    private lateinit var engine: ExoPlayer
    private lateinit var mediaSession: MediaSession
    private var current: ProAudioRequest? = null
    private var failure = false
    private var timerMode = TimerMode.Off
    private var timerFade = true
    private var deadline = 0L
    private var preFadeVolume: Float? = null
    private var reportedPlaying = false

    private enum class TimerMode { Off, Countdown, End }

    internal inner class LocalBinder : Binder() {
        val service: ProMediaSessionService get() = this@ProMediaSessionService
    }

    private val timerTick = object : Runnable {
        override fun run() {
            if (timerMode == TimerMode.Off || current == null) return
            val remaining = remainingMs()
            if (timerMode == TimerMode.Countdown && remaining == 0L) {
                finishSleep()
                return
            }
            if (timerFade && remaining != null && remaining <= 10_000L && engine.isPlaying) {
                val initial = preFadeVolume ?: engine.volume.also { preFadeVolume = it }
                engine.volume = initial * (remaining / 10_000f).coerceIn(0f, 1f)
            } else restoreGain()
            publish()
            handler.postDelayed(this, if (remaining != null && remaining <= 10_000L) 200L else 1000L)
        }
    }

    private val listener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) { equalizer.attach(audioSessionId) }

        override fun onEvents(player: Player, events: Player.Events) {
            if (current == null) return
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED) {
                if (timerMode == TimerMode.End) finishSleep() else stopAudio()
                return
            }
            if (player.isPlaying && !reportedPlaying) {
                reportedPlaying = true
                debug("Pro background audio playing")
            }
            publish()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && timerMode == TimerMode.End &&
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
            ) finishSleep()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (current == null) return
            failure = true
            cancelSleep()
            engine.pause()
            unlinkNotification()
            publish()
            debug("Pro background audio error " + error.errorCodeName)
        }
    }

    override fun onCreate() {
        super.onCreate()
        equalizer = LuminaEqSession(this)
        engine = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_LOCAL)
            addListener(listener)
        }
        equalizer.attach(engine.audioSessionId)
        val openApp = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        mediaSession = MediaSession.Builder(this, engine)
            .setSessionActivity(openApp)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    if (controller.packageName != packageName && !controller.isTrusted) {
                        return MediaSession.ConnectionResult.reject()
                    }
                    return super.onConnect(session, controller)
                }
            })
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return if (intent?.action == LOCAL_BIND) local else super.onBind(intent)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        if (current != null && !failure &&
            (controllerInfo.packageName == packageName || controllerInfo.isTrusted)
        ) mediaSession else null

    // Playback is not silently restarted after a process kill.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Removing the Activity does not stop explicit background listening.
        // Paused/failed audio does not keep a service alive after task removal.
        if (!engine.playWhenReady || current == null || failure) stopAudio()
    }

    internal fun playAudio(request: ProAudioRequest): Boolean {
        // Called by the visible UI and never by a receiver or automatic launch.
        if (!::engine.isInitialized || request.mediaItem.localConfiguration == null) return false
        cancelSleep()
        engine.pause()
        current = request
        failure = false
        reportedPlaying = false
        return try {
            if (!isSessionAdded(mediaSession)) addSession(mediaSession)
            engine.trackSelectionParameters = request.tracks.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .build()
            engine.repeatMode = Player.REPEAT_MODE_OFF
            engine.playbackParameters = request.parameters
            engine.volume = request.volume.coerceIn(0f, 1f)
            val safeMetadata = request.mediaItem.mediaMetadata.buildUpon().setTitle(request.title).build()
            engine.setMediaItem(request.mediaItem.buildUpon().setMediaMetadata(safeMetadata).build(), request.positionMs)
            engine.prepare()
            engine.play()
            publish()
            true
        } catch (_: RuntimeException) {
            stopAudio()
            false
        }
    }

    internal fun togglePlayback() {
        if (current == null || failure) return
        if (engine.playWhenReady) {
            engine.pause()
            restoreGain()
        } else {
            if (!isSessionAdded(mediaSession)) addSession(mediaSession)
            engine.play()
        }
        publish()
    }

    internal fun stopAudio() {
        current = null
        failure = false
        reportedPlaying = false
        cancelSleep()
        engine.pause()
        engine.clearMediaItems()
        unlinkNotification()
        models.value = null
    }

    internal fun openVideo(): ProAudioReturn? {
        val request = current ?: return null
        val uri = request.mediaItem.localConfiguration?.uri ?: return null
        val ownedPosition = if (failure || engine.currentMediaItem == null) request.positionMs else engine.currentPosition
        val position = if (engine.isCurrentMediaItemLive) 0L else ownedPosition.coerceAtLeast(0L)
        val next = ProAudioReturn(uri, request.title, position)
        stopAudio()
        return next
    }

    internal fun sleepIn(minutes: Int, fade: Boolean) {
        if (current == null || failure) return
        cancelSleep()
        if (minutes !in 1..720) { publish(); return }
        timerFade = fade
        timerMode = TimerMode.Countdown
        deadline = SystemClock.elapsedRealtime() + minutes * 60_000L
        timerTick.run()
    }

    internal fun sleepAtEnd(fade: Boolean) {
        if (current == null || failure || !canSleepAtEnd()) return
        cancelSleep()
        timerFade = fade
        timerMode = TimerMode.End
        engine.setPauseAtEndOfMediaItems(true)
        timerTick.run()
    }

    internal fun canSleepAtEnd(): Boolean = !engine.isCurrentMediaItemLive && engine.duration > 0

    private fun remainingMs(): Long? = when (timerMode) {
        TimerMode.Off -> null
        TimerMode.Countdown -> (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        TimerMode.End ->
            if (!canSleepAtEnd()) null
            else ((engine.duration - engine.currentPosition).coerceAtLeast(0L) / engine.playbackParameters.speed).toLong()
    }

    private fun cancelSleep() {
        timerMode = TimerMode.Off
        deadline = 0L
        handler.removeCallbacks(timerTick)
        if (engine.getPauseAtEndOfMediaItems()) engine.setPauseAtEndOfMediaItems(false)
        restoreGain()
    }

    private fun finishSleep() {
        if (timerMode == TimerMode.Off) return
        val atEnd = timerMode == TimerMode.End
        cancelSleep()
        engine.pause()
        if (atEnd) stopAudio() else unlinkNotification()
        publish()
        debug("Pro background sleep elapsed")
    }

    private fun restoreGain() {
        val gain = preFadeVolume ?: return
        preFadeVolume = null
        engine.volume = gain
    }

    private fun unlinkNotification() {
        if (isSessionAdded(mediaSession)) removeSession(mediaSession)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publish() {
        val active = current
        models.value = if (active == null) null else ProAudioState(
            title = active.title,
            playing = engine.isPlaying,
            loading = !failure && engine.playWhenReady && engine.playbackState == Player.STATE_BUFFERING,
            failure = failure,
            timerRemainingMs = remainingMs(),
            sleepAtEnd = timerMode == TimerMode.End,
        )
    }

    private fun debug(event: String) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) Log.d("LuminaPlayback", event)
    }

    override fun onDestroy() {
        handler.removeCallbacks(timerTick)
        if (::engine.isInitialized) engine.removeListener(listener)
        if (::mediaSession.isInitialized) mediaSession.release()
        if (::equalizer.isInitialized) equalizer.close()
        if (::engine.isInitialized) engine.release()
        super.onDestroy()
    }

    internal companion object {
        const val LOCAL_BIND = "com.lumina.player.BIND_BACKGROUND_AUDIO"
    }
}

internal class ProBackgroundAudio {
    internal var service by mutableStateOf<ProMediaSessionService?>(null)
    val isReady: Boolean get() = service != null

    /** Caller must close the UI-owned video only after this returns true. */
    fun startFrom(player: ExoPlayer, title: String, privateItem: Boolean = false): Boolean {
        val target = service ?: return false
        val media = player.currentMediaItem ?: return false
        val uri = media.localConfiguration?.uri ?: return false
        if (privateItem || uri.scheme !in listOf("content", "file", "http", "https") ||
            !player.currentTracks.isTypeSupported(C.TRACK_TYPE_AUDIO)
        ) return false
        val safeTitle = title.trim().take(120).ifBlank { "Lumina audio" }
        val snapshot = ProAudioRequest(
            mediaItem = media,
            title = safeTitle,
            positionMs = if (player.isCurrentMediaItemSeekable) player.currentPosition.coerceAtLeast(0L) else C.TIME_UNSET,
            parameters = player.playbackParameters,
            tracks = player.trackSelectionParameters,
            volume = player.volume,
        )
        val wasPlaying = player.playWhenReady
        player.pause() // Never allow both players to speak simultaneously.
        val started = target.playAudio(snapshot)
        if (!started && wasPlaying) player.play()
        return started
    }

    fun stop() { service?.stopAudio() }
}

/** Keep this binding at App scope, independent of video and library navigation. */
@Composable
internal fun rememberProBackgroundAudio(): ProBackgroundAudio {
    val context = LocalContext.current.applicationContext
    val handle = remember(context) { ProBackgroundAudio() }
    DisposableEffect(context, handle) {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                handle.service = (binder as? ProMediaSessionService.LocalBinder)?.service
            }
            override fun onServiceDisconnected(name: ComponentName?) { handle.service = null }
            override fun onBindingDied(name: ComponentName?) { handle.service = null }
            override fun onNullBinding(name: ComponentName?) { handle.service = null }
        }
        val intent = Intent(context, ProMediaSessionService::class.java).setAction(ProMediaSessionService.LOCAL_BIND)
        val bound = runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        onDispose {
            handle.service = null
            if (bound) context.unbindService(connection)
        }
    }
    return handle
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProBackgroundAudioBar(handle: ProBackgroundAudio, onOpenVideo: (Uri, String, Long) -> Unit) {
    val service = handle.service ?: return
    val item by service.status.collectAsState()
    val active = item ?: return
    val context = LocalContext.current
    val settings = remember(context) { context.getSharedPreferences("lumina", 0) }
    var showSleep by remember(service) { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text("Background audio", style = MaterialTheme.typography.labelMedium)
            Text(active.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            if (active.failure) {
                Text("Audio-only playback failed. Open the video to try again.", style = MaterialTheme.typography.bodySmall)
            } else if (active.sleepAtEnd) {
                Text("Sleep: end of video", style = MaterialTheme.typography.bodySmall)
            } else if (active.timerRemainingMs != null) {
                val seconds = active.timerRemainingMs / 1000L
                Text("Sleep: " + String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60), style = MaterialTheme.typography.bodySmall)
            } else if (active.loading) {
                Text("Loading audio…", style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                if (!active.failure) {
                    TextButton(onClick = service::togglePlayback) {
                        Text(if (active.playing || active.loading) "Pause" else "Play")
                    }
                }
                TextButton(onClick = {
                    service.openVideo()?.let { selected -> onOpenVideo(selected.uri, selected.title, selected.positionMs) }
                }) { Text("Open video") }
                TextButton(onClick = service::stopAudio) { Text("Stop") }
                if (!active.failure) {
                    androidx.compose.foundation.layout.Box {
                        TextButton(onClick = { showSleep = true }) { Text("Sleep") }
                        DropdownMenu(expanded = showSleep, onDismissRequest = { showSleep = false }) {
                            for (minutes in listOf(0, 15, 30, 45, 60)) {
                                DropdownMenuItem(
                                    text = { Text(if (minutes == 0) "Off" else "$minutes min") },
                                    onClick = {
                                        service.sleepIn(minutes, settings.getBoolean("pro_sleep_fade", true))
                                        showSleep = false
                                    },
                                )
                            }
                            DropdownMenuItem(
                                enabled = service.canSleepAtEnd(),
                                text = { Text("End of video") },
                                onClick = {
                                    service.sleepAtEnd(settings.getBoolean("pro_sleep_fade", true))
                                    showSleep = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
