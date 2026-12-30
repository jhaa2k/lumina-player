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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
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

    private var openSerial = 0L
    private var openRequest by mutableStateOf<LuminaOpenRequest?>(null)

    private fun receiveExternal(intent: android.content.Intent?) {
        openRequest = luminaIncoming(intent, ++openSerial)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        receiveExternal(intent)
        setIntent(intent)
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        receiveExternal(intent)
        setContent {
            val audio = rememberProBackgroundAudio()
            val prefs = remember { getSharedPreferences("lumina", 0) }
            val appearance = rememberLuminaAppearance(prefs)
            val dark = when (appearance.mode) { 1 -> false; 2, 3 -> true; else -> isSystemInDarkTheme() }
            CompositionLocalProvider(LocalLuminaAppearance provides appearance) {
                LuminaTheme(dark, appearance.accent, amoled = appearance.mode == 3) {
                    LuminaSystemBars(window, MaterialTheme.colorScheme.background)
                    ProAppLockGate(onLocked = audio::stop) { controls -> App(openRequest, { openRequest = null }, audio, controls) }
                }
            }
        }
    }
}

data class Video(
    val id: Long, val uri: Uri, val name: String, val durationMs: Long, val size: Long,
    val folder: String, val modified: Long = 0L, val path: String = folder,
    val volume: String = "", val width: Int = 0, val height: Int = 0, val added: Long = 0L,
) {
    internal val folderKey get() = libraryFolderId(volume, path, folder)
    internal val facts get() = LibraryFacts(name, path.ifBlank { folder }, durationMs, size, width, height, modified)
}

private fun perm() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
else Manifest.permission.READ_EXTERNAL_STORAGE

private enum class VideoAccess { None, Selected, Full }

private fun videoAccess(c: Context): VideoAccess = when {
    ContextCompat.checkSelfPermission(c, perm()) == PackageManager.PERMISSION_GRANTED -> VideoAccess.Full
    Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(
        c, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    ) == PackageManager.PERMISSION_GRANTED -> VideoAccess.Selected
    else -> VideoAccess.None
}

