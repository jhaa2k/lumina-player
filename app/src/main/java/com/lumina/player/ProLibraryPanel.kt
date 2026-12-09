package com.lumina.player

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ProLibraryPanel(
    store: ProLibraryStore,
    onOpen: (Uri, String, Long) -> Unit,
    onDismiss: () -> Unit,
) = ProLibraryPanel(store, onOpen, null, onDismiss)

@Composable
internal fun ProLibraryPanel(
    store: ProLibraryStore,
    onOpen: (Uri, String, Long) -> Unit,
    onPlayPlaylist: ((List<ProLibraryMedia>, Int) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val tabs = listOf("History", "Favorites", "Playlists")
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var snapshot by remember { mutableStateOf<ProLibrarySnapshot?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var nameForm by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingDelete by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var playlistTarget by remember { mutableStateOf<ProLibraryMedia?>(null) }
    var pendingImport by remember { mutableStateOf<ProLibraryM3u.Import?>(null) }
    var pendingExport by remember { mutableStateOf<Pair<String, ProLibraryM3u.Export>?>(null) }
    var exportToWrite by remember { mutableStateOf<ProLibraryM3u.Export?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun mutate(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        failure = null
        notice = null
        scope.launch {
            try {
                operation()
                snapshot = store.snapshot()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failure = "Couldn’t update the library. Try again."
            } finally {
                busy = false
            }
        }
    }
    val pickPlaylist = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) mutate {
            val imported = ProLibraryM3u.read(context, uri)
            if (imported.entries.isEmpty()) failure = "No shareable HTTP, HTTPS or RTSP links found in this M3U file."
            else pendingImport = imported
        }
    }
    val savePlaylist = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        val plan = exportToWrite
        exportToWrite = null
        if (uri != null && plan != null) mutate {
            ProLibraryM3u.write(context, uri, plan)
            notice = "M3U saved."
        }
    }
    LaunchedEffect(store, revision) {
        try {
            failure = null
            snapshot = store.snapshot()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failure = "Couldn’t read the library. Try again."
        }
    }
    fun launch(item: ProLibraryMedia, fromStart: Boolean = false) {
        val uri = item.uri ?: return
        onDismiss()
        onOpen(uri, item.title, if (fromStart) 0 else item.resumeMs)
    }
    fun playQueue(playlist: ProLibraryPlaylist, index: Int, fromStart: Boolean = false) {
        val target = playlist.items.getOrNull(index) ?: return
        if (target.uri == null) return
        val callback = onPlayPlaylist
        if (callback == null) {
            launch(target, fromStart)
            return
        }
        val queueIndex = playlist.items.take(index).count { it.uri != null }
        val playable = playlist.items.mapIndexedNotNull { i, entry ->
            if (entry.uri == null) null else if (fromStart && index == i) entry.copy(positionMs = 0L, complete = false) else entry
        }
        onDismiss()
        callback(playable, queueIndex)
    }
    val selected = snapshot?.playlists?.find { it.id == selectedId }
    Dialog(onDismissRequest = {
        if (selectedId != null) selectedId = null else onDismiss()
    }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 880.dp).fillMaxWidth().fillMaxHeight().padding(horizontal = 16.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(selected?.name ?: "Your collection", modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { if (selected != null) selectedId = null else onDismiss() }) {
                            Text(if (selected == null) "Close" else "Back")
                        }
                    }
                    if (selected == null) {
                        TabRow(selectedTabIndex = tab) {
                            tabs.forEachIndexed { index, title ->
                                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title, maxLines = 1) })
                            }
                        }
                    }
                    notice?.let { message ->
                        Text(message, Modifier.padding(vertical = 8.dp), color = colors.primary)
                    }
                    failure?.let { error ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(error, color = colors.error)
                            TextButton(onClick = { revision++ }) { Text("Retry") }
                        }
                    }
                    val state = snapshot
                    if (state == null && failure == null) {
                        Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else if (state != null) {
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (selected != null) {
                                item {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (selected.items.size == 1) "1 video" else "${selected.items.size} videos", modifier = Modifier.weight(1f))
                                        TextButton(onClick = { nameForm = selected.id to selected.name }) { Text("Rename") }
                                        TextButton(onClick = { pendingDelete = "Delete playlist?" to {
                                            mutate { store.removePlaylist(selected.id); selectedId = null }
                                        } }) { Text("Delete") }
                                    }
                                }
                                if (selected.items.isNotEmpty()) item {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (onPlayPlaylist != null && selected.items.any { it.uri != null }) {
                                            Button(onClick = { playQueue(selected, selected.items.indexOfFirst { it.uri != null }) }) {
                                                Text("Play all")
                                            }
                                        }
                                        TextButton(onClick = {
                                            val plan = ProLibraryM3u.prepare(selected)
                                            if (plan.included == 0) failure = "This playlist has no shareable network links."
                                            else pendingExport = selected.name to plan
                                        }) { Text("Export M3U") }
                                    }
                                }
                                if (selected.items.isEmpty()) item { ProLibraryEmpty("This playlist is empty", "Open History or Favorites and choose Add to playlist.") { selectedId = null; tab = 0 } }
                                itemsIndexed(selected.items) { index, media ->
                                    ProLibraryRow(media, onOpen = { playQueue(selected, index) }, actions = buildList {
                                        if (media.uri != null && media.resumeMs > 0) add("Start over" to { playQueue(selected, index, true) })
                                        if (index > 0) add("Move up" to { mutate { store.movePlaylistItem(selected.id, index, -1) } })
                                        if (index < selected.items.lastIndex) add("Move down" to { mutate { store.movePlaylistItem(selected.id, index, 1) } })
                                        add("Remove from playlist" to { mutate { store.removePlaylistItem(selected.id, index) } })
                                    })
                                }
                            } else if (tab == 2) {
                                item {
                                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                                        TextButton(onClick = { pickPlaylist.launch(arrayOf("*/*")) }) { Text("Import M3U") }
                                        Button(onClick = { nameForm = "" to "" }) { Text("New playlist") }
                                    }
                                }
                                if (state.playlists.isEmpty()) item { ProLibraryEmpty("No playlists yet", "Create a playlist and add videos from History or Favorites.") { nameForm = "" to "" } }
                                items(state.playlists, key = { it.id }) { playlist ->
                                    Surface(onClick = { selectedId = playlist.id }, shape = MaterialTheme.shapes.medium,
                                        modifier = Modifier.fillMaxWidth(), color = colors.surface) {
                                        Column(Modifier.padding(16.dp)) {
                                            Text(playlist.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Text("${playlist.items.size} videos", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                        }
                                    }
                                }
                            } else {
                                val isHistory = tab == 0
                                val videos = if (isHistory) state.history else state.favorites
                                if (isHistory && videos.isNotEmpty()) item {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        TextButton(onClick = { pendingDelete = "Clear watch history?" to { mutate { store.clearHistory() } } }) {
                                            Text("Clear history")
                                        }
                                    }
                                }
                                if (videos.isEmpty()) item {
                                    ProLibraryEmpty(if (isHistory) "Nothing watched yet" else "Nothing starred yet",
                                        if (isHistory) "Watched videos appear here so you can pick up where you left off."
                                        else "Star a video from History to keep it handy.") {
                                        if (isHistory) onDismiss() else tab = 0
                                    }
                                }
                                items(videos, key = { it.id }) { media ->
                                    ProLibraryRow(media, onOpen = { launch(media) }, actions = buildList {
                                        if (media.uri != null) {
                                            if (media.resumeMs > 0) add("Start over" to { launch(media, true) })
                                            add((if (media.favorite) "Remove favorite" else "Add to favorites") to {
                                                mutate { store.toggleFavorite(media.uri, media.title); Unit }
                                            })
                                            add("Add to playlist" to { playlistTarget = media })
                                        }
                                        if (media.positionMs > 0) add("Mark as unwatched" to { mutate { store.markUnwatched(media.id) } })
                                        if (isHistory) add("Remove from history" to { mutate { store.removeHistory(media.id) } })
                                    })
                                }
                            }
                            item { Spacer(Modifier.padding(bottom = 16.dp)) }
                        }
                    }
                }
            }
        }
    }
    pendingImport?.let { imported ->
        var name by rememberSaveable(imported.entries.size, imported.skipped) { mutableStateOf("Imported playlist") }
        AlertDialog(onDismissRequest = { pendingImport = null }, title = { Text("Import M3U playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${imported.entries.size} links ready · ${imported.skipped} skipped.")
                    Text("Files, private hosts, and links with credentials or query strings aren’t imported. No stream is opened.")
                    OutlinedTextField(name, onValueChange = { if (it.length <= 80) name = it }, singleLine = true,
                        label = { Text("Playlist name") })
                }
            }, confirmButton = {
                Button(enabled = name.isNotBlank(), onClick = {
                    pendingImport = null
                    mutate { selectedId = store.createImportedPlaylist(name.trim(), imported.entries); tab = 2 }
                }) { Text("Import") }
            }, dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Cancel") } })
    }
    pendingExport?.let { (name, plan) ->
        AlertDialog(onDismissRequest = { pendingExport = null }, title = { Text("Export network M3U") },
            text = {
                Text("${plan.included} links will be written · ${plan.skipped} left out. Local files, private hosts and links with credentials or query strings aren’t shared. The exported file is plain text; review it before sharing.")
            }, confirmButton = {
                Button(onClick = {
                    pendingExport = null
                    exportToWrite = plan
                    val safeName = name.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
                        .joinToString("").trim('_').take(64).ifBlank { "Lumina_playlist" }
                    savePlaylist.launch("$safeName.m3u")
                }) { Text("Save file") }
            }, dismissButton = { TextButton(onClick = { pendingExport = null }) { Text("Cancel") } })
    }
    nameForm?.let { (id, previous) ->
        ProLibraryNameForm(previous, onCancel = { nameForm = null }, onSave = { name ->
            nameForm = null
            mutate {
                if (id.isBlank()) {
                    selectedId = store.createPlaylist(name)
                    tab = 2
                } else store.renamePlaylist(id, name)
            }
        })
    }
    pendingDelete?.let { (question, confirm) ->
        AlertDialog(onDismissRequest = { pendingDelete = null }, title = { Text(question) },
            text = { Text(if (question.startsWith("Clear")) "Resuming videos, favorites, playlists and files stay unchanged."
                else "Videos on your device and in other playlists won’t be deleted.") },
            confirmButton = { Button(onClick = { pendingDelete = null; confirm() }) { Text(if (question.startsWith("Clear")) "Clear" else "Delete") } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } })
    }
    playlistTarget?.let { target ->
        AlertDialog(onDismissRequest = { playlistTarget = null }, title = { Text("Add to playlist") }, text = {
            LazyColumn(Modifier.heightIn(max = 300.dp)) {
                val playlists = snapshot?.playlists.orEmpty()
                if (playlists.isEmpty()) item { Text("Create a playlist in the Playlists tab, then return to this video.") }
                items(playlists, key = { it.id }) { playlist ->
                    TextButton(onClick = {
                        playlistTarget = null
                        val uri = target.uri
                        if (uri != null) mutate {
                            if (!store.addToPlaylist(playlist.id, uri, target.title)) failure = "This playlist already has 5,000 videos."
                        }
                    }) {
                        Text(playlist.name, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }, confirmButton = {
            if (snapshot?.playlists.orEmpty().isEmpty()) {
                Button(onClick = { playlistTarget = null; tab = 2; nameForm = "" to "" }) { Text("Create playlist") }
            }
        }, dismissButton = { TextButton(onClick = { playlistTarget = null }) { Text("Cancel") } })
    }
}

@Composable
private fun ProLibraryNameForm(previous: String, onCancel: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable(previous) { mutableStateOf(previous) }
    AlertDialog(onDismissRequest = onCancel, title = { Text(if (previous.isBlank()) "New playlist" else "Rename playlist") },
        text = {
            OutlinedTextField(value = name, onValueChange = { if (it.length <= 80) name = it },
                label = { Text("Name") }, singleLine = true, supportingText = { Text("${name.length}/80") })
        }, confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = { onSave(name.trim()) }) { Text("Save") }
        }, dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}

@Composable
private fun ProLibraryRow(item: ProLibraryMedia, onOpen: () -> Unit, actions: List<Pair<String, () -> Unit>>) {
    var menu by remember { mutableStateOf(false) }
    val duration = item.durationMs
    val progress = if (duration > 0) (100.0 * item.positionMs / duration).toInt().coerceIn(0, 100) else 0
    val whenPlayed = item.playedAtMs?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) }
    val status = when {
        item.uri == null -> "Source unavailable"
        item.complete -> "Watched"
        item.resumeMs > 0 -> "Resume at ${proLibraryTime(item.resumeMs)} · $progress%"
        else -> "Start from beginning"
    }
    Surface(shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, end = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(status, whenPlayed).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (item.uri != null) TextButton(onClick = onOpen) { Text(if (item.resumeMs > 0) "Resume" else "Play") }
            if (actions.isNotEmpty()) Box {
                TextButton(onClick = { menu = true }) { Text("More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    actions.forEach { (label, action) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                    }
                }
            }
        }
    }
}

@Composable
private fun ProLibraryEmpty(title: String, body: String, onAction: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onAction) { Text("Continue") }
        HorizontalDivider()
    }
}

private fun proLibraryTime(ms: Long): String {
    val seconds = ms / 1000
    return if (seconds < 3600) String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
    else String.format(Locale.getDefault(), "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}
