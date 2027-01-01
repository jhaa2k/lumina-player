package com.lumina.player

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.util.Locale

private val Ink = Color(0xFF101014)
private val PanelColor = Color(0xFF1B1A22)
private val PanelRaised = Color(0xFF25232E)
private val Accent = Color(0xFFB69CFF)
private val Muted = Color(0xFFA7A3B2)

data class VideoEntry(val uri: Uri, val name: String, val duration: Long, val size: Long)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(16,16,20)
        window.navigationBarColor = android.graphics.Color.rgb(16,16,20)
        setContent { LuminaApp() }
    }
}

@Composable
private fun LuminaApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("lumina_playback", Context.MODE_PRIVATE) }
    var videos by remember { mutableStateOf(emptyList<VideoEntry>()) }
    var selected by remember { mutableStateOf<VideoEntry?>(null) }
    var tab by remember { mutableStateOf("Home") }
    var permissionGranted by remember { mutableStateOf(hasVideoPermission(context)) }
    var resumeEnabled by remember { mutableStateOf(prefs.getBoolean("resume_enabled", true)) }
    var darkTheme by remember { mutableStateOf(prefs.getBoolean("dark_theme", true)) }
    var query by remember { mutableStateOf("") }
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionGranted = granted
        if (granted) videos = loadVideos(context)
    }
    LaunchedEffect(permissionGranted) {
        if (permissionGranted) videos = loadVideos(context)
        else permissionLauncher.launch(permission)
    }
    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(player) { onDispose { player.release() } }

    MaterialTheme(colorScheme = if (darkTheme) darkColorScheme(
        primary = Accent, background = Ink, surface = PanelColor, onBackground = Color.White,
        onSurface = Color.White, secondary = Muted
    ) else lightColorScheme(primary = Color(0xFF6750A4))) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (selected != null) {
                PlayerScreen(
                    video = selected!!, player = player, prefs = prefs, resumeEnabled = resumeEnabled,
                    onBack = { savePosition(player, selected!!, prefs); player.pause(); selected = null; tab = "Home" }
                )
            } else {
                Column(Modifier.fillMaxSize()) {
                    when (tab) {
                        "Library" -> LibraryScreen(videos, query, { query = it }, { selected = it }, {
                            if (permissionGranted) videos = loadVideos(context) else permissionLauncher.launch(permission)
                        })
                        "Settings" -> SettingsScreen(resumeEnabled, { resumeEnabled = it; prefs.edit().putBoolean("resume_enabled", it).apply() }, darkTheme, {
                            darkTheme = it; prefs.edit().putBoolean("dark_theme", it).apply()
                        })
                        else -> HomeScreen(videos, prefs, { selected = it }, { tab = "Library" })
                    }
                    NavigationBar(containerColor = PanelColor, contentColor = Muted) {
                        listOf("Home" to Icons.Default.Home, "Library" to Icons.Default.VideoLibrary, "Settings" to Icons.Default.Settings).forEach { (label, icon) ->
                            NavigationBarItem(selected = tab == label, onClick = { tab = label }, icon = { Icon(icon, null) }, label = { Text(label) })
                        }
                    }
                }
            }
        }
    }
}

private fun hasVideoPermission(context: Context): Boolean {
    val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
    return ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
}

private fun loadVideos(context: Context): List<VideoEntry> {
    val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE)
    val result = mutableListOf<VideoEntry>()
    try {
        context.contentResolver.query(collection, projection, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val name = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val duration = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val size = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            while (c.moveToNext()) result += VideoEntry(
                ContentUris.withAppendedId(collection, c.getLong(id)),
                c.getString(name) ?: "Video", c.getLong(duration), c.getLong(size)
            )
        }
    } catch (_: SecurityException) { }
    return result
}

@Composable
private fun HomeScreen(videos: List<VideoEntry>, prefs: android.content.SharedPreferences, play: (VideoEntry) -> Unit, openLibrary: () -> Unit) {
    val resume = remember(videos) { videos.firstOrNull { prefs.getLong("pos_" + it.uri.toString(), 0L) > 3000L } }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(22.dp))
        Text("Lumina", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("Your offline video space", color = Muted)
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Continue watching", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = openLibrary) { Text("See all") }
        }
        if (resume != null) {
            Card(colors = CardDefaults.cardColors(containerColor = PanelColor), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().clickable { play(resume) }) {
                Column(Modifier.padding(18.dp)) {
                    Icon(Icons.Default.PlayCircleFilled, null, tint = Accent, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(14.dp))
                    Text(resume.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Resume at " + formatTime(prefs.getLong("pos_" + resume.uri.toString(), 0L)), color = Muted)
                }
            }
        } else EmptyState("No recent playback", "Play a video and Lumina will keep your place.")
        Spacer(Modifier.height(24.dp))
        Text("Recently added", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        if (videos.isEmpty()) EmptyState("Your library is empty", "Open Library and allow video access to scan this device.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(videos.take(8), key = { it.uri.toString() }) { VideoRow(it, { play(it) }, prefs) }
        }
    }
}

