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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
import kotlinx.coroutines.delay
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

data class Video(val id: Long, val uri: Uri, val name: String, val durationMs: Long, val size: Long, val folder: String)

private fun perm() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
else Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasPerm(c: Context) =
    ContextCompat.checkSelfPermission(c, perm()) == PackageManager.PERMISSION_GRANTED

private fun loadVideos(c: Context): List<Video> {
    val out = mutableListOf<Video>()
    val col = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val proj = listOf(
        MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE,
    ).plus(if (Build.VERSION.SDK_INT >= 29) listOf(MediaStore.Video.Media.BUCKET_DISPLAY_NAME) else emptyList()).toTypedArray()
    c.contentResolver.query(col, proj, null, null, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use {
        while (it.moveToNext()) {
            val id = it.getLong(0)
            out += Video(id, ContentUris.withAppendedId(col, id), it.getString(1) ?: "Video", it.getLong(2), it.getLong(3), if (it.columnCount > 4) it.getString(4) ?: "Other" else "On this device")
        }
    }
    return out
}

private fun fmt(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private data class RecentVideo(val uri: Uri, val title: String, val position: Long, val duration: Long)

private fun readRecent(prefs: android.content.SharedPreferences): RecentVideo? {
    val uri = prefs.getString("recent_uri", null)?.let(Uri::parse) ?: return null
    val position = prefs.getLong("recent_position", 0)
    val duration = prefs.getLong("recent_duration", 0)
    if (uri.scheme != "content" || position < 3_000 || duration - position <= 2_000) return null
    return RecentVideo(uri, prefs.getString("recent_title", "Video") ?: "Video", position, duration)
}

@Composable
fun App(external: Uri?) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("lumina", 0) }
    var mode by remember { mutableIntStateOf(prefs.getInt("theme", 0).coerceIn(0, 2)) }
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    var playingUri by rememberSaveable { mutableStateOf(external?.toString()) }
    var playingTitle by rememberSaveable { mutableStateOf("Video") }
    var startPosition by rememberSaveable { mutableLongStateOf(0L) }
    var recent by remember { mutableStateOf(readRecent(prefs)) }
    val stateHolder = rememberSaveableStateHolder()
    val view = LocalView.current
    SideEffect {
        (ctx as? ComponentActivity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark && playingUri == null
                isAppearanceLightNavigationBars = !dark && playingUri == null
            }
        }
    }
    LuminaTheme(dark) {
        val uri = playingUri?.let(Uri::parse)
        if (uri != null) key(uri) {
            PlayerScreen(uri, playingTitle, startPosition, { position, duration ->
                if (uri.scheme == "content" && duration > 0 && position >= 0) {
                    prefs.edit().putString("recent_uri", uri.toString())
                        .putString("recent_title", playingTitle)
                        .putLong("recent_position", position)
                        .putLong("recent_duration", duration).apply()
                    recent = readRecent(prefs)
                }
            }) { playingUri = null }
        } else stateHolder.SaveableStateProvider("library") {
            Library(mode, recent, {
                mode = it
                prefs.edit().putInt("theme", it).apply()
            }) { selection, title, from ->
                playingTitle = title
                startPosition = from
                playingUri = selection.toString()
            }
        }
    }
}

private enum class VideoOrder(val label: String) {
    Recent("Newest"), Name("A to Z"), Longest("Longest")
}

private enum class Mark { Play, File, Link, Settings, Search, Back, Expand, Collapse, Sound }

