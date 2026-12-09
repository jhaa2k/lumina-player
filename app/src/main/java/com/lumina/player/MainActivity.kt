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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.core.view.WindowCompat
import java.util.Locale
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

private data class Playback(val uri: Uri, val title: String)

@Composable
fun App(external: Uri?) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("lumina", 0) }
    var mode by remember { mutableIntStateOf(prefs.getInt("theme", 0).coerceIn(0, 2)) }
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    var playing by remember { mutableStateOf(external?.let { Playback(it, "Video") }) }
    val stateHolder = rememberSaveableStateHolder()
    val view = LocalView.current
    SideEffect {
        (ctx as? ComponentActivity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark && playing == null
                isAppearanceLightNavigationBars = !dark && playing == null
            }
        }
    }
    LuminaTheme(dark) {
        val p = playing
        if (p != null) key(p.uri) { PlayerScreen(p.uri, p.title) { playing = null } }
        else stateHolder.SaveableStateProvider("library") {
            Library(mode, {
                mode = it
                prefs.edit().putInt("theme", it).apply()
            }) { uri, title -> playing = Playback(uri, title) }
        }
    }
}

private enum class VideoOrder(val label: String) {
    Recent("Recently added"), Name("Name"), Longest("Longest")
}

@Composable
private fun PlayMark(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onPrimary
    Canvas(modifier) {
        drawPath(Path().apply {
            moveTo(size.width * 0.28f, size.height * 0.18f)
            lineTo(size.width * 0.82f, size.height * 0.5f)
            lineTo(size.width * 0.28f, size.height * 0.82f)
            close()
        }, color)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Library(mode: Int, setMode: (Int) -> Unit, play: (Uri, String) -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var videos by remember { mutableStateOf(emptyList<Video>()) }
    var granted by remember { mutableStateOf(hasPerm(ctx)) }
    var ready by remember { mutableStateOf(false) }
    var scanFailed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var orderName by rememberSaveable { mutableStateOf(VideoOrder.Recent.name) }
    var showTheme by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }
    var showUrl by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (it) refresh++
    }
    val browse = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) play(uri, "Selected video")
    }
    val openFile: () -> Unit = { browse.launch(arrayOf("video/*")) }
    LaunchedEffect(granted, refresh) {
        if (granted) {
            ready = false
            scanFailed = false
            val result = withContext(Dispatchers.IO) {
                try { loadVideos(ctx) }
                catch (_: SecurityException) { null }
                catch (_: IllegalStateException) { null }
            }
            videos = result.orEmpty()
            scanFailed = result == null
            ready = true
        }
    }
    val filtered = remember(videos, query, orderName) {
        val matches = videos.filter { it.name.contains(query.trim(), ignoreCase = true) }
        when (VideoOrder.valueOf(orderName)) {
            VideoOrder.Recent -> matches
            VideoOrder.Name -> matches.sortedBy { it.name.lowercase(Locale.ROOT) }
            VideoOrder.Longest -> matches.sortedByDescending { it.durationMs }
        }
    }

    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().fillMaxHeight(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "brand") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(colors.primary), contentAlignment = Alignment.Center) {
                        PlayMark(Modifier.size(21.dp))
                    }
                    Text("Lumina", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Box {
                        TextButton(onClick = { showTheme = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Theme") }
                        DropdownMenu(expanded = showTheme, onDismissRequest = { showTheme = false }) {
                            listOf("Use system theme", "Light", "Dark").forEachIndexed { index, label ->
                                DropdownMenuItem(text = { Text(if (mode == index) "$label •" else label) }, onClick = { setMode(index); showTheme = false })
                            }
                        }
                    }
                }
            }
            item(key = "hero") {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(colors.surface, colors.primary.copy(alpha = 0.14f))))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Video library", style = MaterialTheme.typography.headlineMedium)
                    Text("Play videos from your device or open a stream.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button(onClick = openFile, modifier = Modifier.heightIn(min = 48.dp)) { Text("Open file") }
                        OutlinedButton(onClick = { showUrl = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Open URL") }
                    }
                }
            }
            if (granted && ready && !scanFailed && videos.isNotEmpty()) {
                item(key = "search") {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Search videos") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        trailingIcon = if (query.isNotEmpty()) { { TextButton(onClick = { query = "" }) { Text("Clear") } } } else null,
                    )
                }
                item(key = "sorting") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (filtered.size == 1) "1 video" else "${filtered.size} videos", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Box {
                            TextButton(onClick = { showSort = true }) { Text("Sort: ${VideoOrder.valueOf(orderName).label}") }
                            DropdownMenu(expanded = showSort, onDismissRequest = { showSort = false }) {
                                VideoOrder.values().forEach { option ->
                                    DropdownMenuItem(text = { Text(option.label) }, onClick = { orderName = option.name; showSort = false })
                                }
                            }
                        }
                    }
                }
                if (filtered.isEmpty()) item(key = "no-results") {
                    LibraryMessage("No matches", "Try a different title or clear your search.", "Clear search") { query = "" }
                }
                items(filtered, key = { it.id }) { v ->
                    ElevatedCard(
                        onClick = { play(v.uri, v.name) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.elevatedCardColors(containerColor = colors.surface),
                        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp),
                    ) {
                        Row(Modifier.padding(10.dp).heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Thumb(v)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(v.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                Text("${fmt(v.durationMs)}  ·  ${android.text.format.Formatter.formatShortFileSize(ctx, v.size)}", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else item(key = "library-status") {
                when {
                    !granted -> LibraryMessage("Show videos from your device", "Allow library access to see your videos here. Open file and Open URL still work without it.", "Allow access") {
                        permission.launch(perm())
                    }
                    !ready -> Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Scanning for videos…", color = colors.onSurfaceVariant)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    scanFailed -> LibraryMessage("Couldn’t read the library", "Try scanning again, or open a video directly.", "Retry scan") { refresh++ }
                    else -> LibraryMessage("No device videos yet", "Open a video from Files, or scan again after adding videos.", "Refresh library") { refresh++ }
                }
            }
        }
    }
    if (showUrl) UrlDialog({ showUrl = false }) { url ->
        showUrl = false
        play(Uri.parse(url), "Network stream")
    }
}

@Composable
private fun LibraryMessage(title: String, detail: String, action: String, onAction: () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(action) }
        }
    }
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
    Box(Modifier.widthIn(max = 104.dp).fillMaxWidth(0.29f).aspectRatio(16f / 10f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        val thumbnail = bmp
        if (thumbnail != null) Image(thumbnail.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) { PlayMark(Modifier.size(17.dp)) }
    }
}

