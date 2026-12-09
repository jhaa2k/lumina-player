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
import androidx.media3.common.VideoSize
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    internal var inPlayerPip by mutableStateOf(false)
        private set

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPlayerPip = isInPictureInPictureMode
    }

    internal var playbackTouches: ((android.view.MotionEvent, (android.view.MotionEvent) -> Boolean) -> Boolean)? = null

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        val router = playbackTouches ?: return super.dispatchTouchEvent(event)
        return router(event) { forwarded -> super.dispatchTouchEvent(forwarded) }
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val external = intent?.takeIf { it.action == android.content.Intent.ACTION_VIEW }?.data
        setContent {
            val audio = rememberProBackgroundAudio()
            LuminaTheme(isSystemInDarkTheme()) {
                ProAppLockGate(onLocked = audio::stop) { controls -> App(external, audio, controls) }
            }
        }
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
private fun App(external: Uri?, backgroundAudio: ProBackgroundAudio, appLock: ProAppLockControls) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("lumina", 0) }
    var mode by remember { mutableIntStateOf(prefs.getInt("theme", 0).coerceIn(0, 2)) }
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    var playingUri by remember { mutableStateOf<String?>(null) }
    var playingTitle by rememberSaveable { mutableStateOf("Video") }
    var startPosition by rememberSaveable { mutableLongStateOf(0L) }
    var externalHandled by rememberSaveable { mutableStateOf(false) }
    var recent by remember { mutableStateOf(readRecent(prefs)) }
    var privateSession by rememberSaveable { mutableStateOf(prefs.getBoolean("pro_incognito", false)) }
    var playbackQueue by remember { mutableStateOf<List<ProLibraryMedia>>(emptyList()) }
    var queueIndex by remember { mutableIntStateOf(-1) }
    var sessionNonce by rememberSaveable { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    var pendingOpen by remember { mutableStateOf<Triple<Uri,String,Long>?>(null) }
    var showCollections by remember { mutableStateOf(false) }
    var webDavActive by remember { mutableStateOf<ProWebDavPlayback?>(null) }
    val library = remember(ctx.applicationContext) { ProLibraryStore(ctx.applicationContext) }
    val scope = rememberCoroutineScope()
    val stateHolder = rememberSaveableStateHolder()
    val view = LocalView.current
    LaunchedEffect(appLock.enabled) { if (appLock.enabled) backgroundAudio.stop() }

    suspend fun reloadRecent() {
        val item = library.snapshot().history.firstOrNull { it.uri?.scheme == "content" && it.resumeMs > 0 }
        recent = item?.uri?.let { RecentVideo(it, item.title, item.resumeMs, item.durationMs) }
    }
    fun start(uri: Uri, title: String, position: Long) {
        webDavActive = null
        backgroundAudio.stop()
        sessionNonce = java.util.UUID.randomUUID().toString()
        playingTitle = title
        startPosition = position
        playingUri = uri.toString()
    }
    fun requestOpen(uri: Uri, title: String, suggested: Long) {
        scope.launch {
            val from = if (privateSession) 0L else if (suggested > 0) suggested else runCatching { library.resume(uri) }.getOrDefault(0L)
            when {
                from > 0 && prefs.getString("pro_resume_mode", "Last") == "Ask" -> pendingOpen = Triple(uri, title, from)
                prefs.getString("pro_resume_mode", "Last") == "Start" -> start(uri, title, 0)
                else -> start(uri, title, from)
            }
        }
    }
    fun jumpTo(index: Int, useResume: Boolean = false) {
        val item = playbackQueue.getOrNull(index) ?: return
        val uri = item.uri ?: return
        queueIndex = index
        if (useResume) requestOpen(uri, item.title, item.resumeMs) else start(uri, item.title, 0)
    }
    LaunchedEffect(library) {
        runCatching { library.migrateLegacy(prefs); reloadRecent() }
        if (external != null && !externalHandled && playingUri == null) {
            externalHandled = true
            requestOpen(external, "Video", 0)
        }
    }
    SideEffect {
        playerActivity(ctx)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark && playingUri == null
                isAppearanceLightNavigationBars = !dark && playingUri == null
            }
        }
    }
    LuminaTheme(dark) {
        val uri = playingUri?.let(Uri::parse)
        if (uri != null) key(uri, sessionNonce) {
            val immutableTitle = playingTitle
            val immutableSession = sessionNonce
            PlayerScreen(
                uri, immutableTitle, startPosition, privateSession || webDavActive != null, webDavActive, appLock.enabled,
                onPosition = { position, duration ->
                    if (!privateSession && webDavActive == null) {
                        val sampledAt = System.currentTimeMillis()
                        scope.launch { runCatching { library.record(uri, immutableTitle, position, duration, immutableSession, sampledAt) } }
                    }
                },
                onFavorite = if (privateSession || webDavActive != null) null else ({
                    library.toggleFavorite(uri, immutableTitle)
                }),
                backgroundAudio = backgroundAudio,
                queue = playbackQueue.map { it.title },
                queueIndex = queueIndex,
                onQueueJump = { jumpTo(it) },
                onEnded = { if (prefs.getBoolean("pro_autonext", true)) jumpTo(queueIndex + 1) },
                onBack = {
                    playingUri = null
                    webDavActive = null
                    scope.launch {
                        // Let composition dispose and flush the final playback checkpoint.
                        delay(160)
                        runCatching { reloadRecent() }
                    }
                },
            )
        } else stateHolder.SaveableStateProvider("library") {
            Library(mode, if (privateSession) null else recent, backgroundAudio, appLock, {
                mode = it
                prefs.edit().putInt("theme", it).apply()
            }, onCollections = { showCollections = true }, incognito = privateSession,
                onWebDavPlay = { item ->
                    playbackQueue = emptyList()
                    queueIndex = -1
                    start(item.uri, item.title, 0)
                    webDavActive = item
                },
                onIncognito = {
                    privateSession = !privateSession
                    prefs.edit().putBoolean("pro_incognito", privateSession).apply()
                }) { selection, title, from ->
                playbackQueue = emptyList()
                queueIndex = -1
                requestOpen(selection, title, from)
            }
            if (showCollections) ProLibraryPanel(
                store = library,
                onOpen = { selection, title, from ->
                    showCollections = false
                    playbackQueue = emptyList()
                    queueIndex = -1
                    requestOpen(selection, title, from)
                },
                onPlayPlaylist = { items, index ->
                    showCollections = false
                    playbackQueue = items
                    val item = items.getOrNull(index)
                    if (item != null && item.uri != null) {
                        queueIndex = index
                        requestOpen(item.uri, item.title, item.resumeMs)
                    }
                },
                onDismiss = {
                    showCollections = false
                    scope.launch { runCatching { reloadRecent() } }
                },
            )
        }
        pendingOpen?.let { (selection, title, from) ->
            AlertDialog(
                onDismissRequest = { pendingOpen = null },
                title = { Text("Continue watching?") },
                text = { Text("Resume at ${fmt(from)} or start from the beginning.") },
                confirmButton = { TextButton(onClick = { pendingOpen = null; start(selection, title, from) }) { Text("Resume") } },
                dismissButton = { TextButton(onClick = { pendingOpen = null; start(selection, title, 0) }) { Text("Start over") } },
            )
        }
    }
}

