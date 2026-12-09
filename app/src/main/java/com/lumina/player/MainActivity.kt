package com.lumina.player

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val external = intent?.takeIf { it.action == android.content.Intent.ACTION_VIEW }?.data
        setContent { App(external) }
    }
}

data class Video(val id: Long, val uri: Uri, val name: String, val durationMs: Long, val size: Long)

private fun perm() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
else Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasPerm(c: Context) =
    ContextCompat.checkSelfPermission(c, perm()) == PackageManager.PERMISSION_GRANTED

private fun loadVideos(c: Context): List<Video> {
    val out = mutableListOf<Video>()
    val col = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val proj = arrayOf(
        MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE,
    )
    c.contentResolver.query(col, proj, null, null, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use {
        while (it.moveToNext()) {
            val id = it.getLong(0)
            out += Video(id, ContentUris.withAppendedId(col, id), it.getString(1) ?: "Video", it.getLong(2), it.getLong(3))
        }
    }
    return out
}

private fun fmt(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun App(external: Uri?) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("lumina", 0) }
    var mode by remember { mutableIntStateOf(prefs.getInt("theme", 0)) } // 0 system, 1 light, 2 dark
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    var playing by remember { mutableStateOf(external) }
    LuminaTheme(dark) {
        val p = playing
        if (p != null) PlayerScreen(p) { playing = null }
        else Library(mode, { mode = it; prefs.edit().putInt("theme", it).apply() }, { playing = it })
    }
}

@Composable
fun Glass(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    Surface(
        modifier = modifier.shadow(16.dp, shape, ambientColor = c.primary.copy(0.3f), spotColor = c.primary.copy(0.3f)),
        shape = shape,
        color = c.surface.copy(alpha = 0.6f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
        content = content,
    )
}

@Composable
private fun Blob(color: Color, modifier: Modifier) {
    Box(modifier.size(280.dp).background(color.copy(alpha = 0.5f), CircleShape).blur(90.dp))
}

@Composable
fun Library(mode: Int, setMode: (Int) -> Unit, play: (Uri) -> Unit) {
    val ctx = LocalContext.current
    var videos by remember { mutableStateOf(listOf<Video>()) }
    var granted by remember { mutableStateOf(hasPerm(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(perm()) }
    LaunchedEffect(granted) { if (granted) videos = withContext(Dispatchers.IO) { loadVideos(ctx) } }
    var showUrl by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Blob(Color(0xFF7C5CFF), Modifier.offset((-80).dp, (-60).dp))
        Blob(Color(0xFF00C2FF), Modifier.align(Alignment.BottomEnd).offset(80.dp, 80.dp))
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Glass(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Lumina", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                    TextButton({ showUrl = true }) { Text("Stream") }
                    TextButton({ setMode((mode + 1) % 3) }) { Text(listOf("Auto", "Light", "Dark")[mode]) }
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(videos, key = { it.id }) { v ->
                    Glass(Modifier.fillMaxWidth().clickable { play(v.uri) }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Thumb(v)
                            Column(Modifier.padding(start = 14.dp)) {
                                Text(v.name, maxLines = 2, style = MaterialTheme.typography.titleMedium)
                                Text("${fmt(v.durationMs)}  ·  ${v.size / 1_000_000} MB", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showUrl) UrlDialog({ showUrl = false }) { showUrl = false; play(Uri.parse(it)) }
}

@Composable
private fun Thumb(v: Video) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, v.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(v.uri, Size(320, 200), null)
                else @Suppress("DEPRECATION") MediaStore.Video.Thumbnails.getThumbnail(
                    ctx.contentResolver, v.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
            }.getOrNull()
        }
    }
    Box(Modifier.size(112.dp, 70.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(0.25f))) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
private fun UrlDialog(onDismiss: () -> Unit, onPlay: (String) -> Unit) {
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Play network stream") },
        text = { OutlinedTextField(url, { url = it }, singleLine = true, placeholder = { Text("https://…/video.mp4 or .m3u8") }) },
        confirmButton = { TextButton({ if (url.startsWith("http")) onPlay(url.trim()) }) { Text("Play") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun PlayerScreen(uri: Uri, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(uri)); prepare(); playWhenReady = true }
    }
    var session by remember { mutableIntStateOf(player.audioSessionId) }
    var showEq by remember { mutableStateOf(false) }
    val eq = remember(session) {
        if (session != 0) runCatching { android.media.audiofx.Equalizer(0, session).apply { enabled = true } }.getOrNull() else null
    }
    DisposableEffect(player) {
        val l = object : Player.Listener { override fun onAudioSessionIdChanged(id: Int) { session = id } }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    DisposableEffect(eq) { onDispose { eq?.release() } }
    BackHandler(onBack = onBack)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { PlayerView(it).apply { this.player = player; setShowSubtitleButton(true) } },
            modifier = Modifier.fillMaxSize(),
        )
        Row(Modifier.statusBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Glass { TextButton(onBack) { Text("Back") } }
            if (eq != null) Glass { TextButton({ showEq = true }) { Text("Equalizer") } }
        }
    }
    if (showEq && eq != null) EqualizerDialog(eq) { showEq = false }
}

@Composable
private fun EqualizerDialog(eq: android.media.audiofx.Equalizer, onClose: () -> Unit) {
    val range = eq.bandLevelRange
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Equalizer") },
        text = {
            Column {
                for (i in 0 until eq.numberOfBands) {
                    val band = i.toShort()
                    var level by remember { mutableFloatStateOf(eq.getBandLevel(band).toFloat()) }
                    Text("${eq.getCenterFreq(band) / 1000} Hz", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = level,
                        onValueChange = { level = it; eq.setBandLevel(band, it.toInt().toShort()) },
                        valueRange = range[0].toFloat()..range[1].toFloat(),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Done") } },
    )
}