@Composable
private fun LuminaMark(mark: Mark, tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.075f
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(tint, Offset(w*x1,h*y1), Offset(w*x2,h*y2), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
        when (mark) {
            Mark.Play -> drawPath(Path().apply {
                moveTo(w * .29f, h * .16f); lineTo(w * .84f, h * .50f); lineTo(w * .29f, h * .84f); close()
            }, tint)
            Mark.File -> {
                line(.10f,.72f,.10f,.29f); line(.10f,.29f,.39f,.29f); line(.39f,.29f,.49f,.39f)
                line(.49f,.39f,.89f,.39f); line(.89f,.39f,.89f,.72f); line(.89f,.72f,.10f,.72f)
            }
            Mark.Link -> {
                line(.29f,.55f,.23f,.62f); line(.23f,.62f,.23f,.76f); line(.23f,.76f,.37f,.76f)
                line(.37f,.76f,.51f,.62f); line(.40f,.60f,.60f,.40f)
                line(.49f,.38f,.63f,.24f); line(.63f,.24f,.77f,.24f); line(.77f,.24f,.77f,.38f); line(.77f,.38f,.71f,.45f)
            }
            Mark.Settings -> {
                line(.17f,.28f,.83f,.28f); line(.17f,.50f,.83f,.50f); line(.17f,.72f,.83f,.72f)
                drawCircle(tint, w*.095f, Offset(w*.35f,h*.28f))
                drawCircle(tint, w*.095f, Offset(w*.66f,h*.50f))
                drawCircle(tint, w*.095f, Offset(w*.42f,h*.72f))
            }
            Mark.Search -> {
                drawCircle(tint, w*.23f, Offset(w*.42f,h*.42f), style = Stroke(stroke))
                line(.60f,.60f,.82f,.82f)
            }
            Mark.Back -> {
                line(.24f,.50f,.82f,.50f); line(.24f,.50f,.47f,.27f); line(.24f,.50f,.47f,.73f)
            }
            Mark.Expand, Mark.Collapse -> {
                val a = if (mark == Mark.Expand) .18f else .37f
                val b = if (mark == Mark.Expand) .39f else .17f
                line(a,b,a,a); line(a,a,b,a); line(1-a,b,1-a,a); line(1-a,a,1-b,a)
                line(a,1-b,a,1-a); line(a,1-a,b,1-a); line(1-a,1-b,1-a,1-a); line(1-a,1-a,1-b,1-a)
            }
            Mark.Sound -> {
                line(.24f,.34f,.24f,.66f); line(.50f,.19f,.50f,.81f); line(.76f,.30f,.76f,.70f)
            }
        }
    }
}