private fun loadVideos(c: Context): List<Video> {
    val out = mutableListOf<Video>()
    val col = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val modern = Build.VERSION.SDK_INT >= 29
    val proj = arrayOf(
        "_id", "_display_name", "duration", "_size", "date_modified", "width", "height", "date_added",
        "bucket_display_name", if (modern) "relative_path" else "_data",
    ) + if (modern) arrayOf("volume_name") else emptyArray<String>()
    c.contentResolver.query(col, proj, null, null, "date_added DESC")?.use {
        while (it.moveToNext()) {
            val id = it.getLong(0)
            val bucket = it.getString(8)
            val location = it.getString(9).orEmpty()
            val path = if (modern) location.trim('/') else location.substringBeforeLast('/', "")
            val volume = if (modern) it.getString(10).orEmpty() else ""
            out += Video(id, ContentUris.withAppendedId(col, id), it.getString(1) ?: "Video", it.getLong(2), it.getLong(3),
                bucket ?: path.substringAfterLast('/').ifBlank { "On this device" }, it.getLong(4),
                path.ifBlank { bucket.orEmpty() }, volume, it.getInt(5), it.getInt(6), it.getLong(7))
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
private fun App(external: LuminaOpenRequest?, consumeExternal: () -> Unit, backgroundAudio: ProBackgroundAudio, appLock: ProAppLockControls) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("lumina", 0) }
    val mode = LocalLuminaAppearance.current.mode
    var playingUri by remember { mutableStateOf<String?>(null) }
    var playingTitle by rememberSaveable { mutableStateOf("Video") }
    var startPosition by rememberSaveable { mutableLongStateOf(0L) }
    var recent by remember { mutableStateOf(readRecent(prefs)) }
    var privateSession by rememberSaveable { mutableStateOf(prefs.getBoolean("pro_incognito", false)) }
    var playbackQueue by remember { mutableStateOf<List<ProLibraryMedia>>(emptyList()) }
    var queueIndex by remember { mutableIntStateOf(-1) }
    var sessionNonce by rememberSaveable { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    var pendingOpen by remember { mutableStateOf<Triple<Uri,String,Long>?>(null) }
    var openEpoch by remember { mutableLongStateOf(0L) }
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
        openEpoch++
        pendingOpen = null
        backgroundAudio.stop()
        sessionNonce = java.util.UUID.randomUUID().toString()
        playingTitle = title
        startPosition = position
        playingUri = uri.toString()
    }
    fun requestOpen(uri: Uri, title: String, suggested: Long) {
        if (!isLuminaLocalMedia(uri)) { localOnlyNotice = true; return }
        val epoch = ++openEpoch
        pendingOpen = null
        val isPrivate = privateSession
        scope.launch {
            val from = if (isPrivate) 0L else if (suggested > 0) suggested else runCatching { library.resume(uri) }.getOrDefault(0L)
            if (epoch != openEpoch || isPrivate != privateSession) return@launch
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
    }
    var externalFailure by remember { mutableStateOf(false) }
    LaunchedEffect(external?.received) {
        val request = external ?: return@LaunchedEffect
        openEpoch++
        pendingOpen = null
        if (request.invalid) {
            localOnlyNotice = true
            consumeExternal()
            return@LaunchedEffect
        }
        val incoming = withContext(Dispatchers.IO) {
            request.uris.mapNotNull { uri ->
                // A grant is enough; no full-storage permission or copying is required.
                val readable = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
                if (!readable) null else {
                    val title = displayVideoName(ctx, uri).let { if (it == "Selected video" && uri.scheme == "file") uri.lastPathSegment ?: it else it }
                    ProLibraryMedia(uri.toString(), uri, title, 0L, 0L, null, false, false)
                }
            }
        }
        if (incoming.isEmpty()) externalFailure = true
        else {
            pendingOpen = null
            showCollections = false
            playbackQueue = incoming
            queueIndex = 0
            requestOpen(incoming.first().uri!!, incoming.first().title, 0)
        }
        consumeExternal()
    }
    if (playingUri == null) LuminaSystemBars(playerActivity(ctx)?.window, MaterialTheme.colorScheme.background)
    var ruler by remember { mutableStateOf(prefs.getBoolean("overlay_ticks", true)) }
    var motion by remember { mutableStateOf(prefs.getString("ui_motion", "Smooth") ?: "Smooth") }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "overlay_ticks") ruler = prefs.getBoolean("overlay_ticks", true)
            if (key == "ui_motion") motion = prefs.getString("ui_motion", "Smooth") ?: "Smooth"
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    CompositionLocalProvider(LocalLuminaRuler provides ruler, LocalLuminaMotion provides motion) {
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
                onEnded = {
                    nextLuminaQueueIndex(queueIndex, playbackQueue.size,
                        prefs.getBoolean("pro_autonext", true),
                        prefs.getString("pro_repeat_mode", "Off") == "Queue")?.let { jumpTo(it) }
                },
                onBack = {
                    openEpoch++
                    pendingOpen = null
                    playingUri = null
                    scope.launch {
                        // Let composition dispose and flush the final playback checkpoint.
                        delay(160)
                        runCatching { reloadRecent() }
                    }
                },
            )
        } else stateHolder.SaveableStateProvider("library") {
            Library(mode, if (privateSession) null else recent, library, backgroundAudio, appLock, {
                prefs.edit().putInt("theme", it).apply()
            }, onCollections = { showCollections = true }, incognito = privateSession,
                onAppearance = {},
                onIncognito = {
                    openEpoch++
                    pendingOpen = null
                    privateSession = !privateSession
                    prefs.edit().putBoolean("pro_incognito", privateSession).apply()
                }, onPlayQueue = { videos, index ->
                    val item = videos.getOrNull(index)
                    if (item != null) {
                        playbackQueue = videos.map { video ->
                            ProLibraryMedia(video.uri.toString(), video.uri, video.name, 0L, video.durationMs, null, false, false)
                        }
                        queueIndex = index
                        requestOpen(item.uri, item.name, 0L)
                    }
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
        if (externalFailure) AlertDialog(onDismissRequest = { externalFailure = false }, title = { Text("Cannot open shared video") },
            text = { Text("The app that shared the file did not provide readable video access. Choose Open with Lumina or share the video again.") },
            confirmButton = { TextButton(onClick = { externalFailure = false }) { Text("Done") } })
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun Library(mode: Int, recent: RecentVideo?, library: ProLibraryStore, backgroundAudio: ProBackgroundAudio, appLock: ProAppLockControls, setMode: (Int) -> Unit,
                    onCollections: () -> Unit, incognito: Boolean, onIncognito: () -> Unit, onAppearance: () -> Unit,
                    onPlayQueue: (List<Video>, Int) -> Unit, play: (Uri, String, Long) -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val preferences = remember(ctx) { ctx.getSharedPreferences("lumina", 0) }
    fun savedSort() = luminaVideoOrder(preferences.getString("library_sort", "Recent"))
    fun defaultReverse(sort: VideoOrder) = sort.defaultDescending
    var videos by remember { mutableStateOf(emptyList<Video>()) }
    var access by remember { mutableStateOf(videoAccess(ctx)) }
    val granted = access != VideoAccess.None
    var ready by remember { mutableStateOf(false) }
    var scanFailed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var lookupTime by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    var recentSearches by remember(preferences) {
        mutableStateOf(runCatching {
            val stored = org.json.JSONArray(preferences.getString("library_recent_searches", "[]") ?: "[]")
            (0 until minOf(stored.length(), 8)).map { stored.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList()))
    }
    fun rememberSearch() {
        val value = query.trim().take(120)
        if (incognito || value.isBlank()) return
        recentSearches = (listOf(value) + recentSearches.filterNot { it.equals(value, ignoreCase = true) }).take(8)
        preferences.edit().putString("library_recent_searches", org.json.JSONArray(recentSearches).toString()).apply()
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    var dashboard by rememberSaveable { mutableStateOf(true) }
    var tab by rememberSaveable { mutableIntStateOf(preferences.getInt("library_home_tab", 0).coerceIn(0, 2)) }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var grid by rememberSaveable { mutableStateOf(preferences.getBoolean("library_grid", false)) }
    var gridColumns by rememberSaveable { mutableIntStateOf(preferences.getInt("library_grid_columns", 2).coerceIn(2, 4)) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var watchProgress by remember { mutableStateOf(emptyMap<String, Float>()) }
    var renameVideo by remember { mutableStateOf<Video?>(null) }
    var renameText by remember { mutableStateOf("") }
    var renameRequest by remember { mutableStateOf<Pair<Video, String>?>(null) }
    var deleteRequest by remember { mutableStateOf<List<Video>>(emptyList()) }
    var copyRequest by remember { mutableStateOf<Pair<List<Video>, Boolean>?>(null) }
    var transferBusy by remember { mutableStateOf(false) }
    var moveReady by remember { mutableStateOf<List<Video>>(emptyList()) }
    var orderName by rememberSaveable { mutableStateOf(savedSort().name) }
    var descending by rememberSaveable { mutableStateOf(preferences.getBoolean("library_sort_desc", defaultReverse(savedSort()))) }
    var folderOrder by remember { mutableIntStateOf(preferences.getInt("library_folder_sort", 0).coerceIn(0, 4)) }
    var pinned by remember { mutableStateOf(preferences.getStringSet("library_pins", emptySet()).orEmpty().toSet()) }
    var hidden by remember { mutableStateOf(preferences.getStringSet("library_hidden", emptySet()).orEmpty().toSet()) }
    var showHidden by rememberSaveable { mutableStateOf(preferences.getBoolean("library_show_hidden", false)) }
    var showFolderLabels by remember { mutableStateOf(preferences.getBoolean("library_show_folder", true)) }
    var thumbnails by remember { mutableStateOf(preferences.getBoolean("library_thumbnails", true)) }
    var compact by remember { mutableStateOf(preferences.getBoolean("library_compact", false)) }
    var showSizes by remember { mutableStateOf(preferences.getBoolean("library_sizes", true)) }
    var showDuration by remember { mutableStateOf(preferences.getBoolean("library_duration", true)) }
    var showQuality by remember { mutableStateOf(preferences.getBoolean("library_resolution", false)) }
    var durationBadges by remember { mutableStateOf(preferences.getBoolean("library_duration_badge", true)) }
    var queueFromFolder by remember { mutableStateOf(preferences.getBoolean("library_queue", true)) }
    var showResume by remember { mutableStateOf(preferences.getBoolean("library_resume_card", true)) }
    var filters by remember {
        mutableStateOf(LibraryFacet.entries.associateWith {
            preferences.getInt("library_facet_${it.name}", 0).coerceIn(it.choices.indices)
        })
    }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    var showTheme by rememberSaveable { mutableStateOf(false) }
    var showLinkDialog by rememberSaveable { mutableStateOf(false) }
    var streamLink by rememberSaveable { mutableStateOf("") }
    var showScopedFolders by rememberSaveable { mutableStateOf(false) }
    var showSavedVideos by rememberSaveable { mutableStateOf(false) }
    var hasSavedVideos by remember { mutableStateOf(false) }
    var inspected by remember { mutableStateOf<Video?>(null) }
    val feedback = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun toggle(key: String, value: Boolean) { preferences.edit().putBoolean(key, value).apply() }
    fun clearSelection() { selecting = false; selected = emptySet() }
    fun selectVideo(video: Video) {
        val id = video.uri.toString()
        selected = if (id in selected) selected - id else if (selected.size < 200) selected + id else selected
    }
    fun notify(text: String) { scope.launch { feedback.showSnackbar(text) } }
    fun shareVideos(items: List<Video>) {
        if (items.isNotEmpty() && !luminaShareVideos(ctx, items.map { it.uri })) notify("These videos couldn’t be shared.")
    }
    val changeFile = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val pending = renameRequest
        renameRequest = null
        if (pending != null && response.resultCode == android.app.Activity.RESULT_OK) {
            scope.launch {
                val changed = withContext(Dispatchers.IO) {
                    runCatching { ctx.contentResolver.update(pending.first.uri,
                        android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, pending.second) },
                        null, null) > 0 }.getOrDefault(false)
                }
                if (changed) { refresh++; notify("Video renamed") } else notify("Couldn’t rename this video.")
            }
        }
    }
    val removeFiles = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { response ->
        val pending = deleteRequest
        deleteRequest = emptyList()
        if (pending.isNotEmpty() && response.resultCode == android.app.Activity.RESULT_OK) {
            clearSelection(); refresh++
            notify("Android completed the delete request")
        } else if (pending.isNotEmpty()) notify("Original videos kept")
    }
    fun requestDelete(items: List<Video>) {
        if (items.isEmpty() || Build.VERSION.SDK_INT < 30 || deleteRequest.isNotEmpty()) return
        runCatching {
            val intent = MediaStore.createDeleteRequest(ctx.contentResolver, items.map { it.uri })
            deleteRequest = items
            removeFiles.launch(androidx.activity.result.IntentSenderRequest.Builder(intent.intentSender).build())
        }.onFailure { deleteRequest = emptyList(); notify("Android couldn’t request deletion for these files.") }
    }
    val folderPicker = remember { object : ActivityResultContracts.OpenDocumentTree() {
        override fun createIntent(context: Context, input: Uri?): android.content.Intent =
            super.createIntent(context, input).putExtra(android.content.Intent.EXTRA_LOCAL_ONLY, true)
    } }
    val copyDestination = rememberLauncherForActivityResult(folderPicker) { uri ->
        val request = copyRequest
        copyRequest = null
        if (request != null && uri != null) {
            scope.launch {
                transferBusy = true
                try {
                    val result = luminaCopyVideos(ctx, uri, request.first)
                    if (request.second && result.failed == 0 && result.completed.isNotEmpty()) moveReady = result.completed
                    else notify(if (result.failed == 0) "Copied ${result.completed.size} video(s)"
                        else "Copied ${result.completed.size}; ${result.failed} failed. Originals kept.")
                    refresh++
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { notify("The destination couldn’t be opened. Originals kept.") }
                finally { transferBusy = false }
            }
        }
    }
    fun transfer(items: List<Video>, move: Boolean) {
        if (items.isEmpty() || transferBusy || copyRequest != null) return
        copyRequest = items to move
        runCatching { copyDestination.launch(null) }.onFailure { copyRequest = null; notify("Folder picker unavailable") }
    }
    LaunchedEffect(library, incognito, recent) {
        watchProgress = if (incognito) emptyMap() else withContext(Dispatchers.IO) {
            runCatching { library.snapshot().history.mapNotNull { m -> m.uri?.toString()?.let { it to luminaWatchFraction(m.positionMs, m.durationMs) } }.toMap() }.getOrDefault(emptyMap())
        }
    }
    fun setFacet(facet: LibraryFacet, index: Int) {
        filters = filters + (facet to index)
        preferences.edit().putInt("library_facet_${facet.name}", index).apply()
    }
    fun resetFilters() {
        filters = LibraryFacet.entries.associateWith { 0 }
        preferences.edit().apply { LibraryFacet.entries.forEach { remove("library_facet_${it.name}") } }.apply()
    }
    fun pickTab(value: Int) {
        clearSelection(); dashboard = false; tab = value.coerceIn(0, 2); folder = null
        preferences.edit().putInt("library_home_tab", value).apply()
    }
    fun togglePin(id: String) {
        pinned = if (id in pinned) pinned - id else pinned + id
        preferences.edit().putStringSet("library_pins", pinned).apply()
    }
    fun toggleHidden(id: String) {
        val wasHidden = id in hidden
        hidden = if (wasHidden) hidden - id else hidden + id
        preferences.edit().putStringSet("library_hidden", hidden).apply()
        if (!wasHidden && !showHidden && folder == id) folder = null
        if (!wasHidden) scope.launch {
            if (feedback.showSnackbar("Folder hidden from Lumina", "Undo") == SnackbarResult.ActionPerformed && id in hidden) {
                hidden = hidden - id
                preferences.edit().putStringSet("library_hidden", hidden).apply()
            }
        }
    }
    fun changeOrder(sort: VideoOrder) {
        orderName = sort.name
        descending = defaultReverse(sort)
        preferences.edit().putString("library_sort", sort.name).putBoolean("library_sort_desc", descending).apply()
    }
    BackHandler(!showTheme && (selecting || folder != null || searching || !dashboard)) {
        if (selecting) clearSelection() else if (searching) { searching = false; query = "" } else if (folder != null) folder = null else dashboard = true
    }
    LaunchedEffect(ctx) { hasSavedVideos = withContext(Dispatchers.IO) { proHasLegacyOfflineVideos(ctx) } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = videoAccess(ctx)
        refresh++
    }
    val requestLibraryAccess = {
        permission.launch(if (Build.VERSION.SDK_INT >= 34)
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        else arrayOf(perm()))
    }
    val lifecycle = playerActivity(ctx)?.lifecycle
    DisposableEffect(ctx, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val current = videoAccess(ctx)
                access = current
                if (current != VideoAccess.None) refresh++
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    DisposableEffect(ctx, granted) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val rescan = Runnable { refresh++ }
        val observer = object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.removeCallbacks(rescan)
                handler.postDelayed(rescan, 350L)
            }
        }
        if (granted) runCatching {
            ctx.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        }
        onDispose { handler.removeCallbacks(rescan); runCatching { ctx.contentResolver.unregisterContentObserver(observer) } }
    }
    val localVideoPicker = remember { object : ActivityResultContracts.OpenDocument() {
        override fun createIntent(context: Context, input: Array<String>): android.content.Intent =
            super.createIntent(context, input).putExtra(android.content.Intent.EXTRA_LOCAL_ONLY, true)
    } }
    val browse = rememberLauncherForActivityResult(localVideoPicker) { uri ->
        if (uri != null) {
            if (!incognito) runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            play(uri, displayVideoName(ctx, uri), 0)
        }
    }
    val openFile: () -> Unit = { browse.launch(arrayOf("video/*")) }
    val sharePickerContract = remember { object : ActivityResultContracts.OpenMultipleDocuments() {
        override fun createIntent(context: Context, input: Array<String>): android.content.Intent =
            super.createIntent(context, input).putExtra(android.content.Intent.EXTRA_LOCAL_ONLY, true)
    } }
    val sharePicker = rememberLauncherForActivityResult(sharePickerContract) { uris ->
        if (uris.isNotEmpty() && !luminaShareVideos(ctx, uris)) notify("Selected videos could not be shared.")
    }
    val deviceShare: () -> Unit = { sharePicker.launch(arrayOf("video/*")) }

    LaunchedEffect(granted, refresh) {
        if (!granted) { videos = emptyList(); ready = false; return@LaunchedEffect }
        if (videos.isEmpty()) ready = false
        scanFailed = false
        val result = withContext(Dispatchers.IO) {
            try { loadVideos(ctx) }
            catch (_: SecurityException) { null }
            catch (_: IllegalStateException) { null }
            catch (_: IllegalArgumentException) { null }
        }
        lookupTime = System.currentTimeMillis() / 1000
        videos = result.orEmpty()
        scanFailed = result == null
        ready = true
    }
    val results = remember(videos, query, filters, lookupTime, showHidden, hidden, orderName, descending) {
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val order = VideoOrder.entries.firstOrNull { it.name == orderName } ?: VideoOrder.Recent
        val compare: Comparator<Video> = when (order) {
            VideoOrder.Recent -> compareBy<Video> { it.added }
            VideoOrder.Name -> compareBy { it.name.lowercase(Locale.ROOT) }
            VideoOrder.Longest -> compareBy { it.durationMs }
            VideoOrder.Size -> compareBy { it.size }
            VideoOrder.Modified -> compareBy { it.modified }
            VideoOrder.Resolution -> compareBy { minOf(it.width, it.height) }
            VideoOrder.Type -> compareBy { it.facts.extension }
            VideoOrder.Path -> compareBy { it.path.lowercase(Locale.ROOT) }
        }
        videos.asSequence().filter { showHidden || it.folderKey !in hidden }.filter { video ->
            val facts = video.facts
            filters.all { (facet, index) -> facts.matches(facet, index, lookupTime, terms) }
        }.sortedWith((if (descending) compare.reversed() else compare).thenBy { it.name.lowercase(Locale.ROOT) }.thenBy { it.id }).toList()
    }
    val groups = remember(results, pinned, folderOrder) {
        val units = results.groupBy { it.folderKey }.toList()
        val byName = compareBy<Pair<String, List<Video>>> { it.second.first().folder.lowercase(Locale.ROOT) }
        val byFolder: Comparator<Pair<String, List<Video>>> = when (folderOrder) {
            1 -> byName.reversed()
            2 -> compareByDescending { it.second.size }
            3 -> compareByDescending { it.second.maxOf { video -> video.added } }
            4 -> compareByDescending { it.second.sumOf { video -> video.size.coerceAtLeast(0) } }
            else -> byName
        }
        units.sortedWith(compareByDescending<Pair<String, List<Video>>> { it.first in pinned }.then(byFolder).then(byName).thenBy { it.first })
    }
    val files = remember(results, folder, searching, tab) { val base = if (folder == null || searching) results else results.filter { it.folderKey == folder }; if (tab == 2 && folder == null && !searching) base.sortedByDescending { it.added } else base }
    val selectedFiles = remember(files, selected) { files.filter { it.uri.toString() in selected } }
    LaunchedEffect(files) { selected = selected.intersect(files.map { it.uri.toString() }.toSet()) }
    val folderTitle = remember(videos, folder) { videos.firstOrNull { it.folderKey == folder }?.folder }
    val activeFilters = filters.count { (_, index) -> index > 0 }
    val homePage = dashboard && folder == null && !searching && !selecting
    val folderPage = tab == 0 && folder == null && !searching && !homePage
    val title = folderTitle ?: "Lumina"
    fun openVideo(video: Video, index: Int) {
        if (searching) rememberSearch()
        if (folder != null && !searching && queueFromFolder) onPlayQueue(files, index)
        else play(video.uri, video.name, if (recent?.uri == video.uri) recent.position else 0)
    }

    if (showTheme) LuminaSettingsScreen(
        prefs = preferences, mode = mode, setMode = setMode,
        incognito = incognito, onIncognito = onIncognito, appLockEnabled = appLock.enabled,
        toggleLock = { if (appLock.enabled) appLock.requestDisable() else appLock.requestEnable() },
        lockNow = { appLock.lockNow() },
        onChanged = {
            onAppearance()
            if (!preferences.getBoolean("pro_background_allowed", false)) backgroundAudio.stop()
            grid = preferences.getBoolean("library_grid", false)
            val newSort = savedSort()
            // Import/Settings already wrote the selected preference; never overwrite its direction.
            orderName = newSort.name
            descending = preferences.getBoolean("library_sort_desc", newSort.defaultDescending)
            folderOrder = preferences.getInt("library_folder_sort", 0).coerceIn(luminaFolderSortLabels.indices)
            gridColumns = preferences.getInt("library_grid_columns", 2).coerceIn(2, 4)
            compact = preferences.getBoolean("library_compact", false)
            showSizes = preferences.getBoolean("library_sizes", true)
            showDuration = preferences.getBoolean("library_duration", true)
            showQuality = preferences.getBoolean("library_resolution", false)
            durationBadges = preferences.getBoolean("library_duration_badge", true)
            queueFromFolder = preferences.getBoolean("library_queue", true)
            showResume = preferences.getBoolean("library_resume_card", true)
            showFolderLabels = preferences.getBoolean("library_show_folder", true)
            thumbnails = preferences.getBoolean("library_thumbnails", true)
            showHidden = preferences.getBoolean("library_show_hidden", false)
            filters = LibraryFacet.entries.associateWith {
                preferences.getInt("library_facet_${it.name}", 0).coerceIn(it.choices.indices)
            }
        },
        onBack = { showTheme = false },
        onLibrary = { showTheme = false; clearSelection(); dashboard = false; searching = false; query = ""; folder = null; tab = 0 },
    ) else Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 980.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (folder != null && !selecting) ActionMark(Mark.Back, "Back to folders", colors.onSurface) { folder = null }
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(if (homePage) "Lumina" else if (folder == null) "Library" else title, style = if (homePage || folder == null) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge, color = colors.onBackground, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    if (folder != null || incognito) Text(if (folder != null) "Device folder" else "Offline · Incognito",
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                if (selecting) {
                    Text("${selectedFiles.size} selected", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                    ActionMark(Mark.Close, "Exit selection", colors.onSurface, ::clearSelection)
                } else if (!homePage) ActionMark(if (searching) Mark.Close else Mark.Search, if (searching) "Close search" else "Search library", colors.onSurface) {
                    searching = !searching
                    if (!searching) query = ""
                }
                if (!selecting && !homePage) ActionMark(if (grid) Mark.List else Mark.Grid, if (grid) "Switch to list" else "Switch to grid", colors.onSurface) {
                    grid = !grid; toggle("library_grid", grid)
                }
                if (!selecting && !homePage) ActionMark(Mark.File, "Open file", colors.primary, openFile)
            }
            if (searching) TextField(value = query, onValueChange = { query = it.take(120) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { rememberSearch(); focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                label = { Text("Search videos and folders") }, shape = RoundedCornerShape(18.dp),
                colors = TextFieldDefaults.colors(focusedContainerColor = colors.surfaceVariant, unfocusedContainerColor = colors.surface,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                trailingIcon = if (query.isNotEmpty()) {{ ActionMark(Mark.Close, "Clear search", colors.onSurface) { query = "" } }} else null)
            if (searching && query.isBlank() && !incognito && recentSearches.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    recentSearches.forEach { term ->
                        AssistChip(onClick = { query = term; focus.clearFocus() }, label = {
                            Text(term, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                        })
                    }
                    TextButton(onClick = {
                        recentSearches = emptyList()
                        preferences.edit().remove("library_recent_searches").apply()
                    }) { Text("Clear recent searches") }
                }
            }
            if (selecting) {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    TextButton(onClick = {
                        selected = files.take(200).map { it.uri.toString() }.toSet()
                        if (files.size > 200) notify("Selected the first 200 videos; batch limit is 200.")
                    }) { Text(if (files.size > 200) "Select 200" else "Select all") }
                    TextButton(enabled = selectedFiles.isNotEmpty(), onClick = { onPlayQueue(selectedFiles, 0); clearSelection() }) { Text("Play") }
                    TextButton(enabled = selectedFiles.isNotEmpty(), onClick = { shareVideos(selectedFiles) }) { Text(LUMINA_SHARE_VIDEOS) }
                    TextButton(enabled = selectedFiles.isNotEmpty() && !transferBusy, onClick = { transfer(selectedFiles, false) }) { Text("Copy") }
                    if (Build.VERSION.SDK_INT >= 30) {
                        TextButton(enabled = selectedFiles.isNotEmpty() && !transferBusy, onClick = { transfer(selectedFiles, true) }) { Text("Move") }
                        TextButton(enabled = selectedFiles.isNotEmpty() && !transferBusy, onClick = { requestDelete(selectedFiles) }) { Text("Delete", color = colors.error) }
                    }
                }
            } else LibraryNavigation(
                showTabs = folder == null && !searching && !homePage, selected = if (homePage) 0 else tab, onTab = ::pickTab,
                showFilters = granted && videos.isNotEmpty() && tab != 0, activeFilters = activeFilters, hidden = showHidden,
                onSort = { sheet = "sort" }, onFilters = { sheet = "filter" },
                onActions = if (homePage || (tab == 0 && folder == null)) null else ({ sheet = "actions" }),
            )
            key(tab, folder, homePage) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (grid && !homePage) luminaReadableGridColumns(gridColumns, LocalConfiguration.current.screenWidthDp, LocalConfiguration.current.fontScale) else 1),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(if (folderPage && !grid) 0.dp else if (compact) 6.dp else 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (homePage && showResume && recent != null && (showHidden || videos.none { it.uri == recent.uri && it.folderKey in hidden })) item(key = "resume", span = { GridItemSpan(maxLineSpan) }) {
                        val matchingVideo = remember(videos, recent.uri) { videos.firstOrNull { it.uri == recent.uri } }
                        LibraryResumeCard(recent, matchingVideo, thumbnails) { play(recent.uri, recent.title, recent.position) }
                    }
                    if (access == VideoAccess.Selected) item(key = "selected-access", span = { GridItemSpan(maxLineSpan) }) {
                        LibraryMessage("Selected videos only", "Lumina can only see the videos you selected.", "Manage selection", requestLibraryAccess)
                    }
                    if (!granted || !ready || scanFailed || videos.isEmpty()) item(key = "status", span = { GridItemSpan(maxLineSpan) }) {
                        when {
                            !granted -> LibraryMessage("Show your device videos", "Allow video access or open a local file without granting library access.", "Allow access") { requestLibraryAccess() }
                            !ready -> Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Scanning for videos…", color = colors.onSurfaceVariant)
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            scanFailed -> LibraryMessage("Couldn’t read the library", "Retry or open a video directly.", "Retry scan") { refresh++ }
                            else -> LibraryMessage("No device videos yet", "Use the Open file icon above to select a video from your device.")
                        }
                    } else if (homePage && results.isEmpty()) {
                        item(key = "home-empty", span = { GridItemSpan(maxLineSpan) }) {
                            LibraryMessage("No matching videos", "Open Folders to manage hidden folders or filters.", "Clear filters") { query = ""; resetFilters() }
                        }
                    } else if (homePage) {
                        item(key = "home-recent", span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Continue watching", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                TextButton(onClick = { clearSelection(); dashboard = false; tab = 2; folder = null }) { Text("See all") }
                            }
                        }
                        val latest = results.sortedByDescending { watchProgress[it.uri.toString()] ?: 0f }
                            .filter { (watchProgress[it.uri.toString()] ?: 0f) > 0f }.take(8).ifEmpty { results.take(8) }
                        item(key = "home-continue-strip", span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                latest.forEach { video ->
                                    Box(Modifier.width(238.dp)) {
                                        LibraryVideoCard(video, false, compact, thumbnails, false, showSizes, showDuration,
                                            showQuality, durationBadges, watched = watchProgress[video.uri.toString()] ?: 0f, homeRow = true,
                                            onDetails = { inspected = video }, onOpen = { openVideo(video, 0) },
                                            onSelect = { pickTab(1); selecting = true; selected = setOf(video.uri.toString()) })
                                    }
                                }
                            }
                        }
                        item(key = "home-play-link", span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Surface(
                                    onClick = { showLinkDialog = true },
                                    modifier = Modifier.widthIn(max = 280.dp).fillMaxWidth(),
                                    shape = RoundedCornerShape(28.dp),
                                    color = Color(0xFF1C1C24),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .5f)),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                                    ) {
                                        Box(
                                            Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF292B31)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            LuminaMark(Mark.Link, Color(0xFFB8F36B), Modifier.size(19.dp))
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                            Text("Play from link", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                                            Text("Paste a video URL", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        if (!folderPage) item(key = "list-heading", span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                val count = if (folderPage) groups.size else files.size
                                Text(if (folderPage) if (count == 1) "1 folder" else "$count folders" else if (count == 1) "1 video" else "$count videos",
                                    color = colors.onBackground, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
                                if (!folderPage && !selecting) {
                                    ActionMark(Mark.Check, "Select videos", colors.onSurface) { selecting = true; selected = emptySet() }
                                    ActionMark(Mark.Shuffle, "Shuffle videos", colors.primary) { onPlayQueue(files.shuffled(), 0) }
                                }
                                if (folder != null && files.isNotEmpty() && !selecting) ActionMark(Mark.Play, "Play folder", colors.primary) { onPlayQueue(files, 0) }
                            }
                        }
                        if (files.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                            LibraryMessage("No matching videos", "Clear filters, or choose Show hidden folders in Filters.", "Clear filters") { query = ""; resetFilters() }
                        }
                        if (folderPage) items(groups, key = { "folder:${it.first}" }) { (id, group) ->
                            val first = group.first()
                            LibraryFolderCard(first, group.size, grid, compact, id in pinned, id in hidden,
                                onOpen = { clearSelection(); folder = id }, onPin = { togglePin(id) }, onHide = { toggleHidden(id) },
                                onPlay = { onPlayQueue(group, 0) })
                        }
                        else items(files, key = { it.uri.toString() }) { video ->
                            LibraryVideoCard(video, grid, compact, thumbnails, showFolderLabels && folder == null,
                                showSizes, showDuration, showQuality, durationBadges,
                                watched = watchProgress[video.uri.toString()] ?: 0f,
                                isNew = luminaIsNew(video.added, lookupTime),
                                selecting = selecting, selected = video.uri.toString() in selected,
                                onDetails = { if (selecting) selectVideo(video) else inspected = video },
                                onOpen = { if (selecting) selectVideo(video) else openVideo(video, if (folder != null && queueFromFolder) files.indexOf(video) else 0) },
                                onSelect = { if (!selecting) { selecting = true; selected = emptySet() }; selectVideo(video) })
                        }
                    }
                }
            }
            if (!selecting) HomeDock(
                selected = if (homePage) 0 else 1,
                onHome = { clearSelection(); dashboard = true; searching = false; query = ""; folder = null },
                onLibrary = { clearSelection(); dashboard = false; searching = false; query = ""; folder = null; tab = 0 },
                onSettings = { showTheme = true },
            )
        }
        SnackbarHost(feedback, Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 82.dp))
    }

    if (showLinkDialog) AlertDialog(
        onDismissRequest = { showLinkDialog = false },
        title = { Text("Play from link") },
        text = {
            OutlinedTextField(
                value = streamLink,
                onValueChange = { streamLink = it.take(2048) },
                singleLine = true,
                label = { Text("Video URL") },
                placeholder = { Text("https://example.com/video.mp4") },
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val link = streamLink.trim()
                val parsed = runCatching { Uri.parse(link) }.getOrNull()
                if (parsed == null || parsed.scheme !in setOf("https", "http") || parsed.host.isNullOrBlank()) {
                    scope.launch { feedback.showSnackbar("Enter a valid HTTP or HTTPS video URL") }
                } else {
                    showLinkDialog = false
                    val name = parsed.lastPathSegment?.substringBefore("?")?.takeIf { it.isNotBlank() } ?: parsed.host.orEmpty()
                    play(parsed, name, 0L)
                }
            }) { Text("Play") }
        },
        dismissButton = { TextButton(onClick = { showLinkDialog = false }) { Text("Cancel") } },
    )

    if (sheet != null) LibrarySheet(when (sheet) { "sort" -> "Sort library"; "filter" -> "Library filters"; "share" -> "Share & receive"; else -> "Library actions" },
        onDismiss = { sheet = null }) {
        when (sheet) {
            "share" -> {
                Text("Send one or more local videos using Android sharing targets, including Quick Share or Bluetooth when supported.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                LibraryAction(LUMINA_SHARE_VIDEOS, Mark.Share) { sheet = null; deviceShare() }
                HorizontalDivider()
                Text("Receive videos", style = MaterialTheme.typography.titleSmall)
                Text("In Gallery or Files, select videos and choose Share → Lumina Player or Open with. Multiple videos become a playback queue. No upload or account required.", style = MaterialTheme.typography.bodyMedium)
            }
            "sort" -> {
                if (homePage || folderPage) {
                    LibraryPicks("Sort folders by", luminaFolderSortLabels, folderOrder) {
                        folderOrder = it; preferences.edit().putInt("library_folder_sort", it).apply()
                    }
                }
                if (!folderPage) {
                    LibraryPicks("Sort videos by", VideoOrder.entries.map { it.label }, VideoOrder.entries.indexOfFirst { it.name == orderName }) { changeOrder(VideoOrder.entries[it]) }
                    LibraryPicks("Direction", listOf("Ascending", "Descending"), if (descending) 1 else 0) { descending = it == 1; toggle("library_sort_desc", descending) }
                }
            }
            "filter" -> {
                FilledTonalButton(onClick = { resetFilters(); showHidden = false; toggle("library_show_hidden", false) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    LuminaMark(Mark.Reset, colors.onSecondaryContainer, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Reset filters")
                }
                LibrarySwitch("Show hidden folders", showHidden) { showHidden = it; toggle("library_show_hidden", it) }
                (listOf(LibraryFacet.Shape) + LibraryFacet.entries.filterNot { it == LibraryFacet.Shape }).forEach { facet ->
                    LibraryPicks(facet.label, facet.choices.toList(), filters.getValue(facet)) { setFacet(facet, it) }
                }
            }
            else -> {
                LibraryAction("Browse storage folders", Mark.Folder) { sheet = null; showScopedFolders = true }
                if (hasSavedVideos) LibraryAction("Saved offline videos", Mark.Download) { sheet = null; showSavedVideos = true }
                if (granted) LibraryAction("Rescan device", Mark.Reset) { sheet = null; refresh++ }
            }
        }
    }
    inspected?.let { video ->
        LibrarySheet("File details", onDismiss = { inspected = null }) {
            Text(video.name, style = MaterialTheme.typography.titleMedium)
            Text(video.path.ifBlank { video.folder }, color = colors.onSurfaceVariant)
            Text(videoLibraryMetadata(video, ctx, true, true, true, true), color = colors.onSurfaceVariant)
            val changed = if (video.modified > 0) android.text.format.DateFormat.getMediumDateFormat(ctx).format(java.util.Date(video.modified * 1000)) else null
            if (changed != null) Text("Modified $changed", color = colors.onSurfaceVariant)
            LibraryAction("Play video", Mark.Play) { inspected = null; openVideo(video, files.indexOf(video)) }
            if (Build.VERSION.SDK_INT >= 30) {
                LibraryAction("Rename video", Mark.Edit) {
                    inspected = null; renameVideo = video; renameText = luminaVideoStem(video.name)
                }
                LibraryAction("Move video", Mark.Folder) { inspected = null; transfer(listOf(video), true) }
                LibraryAction("Delete video", Mark.Trash) { inspected = null; requestDelete(listOf(video)) }
            }
            LibraryAction("Copy video", Mark.File) { inspected = null; transfer(listOf(video), false) }
            LibraryAction(LUMINA_SHARE_VIDEO, Mark.Share) {
                inspected = null
                shareVideos(listOf(video))
            }
        }
    }
    renameVideo?.let { video ->
        val proposed = luminaRename(video.name, renameText)
        AlertDialog(onDismissRequest = { renameVideo = null }, title = { Text("Rename video") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(renameText, { renameText = it.take(255) }, singleLine = true, label = { Text("File name") })
                Text("File extension stays unchanged.", style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = { TextButton(enabled = proposed != null, onClick = {
                renameVideo = null
                val name = proposed ?: return@TextButton
                if (Build.VERSION.SDK_INT >= 30) runCatching {
                    val request = MediaStore.createWriteRequest(ctx.contentResolver, listOf(video.uri))
                    renameRequest = video to name
                    changeFile.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
                }.onFailure { renameRequest = null; notify("Android couldn’t request write access.") }
            }) { Text("Rename") } },
            dismissButton = { TextButton(onClick = { renameVideo = null }) { Text("Cancel") } })
    }
    if (transferBusy) AlertDialog(onDismissRequest = {}, title = { Text("Copying videos") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Verifying each copy. Keep Lumina open; originals are safe.")
        } }, confirmButton = {})
    if (moveReady.isNotEmpty()) AlertDialog(onDismissRequest = { moveReady = emptyList() }, title = { Text("Copies verified") },
        text = { Text("${moveReady.size} video(s) copied successfully. Remove the originals to finish moving them, or keep both copies.") },
        confirmButton = { TextButton(onClick = { val items = moveReady; moveReady = emptyList(); requestDelete(items) }) { Text("Remove originals") } },
        dismissButton = { TextButton(onClick = { moveReady = emptyList(); notify("Originals kept") }) { Text("Keep both") } })
    if (showScopedFolders) ProFoldersPanel(onOpen = { uri, name, from -> showScopedFolders = false; play(uri, name, from) },
        onDismiss = { showScopedFolders = false })
    if (showSavedVideos) ProSavedOfflineVideosDialog(onDismiss = { showSavedVideos = false },
        onPlay = { uri, name -> showSavedVideos = false; play(uri, name, 0) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibrarySheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                ActionMark(Mark.Close, "Close $title", MaterialTheme.colorScheme.onSurface, onDismiss)
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

@Composable
private fun LibraryPicks(title: String, choices: List<String>, selected: Int, choose: (Int) -> Unit) {
    LuminaPropertyDropdown(title, choices, selected, onSelect = choose)
}

@Composable
private fun LibraryAction(label: String, mark: Mark, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = action, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp),
        color = colors.surfaceVariant.copy(alpha = .45f)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LuminaMark(mark, colors.primary)
            Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun LibrarySwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked,
        role = androidx.compose.ui.semantics.Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun LibraryNavigation(
    showTabs: Boolean, selected: Int, onTab: (Int) -> Unit,
    showFilters: Boolean, activeFilters: Int, hidden: Boolean,
    onSort: () -> Unit, onFilters: () -> Unit, onActions: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (showTabs) Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("Folders", "Videos", "Recent").forEachIndexed { index, label ->
                val checked = selected == index
                Row(
                    Modifier.clip(RoundedCornerShape(28.dp))
                        .background(if (checked) Color.White else Color(0xFF1C1C24))
                        .selectable(checked, role = androidx.compose.ui.semantics.Role.Tab, onClick = { onTab(index) })
                        .semantics { contentDescription = "Browse $label" }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, color = if (checked) Color(0xFF111116) else colors.onSurface,
                        style = MaterialTheme.typography.titleSmall, maxLines = 1)
                }
            }
        }
        if (showFilters || onActions != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showFilters) {
            LibrarySlimChip("Sort", Mark.Sort, false, Modifier.weight(1f), onSort)
            LibrarySlimChip(if (activeFilters == 0) "Filters" else "Filters · $activeFilters", Mark.Equalizer,
                activeFilters > 0 || hidden, Modifier.weight(1f), onFilters)
            } else Spacer(Modifier.weight(1f))
            if (onActions != null) ActionMark(Mark.MoreVertical, "Library actions", colors.onSurfaceVariant, onActions)
        }
    }
}

@Composable
private fun LibrarySlimChip(label: String, icon: Mark, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    Surface(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(20.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
            LuminaMark(icon, ink, Modifier.size(18.dp))
            Text(label, color = ink, style = MaterialTheme.typography.labelMedium, maxLines = 2)
        }
    }
}

@Composable
private fun LibraryResumeCard(recent: RecentVideo, video: Video?, thumbnails: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, recent.uri, video, thumbnails) {
        value = if (!thumbnails) null else if (video != null) LuminaThumbnailCache.load(context.applicationContext, video)
        else loadResumePreview(context.applicationContext, recent.uri)
    }
    val remainingMs = (recent.duration - recent.position).coerceAtLeast(0L)
    val remaining = if (recent.duration > 0) "${fmt(remainingMs)} left" else "Resume from ${fmt(recent.position)}"
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth().aspectRatio(1.06f).heightIn(max = 430.dp),
        shape = RoundedCornerShape(26.dp), color = colors.surfaceContainer) {
        Box(Modifier.fillMaxSize()) {
            val picture = bitmap
            if (picture != null) Image(remember(picture) { picture.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(colors.primary.copy(alpha = .85f), colors.tertiary.copy(alpha = .7f), colors.surfaceVariant))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .42f to Color.Transparent, 1f to Color.Black.copy(alpha = .82f))))
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(recent.title, color = Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(remaining, color = Color.White.copy(alpha = .78f), style = MaterialTheme.typography.bodyMedium)
                Surface(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(28.dp), color = Color.White, contentColor = Color(0xFF17151B)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        LuminaMark(Mark.Play, Color(0xFF17151B), Modifier.size(20.dp))
                        Spacer(Modifier.width(9.dp))
                        Text("Resume", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
    }
}
private suspend fun loadResumePreview(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT < 27 || !isLuminaLocalMedia(uri)) return@withContext null
    runCatching {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.getScaledFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 360)
        } finally {
            retriever.release()
        }
    }.getOrNull()
}

@Composable
private fun LibraryFolderCard(video: Video, count: Int, grid: Boolean, compact: Boolean, pinned: Boolean, hidden: Boolean,
                              onOpen: () -> Unit, onPin: () -> Unit, onHide: () -> Unit, onPlay: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val location = remember(video.path, video.volume) {
        val external = video.volume.isNotBlank() && video.volume != "external_primary"
        val path = video.path.trim('/').takeIf { it.isNotBlank() && it != video.folder }.orEmpty()
        listOfNotNull(if (external) "Removable storage" else null, path.takeIf { it.isNotBlank() }).joinToString(" · ")
    }
    val description = listOfNotNull(if (count == 1) "1 video" else "$count videos", if (pinned) "Pinned" else null, if (hidden) "Hidden" else null).joinToString(" · ")
    val icon: @Composable () -> Unit = {
        Box(Modifier.size(if (grid) if (compact) 36.dp else 46.dp else 56.dp)
            .clip(RoundedCornerShape(if (grid) 12.dp else 16.dp))
            .background(if (grid) colors.primary.copy(alpha = .12f) else Color(0xFF1C1C24)),
            contentAlignment = Alignment.Center) {
            LuminaMark(Mark.Folder, Color(0xFFB8F36B), Modifier.size(if (grid) 24.dp else 27.dp))
        }
    }
    val header: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(video.folder, style = if (grid) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium, color = colors.onSurface,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
            Text(if (grid) listOf(description, location).filter { it.isNotBlank() }.joinToString(" · ")
                else if (count == 1) "1 video" else "$count videos",
                color = colors.onSurfaceVariant, style = if (grid) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyLarge,
                maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
        }
    }
    val overflow: @Composable () -> Unit = {
        Box {
            ActionMark(Mark.MoreVertical, "Actions for ${video.folder}", colors.onSurfaceVariant) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Play folder") }, leadingIcon = { LuminaMark(Mark.Play, colors.primary) }, onClick = { menu = false; onPlay() })
                DropdownMenuItem(text = { Text(if (pinned) "Unpin folder" else "Pin to top") },
                    leadingIcon = { LuminaMark(if (pinned) Mark.Close else Mark.Plus, colors.primary) }, onClick = { menu = false; onPin() })
                DropdownMenuItem(text = { Text(if (hidden) "Show in library" else "Hide from Lumina") },
                    leadingIcon = { LuminaMark(if (hidden) Mark.Check else Mark.Collapse, colors.primary) }, onClick = { menu = false; onHide() })
            }
        }
    }
    if (grid) {
        Card(onClick = onOpen, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface, contentColor = colors.onSurface)) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth >= 108.dp) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { icon(); Spacer(Modifier.weight(1f)); overflow() }
                    else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { icon(); overflow() }
                }
                header(Modifier.fillMaxWidth())
            }
        }
    } else {
        Column {
            Surface(onClick = onOpen, modifier = Modifier.fillMaxWidth(), color = Color.Transparent, contentColor = colors.onBackground) {
                Row(Modifier.fillMaxWidth().heightIn(min = 82.dp)
                    .padding(start = 0.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    icon(); header(Modifier.weight(1f))
                }
            }
        }
    }
}

