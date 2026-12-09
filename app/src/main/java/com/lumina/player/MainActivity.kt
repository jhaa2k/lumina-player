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
import androidx.compose.ui.graphics.drawscope.Stroke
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
    var accent by remember { mutableIntStateOf(prefs.getInt("appearance_accent", 0)) }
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
    var localOnlyNotice by remember { mutableStateOf(false) }
    val library = remember(ctx.applicationContext) { ProLibraryStore(ctx.applicationContext) }
    val scope = rememberCoroutineScope()
    val stateHolder = rememberSaveableStateHolder()
    val view = LocalView.current
    LaunchedEffect(appLock.enabled) { if (appLock.enabled) backgroundAudio.stop() }

    suspend fun reloadRecent() {
        val item = library.snapshot().history.firstOrNull { it.uri?.let(::isLuminaLocalMedia) == true && it.resumeMs > 0 }
        recent = item?.uri?.let { RecentVideo(it, item.title, item.resumeMs, item.durationMs) }
    }
    fun start(uri: Uri, title: String, position: Long) {
        if (!isLuminaLocalMedia(uri)) { localOnlyNotice = true; return }
        backgroundAudio.stop()
        sessionNonce = java.util.UUID.randomUUID().toString()
        playingTitle = title
        startPosition = position
        playingUri = uri.toString()
    }
    fun requestOpen(uri: Uri, title: String, suggested: Long) {
        if (!isLuminaLocalMedia(uri)) { localOnlyNotice = true; return }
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
        val uri = item.uri?.takeIf(::isLuminaLocalMedia) ?: return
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
    var ruler by remember { mutableStateOf(prefs.getBoolean("overlay_ticks", true)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "overlay_ticks") ruler = prefs.getBoolean("overlay_ticks", true)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LuminaTheme(dark, accent) {
        CompositionLocalProvider(LocalLuminaRuler provides ruler) {
        val uri = playingUri?.let(Uri::parse)
        if (uri != null) key(uri, sessionNonce) {
            val immutableTitle = playingTitle
            val immutableSession = sessionNonce
            PlayerScreen(
                uri, immutableTitle, startPosition, privateSession, appLock.enabled,
                onPosition = { position, duration ->
                    if (!privateSession) {
                        val sampledAt = System.currentTimeMillis()
                        scope.launch { runCatching { library.record(uri, immutableTitle, position, duration, immutableSession, sampledAt) } }
                    }
                },
                onFavorite = if (privateSession) null else ({
                    library.toggleFavorite(uri, immutableTitle)
                }),
                backgroundAudio = backgroundAudio,
                queue = playbackQueue.map { it.title },
                queueIndex = queueIndex,
                onQueueJump = { jumpTo(it) },
                onEnded = { if (prefs.getBoolean("pro_autonext", true)) jumpTo(queueIndex + 1) },
                onBack = {
                    playingUri = null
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
                onAppearance = {
                    mode = prefs.getInt("theme", 0).coerceIn(0, 2)
                    accent = prefs.getInt("appearance_accent", 0)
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
        if (localOnlyNotice) AlertDialog(
            onDismissRequest = { localOnlyNotice = false }, title = { Text("Open a local video") },
            text = { Text("Lumina no longer opens online streams. Save the video to your device first.") },
            confirmButton = { TextButton(onClick = { localOnlyNotice = false }) { Text("Done") } },
        )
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
}

private enum class VideoOrder(val label: String) {
    Recent("Newest"), Name("A to Z"), Longest("Longest")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Library(mode: Int, recent: RecentVideo?, backgroundAudio: ProBackgroundAudio, appLock: ProAppLockControls, setMode: (Int) -> Unit,
                    onCollections: () -> Unit, incognito: Boolean, onIncognito: () -> Unit, onAppearance: () -> Unit,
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
    fun sortDefault() = VideoOrder.values().firstOrNull { it.name == preferences.getString("library_sort", "Recent") } ?: VideoOrder.Recent
    var orderName by rememberSaveable { mutableStateOf(sortDefault().name) }
    var showFolderLabels by remember { mutableStateOf(preferences.getBoolean("library_show_folder", true)) }
    var thumbnails by remember { mutableStateOf(preferences.getBoolean("library_thumbnails", true)) }
    var showTheme by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }
    var showFolders by remember { mutableStateOf(false) }
    var showScopedFolders by remember { mutableStateOf(false) }
    var showSavedVideos by remember { mutableStateOf(false) }
    var hasSavedVideos by remember { mutableStateOf(false) }
    LaunchedEffect(ctx) { hasSavedVideos = withContext(Dispatchers.IO) { proHasLegacyOfflineVideos(ctx) } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (it) refresh++
    }
    val localVideoPicker = remember { object : ActivityResultContracts.OpenDocument() {
        override fun createIntent(context: Context, input: Array<String>): android.content.Intent =
            super.createIntent(context, input).putExtra(android.content.Intent.EXTRA_LOCAL_ONLY, true)
    } }
    val browse = rememberLauncherForActivityResult(localVideoPicker) { uri ->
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
        val search = query.trim()
        val matches = videos.filter {
            (folder == null || it.folder == folder) &&
                (it.name.contains(search, ignoreCase = true) || it.folder.contains(search, ignoreCase = true))
        }
        when (VideoOrder.valueOf(orderName)) {
            VideoOrder.Recent -> matches
            VideoOrder.Name -> matches.sortedBy { it.name.lowercase(Locale.ROOT) }
            VideoOrder.Longest -> matches.sortedByDescending { it.durationMs }
        }
    }

    if (showTheme) LuminaSettingsScreen(
        prefs = preferences, mode = mode, setMode = setMode,
        grid = grid, setGrid = { grid = it; preferences.edit().putBoolean("library_grid", it).apply() },
        incognito = incognito, onIncognito = onIncognito, appLockEnabled = appLock.enabled,
        toggleLock = { if (appLock.enabled) appLock.requestDisable() else appLock.requestEnable() },
        lockNow = { appLock.lockNow() },
        onFolders = { showScopedFolders = true }, onScan = { refresh++ }, canScan = granted,
        onChanged = {
            onAppearance()
            grid = preferences.getBoolean("library_grid", false)
            orderName = sortDefault().name
            showFolderLabels = preferences.getBoolean("library_show_folder", true)
            thumbnails = preferences.getBoolean("library_thumbnails", true)
        },
        onBack = { showTheme = false },
    ) else Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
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
                    ActionMark(Mark.Settings, "Library settings", colors.onSurface) { showTheme = true }
                }
            }
            item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                val featured = recent
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(
                            androidx.compose.ui.graphics.lerp(Color(0xFF15171D), colors.primary, .15f), Color(0xFF0F1217))))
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
                        Text("Play videos from your phone, SD card or folders.", color = Color(0xFFD5E4D8), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item(key = "sources", span = { GridItemSpan(maxLineSpan) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SourceTile("Open file", Mark.File, Modifier.weight(1f), openFile)
                    SourceTile("Browse folders", Mark.Folder, Modifier.weight(1f)) { showScopedFolders = true }
                }
            }
            item(key = "audio", span = { GridItemSpan(maxLineSpan) }) {
                ProBackgroundAudioBar(backgroundAudio) { uri, title, from -> play(uri, title, from) }
            }
            if (hasSavedVideos) item(key = "saved-offline", span = { GridItemSpan(maxLineSpan) }) {
                SourceTile("Saved offline videos", Mark.Download, Modifier.fillMaxWidth()) { showSavedVideos = true }
            }
            item(key = "collections", span = { GridItemSpan(maxLineSpan) }) {
                SourceTile("History, favorites & playlists", Mark.Queue, Modifier.fillMaxWidth(), onCollections)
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
                            if (thumbnails) VideoArtwork(v)
                            VideoLabel(v, Modifier.padding(10.dp))
                        } else {
                            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (thumbnails) VideoArtwork(v, Modifier.width(96.dp).clip(RoundedCornerShape(10.dp)))
                                else LuminaMark(Mark.File, colors.onSurfaceVariant)
                                VideoLabel(v, Modifier.weight(1f).padding(end = 8.dp), showFolder = showFolderLabels)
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
    if (showScopedFolders) ProFoldersPanel(onOpen = { uri, title, from -> showScopedFolders = false; play(uri, title, from) },
        onDismiss = { showScopedFolders = false })
    if (showSavedVideos) ProSavedOfflineVideosDialog(onDismiss = { showSavedVideos = false },
        onPlay = { uri, title -> showSavedVideos = false; play(uri, title, 0) })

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

/**
 * Watch touches before dispatching them to Media3. Drags in the video body take
 * over only after touch slop; the Compose transport owns touches while visible.
 */
class GesturePlayerView @JvmOverloads constructor(
    context: Context, attrs: android.util.AttributeSet? = null,
) : PlayerView(context, attrs) {
    var canGesture: () -> Boolean = { false }
    var controllerVisible: () -> Boolean = { true }
    var allowSingleTap: () -> Boolean = { true }
    var onReveal: () -> Unit = {}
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
            if (canGesture() && !held && allowSingleTap()) onReveal()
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
                eligible = !controllerVisible() && canGesture() && width > 0 && downX in 0f..width.toFloat() && downY > height * .14f && downY < height * .78f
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
    appLockEnabled: Boolean,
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
    val config = LocalConfiguration.current
    val landscape = config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val narrowToolbar = config.screenWidthDp < 370 || config.fontScale > 1.25f
    val shortPlayer = config.screenHeightDp < 250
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
    var showCustomize by remember { mutableStateOf(false) }
    var showAudioTracks by remember { mutableStateOf(false) }
    var showGoTo by remember { mutableStateOf(false) }
    var showVideoInfo by remember { mutableStateOf(false) }
    var screenMode by rememberSaveable { mutableStateOf(ProScreenMode.values().firstOrNull {
        it != ProScreenMode.Locked && it.name == preferences.getString("screen_default", "Auto")
    } ?: ProScreenMode.Auto) }
    val originalOrientation = remember(activity) { activity?.requestedOrientation }
    var controls by remember { mutableStateOf(luminaControlOptions(preferences)) }
    val popupHost = remember { LuminaPopupHost() }
    CompositionLocalProvider(LocalLuminaPopupStyle provides controls.popup, LocalLuminaPopupHost provides popupHost) {
    val highContrast = controls.contrast
    val playerAccent = luminaAccent(if (controls.accent == 0) preferences.getInt("appearance_accent", 0) else controls.accent, dark = true)
    val saveAngle = !incognito && preferences.getBoolean("pro_remember_angle", true)
    val angleKey = remember(uri) { rotationKey(uri) }
    var videoAngle by rememberSaveable(uri.toString()) { mutableIntStateOf(if (saveAngle) preferences.getInt(angleKey, 0).takeIf { it in listOf(0,90,180,270) } ?: 0 else 0) }
    var videoSize by remember { mutableStateOf(VideoSize.UNKNOWN) }
    val pip = (activity as? MainActivity)?.inPlayerPip == true
    val playerScope = rememberCoroutineScope()
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsPulse by remember { mutableIntStateOf(0) }
    var activelyPlaying by remember { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    fun showOverlay() { controlsVisible = true; controlsPulse++ }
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
        ExoPlayer.Builder(ctx)
            .setSeekBackIncrementMs(gestureSettings.skipSeconds * 1000L)
            .setSeekForwardIncrementMs(gestureSettings.skipSeconds * 1000L).build().apply {
            setPlaybackSpeed(preferences.getInt("player_speed", 100).coerceIn(25, 400) / 100f)
            setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            setMediaItem(MediaItem.fromUri(uri), startPosition)
            prepare()
            playWhenReady = true
        }
    }
    val exports = rememberProExportControls(player, texture = { nativeView?.videoSurfaceView as? android.view.TextureView },
        enabled = !incognito && !pip)
    val eq = remember(player) { LuminaEqSession(ctx) }
    fun feedback(label: String, progress: Float? = null) {
        hud = PlaybackHud(label, progress)
        hudRevision++
    }
    fun savePosition() {
        if (player.isCurrentMediaItemSeekable && player.duration > 0) publishPosition(player.currentPosition, player.duration)
    }
    fun seekTo(target: Long) {
        if (!player.isCurrentMediaItemSeekable || player.duration <= 0L) {
            feedback("This video cannot be skipped")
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
        if (value) controlsVisible = false else showOverlay()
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
    val effectiveScreen = if (screenMode == ProScreenMode.Auto)
        autoLuminaScreen(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio,
            videoSize.unappliedRotationDegrees + videoAngle) else screenMode
    LaunchedEffect(activity, effectiveScreen, pip) {
        if (!pip && activity != null && originalOrientation != null &&
            requestProScreen(activity, effectiveScreen, originalOrientation)) {
            playerDebug(ctx, "Screen mode ${screenMode.name} → ${effectiveScreen.name}")
        }
    }
    DisposableEffect(activity) {
        onDispose {
            if (activity != null && originalOrientation != null) {
                runCatching { activity.requestedOrientation = originalOrientation }
            }
        }
    }
    val toolsOpen = showPlayerMenu || showEq || showRotate || showProPlayback || showProSubtitle ||
        showQueue || showPictureSound || showGestureSettings || showCustomize || showAudioTracks || showGoTo || showVideoInfo
    LaunchedEffect(controlsVisible, controlsPulse, activelyPlaying, scrubbing, controls, toolsOpen, pip) {
        if (controls.hideSeconds > 0 && controlsVisible && !toolsOpen && !scrubbing && !pip && (activelyPlaying || !controls.paused)) {
            delay(controls.hideSeconds * 1000L)
            controlsVisible = false
            playerDebug(ctx, "Overlay auto-hidden")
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
            showCustomize = false
            showAudioTracks = false
            showGoTo = false
            showVideoInfo = false
            showGestureSettings = false
            window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = originalBrightness } }
            controlsVisible = false
            hud = null
        }
    }
    fun enterPip() {
        if (appLockEnabled) return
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
            override fun onAudioSessionIdChanged(id: Int) { eq.attach(id) }
            override fun onVideoSizeChanged(size: VideoSize) { videoSize = size }
            override fun onIsPlayingChanged(value: Boolean) {
                activelyPlaying = value
                if (!value) savePosition()
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) savePosition()
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    playerDebug(ctx, "Playback ready")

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
        eq.attach(player.audioSessionId)
        lifecycle?.addObserver(observer)
        onDispose {
            (activity as? MainActivity)?.playbackTouches = null
            lifecycle?.removeObserver(observer)
            savePosition()
            player.removeListener(l)
            eq.close()
            player.release()
        }
    }
    BackHandler { if (locked) setTouchLock(false) else onBack() }

    fun openQuick(label: String) {
        showOverlay()
        when (label) {
            "Captions" -> showProSubtitle = true; "Equalizer" -> showEq = true; "Audio" -> showAudioTracks = true
            "Playback" -> showProPlayback = true; "Picture" -> showPictureSound = true
            "Go to time" -> showGoTo = true; "Video info" -> showVideoInfo = true
        }
    }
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
                    onReveal = { showOverlay() }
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
                            x < width * .40f -> if (gestureSettings.doubleSides) seekTo(player.currentPosition - skip) else if (gestureSettings.singleTap) showOverlay()
                            x > width * .60f -> if (gestureSettings.doubleSides) seekTo(player.currentPosition + skip) else if (gestureSettings.singleTap) showOverlay()
                            gestureSettings.doubleCenter -> if (player.isPlaying) player.pause() else player.play()
                            gestureSettings.singleTap -> showOverlay()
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
                    useController = false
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
                host.useController = false
                val z = videoZoom; val x = zoomX; val y = zoomY
                host.post { transformProVideo(host, observedSize, observedAngle, selected, z, x, y) }
            },
            modifier = if (pip || immersive) Modifier.fillMaxSize() else Modifier.fillMaxSize().safeDrawingPadding(),
        )
        if (!pip && !locked && !incognito && !appLockEnabled && popupHost.openCount > 0 && controls.popup.blur > 0) {
            LuminaPopupBackdrop(nativeView?.videoSurfaceView as? android.view.TextureView, controls.popup.blur, Modifier.matchParentSize())
        }
        if (!pip && !locked && !playbackFailed && controlsVisible) {
            if (popupHost.openCount == 0 && !incognito && !appLockEnabled && controls.blur > 0 && !highContrast) {
                LuminaVideoBackdrop(nativeView?.videoSurfaceView as? android.view.TextureView, controls.blur, controls.compact || shortPlayer, controls.skip, controls.radius, Modifier.matchParentSize())
            }
            if (gestureSettings.master && gestureSettings.singleTap) {
                Box(Modifier.matchParentSize().clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, onClickLabel = "Hide player controls",
                ) { controlsVisible = false })
            }
            LuminaTransport(
                player = player, skipSeconds = gestureSettings.skipSeconds, showTicks = controls.ticks,
                modifier = Modifier.matchParentSize(),
                accent = playerAccent, highContrast = highContrast,
                compact = controls.compact || shortPlayer, showTime = controls.time, showBuffered = controls.buffered,
                onInteraction = ::showOverlay, onScrubbingChanged = { scrubbing = it }, opacity = controls.opacity / 100f,
                tint = Color(controls.tint), radius = controls.radius, showSkip = controls.skip, remaining = controls.remaining,
                lineDp = controls.timeline, thumbDp = controls.thumb,
            )
        }
        val overlay = hud
        if (overlay != null && !locked && !playbackFailed && !pip) {
            Surface(Modifier.align(Alignment.Center).padding(20.dp), shape = RoundedCornerShape(16.dp), color = Color(0xE61C211D), contentColor = Color.White) {
                Column(Modifier.widthIn(min = 160.dp).padding(horizontal = 18.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(overlay.label, style = MaterialTheme.typography.titleSmall)
                    overlay.value?.let { progress ->
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.width(132.dp), color = playerAccent, trackColor = Color(0xFF475349))
                    }
                }
            }
        }
        AnimatedVisibility(visible = !pip && !locked && (controlsVisible || playbackFailed || showPlayerMenu), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = if (highContrast) 0.98f else controls.opacity / 100f), Color.Transparent)))) {
                Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ActionMark(Mark.Back, "Back to library", Color.White, onBack)
                    if (controls.title) Text(title, modifier = Modifier.weight(1f).padding(horizontal = 3.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) else Spacer(Modifier.weight(1f))
                    if (!narrowToolbar && config.screenWidthDp >= 480) listOf(controls.quick, controls.quick2).distinct().filter { it in luminaQuickOptions && it != "Off" }.forEach { label ->
                        val mark = when (label) { "Captions" -> Mark.Captions; "Equalizer" -> Mark.Equalizer; "Audio" -> Mark.Sound; "Picture" -> Mark.Brightness; "Go to time" -> Mark.Clock; "Video info" -> Mark.File; else -> Mark.Play }
                        ActionMark(mark, label, playerAccent) { openQuick(label) }
                    }
                    if (!narrowToolbar) ActionMark(Mark.Rotate, "Rotate video or screen", Color.White) { showRotate = true }
                    ActionMark(Mark.Lock, "Lock controls", Color.White) { setTouchLock(true) }
                    if (!narrowToolbar) ActionMark(if (immersive) Mark.Collapse else Mark.Expand, if (immersive) "Exit fullscreen" else "Fullscreen", Color.White) { immersive = !immersive }
                    Box {
                        ActionMark(Mark.Settings, "Playback options", Color.White) { showOverlay(); showPlayerMenu = true }
                        if (showPlayerMenu) LuminaPopupPanel(onDismissRequest = { showPlayerMenu = false }) {
                            Column(Modifier.fillMaxWidth().heightIn(max = if (landscape) 250.dp else 520.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Playback options", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                ActionMark(Mark.Close, "Close options", MaterialTheme.colorScheme.onSurface) { showPlayerMenu = false }
                            }
                            DropdownMenuItem(text = { Text("Customize controls") }, leadingIcon = {
                                LuminaMark(Mark.Settings, MaterialTheme.colorScheme.primary)
                            }, onClick = { showPlayerMenu = false; showCustomize = true })
                            if (config.screenWidthDp < 480 || narrowToolbar) listOf(controls.quick, controls.quick2).distinct().filter { it in luminaQuickOptions && it != "Off" }.forEach { label ->
                                DropdownMenuItem(text = { Text("Quick: $label") }, onClick = { showPlayerMenu = false; openQuick(label) })
                            }
                            DropdownMenuItem(text = { Text("Go to time") }, leadingIcon = { LuminaMark(Mark.Clock, MaterialTheme.colorScheme.onSurfaceVariant) }, onClick = { showPlayerMenu = false; showGoTo = true })
                            DropdownMenuItem(text = { Text("Video information") }, leadingIcon = { LuminaMark(Mark.File, MaterialTheme.colorScheme.onSurfaceVariant) }, onClick = { showPlayerMenu = false; showVideoInfo = true })
                            if (narrowToolbar) {
                                DropdownMenuItem(text = { Text("Rotate video or screen") }, leadingIcon = {
                                    LuminaMark(Mark.Rotate, MaterialTheme.colorScheme.onSurfaceVariant)
                                }, onClick = { showPlayerMenu = false; showRotate = true })
                                DropdownMenuItem(text = { Text(if (immersive) "Exit fullscreen" else "Fullscreen") }, leadingIcon = {
                                    LuminaMark(if (immersive) Mark.Collapse else Mark.Expand, MaterialTheme.colorScheme.onSurfaceVariant)
                                }, onClick = { showPlayerMenu = false; immersive = !immersive })
                            }
                            Text("VIDEO FRAMING", modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            ProFrameMode.values().forEach { mode ->
                                DropdownMenuItem(text = { Text(mode.label) }, leadingIcon = {
                                    if (fit == mode.name) LuminaMark(Mark.Check, MaterialTheme.colorScheme.primary)
                                    else LuminaMark(Mark.Expand, MaterialTheme.colorScheme.onSurfaceVariant)
                                }, onClick = {
                                    fit = mode.name
                                    videoZoom = 1f
                                    preferences.edit().putString("player_fit", fit).apply()
                                    showPlayerMenu = false
                                    feedback(mode.label)
                                    playerDebug(ctx, "Video size ${mode.name}")
                                })
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Playback tools") }, leadingIcon = {
                                LuminaMark(Mark.Play, MaterialTheme.colorScheme.onSurfaceVariant)
                            }, onClick = { showPlayerMenu = false; showProPlayback = true })
                            DropdownMenuItem(text = { Text("Subtitle tools") }, leadingIcon = {
                                LuminaMark(Mark.Captions, MaterialTheme.colorScheme.onSurfaceVariant)
                            }, onClick = { showPlayerMenu = false; showProSubtitle = true })
                            DropdownMenuItem(text = { Text("Audio tracks") }, leadingIcon = {
                                LuminaMark(Mark.Sound, MaterialTheme.colorScheme.onSurfaceVariant)
                            }, onClick = { showPlayerMenu = false; showAudioTracks = true })
                            DropdownMenuItem(text = { Text("Brightness and volume") }, leadingIcon = {
                                LuminaMark(Mark.Brightness, MaterialTheme.colorScheme.onSurfaceVariant)
                            }, onClick = { showPlayerMenu = false; showPictureSound = true })
                            if (!incognito) DropdownMenuItem(text = { Text("Save frame as PNG") }, onClick = { showPlayerMenu = false; exports.saveFrame() })
                            if (!incognito && uri.scheme in setOf("content", "file")) DropdownMenuItem(text = { Text("Export MP4 clip") }, onClick = { showPlayerMenu = false; exports.openClip() })
                            if (queue.isNotEmpty()) {
                                DropdownMenuItem(text = { Text("Playlist queue") }, leadingIcon = {
                                LuminaMark(Mark.Queue, MaterialTheme.colorScheme.onSurfaceVariant)
                            }, onClick = { showPlayerMenu = false; showQueue = true })
                                DropdownMenuItem(text = { Text("Previous video") }, leadingIcon = { LuminaMark(Mark.SkipBack, MaterialTheme.colorScheme.onSurface) }, enabled = queueIndex > 0, onClick = { showPlayerMenu = false; onQueueJump(queueIndex - 1) })
                                DropdownMenuItem(text = { Text("Next video") }, leadingIcon = { LuminaMark(Mark.SkipForward, MaterialTheme.colorScheme.onSurface) }, enabled = queueIndex + 1 < queue.size, onClick = { showPlayerMenu = false; onQueueJump(queueIndex + 1) })
                            }
                            if (onFavorite != null) DropdownMenuItem(text = { Text("Toggle favorite") }, onClick = {
                                showPlayerMenu = false
                                playerScope.launch {
                                    runCatching { onFavorite() }.onSuccess { feedback(if (it) "Added to favorites" else "Removed from favorites") }
                                        .onFailure { feedback("Could not save favorite") }
                                }
                            })
                            if (!appLockEnabled && ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
                                DropdownMenuItem(text = { Text("Picture-in-picture") }, onClick = { showPlayerMenu = false; enterPip() })
                            }
                            DropdownMenuItem(text = { Text("Equalizer") }, leadingIcon = {
                                LuminaMark(Mark.Equalizer, MaterialTheme.colorScheme.onSurfaceVariant)
                            }, onClick = { showPlayerMenu = false; showEq = true })
                            DropdownMenuItem(text = { Text("Gesture settings") }, leadingIcon = {
                                LuminaMark(Mark.Settings, MaterialTheme.colorScheme.onSurfaceVariant)
                            }, onClick = { showPlayerMenu = false; showGestureSettings = true })
                            if (!appLockEnabled && !incognito) {
                                DropdownMenuItem(text = { Text("Play audio in background") }, leadingIcon = {
                                LuminaMark(Mark.Sound, MaterialTheme.colorScheme.onSurfaceVariant)
                            }, onClick = {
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
        }
        if (!pip && !locked && !controlsVisible && (!gestureSettings.master || !gestureSettings.singleTap)) {
            Surface(Modifier.align(Alignment.TopEnd).safeDrawingPadding(), color = Color(0xB51B1D22),
                shape = RoundedCornerShape(24.dp)) {
                ActionMark(Mark.More, "Show controls", Color.White, ::showOverlay)
            }
        }
        if (locked && !pip) {
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp),
                color = Color(0xDB172019), contentColor = Color.White, shape = RoundedCornerShape(24.dp),
            ) {
                ActionMark(Mark.Unlock, "Unlock controls", Color.White) { setTouchLock(false) }
            }
        }
        if (playbackFailed && !locked && !pip) {
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 380.dp),
                color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Can’t play this video", style = MaterialTheme.typography.titleMedium)
                    Text("Check that the file is accessible and the format is supported.")
                    Button(onClick = { playbackFailed = false; player.prepare(); player.playWhenReady = true }) { Text("Retry playback") }
                }
            }
        }
        CompositionLocalProvider(LocalLuminaRuler provides controls.ticks) {
            ProSubtitleControls(player, showProSubtitle, { showProSubtitle = false }, Modifier.matchParentSize(),
                mediaUri = uri, controlsAreVisible = controlsVisible, rememberTrack = !incognito, embeddedView = nativeView?.subtitleView)
        }
    }
    CompositionLocalProvider(LocalLuminaRuler provides controls.ticks) {
        ProPlaybackControls(player, showProPlayback) { showProPlayback = false }
    }
    if (showAudioTracks && !pip) LuminaAudioTracks(player) { showAudioTracks = false }
    if (showGoTo && !pip) LuminaGoToDialog(player, { showGoTo = false }) { seekTo(it); showGoTo = false }
    if (showVideoInfo && !pip) LuminaVideoInfoDialog(player, title, { showVideoInfo = false })
    if (showCustomize && !pip) LuminaOverlayDialog(controls, { controls = it; preferences.saveLuminaControls(it) }) { showCustomize = false }
    CompositionLocalProvider(LocalLuminaRuler provides controls.ticks) {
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
        LuminaAlertDialog(onDismissRequest = { showPictureSound = false }, title = { Text("Brightness and volume") }, text = {
            Column {
                Text("Screen brightness")
                LuminaRulerSlider(brightness, ::changeBrightness, valueRange = .05f..1f)
                TextButton(onClick = {
                    window?.let { it.attributes = it.attributes.apply { screenBrightness = originalBrightness } }
                    showPictureSound = false
                }) { Text("Use system brightness") }
                Text("Player volume")
                LuminaRulerSlider(gain, { gain = it; changeVolume(it) })
            }
        }, confirmButton = { TextButton(onClick = { showPictureSound = false }) { Text("Done") } })
    }
    if (showQueue && queue.isNotEmpty()) LuminaAlertDialog(
        onDismissRequest = { showQueue = false }, title = { Text("Playlist queue") },
        text = { Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            queue.forEachIndexed { index, name -> TextButton(onClick = { showQueue = false; onQueueJump(index) }) {
                Text(if (index == queueIndex) "Playing · $name" else name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } }
        } }, confirmButton = { TextButton(onClick = { showQueue = false }) { Text("Done") } },
    )
    if (showEq && !pip) LuminaEqualizerSheet(eq) { showEq = false }
    }
    }
}