@Composable
private fun ActionMark(mark: Mark, label: String, tint: Color, onClick: () -> Unit) {
    IconButton(onClick, modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        LuminaMark(mark, tint)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Library(mode: Int, recent: RecentVideo?, setMode: (Int) -> Unit, play: (Uri, String, Long) -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var videos by remember { mutableStateOf(emptyList<Video>()) }
    var granted by remember { mutableStateOf(hasPerm(ctx)) }
    var ready by remember { mutableStateOf(false) }
    var scanFailed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var orderName by rememberSaveable { mutableStateOf(VideoOrder.Recent.name) }
    var showTheme by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }
    var showFolders by remember { mutableStateOf(false) }
    var showUrl by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (it) refresh++
    }
    val browse = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            play(uri, displayVideoName(ctx, uri), 0)
        }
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
                catch (_: IllegalArgumentException) { null }
            }
            videos = result.orEmpty()
            scanFailed = result == null
            ready = true
        }
    }
    val folders = remember(videos) { videos.map { it.folder }.distinct().sortedBy { it.lowercase(Locale.ROOT) } }
    val filtered = remember(videos, query, folder, orderName) {
        val matches = videos.filter { (folder == null || it.folder == folder) && it.name.contains(query.trim(), ignoreCase = true) }
        when (VideoOrder.valueOf(orderName)) {
            VideoOrder.Recent -> matches
            VideoOrder.Name -> matches.sortedBy { it.name.lowercase(Locale.ROOT) }
            VideoOrder.Longest -> matches.sortedByDescending { it.durationMs }
        }
    }

    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(148.dp),
            modifier = Modifier.widthIn(max = 960.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "brand", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(colors.primary), contentAlignment = Alignment.Center) {
                        LuminaMark(Mark.Play, colors.onPrimary, Modifier.size(23.dp))
                    }
                    Text("Lumina", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Box {
                        ActionMark(Mark.Settings, "Library settings", colors.onSurface) { showTheme = true }
                        DropdownMenu(expanded = showTheme, onDismissRequest = { showTheme = false }) {
                            listOf("System appearance", "Light appearance", "Dark appearance").forEachIndexed { index, label ->
                                DropdownMenuItem(text = { Text(if (mode == index) "$label •" else label) }, onClick = { setMode(index); showTheme = false })
                            }
                            if (granted) {
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Rescan device videos") }, onClick = { refresh++; showTheme = false })
                            }
                        }
                    }
                }
            }
            item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                val featured = recent
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF202C24), Color(0xFF101815))))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(if (featured == null) "ON THIS DEVICE" else "CONTINUE WATCHING", color = Color(0xFFBDE8A5), style = MaterialTheme.typography.labelMedium)
                    Text(featured?.title ?: "Your video library", color = Color.White, style = MaterialTheme.typography.headlineMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    if (featured != null) {
                        LinearProgressIndicator(
                            progress = { (featured.position.toFloat() / featured.duration).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            color = Color(0xFFBDE8A5), trackColor = Color.White.copy(alpha = .16f)
                        )
                        Button(
                            onClick = { play(featured.uri, featured.title, featured.position) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC7F4A8), contentColor = Color(0xFF142018)),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Resume at ${fmt(featured.position)}") }
                    } else {
                        Text("Open a file or stream a video from a link.", color = Color(0xFFD5E4D8), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item(key = "sources", span = { GridItemSpan(maxLineSpan) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SourceTile("Open file", Mark.File, Modifier.weight(1f), openFile)
                    SourceTile("Open URL", Mark.Link, Modifier.weight(1f)) { showUrl = true }
                }
            }
            if (granted && ready && !scanFailed && videos.isNotEmpty()) {
                item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, label = { Text("Search videos") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        leadingIcon = { LuminaMark(Mark.Search, colors.onSurfaceVariant) },
                        trailingIcon = if (query.isNotEmpty()) { { TextButton(onClick = { query = "" }) { Text("Clear") } } } else null,
                    )
                }
                item(key = "sorting", span = { GridItemSpan(maxLineSpan) }) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
                        if (folders.size > 1) Box {
                            TextButton(onClick = { showFolders = true }) { Text(folder ?: "All folders", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            DropdownMenu(expanded = showFolders, onDismissRequest = { showFolders = false }) {
                                DropdownMenuItem(text = { Text("All folders") }, onClick = { folder = null; showFolders = false })
                                folders.forEach { name -> DropdownMenuItem(text = { Text(name) }, onClick = { folder = name; showFolders = false }) }
                            }
                        }
                        Box {
                            TextButton(onClick = { showSort = true }) { Text("Sort: ${VideoOrder.valueOf(orderName).label}") }
                            DropdownMenu(expanded = showSort, onDismissRequest = { showSort = false }) {
                                VideoOrder.values().forEach { option ->
                                    DropdownMenuItem(text = { Text(option.label) }, onClick = { orderName = option.name; showSort = false })
                                }
                            }
                        }
                        Text(if (filtered.size == 1) "1 video" else "${filtered.size} videos", modifier = Modifier.padding(top = 14.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (filtered.isEmpty()) item(key = "no-results", span = { GridItemSpan(maxLineSpan) }) {
                    LibraryMessage("No matches", "Try another title or reset your filters.", "Reset filters") { query = ""; folder = null }
                }
                items(filtered, key = { it.id }) { v ->
                    Card(onClick = { play(v.uri, v.name, if (recent?.uri == v.uri) recent.position else 0) },
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.surface)) {
                        VideoArtwork(v)
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(v.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text(android.text.format.Formatter.formatShortFileSize(ctx, v.size), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
            } else item(key = "library-status", span = { GridItemSpan(maxLineSpan) }) {
                when {
                    !granted -> LibraryMessage("Show your device videos", "Grant library access to browse all videos. You can still open individual files and URLs.", "Allow access") {
                        permission.launch(perm())
                    }
                    !ready -> Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Scanning for videos…", color = colors.onSurfaceVariant)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    scanFailed -> LibraryMessage("Couldn’t read the library", "Try scanning again, or open a video directly.", "Retry scan") { refresh++ }
                    else -> LibraryMessage("No device videos yet", "Open a file, or scan again after adding videos.", "Rescan library") { refresh++ }
                }
            }
        }
    }
    if (showUrl) UrlDialog({ showUrl = false }) { url -> showUrl = false; play(Uri.parse(url), "Network stream", 0) }
}

private fun displayVideoName(ctx: Context, uri: Uri): String = runCatching {
    ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull()?.takeIf { it.isNotBlank() } ?: "Selected video"

@Composable
private fun SourceTile(label: String, mark: Mark, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = modifier.heightIn(min = 58.dp), shape = RoundedCornerShape(15.dp),
        color = colors.surface, border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
                LuminaMark(mark, colors.onPrimaryContainer, Modifier.size(17.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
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
private fun VideoArtwork(v: Video) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val bmp by produceState<Bitmap?>(null, v.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(v.uri, Size(400, 250), null)
                else @Suppress("DEPRECATION") MediaStore.Video.Thumbnails.getThumbnail(
                    ctx.contentResolver, v.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
            }.getOrNull()
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).background(Brush.linearGradient(listOf(colors.primaryContainer, colors.surfaceVariant)))) {
        val thumbnail = bmp
        if (thumbnail != null) Image(thumbnail.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.align(Alignment.Center).size(36.dp).clip(RoundedCornerShape(11.dp)).background(colors.primary), contentAlignment = Alignment.Center) {
            LuminaMark(Mark.Play, colors.onPrimary)
        }
        Text(fmt(v.durationMs), modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(7.dp))
            .background(Color.Black.copy(alpha = .75f)).padding(horizontal = 6.dp, vertical = 3.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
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
private fun PlayerScreen(uri: Uri, title: String, startPosition: Long, onPosition: (Long, Long) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var immersive by remember(landscape) { mutableStateOf(landscape) }
    val publishPosition by rememberUpdatedState(onPosition)
    val player = remember(uri) {
        ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(uri), startPosition); prepare(); playWhenReady = true }
    }
    var session by remember { mutableIntStateOf(player.audioSessionId) }
    var showEq by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var playbackFailed by remember { mutableStateOf(false) }
    val eq = remember(session) {
        if (session != 0) runCatching { android.media.audiofx.Equalizer(0, session).apply { enabled = true } }.getOrNull() else null
    }
    fun savePosition() {
        if (player.isCurrentMediaItemSeekable && player.duration > 0) publishPosition(player.currentPosition, player.duration)
    }
    LaunchedEffect(player) {
        if (uri.scheme == "content") while (true) {
            delay(5_000)
            if (player.isPlaying) savePosition()
        }
    }
    DisposableEffect(immersive, view) {
        val window = (ctx as? ComponentActivity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        if (immersive) {
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        } else bars?.show(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onAudioSessionIdChanged(id: Int) { session = id }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                    android.util.Log.d("LuminaPlayback", "Playback ready")
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { playbackFailed = true }
        }
        val lifecycle = (ctx as? ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                savePosition()
                player.pause()
            }
        }
        player.addListener(l)
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            savePosition()
            player.removeListener(l)
            player.release()
        }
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
                    ActionMark(Mark.Back, "Back to library", Color.White, onBack)
                    Text(title, modifier = Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    if (eq != null) ActionMark(Mark.Sound, "Equalizer", Color.White) { showEq = true }
                    ActionMark(if (immersive) Mark.Collapse else Mark.Expand, if (immersive) "Exit fullscreen" else "Fullscreen", Color.White) { immersive = !immersive }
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