private enum class VideoOrder(val label: String) {
    Recent("Newest"), Name("A to Z"), Longest("Longest")
}

private enum class Mark { Play, File, Link, Settings, Search, Back, Expand, Collapse, Sound, Lock, More, Rotate }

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
            Mark.Lock -> {
                line(.27f,.47f,.27f,.82f); line(.27f,.82f,.73f,.82f); line(.73f,.82f,.73f,.47f); line(.73f,.47f,.27f,.47f)
                line(.37f,.47f,.37f,.29f); line(.37f,.29f,.50f,.19f); line(.50f,.19f,.63f,.29f); line(.63f,.29f,.63f,.47f)
            }
            Mark.More -> {
                for (x in listOf(.20f, .50f, .80f)) drawCircle(tint, w*.066f, Offset(w*x,h*.50f))
            }
            Mark.Rotate -> {
                drawArc(tint, 28f, 280f, false, Offset(w*.19f,h*.19f),
                    androidx.compose.ui.geometry.Size(w*.62f,h*.62f), style = Stroke(stroke))
                line(.78f,.27f,.78f,.06f)
                line(.78f,.27f,.55f,.27f)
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
private fun Library(mode: Int, recent: RecentVideo?, backgroundAudio: ProBackgroundAudio, appLock: ProAppLockControls, setMode: (Int) -> Unit,
                    onCollections: () -> Unit, incognito: Boolean, onIncognito: () -> Unit,
                    onWebDavPlay: (ProWebDavPlayback) -> Unit,
                    play: (Uri, String, Long) -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var videos by remember { mutableStateOf(emptyList<Video>()) }
    var granted by remember { mutableStateOf(hasPerm(ctx)) }
    var ready by remember { mutableStateOf(false) }
    var scanFailed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val preferences = remember { ctx.getSharedPreferences("lumina", 0) }
    var grid by rememberSaveable { mutableStateOf(preferences.getBoolean("library_grid", false)) }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var orderName by rememberSaveable { mutableStateOf(VideoOrder.Recent.name) }
    var showTheme by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }
    var showFolders by remember { mutableStateOf(false) }
    var showUrl by remember { mutableStateOf(false) }
    var showLibraryDefaults by remember { mutableStateOf(false) }
    var showSettingsBackup by remember { mutableStateOf(false) }
    var showScopedFolders by remember { mutableStateOf(false) }
    var showDownloads by remember { mutableStateOf(false) }
    var showWebDav by remember { mutableStateOf(false) }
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
            columns = if (grid) GridCells.Adaptive(148.dp) else GridCells.Fixed(1),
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
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(if (grid) "Use compact list" else "Use thumbnail grid") },
                                onClick = { grid = !grid; preferences.edit().putBoolean("library_grid", grid).apply(); showTheme = false },
                            )
                            DropdownMenuItem(text = { Text("Playback defaults") }, onClick = { showTheme = false; showLibraryDefaults = true })
                            DropdownMenuItem(text = { Text(if (appLock.enabled) "Turn off app lock" else "Set up app lock") }, onClick = {
                                showTheme = false
                                if (appLock.enabled) appLock.requestDisable() else appLock.requestEnable()
                            })
                            if (appLock.enabled) DropdownMenuItem(text = { Text("Lock app now") }, onClick = {
                                showTheme = false
                                appLock.lockNow()
                            })
                            DropdownMenuItem(text = { Text("Settings backup and reset") }, onClick = { showTheme = false; showSettingsBackup = true })
                            DropdownMenuItem(text = { Text(if (incognito) "Turn off incognito" else "Start incognito") }, onClick = { showTheme = false; onIncognito() })
                            if (granted) {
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
            item(key = "audio", span = { GridItemSpan(maxLineSpan) }) {
                ProBackgroundAudioBar(backgroundAudio) { uri, title, from -> play(uri, title, from) }
            }
            item(key = "folders-downloads", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SourceTile("Browse folders", Mark.File, Modifier.weight(1f)) { showScopedFolders = true }
                    if (!incognito) SourceTile("Downloads", Mark.Link, Modifier.weight(1f)) { showDownloads = true }
                }
            }
            item(key = "collections", span = { GridItemSpan(maxLineSpan) }) {
                OutlinedButton(onClick = onCollections, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("History, favorites & playlists")
                }
                OutlinedButton(onClick = { showWebDav = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Connect to WebDAV")
                }
                if (incognito) Text("Incognito: new playback is not saved", color = colors.onSurfaceVariant)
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
                        if (grid) {
                            VideoArtwork(v)
                            VideoLabel(v, Modifier.padding(10.dp))
                        } else {
                            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                VideoArtwork(v, Modifier.width(96.dp).clip(RoundedCornerShape(10.dp)))
                                VideoLabel(v, Modifier.weight(1f).padding(end = 8.dp), showFolder = true)
                            }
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
    if (showUrl) ProNetworkDialog({ showUrl = false }) { uri -> showUrl = false; play(uri, "Network stream", 0) }
    if (showLibraryDefaults) ProLibraryDefaults(preferences) { showLibraryDefaults = false }
    if (showScopedFolders) ProFoldersPanel(onOpen = { uri, title, from -> showScopedFolders = false; play(uri, title, from) },
        onDismiss = { showScopedFolders = false })
    if (showWebDav) ProWebDavPanel(onDismiss = { showWebDav = false }, onPlay = { showWebDav = false; onWebDavPlay(it) })
    if (showDownloads) ProDownloadDialog(onDismiss = { showDownloads = false },
        onPlay = { uri, title -> showDownloads = false; play(uri, title, 0) })
    if (showSettingsBackup) ProSettingsDialog(onDismiss = { showSettingsBackup = false }, onApplied = {
        setMode(preferences.getInt("theme", 0).coerceIn(0, 2))
        grid = preferences.getBoolean("library_grid", false)
    })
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
private fun VideoLabel(v: Video, modifier: Modifier, showFolder: Boolean = false) {
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(v.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
        val fileSize = android.text.format.Formatter.formatShortFileSize(context, v.size)
        Text(if (showFolder) "${v.folder} · $fileSize" else fileSize, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun VideoArtwork(v: Video, modifier: Modifier = Modifier.fillMaxWidth()) {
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
    Box(modifier.aspectRatio(16f / 10f).background(Brush.linearGradient(listOf(colors.primaryContainer, colors.surfaceVariant)))) {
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
private fun ProLibraryDefaults(preferences: android.content.SharedPreferences, onDismiss: () -> Unit) {
    var mode by remember { mutableStateOf(preferences.getString("pro_resume_mode", "Last")) }
    var next by remember { mutableStateOf(preferences.getBoolean("pro_autonext", true)) }
    var rememberAngle by remember { mutableStateOf(preferences.getBoolean("pro_remember_angle", true)) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Playback defaults") }, text = {
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            listOf("Last" to "Resume last position", "Start" to "Start from beginning", "Ask" to "Ask when opening").forEach { (value, label) ->
                TextButton(onClick = { mode = value; preferences.edit().putString("pro_resume_mode", value).apply() }) {
                    Text(if (mode == value) "✓ $label" else label)
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-play next in playlist", Modifier.weight(1f))
                Switch(next, { next = it; preferences.edit().putBoolean("pro_autonext", it).apply() })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Remember video angle per item", Modifier.weight(1f))
                Switch(rememberAngle, { rememberAngle = it; preferences.edit().putBoolean("pro_remember_angle", it).apply() })
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}

/**
 * Watch touches before dispatching them to Media3. Drags in the video body take
 * over only after touch slop, so taps on native controls still work normally.
 */
class GesturePlayerView @JvmOverloads constructor(
    context: Context, attrs: android.util.AttributeSet? = null,
) : PlayerView(context, attrs) {
    var canGesture: () -> Boolean = { false }
    var controllerVisible: () -> Boolean = { true }
    var allowSingleTap: () -> Boolean = { true }
    var pinchEnabled: () -> Boolean = { false }
    var onPinch: (Float, Float, Float) -> Unit = { _, _, _ -> }
    var holdDelay: () -> Long? = { null }
    var onHold: () -> Unit = {}
    var onHoldFinish: () -> Unit = {}
    private var held = false
    private var pinching = false
    private val holdRunnable = Runnable {
        if (trackingTaps && !dragging && canGesture()) { held = true; onHold() }
    }
    private val pinchDetector = android.view.ScaleGestureDetector(context,
        object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                onPinch(detector.scaleFactor.coerceIn(.75f, 1.3f),
                    detector.focusX / width.coerceAtLeast(1), detector.focusY / height.coerceAtLeast(1))
                return true
            }
        }).apply { isQuickScaleEnabled = false }
    var drag: (Float, Float, Float, Float, Int, Int) -> Unit = { _, _, _, _, _, _ -> }
    var finish: (Boolean) -> Unit = {}
    var doubleTap: (Float, Int) -> Unit = { _, _ -> }

    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var eligible = false
    private var trackingTaps = false
    private var dragging = false
    private val tapDetector = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: android.view.MotionEvent): Boolean = true
        override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
            if (canGesture() && !held && allowSingleTap()) showController()
            return true
        }
        override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
            if (canGesture()) doubleTap(e.x, width)
            return true
        }
    })

    fun routeTouch(event: android.view.MotionEvent, forward: (android.view.MotionEvent) -> Boolean): Boolean {
        val origin = IntArray(2)
        getLocationOnScreen(origin)
        val x = event.rawX - origin[0]
        val y = event.rawY - origin[1]
        if (pinching) {
            val adjusted = android.view.MotionEvent.obtain(event)
            adjusted.offsetLocation(x - event.x, y - event.y)
            pinchDetector.onTouchEvent(adjusted)
            adjusted.recycle()
            if (event.actionMasked in setOf(android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL)) pinching = false
            return true
        }
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y
                eligible = canGesture() && width > 0 && downX in 0f..width.toFloat() && downY > height * .14f && downY < height * .78f
                playerDebug(context, "Video touch ${downX.toInt()},${downY.toInt()} in ${width}x${height}; gestures=$eligible")
                trackingTaps = eligible && !controllerVisible()
                dragging = false
                held = false
                removeCallbacks(holdRunnable)
                if (trackingTaps) {
                    holdDelay()?.let { postDelayed(holdRunnable, it) }
                    return tapDetector.onTouchEvent(event)
                }
                val handled = forward(event)
                return eligible || handled
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (held) return true
                val dx = x - downX
                val dy = y - downY
                if (eligible && !dragging && maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) > slop) {
                    removeCallbacks(holdRunnable)
                    val cancel = android.view.MotionEvent.obtain(event)
                    cancel.action = android.view.MotionEvent.ACTION_CANCEL
                    if (trackingTaps) tapDetector.onTouchEvent(cancel) else forward(cancel)
                    cancel.recycle()
                    dragging = true
                }
                if (dragging) {
                    drag(downX, downY, dx, dy, width, height)
                    return true
                }
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(holdRunnable)
                if (held) { onHoldFinish(); held = false }
                val allowPinch = eligible && pinchEnabled()
                if (dragging) { finish(false); dragging = false }
                eligible = false
                if (trackingTaps) {
                    val cancel = android.view.MotionEvent.obtain(event)
                    cancel.action = android.view.MotionEvent.ACTION_CANCEL
                    tapDetector.onTouchEvent(cancel)
                    cancel.recycle()
                }
                if (allowPinch) {
                    if (!trackingTaps) {
                        val cancel = android.view.MotionEvent.obtain(event)
                        cancel.action = android.view.MotionEvent.ACTION_CANCEL
                        forward(cancel)
                        cancel.recycle()
                    }
                    pinching = true
                    val adjusted = android.view.MotionEvent.obtain(event)
                    adjusted.offsetLocation(x - event.x, y - event.y)
                    pinchDetector.onTouchEvent(adjusted)
                    adjusted.recycle()
                    return true
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(holdRunnable)
                if (held) {
                    onHoldFinish()
                    held = false
                    val cancel = android.view.MotionEvent.obtain(event)
                    cancel.action = android.view.MotionEvent.ACTION_CANCEL
                    tapDetector.onTouchEvent(cancel)
                    cancel.recycle()
                    return true
                }
                if (dragging) {
                    finish(event.actionMasked == android.view.MotionEvent.ACTION_UP)
                    dragging = false
                    eligible = false
                    trackingTaps = false
                    return true
                }
            }
        }
        return if (trackingTaps) tapDetector.onTouchEvent(event) else forward(event)
    }
}

private enum class SwipeAxis { Seek, Brightness, Volume, Queue, Disabled }
private data class PlaybackHud(val label: String, val value: Float? = null)

private tailrec fun playerActivity(context: Context): ComponentActivity? = when (context) {
    is ComponentActivity -> context
    is android.content.ContextWrapper -> if (context.baseContext === context) null else playerActivity(context.baseContext)
    else -> null
}

private fun playerDebug(context: Context, event: String) {
    if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
        android.util.Log.d("LuminaPlayback", event)
    }
}