@Composable
private fun LibraryScreen(videos: List<VideoEntry>, query: String, onQuery: (String) -> Unit, play: (VideoEntry) -> Unit, refresh: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Spacer(Modifier.height(20.dp))
        Text("Library", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(query, onQuery, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search videos") }, leadingIcon = { Icon(Icons.Default.Search, null) })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${videos.size} videos", color = Muted)
            TextButton(onClick = refresh) { Icon(Icons.Default.Refresh, null); Text(" Scan") }
        }
        val filtered = videos.filter { it.name.contains(query, true) }
        if (filtered.isEmpty()) EmptyState("No videos found", "Videos stored on this device will appear here.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(filtered, key = { it.uri.toString() }) { VideoRow(it, { play(it) }, null) } }
    }
}

@Composable
private fun VideoRow(video: VideoEntry, play: () -> Unit, prefs: android.content.SharedPreferences?) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PanelColor).clickable(onClick = play).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(PanelRaised), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.PlayArrow, null, tint = Accent)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(video.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${formatTime(video.duration)} • ${formatBytes(video.size)}", color = Muted, style = MaterialTheme.typography.bodySmall)
            val pos = prefs?.getLong("pos_" + video.uri.toString(), 0L) ?: 0L
            if (pos > 3000) Text("Resume • ${formatTime(pos)}", color = Accent, style = MaterialTheme.typography.labelSmall)
        }
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}

@Composable
private fun PlayerScreen(video: VideoEntry, player: ExoPlayer, prefs: android.content.SharedPreferences, resumeEnabled: Boolean, onBack: () -> Unit) {
    var speed by remember { mutableFloatStateOf(1f) }
    var fill by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(video.uri) {
        player.setMediaItem(MediaItem.fromUri(video.uri))
        player.prepare()
        val saved = prefs.getLong("pos_" + video.uri.toString(), 0L)
        if (resumeEnabled && saved > 3000L && (video.duration <= 0L || saved < video.duration - 5000L)) player.seekTo(saved)
        player.playWhenReady = true
    }
    LaunchedEffect(video.uri) {
        while (true) { delay(2000); if (player.isPlaying) savePosition(player, video, prefs) }
    }
    DisposableEffect(lifecycle, video.uri) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) savePosition(player, video, prefs)
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { savePosition(player, video, prefs); lifecycle.lifecycle.removeObserver(observer) }
    }
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().background(Ink).padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null, tint = Color.White) }
            Text(video.name, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { fill = !fill }) { Icon(if (fill) Icons.Default.FitScreen else Icons.Default.AspectRatio, null, tint = Color.White) }
            TextButton(onClick = {
                speed = when (speed) { 0.75f -> 1f; 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; else -> 0.75f }
                player.setPlaybackSpeed(speed)
            }) { Text("${speed}x", color = Accent) }
        }
        AndroidView(
            factory = { ctx -> PlayerView(ctx).apply { this.player = player; useController = true; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT } },
            update = { it.player = player; it.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT },
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        Row(Modifier.fillMaxWidth().background(Ink).padding(14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(onClick = { player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)) }) { Text("−10s") }
            TextButton(onClick = { player.seekTo((player.currentPosition + 10_000).coerceAtMost(player.duration.coerceAtLeast(0))) }) { Text("+10s") }
            TextButton(onClick = { player.setPlaybackSpeed(1f); speed = 1f }) { Text("1x reset") }
        }
    }
}

@Composable
private fun SettingsScreen(resume: Boolean, onResume: (Boolean) -> Unit, dark: Boolean, onDark: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Spacer(Modifier.height(18.dp))
        Text("Settings", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(24.dp))
        Text("Playback", color = Accent, style = MaterialTheme.typography.labelLarge)
        SettingSwitch("Resume playback", "Continue each video from its last saved position", resume, onResume)
        Spacer(Modifier.height(20.dp))
        Text("Appearance", color = Accent, style = MaterialTheme.typography.labelLarge)
        SettingSwitch("Dark theme", "Use Lumina's dark studio appearance", dark, onDark)
        Spacer(Modifier.height(20.dp))
        Text("About", color = Accent, style = MaterialTheme.typography.labelLarge)
        Text("Lumina • Native Android • v0.8.0", color = Muted, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Text(subtitle, color = Muted, style = MaterialTheme.typography.bodySmall) }
        Switch(checked, onChange)
    }
}
@Composable
private fun EmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.VideoLibrary, null, tint = Accent, modifier = Modifier.size(42.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}
private fun savePosition(player: ExoPlayer, video: VideoEntry, prefs: android.content.SharedPreferences) {
    val duration = player.duration
    if (duration > 0L && duration != androidx.media3.common.C.TIME_UNSET) {
        val position = if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition
        prefs.edit().putLong("pos_" + video.uri.toString(), position).apply()
    }
}
private fun formatTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000L
    val h = seconds / 3600; val m = (seconds % 3600) / 60; val s = seconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}
private fun formatBytes(bytes: Long): String =
    if (bytes >= 1_000_000_000L) String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
    else String.format(Locale.US, "%.0f MB", bytes / 1_000_000.0)