private fun videoLibraryMetadata(v: Video, context: Context, size: Boolean, duration: Boolean, quality: Boolean, format: Boolean): String =
    listOfNotNull(
        v.durationMs.takeIf { duration && it > 0 }?.let(::fmt),
        v.size.takeIf { size && it > 0 }?.let { android.text.format.Formatter.formatShortFileSize(context, it) },
        if (quality && v.width > 0 && v.height > 0) { val height = minOf(v.width,v.height); if (height >= 2160) "4K" else "${height}p" } else null,
        if (format) v.facts.extension.uppercase(Locale.ROOT).takeIf { it.isNotBlank() } else null,
    ).joinToString(" · ")

@Composable
private fun LibraryVideoCard(v: Video, grid: Boolean, compact: Boolean, thumbnails: Boolean, folderLabel: Boolean,
                             sizes: Boolean, duration: Boolean, quality: Boolean, badge: Boolean,
                             watched: Float = 0f, isNew: Boolean = false, selecting: Boolean = false, selected: Boolean = false, homeRow: Boolean = false,
                             onDetails: () -> Unit, onOpen: () -> Unit, onSelect: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val metadata = remember(v, context, sizes, duration, quality, badge, thumbnails) {
        videoLibraryMetadata(v, context, sizes, luminaDurationInDetails(duration, badge, thumbnails), quality, false)
    }
    val label: @Composable (Modifier) -> Unit = { mod ->
        Column(mod, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(v.name, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            if (isNew && (!grid || !thumbnails)) Text("NEW", color = colors.primary, style = MaterialTheme.typography.labelSmall)
            if (metadata.isNotBlank()) Text(metadata, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            if (folderLabel) Text(v.folder, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
    }
    val overflow: @Composable () -> Unit = {
        if (selecting) Checkbox(checked = selected, onCheckedChange = { onDetails() }, modifier = Modifier.semantics { contentDescription = "Select ${v.name}" })
        else ActionMark(Mark.MoreVertical, "Details for ${v.name}", colors.onSurfaceVariant, onDetails)
    }
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.primaryContainer else if (homeRow) colors.background else colors.surface) {
        Column(Modifier.fillMaxWidth().then(Modifier.luminaVideoClick(onOpen, onSelect))) {
            if (grid && thumbnails) VideoArtwork(v, showDuration = badge, watched = watched, isNew = isNew)
            if (grid) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    label(Modifier.fillMaxWidth())
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { overflow() }
                }
            } else Row(Modifier.fillMaxWidth().padding(start = if (homeRow) 0.dp else 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (thumbnails) VideoArtwork(v, Modifier.width(if (compact) 66.dp else if (homeRow && LocalConfiguration.current.fontScale <= 1.25f) 98.dp else 84.dp).clip(RoundedCornerShape(9.dp)), showDuration = badge, watched = watched)
                else LuminaMark(Mark.File, colors.primary, Modifier.size(28.dp))
                label(Modifier.weight(1f)); overflow()
            }
            if (!thumbnails && watched > 0f) LinearProgressIndicator(progress = { watched }, modifier = Modifier.fillMaxWidth().height(3.dp))
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.luminaVideoClick(open: () -> Unit, select: () -> Unit): Modifier =
    combinedClickable(onClick = open, onLongClick = select, onLongClickLabel = "Select video")

private fun displayVideoName(ctx: Context, uri: Uri): String = runCatching {
    ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull()?.takeIf { it.isNotBlank() } ?: "Selected video"

@Composable
private fun SourceTile(label: String, mark: Mark, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = modifier.heightIn(min = 58.dp), shape = RoundedCornerShape(15.dp),
        color = colors.surface) {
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
private fun LibraryMessage(title: String, detail: String, action: String? = null, onAction: () -> Unit = {}) {
    Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            if (action != null) TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(action) }
        }
    }
}
@Composable
private fun VideoArtwork(v: Video, modifier: Modifier = Modifier.fillMaxWidth(), showDuration: Boolean = true,
                         watched: Float = 0f, isNew: Boolean = false) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val bmp by produceState<Bitmap?>(null, v.uri, v.modified, v.size) {
        value = LuminaThumbnailCache.load(ctx.applicationContext, v)
    }
    Box(modifier.aspectRatio(16f / 10f).background(Brush.linearGradient(listOf(colors.primaryContainer, colors.surfaceVariant)))) {
        val thumbnail = bmp
        if (thumbnail != null) Image(remember(thumbnail) { thumbnail.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.align(Alignment.Center).size(36.dp).clip(RoundedCornerShape(11.dp)).background(colors.primary), contentAlignment = Alignment.Center) {
            LuminaMark(Mark.Play, colors.onPrimary)
        }
        if (isNew) Text("NEW", modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
            .clip(RoundedCornerShape(6.dp)).background(colors.primary).padding(horizontal = 4.dp, vertical = 2.dp),
            color = colors.onPrimary, style = MaterialTheme.typography.labelSmall)
        if (watched > 0f) LinearProgressIndicator(progress = { watched }, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp))
        val badge = luminaThemeOverlay(colors, .88f)
        if (showDuration && v.durationMs > 0) Text(fmt(v.durationMs), modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(7.dp))
            .background(badge.fill).padding(horizontal = 6.dp, vertical = 3.dp), color = badge.ink, style = MaterialTheme.typography.labelSmall)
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
                val visible = controllerVisible()
                val centerHalfWidth = 114f * resources.displayMetrics.density
                val centerHalfHeight = 40f * resources.displayMetrics.density
                val onTransport = kotlin.math.abs(downX - width / 2f) < centerHalfWidth &&
                    kotlin.math.abs(downY - height / 2f) < centerHalfHeight
                eligible = canGesture() && width > 0 && downX in 0f..width.toFloat() &&
                    downY > height * (if (visible) .24f else .14f) && downY < height * (if (visible) .72f else .78f) &&
                    (!visible || !onTransport)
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

private enum class SwipeAxis { Seek, Brightness, Volume, Queue, Pan, Disabled }
private data class PlaybackHud(val label: String, val value: Float? = null, val dial: LuminaDialSide? = null, val maximum: Float = 1f)

private tailrec fun playerActivity(context: Context): ComponentActivity? = when (context) {
    is ComponentActivity -> context
    is android.content.ContextWrapper -> if (context.baseContext === context) null else playerActivity(context.baseContext)
    else -> null
}

internal fun playerDebug(context: Context, event: String) {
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
    var showPlayerMenu by rememberSaveable(uri.toString()) { mutableStateOf(false) }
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
    var remainingTime by rememberSaveable { mutableStateOf(controls.remaining) }
    val popupHost = remember { LuminaPopupHost() }
    val followTheme = LocalLuminaAppearance.current.follow
    val chrome = luminaPlayerPalette(MaterialTheme.colorScheme, controls, followTheme)
    val playerAccent = if (followTheme || controls.accent == 0) MaterialTheme.colorScheme.primary else luminaAccent(controls.accent, dark = MaterialTheme.colorScheme.background.luminance() < .18f)
    LuminaSystemBars(window, chrome.fill.copy(alpha = 1f))
    val themeMode = LocalLuminaAppearance.current.mode
    val appPrimary = MaterialTheme.colorScheme.primary.toArgb()
    LaunchedEffect(themeMode, appPrimary, chrome, followTheme) {
        playerDebug(ctx, "Theme player mode=$themeMode follow=$followTheme app=$appPrimary chrome=${chrome.accent.toArgb()} background=${chrome.fill.copy(alpha = 1f).toArgb()}")
    }
    CompositionLocalProvider(LocalLuminaPopupStyle provides controls.popup, LocalLuminaPopupHost provides popupHost, LocalLuminaPopupImmersive provides immersive, LocalLuminaPlayerAccent provides playerAccent) {
    val highContrast = controls.contrast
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
    var playbackErrorCode by remember { mutableStateOf("") }
    var hud by remember { mutableStateOf<PlaybackHud?>(null) }
    var hudRevision by remember { mutableIntStateOf(0) }
    var nativeView by remember { mutableStateOf<PlayerView?>(null) }
    SideEffect {
        val texture = nativeView?.videoSurfaceView as? android.view.TextureView
        popupHost.capture = if (texture != null && !pip && !locked && !playbackFailed && !incognito && !appLockEnabled)
            LuminaPopupCapture(texture, activelyPlaying) else null
    }
    val originalBrightness = remember(window) { window?.attributes?.screenBrightness ?: -1f }
    var brightness by remember(window) {
        mutableFloatStateOf(if (originalBrightness >= 0f) originalBrightness else {
            (android.provider.Settings.System.getInt(ctx.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(.05f, 1f)
        })
    }
    val publishPosition by rememberUpdatedState(onPosition)
    val player = remember(uri) {
        ExoPlayer.Builder(ctx, androidx.media3.exoplayer.DefaultRenderersFactory(ctx).setEnableDecoderFallback(true))
            .setSeekBackIncrementMs(gestureSettings.skipSeconds * 1000L)
            .setSeekForwardIncrementMs(gestureSettings.skipSeconds * 1000L).build().apply {
            val preferredLanguage = preferences.getString("subtitle_preferred_language", "Auto")
            if (preferredLanguage != null && preferredLanguage != "Auto") trackSelectionParameters = trackSelectionParameters.buildUpon().setPreferredTextLanguage(preferredLanguage).build()
            val initialSpeed = preferences.getInt("player_speed", 100).coerceIn(25, 400) / 100f
            playbackParameters = androidx.media3.common.PlaybackParameters(
                initialSpeed, if (preferences.getBoolean("pro_pitch_lock", true)) 1f else initialSpeed,
            )
            repeatMode = if (preferences.getString("pro_repeat_mode", "Off") == "Video")
                Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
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
    val playerVolume = remember(player) { LuminaPlayerVolume(ctx, luminaVolumeCap(preferences.getInt(LUMINA_VOLUME_CAP_KEY, 200))) }
    var volumeState by remember(playerVolume) { mutableStateOf(playerVolume.snapshot()) }
    fun feedback(label: String, progress: Float? = null, dial: LuminaDialSide? = null, maximum: Float = 1f) {
        hud = PlaybackHud(label, progress, dial, maximum)
        hudRevision++
    }
    val lastCheckpoint = remember(player) { arrayOfNulls<Pair<Long, Long>>(1) }
    fun savePosition() {
        if (incognito || !player.isCurrentMediaItemSeekable || player.duration <= 0) return
        val checkpoint = player.currentPosition to player.duration
        if (lastCheckpoint[0] != checkpoint) { lastCheckpoint[0] = checkpoint; publishPosition(checkpoint.first, checkpoint.second) }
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
        val next = value.coerceIn(0f, 1f)
        if (brightness != next || window?.attributes?.screenBrightness != next) {
            brightness = next
            window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = next } }
        }
        feedback("Brightness", brightness, LuminaDialSide.Brightness)
    }
    fun changeVolume(value: Float) {
        volumeState = playerVolume.set(value)
        if (volumeState.systemFixed) feedback("Adjust volume on the connected device")
        else feedback("Player volume", volumeState.level, LuminaDialSide.Volume, volumeState.maximum)
    }
    fun setTouchLock(value: Boolean) {
        locked = value
        hud = null
        showPlayerMenu = false
        if (value) controlsVisible = false else showOverlay()
        playerDebug(ctx, if (value) "Controls locked" else "Controls unlocked")
    }
    LaunchedEffect(playerVolume, showPictureSound) {
        // Track hardware buttons, route changes and system safety limits while this player is open.
        while (true) {
            volumeState = playerVolume.snapshot()
            delay(if (showPictureSound || volumeState.level > 1f) 250L else 1000L)
        }
    }
    LaunchedEffect(hudRevision) {
        hud?.let { delay(if (it.dial != null) 1450 else 1200); hud = null }
    }
    LaunchedEffect(player) {
        if (!incognito) while (true) {
            delay(5000)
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
    val popupActive = toolsOpen || popupHost.openCount > 0
    val overlayBlocked by rememberUpdatedState(popupActive)
    val motionMs = luminaMotionMillis(LocalLuminaMotion.current)
    LaunchedEffect(controlsVisible, controlsPulse, activelyPlaying, scrubbing, controls, popupActive, pip) {
        if (controls.hideSeconds > 0 && controlsVisible && !popupActive && !scrubbing && !pip && (activelyPlaying || !controls.paused)) {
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
    val keepScreenWhilePaused = remember(preferences) { preferences.getBoolean("pro_keep_awake_paused", false) }
    DisposableEffect(window, activelyPlaying, pip, keepScreenWhilePaused) {
        val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val hadFlag = window?.attributes?.flags?.let { it and flag != 0 } == true
        if (!pip && (activelyPlaying || keepScreenWhilePaused)) window?.addFlags(flag)
        onDispose { if (!hadFlag) window?.clearFlags(flag) }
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
            override fun onAudioSessionIdChanged(id: Int) {
                eq.attach(id)
                playerVolume.attach(id)
                volumeState = playerVolume.snapshot()
            }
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
                if (playbackState == Player.STATE_ENDED) {
                    savePosition()
                    if (player.playWhenReady && !player.getPauseAtEndOfMediaItems()) onEnded()
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                playerDebug(ctx, "Player error: ${error.errorCodeName}")
                playbackErrorCode = error.errorCodeName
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
        playerVolume.attach(player.audioSessionId)
        volumeState = playerVolume.snapshot()
        val savedStream = activity?.volumeControlStream
        activity?.volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        lifecycle?.addObserver(observer)
        onDispose {
            (activity as? MainActivity)?.playbackTouches = null
            lifecycle?.removeObserver(observer)
            savePosition()
            player.removeListener(l)
            eq.close()
            playerVolume.close()
            if (savedStream != null) activity?.volumeControlStream = savedStream
            player.release()
        }
    }
    BackHandler { if (locked) setTouchLock(false) else onBack() }

    val quickTools = luminaActiveQuickTools(controls.quick, controls.quick2)
    fun quickIcon(label: String): Mark = when (label) {
        "Captions" -> Mark.Captions; "Equalizer" -> Mark.Equalizer; "Audio" -> Mark.Sound
        "Picture" -> Mark.Brightness; "Go to time" -> Mark.Clock; "Video info" -> Mark.Info; else -> Mark.Play
    }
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
                    var initialZoomX = .5f
                    var initialZoomY = .5f
                    var pendingSeek: Long? = null
                    canGesture = { gestureSettings.master && !locked && !playbackFailed && !overlayBlocked && (activity as? MainActivity)?.inPlayerPip != true }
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
                                player.playbackParameters = androidx.media3.common.PlaybackParameters(2f, if (preferences.getBoolean("pro_pitch_lock", true)) 1f else 2f)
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
                        videoZoom = (videoZoom * Math.pow(factor.toDouble(), gestureSettings.pinchSensitivity.toDouble()).toFloat()).coerceIn(1f, 4f)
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
                                videoZoom > 1.01f && downX in (width * .20f)..(width * .80f) -> SwipeAxis.Pan
                                horizontal && gestureSettings.queueGesture && queue.isNotEmpty() &&
                                    downX in (24f * dp)..(64f * dp) && dx > 0 -> SwipeAxis.Queue
                                horizontal -> if (gestureSettings.swipeSeek) SwipeAxis.Seek else SwipeAxis.Disabled
                                downX < width / 2f -> if (gestureSettings.swipeBrightness) SwipeAxis.Brightness else SwipeAxis.Disabled
                                else -> if (gestureSettings.swipeVolume) SwipeAxis.Volume else SwipeAxis.Disabled
                            }
                            playerDebug(ctx, "Drag began: $axis")
                            initialPosition = player.currentPosition
                            initialZoomX = zoomX
                            initialZoomY = zoomY
                            initialLevel = if (axis == SwipeAxis.Brightness) brightness else playerVolume.snapshot().level
                        }
                        when (axis) {
                            SwipeAxis.Pan -> {
                                zoomX = luminaPanFocus(initialZoomX, dx, width, videoZoom)
                                zoomY = luminaPanFocus(initialZoomY, dy, height, videoZoom)
                            }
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
                                    val delta = target - initialPosition
                                    val sign = if (delta < 0) "−" else "+"
                                    feedback("${fmt(target)}  (${sign}${fmt(kotlin.math.abs(delta))})", target.toFloat() / duration)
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
        if (!pip && !locked && !playbackFailed && controlsVisible && !popupActive) {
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
                tint = chrome.fill.copy(alpha = 1f), chrome = chrome, radius = controls.radius, showSkip = controls.skip, remaining = remainingTime,
                onToggleTime = { remainingTime = !remainingTime; controls = controls.copy(remaining = remainingTime); preferences.saveLuminaControls(controls) },
                lineDp = controls.timeline, thumbDp = controls.thumb,
                mediaUri = uri, seekPreviewEnabled = preferences.getBoolean("player_seek_previews", true),
                qualityLabel = if (videoSize.height > 0) "${videoSize.height}p" else "Auto",
                onQuickAction = { action ->
                    when (action) {
                        "Zoom" -> {
                            fit = if (fit == "Fit") "Crop" else "Fit"
                            videoZoom = 1f; zoomX = .5f; zoomY = .5f
                            preferences.edit().putString("player_fit", fit).apply()
                            feedback(if (fit == "Crop") "Crop to fill" else "Fit to screen")
                        }
                        "Speed" -> showProPlayback = true
                        "Subs" -> showProSubtitle = true
                        "Audio" -> showAudioTracks = true
                        else -> showVideoInfo = true
                    }
                },
            )
        }
        if (!pip && !locked && !playbackFailed && controlsVisible && !popupActive) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 94.dp)
                    .fillMaxWidth(.92f).widthIn(max = 340.dp),
                shape = RoundedCornerShape(28.dp),
                color = Color(0xE61C1C24),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .12f)),
                shadowElevation = 8.dp,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LuminaMark(Mark.Brightness, Color(0xFFFFD36A), Modifier.size(17.dp))
                        Slider(
                            value = brightness.coerceIn(0f, 1f),
                            onValueChange = ::changeBrightness,
                            valueRange = 0f..1f,
                            modifier = Modifier.weight(1f).height(28.dp),
                        )
                    }
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LuminaMark(Mark.Sound, Color(0xFFB8F36B), Modifier.size(17.dp))
                        Slider(
                            value = volumeState.level.coerceIn(0f, volumeState.maximum.coerceAtLeast(0.01f)),
                            onValueChange = ::changeVolume,
                            valueRange = 0f..volumeState.maximum.coerceAtLeast(0.01f),
                            enabled = !volumeState.systemFixed,
                            modifier = Modifier.weight(1f).height(28.dp),
                        )
                    }
                }
            }
        }
        val overlay = hud
        if (overlay != null && !locked && !playbackFailed && !pip && !popupActive) {
            if (overlay.dial != null && overlay.value != null) {
                LuminaEdgeDial(overlay.dial, overlay.value, playerAccent, Modifier.matchParentSize().safeDrawingPadding(), maximum = overlay.maximum, palette = chrome)
            } else Column(Modifier.align(Alignment.Center).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(overlay.label, color = chrome.ink,
                    style = MaterialTheme.typography.titleSmall.luminaVideoShadow(chrome.ink))
                overlay.value?.let { progress ->
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.width(132.dp).height(2.dp),
                        color = chrome.accent, trackColor = chrome.ink.copy(alpha = .55f))
                }
            }
        }
        AnimatedVisibility(visible = !pip && !locked && !popupActive && (controlsVisible || playbackFailed), enter = fadeIn(tween(motionMs)), exit = fadeOut(tween(motionMs.coerceAtMost(120)))) {
            Box(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = 10.dp, end = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (controls.title) Text(title, color = chrome.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleLarge.luminaVideoShadow(chrome.ink))
                        Text(
                            (if (uri.scheme == "content" || uri.scheme == "file") "Local file" else "Stream") +
                                " · " + if (videoSize.height > 0) "${videoSize.height}p" else "Auto",
                            color = chrome.ink.copy(alpha = .78f), maxLines = 1,
                            style = MaterialTheme.typography.bodyMedium.luminaVideoShadow(chrome.ink),
                        )
                    }
                    if (!incognito && uri.scheme == "content") LuminaVideoActionMark(Mark.Share, "Share video", chrome.ink) {
                        if (!luminaShareVideos(ctx, listOf(uri))) feedback("This video couldn’t be shared")
                    }
                    LuminaTouchLock(false, chrome) { setTouchLock(true) }
                    LuminaVideoActionMark(Mark.Rotate, "Rotate video or screen", chrome.ink) {
                        showOverlay()
                        showRotate = true
                    }
                    LuminaVideoActionMark(Mark.Settings, "Playback options", chrome.ink) {
                        showOverlay()
                        showPlayerMenu = true
                    }
                    LuminaVideoActionMark(Mark.Back, "Back to library", chrome.ink, onBack)
                }
                }
            }
        }
        if (!pip && !locked && !popupActive && !controlsVisible && (!gestureSettings.master || !gestureSettings.singleTap)) {
            Box(Modifier.align(Alignment.TopEnd).safeDrawingPadding()) {
                LuminaVideoActionMark(Mark.More, "Show controls", chrome.ink, ::showOverlay)
            }
        }
        if (locked && !pip) {
            Box(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp)) {
                LuminaTouchLock(true, chrome) { setTouchLock(false) }
            }
        }
        if (playbackFailed && !locked && !pip) {
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 380.dp),
                color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Can’t play this video", style = MaterialTheme.typography.titleMedium)
                    Text(when {
                        playbackErrorCode.contains("DECOD") -> "No working decoder for this video was found on this device."
                        playbackErrorCode.contains("PARSING") -> "The container is unsupported or the file may be damaged."
                        playbackErrorCode.contains("IO_") -> "Check that the video is still on your device and Lumina can read it."
                        else -> "Check that the file is accessible and the format is supported."
                    })
                    Button(onClick = { playbackFailed = false; player.prepare(); player.playWhenReady = true }) { Text("Retry playback") }
                }
            }
        }
        CompositionLocalProvider(LocalLuminaRuler provides controls.ticks) {
            ProSubtitleControls(player, showProSubtitle, { showProSubtitle = false }, Modifier.matchParentSize(),
                mediaUri = uri, controlsAreVisible = controlsVisible && !popupActive, rememberTrack = !incognito, embeddedView = nativeView?.subtitleView)
        }
    }
    CompositionLocalProvider(LocalLuminaRuler provides controls.ticks) {
        ProPlaybackControls(player, showProPlayback, queue.size >= 2) { showProPlayback = false }
    }
    if (showPlayerMenu && !pip && !locked) LuminaPopupPanel(
        onDismissRequest = { showPlayerMenu = false; showOverlay() },
    ) {
        fun closeMenu() { showPlayerMenu = false; showOverlay() }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                LuminaMark(Mark.Settings, MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(10.dp))
                Text("Playback options", Modifier.weight(1f).semantics { heading(); contentDescription = "Playback options panel" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ActionMark(Mark.Close, "Close options", MaterialTheme.colorScheme.onSurface) { showPlayerMenu = false; showOverlay() }
            }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val toolbarLabels = quickTools.map(::luminaQuickLabel).toSet()
                LuminaPanelSection("Playback", listOf(
                    LuminaPanelOption(Mark.Play, "Playback tools") { closeMenu(); showProPlayback = true },
                    LuminaPanelOption(Mark.Captions, "Subtitle tools") { closeMenu(); showProSubtitle = true },
                    LuminaPanelOption(Mark.Sound, "Audio tracks") { closeMenu(); showAudioTracks = true },
                    LuminaPanelOption(Mark.Equalizer, "Equalizer") { closeMenu(); showEq = true },
                    LuminaPanelOption(Mark.Clock, "Go to time") { closeMenu(); showGoTo = true },
                    LuminaPanelOption(Mark.Settings, "Customize controls") { closeMenu(); showCustomize = true },
                    LuminaPanelOption(Mark.Gesture, "Gesture settings") { closeMenu(); showGestureSettings = true },
                ).filterNot { it.label in toolbarLabels })
                LuminaPanelSection("Display", buildList {
                    if ("Brightness and volume" !in toolbarLabels) add(LuminaPanelOption(Mark.Brightness, "Brightness and volume") { closeMenu(); showPictureSound = true })
                    // Rotation is always available from the player toolbar.
                    if (narrowToolbar) {
                        add(LuminaPanelOption(if (immersive) Mark.Collapse else Mark.Expand, if (immersive) "Exit fullscreen" else "Fullscreen") { closeMenu(); immersive = !immersive })
                    }
                })
                LuminaPanelSection("Video framing", ProFrameMode.values().filter { it != ProFrameMode.Fill }.map { mode ->
                    val selected = fit == mode.name || (mode == ProFrameMode.Crop && fit == ProFrameMode.Fill.name)
                    LuminaPanelOption(Mark.Expand, mode.label, selected = selected) {
                        fit = mode.name; videoZoom = 1f; zoomX = .5f; zoomY = .5f
                        preferences.edit().putString("player_fit", fit).apply()
                        feedback(mode.label); playerDebug(ctx, "Video size ${mode.name}")
                    }
                })
                if (toolbarLabels.isNotEmpty()) Text("Your selected shortcuts are on the player toolbar.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LuminaPanelSection("Video & library", buildList {
                    if (!incognito && !appLockEnabled && uri.scheme == "content") add(LuminaPanelOption(Mark.Share, LUMINA_SHARE_VIDEO) { closeMenu(); if (!luminaShareVideos(ctx, listOf(uri))) feedback("This video couldn’t be shared") })
                    if ("Video information" !in toolbarLabels) add(LuminaPanelOption(Mark.Info, "Video information") { closeMenu(); showVideoInfo = true })
                    if (!incognito) add(LuminaPanelOption(Mark.Camera, "Save frame as PNG") { closeMenu(); exports.saveFrame() })
                    if (!incognito && uri.scheme in setOf("content", "file")) add(LuminaPanelOption(Mark.Scissors, "Export MP4 clip") { closeMenu(); exports.openClip() })
                    if (queue.isNotEmpty()) {
                        add(LuminaPanelOption(Mark.Queue, "Playlist queue") { closeMenu(); showQueue = true })
                        add(LuminaPanelOption(Mark.SkipBack, "Previous video", enabled = queueIndex > 0) { closeMenu(); onQueueJump(queueIndex - 1) })
                        add(LuminaPanelOption(Mark.SkipForward, "Next video", enabled = queueIndex + 1 < queue.size) { closeMenu(); onQueueJump(queueIndex + 1) })
                    }
                    if (onFavorite != null) add(LuminaPanelOption(Mark.Heart, "Toggle favorite") {
                        closeMenu()
                        playerScope.launch {
                            runCatching { onFavorite() }.onSuccess { feedback(if (it) "Added to favorites" else "Removed from favorites") }
                                .onFailure { feedback("Could not save favorite") }
                        }
                    })
                    if (!appLockEnabled && ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE))
                        add(LuminaPanelOption(Mark.PictureInPicture, "Picture-in-picture") { closeMenu(); enterPip() })
                    if (!appLockEnabled && !incognito && preferences.getBoolean("pro_background_allowed", false)) add(LuminaPanelOption(Mark.Headphones, "Play audio in background") {
                        closeMenu()
                        if (backgroundAudio.startFrom(player, title, privateItem = false)) onBack()
                        else feedback("Background audio is unavailable for this video")
                    })
                })
            }
        }
    }
    if (showAudioTracks && !pip) LuminaAudioTracks(player) { showAudioTracks = false }
    if (showGoTo && !pip) LuminaGoToDialog(player, { showGoTo = false }) { seekTo(it); showGoTo = false }
    if (showVideoInfo && !pip) LuminaVideoInfoDialog(player, title, { showVideoInfo = false })
    if (showCustomize && !pip) LuminaOverlayDialog(controls, { controls = it; remainingTime = it.remaining; preferences.saveLuminaControls(it) }) { showCustomize = false }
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
        LuminaAlertDialog(onDismissRequest = { showPictureSound = false }, title = { Text("Brightness and volume") }, text = {
            Column {
                Text("Screen brightness")
                LuminaRulerSlider(brightness, ::changeBrightness, valueRange = 0f..1f, displayScale = 100f, unit = "%")
                TextButton(onClick = {
                    window?.let { it.attributes = it.attributes.apply { screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
                    brightness = (android.provider.Settings.System.getInt(ctx.contentResolver,
                        android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(0f, 1f)
                    showPictureSound = false
                }) { Text("Use system brightness") }
                Text("Volume")
                if (volumeState.systemFixed) {
                    Text("Adjust volume on the connected device.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LuminaRulerSlider(volumeState.level, ::changeVolume, valueRange = 0f..volumeState.maximum, displayScale = 100f, unit = "%")
                    Text(if (volumeState.maximum > 1f) "Up to 100% changes media volume. Above 100% boosts Lumina only."
                        else "Volume boost is disabled or unavailable for this audio session.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }, confirmButton = { TextButton(onClick = { showPictureSound = false }) { Text("Done") } })
    }
    if (showQueue && !pip && queue.isNotEmpty()) LuminaAlertDialog(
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

/** Lock/unlock stay floating like all other player actions. */
@Composable
private fun LuminaTouchLock(locked: Boolean, palette: LuminaOverlayPalette, action: () -> Unit) {
    LuminaVideoActionMark(if (locked) Mark.Unlock else Mark.Lock,
        if (locked) "Unlock controls" else "Lock controls", palette.ink, action)
}

/** Requested column count is a maximum; keep cards readable on narrow phones or large type. */
internal fun luminaReadableGridColumns(requested: Int, screenDp: Int, fontScale: Float): Int {
    val width = screenDp.coerceIn(0, 980) - 32
    val minCard = 106f * fontScale.coerceAtLeast(1f)
    return ((width + 10) / (minCard + 10)).toInt().coerceIn(1, requested.coerceIn(2, 4))
}