@Composable
private fun UrlDialog(onDismiss: () -> Unit, onPlay: (String) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf(false) }
    val candidate = url.trim()
    val parsed = remember(candidate) { runCatching { java.net.URI(candidate) }.getOrNull() }
    val valid = parsed?.scheme?.lowercase(Locale.ROOT) in listOf("http", "https") && !parsed?.host.isNullOrEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open a stream") },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                singleLine = true,
                label = { Text("Video URL") },
                placeholder = { Text("https://example.com/video.mp4") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                isError = submitted && !valid,
                supportingText = { Text(if (submitted && !valid) "Enter a valid HTTP or HTTPS address." else "MP4, HLS (.m3u8), or DASH (.mpd)") },
            )
        },
        confirmButton = { Button(onClick = { submitted = true; if (valid) onPlay(candidate) }) { Text("Play") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PlayerScreen(uri: Uri, title: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(uri)); prepare(); playWhenReady = true }
    }
    var session by remember { mutableIntStateOf(player.audioSessionId) }
    var showEq by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var playbackFailed by remember { mutableStateOf(false) }
    val eq = remember(session) {
        if (session != 0) runCatching { android.media.audiofx.Equalizer(0, session).apply { enabled = true } }.getOrNull() else null
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onAudioSessionIdChanged(id: Int) { session = id }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { playbackFailed = true }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    DisposableEffect(eq) { onDispose { eq?.release() } }
    BackHandler(onBack = onBack)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    this.player = player
                    setShowSubtitleButton(true)
                    controllerShowTimeoutMs = 3000
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        controlsVisible = visibility == android.view.View.VISIBLE
                    })
                }
            },
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        )
        AnimatedVisibility(visible = controlsVisible || playbackFailed, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.88f), Color.Transparent)))) {
                Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onBack, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text("Back") }
                    Text(title, modifier = Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    if (eq != null) TextButton(onClick = { showEq = true }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text("EQ") }
                }
            }
        }
        if (playbackFailed) {
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 380.dp),
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Can’t play this video", style = MaterialTheme.typography.titleMedium)
                    Text("Check the file or network address, then try again.")
                    Button(onClick = { playbackFailed = false; player.prepare(); player.playWhenReady = true }) { Text("Retry playback") }
                }
            }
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
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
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