@Composable
private fun PlayerScreen(
    uri: Uri, title: String, startPosition: Long, incognito: Boolean,
    authenticatedSource: ProWebDavPlayback?, appLockEnabled: Boolean,
    onPosition: (Long, Long) -> Unit, onFavorite: (suspend () -> Boolean)?,
    backgroundAudio: ProBackgroundAudio,
    queue: List<String>, queueIndex: Int, onQueueJump: (Int) -> Unit,
    onEnded: () -> Unit, onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val activity = playerActivity(ctx)
    val window = activity?.window
    val preferences = remember { ctx.getSharedPreferences("lumina", 0) }
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var immersive by remember(landscape) { mutableStateOf(landscape) }
    var fit by rememberSaveable { mutableStateOf(preferences.getString("player_fit", "Fit") ?: "Fit") }
    var gestureSettings by remember { mutableStateOf(readProGestureSettings(ctx)) }
    var showGestureSettings by remember { mutableStateOf(false) }
    var videoZoom by remember { mutableFloatStateOf(1f) }
    var zoomX by remember { mutableFloatStateOf(.5f) }
    var zoomY by remember { mutableFloatStateOf(.5f) }
    var locked by rememberSaveable { mutableStateOf(false) }
    var showPlayerMenu by remember { mutableStateOf(false) }
    var showEq by remember { mutableStateOf(false) }
    var showRotate by remember { mutableStateOf(false) }
    var showProPlayback by remember { mutableStateOf(false) }
    var showProSubtitle by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showPictureSound by remember { mutableStateOf(false) }
    var showQuality by remember { mutableStateOf(false) }
    var screenMode by rememberSaveable { mutableStateOf(ProScreenMode.Auto) }
    val originalOrientation = remember(activity) { activity?.requestedOrientation }
    val saveAngle = !incognito && preferences.getBoolean("pro_remember_angle", true)
    val angleKey = remember(uri) { rotationKey(uri) }
    var videoAngle by rememberSaveable(uri.toString()) { mutableIntStateOf(if (saveAngle) preferences.getInt(angleKey, 0).takeIf { it in listOf(0,90,180,270) } ?: 0 else 0) }
    var videoSize by remember { mutableStateOf(VideoSize.UNKNOWN) }
    val pip = (activity as? MainActivity)?.inPlayerPip == true
    val playerScope = rememberCoroutineScope()
    var controlsVisible by remember { mutableStateOf(true) }
    var playbackFailed by remember { mutableStateOf(false) }
    var hud by remember { mutableStateOf<PlaybackHud?>(null) }
    var hudRevision by remember { mutableIntStateOf(0) }
    var nativeView by remember { mutableStateOf<PlayerView?>(null) }
    val originalBrightness = remember(window) { window?.attributes?.screenBrightness ?: -1f }
    var brightness by remember(window) {
        mutableFloatStateOf(if (originalBrightness >= 0f) originalBrightness else {
            (android.provider.Settings.System.getInt(ctx.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(.05f, 1f)
        })
    }
    val publishPosition by rememberUpdatedState(onPosition)
    val player = remember(uri) {
        proNetworkConfigure(ExoPlayer.Builder(ctx), ctx, uri).build().apply {
            setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            if (authenticatedSource != null) setMediaSource(authenticatedSource.mediaSource(), startPosition)
            else setMediaItem(MediaItem.fromUri(uri), startPosition)
            prepare()
            playWhenReady = true
        }
    }
    val exports = rememberProExportControls(player, texture = { nativeView?.videoSurfaceView as? android.view.TextureView },
        enabled = !incognito && !pip)
    var session by remember { mutableIntStateOf(player.audioSessionId) }
    val eq = remember(session) {
        if (session != 0) runCatching { android.media.audiofx.Equalizer(0, session).apply { enabled = true } }.getOrNull() else null
    }
    fun feedback(label: String, progress: Float? = null) {
        hud = PlaybackHud(label, progress)
        hudRevision++
    }
    fun savePosition() {
        if (player.isCurrentMediaItemSeekable && player.duration > 0) publishPosition(player.currentPosition, player.duration)
    }
    fun seekTo(target: Long) {
        if (!player.isCurrentMediaItemSeekable || player.duration <= 0L) {
            feedback("This stream cannot be skipped")
            return
        }
        val position = target.coerceIn(0, player.duration - 1)
        player.seekTo(position)
        feedback("${fmt(position)} / ${fmt(player.duration)}", position.toFloat() / player.duration)
        playerDebug(ctx, "Gesture seek committed")
    }
    fun changeBrightness(value: Float) {
        val next = value.coerceIn(.05f, 1f)
        if (kotlin.math.abs(brightness - next) >= .01f) {
            brightness = next
            window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = next } }
        }
        feedback("Brightness ${(brightness * 100).toInt()}%", brightness)
    }
    fun changeVolume(value: Float) {
        player.volume = value.coerceIn(0f, 1f)
        feedback("Player volume ${(player.volume * 100).toInt()}%", player.volume)
    }
    fun setTouchLock(value: Boolean) {
        locked = value
        hud = null
        showPlayerMenu = false
        nativeView?.apply {
            useController = !value
            if (value) hideController() else showController()
        }
        controlsVisible = !value
        playerDebug(ctx, if (value) "Controls locked" else "Controls unlocked")
    }
    LaunchedEffect(hudRevision) {
        if (hud != null) { delay(1200); hud = null }
    }
    LaunchedEffect(player) {
        if (!incognito) while (true) {
            delay(700)
            if (player.isPlaying) savePosition()
        }
    }
    DisposableEffect(activity) {
        onDispose {
            if (activity != null && originalOrientation != null) {
                runCatching { activity.requestedOrientation = originalOrientation }
            }
        }
    }
    LaunchedEffect(pip, window) {
        if (pip) {
            showPlayerMenu = false
            showRotate = false
            showProPlayback = false
            showProSubtitle = false
            showQueue = false
            showEq = false
            showPictureSound = false
            showQuality = false
            showGestureSettings = false
            window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = originalBrightness } }
            nativeView?.hideController()
            hud = null
        }
    }
    fun enterPip() {
        if (appLockEnabled || authenticatedSource != null) return
        if (activity == null || !ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            feedback("Picture-in-picture is unavailable here")
            return
        }
        val now = player.videoSize
        val ratio = if (now.width > 0 && now.height > 0) (now.width.toFloat() / now.height).coerceIn(.43f, 2.32f) else 16f / 9f
        val success = runCatching {
            activity.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder()
                .setAspectRatio(android.util.Rational((ratio * 1000f).toInt(), 1000)).build())
        }.getOrDefault(false)
        if (!success) feedback("Picture-in-picture could not start")
    }
    DisposableEffect(window) {
        onDispose { window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = originalBrightness } } }
    }
    DisposableEffect(immersive, view) {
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
            override fun onVideoSizeChanged(size: VideoSize) { videoSize = size }
            override fun onIsPlayingChanged(value: Boolean) {
                if (!value) savePosition()
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) savePosition()
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    playerDebug(ctx, "Playback ready")
                    playerScope.launch { proNetworkRememberPlayback(ctx, uri, incognito) }
                }
                if (playbackState == Player.STATE_ENDED) { savePosition(); onEnded() }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                playerDebug(ctx, "Player error: ${error.errorCodeName}")
                playbackFailed = true
            }
        }
        val lifecycle = activity?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                savePosition()
                if (activity?.isInPictureInPictureMode != true) player.pause()
            }
        }
        player.addListener(l)
        lifecycle?.addObserver(observer)
        onDispose {
            (activity as? MainActivity)?.playbackTouches = null
            lifecycle?.removeObserver(observer)
            savePosition()
            player.removeListener(l)
            player.release()
        }
    }
    DisposableEffect(eq) { onDispose { eq?.release() } }
    BackHandler { if (locked) setTouchLock(false) else onBack() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = {
                (android.view.LayoutInflater.from(it).inflate(R.layout.lumina_player_view, null, false) as GesturePlayerView).apply {
                    var axis: SwipeAxis? = null
                    var initialPosition = 0L
                    var initialLevel = 0f
                    var pendingSeek: Long? = null
                    canGesture = { gestureSettings.master && !locked && !playbackFailed && (activity as? MainActivity)?.inPlayerPip != true }
                    controllerVisible = { controlsVisible }
                    allowSingleTap = { gestureSettings.singleTap }
                    pinchEnabled = { gestureSettings.pinch }
                    holdDelay = { if (gestureSettings.holdAction == ProGestureHold.Off) null else gestureSettings.holdMillis.toLong() }
                    var holdPlayback: androidx.media3.common.PlaybackParameters? = null
                    onHold = {
                        when (gestureSettings.holdAction) {
                            ProGestureHold.Lock -> setTouchLock(true)
                            ProGestureHold.DoubleSpeed -> {
                                holdPlayback = player.playbackParameters
                                player.playbackParameters = androidx.media3.common.PlaybackParameters(2f, player.playbackParameters.pitch)
                                feedback("2× while held")
                            }
                            ProGestureHold.Off -> Unit
                        }
                    }
                    onHoldFinish = {
                        holdPlayback?.let { if (player.playbackParameters.speed == 2f) player.playbackParameters = it }
                        holdPlayback = null
                    }
                    onPinch = { factor, x, y ->
                        videoZoom = (videoZoom * Math.pow(factor.toDouble(), gestureSettings.pinchSensitivity.toDouble()).toFloat()).coerceIn(1f, 3f)
                        zoomX = x.coerceIn(0f, 1f); zoomY = y.coerceIn(0f, 1f)
                        feedback("Zoom ${(videoZoom * 100).toInt()}%")
                    }
                    doubleTap = { x, width ->
                        val skip = gestureSettings.skipSeconds * 1000L
                        when {
                            x < width * .40f -> if (gestureSettings.doubleSides) seekTo(player.currentPosition - skip) else if (gestureSettings.singleTap) showController()
                            x > width * .60f -> if (gestureSettings.doubleSides) seekTo(player.currentPosition + skip) else if (gestureSettings.singleTap) showController()
                            gestureSettings.doubleCenter -> if (player.isPlaying) player.pause() else player.play()
                            gestureSettings.singleTap -> showController()
                        }
                    }
                    drag = { downX, _, dx, dy, width, height ->
                        if (axis == null) {
                            val horizontal = kotlin.math.abs(dx) > kotlin.math.abs(dy)
                            val dp = resources.displayMetrics.density
                            axis = when {
                                horizontal && gestureSettings.queueGesture && queue.isNotEmpty() &&
                                    downX in (24f * dp)..(64f * dp) && dx > 0 -> SwipeAxis.Queue
                                horizontal -> if (gestureSettings.swipeSeek) SwipeAxis.Seek else SwipeAxis.Disabled
                                downX < width / 2f -> if (gestureSettings.swipeBrightness) SwipeAxis.Brightness else SwipeAxis.Disabled
                                else -> if (gestureSettings.swipeVolume) SwipeAxis.Volume else SwipeAxis.Disabled
                            }
                            playerDebug(ctx, "Drag began: $axis")
                            initialPosition = player.currentPosition
                            initialLevel = if (axis == SwipeAxis.Brightness) brightness else player.volume
                        }
                        when (axis) {
                            SwipeAxis.Brightness -> changeBrightness(initialLevel - dy / height.coerceAtLeast(1) * 1.65f * gestureSettings.brightnessSensitivity)
                            SwipeAxis.Volume -> changeVolume(initialLevel - dy / height.coerceAtLeast(1) * 1.65f * gestureSettings.volumeSensitivity)
                            SwipeAxis.Queue -> if (dx > resources.displayMetrics.density * 48f / gestureSettings.queueSensitivity) showQueue = true
                            SwipeAxis.Disabled -> Unit
                            SwipeAxis.Seek -> {
                                val duration = player.duration
                                if (duration > 0 && player.isCurrentMediaItemSeekable) {
                                    val span = (duration / 3).coerceIn(30_000L, 180_000L)
                                    val target = (initialPosition + (span * dx * gestureSettings.seekSensitivity / width.coerceAtLeast(1)).toLong()).coerceIn(0, duration - 1)
                                    pendingSeek = target
                                    feedback("${fmt(target)} / ${fmt(duration)}", target.toFloat() / duration)
                                } else feedback("This stream cannot be skipped")
                            }
                            null -> Unit
                        }
                    }
                    finish = { commit ->
                        if (commit) {
                            pendingSeek?.let { seekTo(it) }
                            if (axis == SwipeAxis.Brightness) playerDebug(ctx, "Brightness gesture")
                            if (axis == SwipeAxis.Volume) playerDebug(ctx, "Volume gesture")
                        } else hud = null
                        pendingSeek = null
                        axis = null
                    }
                    this.player = player
                    setShowSubtitleButton(true)
                    controllerShowTimeoutMs = 3000
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        controlsVisible = visibility == android.view.View.VISIBLE
                    })
                    nativeView = this
                    videoSurfaceView?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                        post {
                            transformProVideo(this, videoSize, videoAngle,
                                ProFrameMode.values().firstOrNull { it.name == fit } ?: ProFrameMode.Fit, videoZoom, zoomX, zoomY)
                        }
                    }
                    (activity as? MainActivity)?.playbackTouches = ::routeTouch
                }
            },
            update = { host ->
                val selected = ProFrameMode.values().firstOrNull { it.name == fit } ?: ProFrameMode.Fit
                val observedSize = videoSize
                val observedAngle = videoAngle
                host.useController = !pip && !locked
                val z = videoZoom; val x = zoomX; val y = zoomY
                host.post { transformProVideo(host, observedSize, observedAngle, selected, z, x, y) }
            },
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        )
        val overlay = hud
        if (overlay != null && !locked && !playbackFailed && !pip) {
            Surface(Modifier.align(Alignment.Center).padding(20.dp), shape = RoundedCornerShape(16.dp), color = Color(0xE61C211D), contentColor = Color.White) {
                Column(Modifier.widthIn(min = 160.dp).padding(horizontal = 18.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(overlay.label, style = MaterialTheme.typography.titleSmall)
                    overlay.value?.let { progress ->
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.width(132.dp), color = Color(0xFFC7F4A8), trackColor = Color(0xFF475349))
                    }
                }
            }
        }
        AnimatedVisibility(visible = !pip && !locked && (controlsVisible || playbackFailed || showPlayerMenu), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.88f), Color.Transparent)))) {
                Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActionMark(Mark.Back, "Back to library", Color.White, onBack)
                    Text(title, modifier = Modifier.weight(1f).padding(horizontal = 3.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    ActionMark(Mark.Rotate, "Rotate video or screen", Color.White) { showRotate = true }
                    ActionMark(Mark.Lock, "Lock controls", Color.White) { setTouchLock(true) }
                    ActionMark(if (immersive) Mark.Collapse else Mark.Expand, if (immersive) "Exit fullscreen" else "Fullscreen", Color.White) { immersive = !immersive }
                    Box {
                        ActionMark(Mark.More, "Playback options", Color.White) { showPlayerMenu = true }
                        DropdownMenu(expanded = showPlayerMenu, onDismissRequest = { showPlayerMenu = false }) {
                            ProFrameMode.values().forEach { mode ->
                                DropdownMenuItem(text = { Text((if (fit == mode.name) "✓  " else "") + mode.label) }, onClick = {
                                    fit = mode.name
                                    videoZoom = 1f
                                    preferences.edit().putString("player_fit", fit).apply()
                                    showPlayerMenu = false
                                    feedback(mode.label)
                                    playerDebug(ctx, "Video size ${mode.name}")
                                })
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Playback tools") }, onClick = { showPlayerMenu = false; showProPlayback = true })
                            DropdownMenuItem(text = { Text("Subtitle tools") }, onClick = { showPlayerMenu = false; showProSubtitle = true })
                            DropdownMenuItem(text = { Text("Brightness and volume") }, onClick = { showPlayerMenu = false; showPictureSound = true })
                            if (uri.scheme in setOf("http", "https") && proNetworkCanChooseQuality(player)) {
                                DropdownMenuItem(text = { Text("Stream quality") }, onClick = { showPlayerMenu = false; showQuality = true })
                            }
                            if (!incognito) DropdownMenuItem(text = { Text("Save frame as PNG") }, onClick = { showPlayerMenu = false; exports.saveFrame() })
                            if (!incognito && uri.scheme in setOf("content", "file")) DropdownMenuItem(text = { Text("Export MP4 clip") }, onClick = { showPlayerMenu = false; exports.openClip() })
                            if (queue.isNotEmpty()) {
                                DropdownMenuItem(text = { Text("Playlist queue") }, onClick = { showPlayerMenu = false; showQueue = true })
                                DropdownMenuItem(text = { Text("Previous video") }, enabled = queueIndex > 0, onClick = { showPlayerMenu = false; onQueueJump(queueIndex - 1) })
                                DropdownMenuItem(text = { Text("Next video") }, enabled = queueIndex + 1 < queue.size, onClick = { showPlayerMenu = false; onQueueJump(queueIndex + 1) })
                            }
                            if (onFavorite != null) DropdownMenuItem(text = { Text("Toggle favorite") }, onClick = {
                                showPlayerMenu = false
                                playerScope.launch {
                                    runCatching { onFavorite() }.onSuccess { feedback(if (it) "Added to favorites" else "Removed from favorites") }
                                        .onFailure { feedback("Could not save favorite") }
                                }
                            })
                            if (!appLockEnabled && authenticatedSource == null && ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
                                DropdownMenuItem(text = { Text("Picture-in-picture") }, onClick = { showPlayerMenu = false; enterPip() })
                            }
                            if (eq != null) DropdownMenuItem(text = { Text("Equalizer") }, onClick = { showPlayerMenu = false; showEq = true })
                            DropdownMenuItem(text = { Text("Gesture settings") }, onClick = { showPlayerMenu = false; showGestureSettings = true })
                            if (!appLockEnabled && !incognito && (uri.scheme in setOf("content", "file") ||
                                (uri.scheme in setOf("http", "https") && uri.encodedQuery == null && uri.userInfo == null))) {
                                DropdownMenuItem(text = { Text("Play audio in background") }, onClick = {
                                    showPlayerMenu = false
                                    if (backgroundAudio.startFrom(player, title, privateItem = false)) onBack()
                                    else feedback("Background audio is unavailable for this stream")
                                })
                            }
                        }
                    }
                }
            }
        }
        if (!pip && !locked && !controlsVisible && gestureSettings.master && !gestureSettings.singleTap) {
            TextButton(onClick = { nativeView?.showController() }, modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding()) {
                Text("Show controls", color = Color.White)
            }
        }
        if (locked && !pip) {
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp),
                color = Color(0xDB172019), contentColor = Color.White, shape = RoundedCornerShape(18.dp),
            ) {
                TextButton(onClick = { setTouchLock(false) }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text("Unlock controls") }
            }
        }
        if (playbackFailed && !locked && !pip) {
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 380.dp),
                color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Can’t play this video", style = MaterialTheme.typography.titleMedium)
                    Text("Check the file or network address, then try again.")
                    Button(onClick = { playbackFailed = false; player.prepare(); player.playWhenReady = true }) { Text("Retry playback") }
                }
            }
        }
        ProSubtitleControls(player, showProSubtitle, { showProSubtitle = false }, Modifier.matchParentSize(),
            mediaUri = uri, controlsAreVisible = controlsVisible, rememberTrack = !incognito)
    }
    ProPlaybackControls(player, showProPlayback) { showProPlayback = false }
    if (showQuality && !pip) ProNetworkQualityDialog(player) { showQuality = false }
    if (showGestureSettings && !pip) ProGestureSettingsDialog(
        onDismiss = { showGestureSettings = false }, onApplied = { gestureSettings = it }, queueAvailable = queue.isNotEmpty(),
    )
    if (showRotate && !pip) ProRotationDialog(screenMode, videoAngle, canRequestScreenMode(activity), { selected ->
        if (activity != null && originalOrientation != null && requestProScreen(activity, selected, originalOrientation)) {
            screenMode = selected
            showRotate = false
            feedback(selected.label)
            playerDebug(ctx, "Manual screen ${selected.name}")
        }
    }, { selected ->
        videoAngle = selected
        if (saveAngle) preferences.edit().putInt(angleKey, selected).apply()
        feedback("Video angle $selected°")
        playerDebug(ctx, "Manual angle $selected")
    }, { showRotate = false })
    if (showPictureSound && !pip) {
        var gain by remember { mutableFloatStateOf(player.volume) }
        AlertDialog(onDismissRequest = { showPictureSound = false }, title = { Text("Brightness and volume") }, text = {
            Column {
                Text("Screen brightness")
                Slider(brightness, ::changeBrightness, valueRange = .05f..1f)
                TextButton(onClick = {
                    window?.let { it.attributes = it.attributes.apply { screenBrightness = originalBrightness } }
                    showPictureSound = false
                }) { Text("Use system brightness") }
                Text("Player volume")
                Slider(gain, { gain = it; changeVolume(it) })
            }
        }, confirmButton = { TextButton(onClick = { showPictureSound = false }) { Text("Done") } })
    }
    if (showQueue && queue.isNotEmpty()) AlertDialog(
        onDismissRequest = { showQueue = false }, title = { Text("Playlist queue") },
        text = { Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            queue.forEachIndexed { index, name -> TextButton(onClick = { showQueue = false; onQueueJump(index) }) {
                Text(if (index == queueIndex) "Playing · $name" else name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } }
        } }, confirmButton = { TextButton(onClick = { showQueue = false }) { Text("Done") } },
    )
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
