package com.lumina.player

import android.app.Activity
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ProVaultPanel(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val owner = remember(context) { findVaultActivity(context) }
    val window = owner?.window
    val store = remember(context.applicationContext) { ProVaultStore(context) }
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<ProVaultSession?>(null) }
    var playback by remember { mutableStateOf<ProVaultEntry?>(null) }
    var removing by remember { mutableStateOf<ProVaultEntry?>(null) }
    var selected by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var credentialPending by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun lockVault(cancelJob: Boolean = true, preserveSelection: Boolean = false) {
        if (cancelJob) job?.cancel()
        playback = null
        removing = null
        if (!preserveSelection) selected = null
        session?.lock()
        session = null
        busy = false
        notice = null
    }
    fun closeVault() {
        lockVault()
        onDismiss()
    }
    fun loadVault() {
        busy = true
        notice = null
        job = scope.launch {
            try {
                val result = store.unlock()
                session?.lock()
                session = result
                if (result.unreadable > 0) notice =
                    "Some encrypted entries could not be opened. They were not deleted."
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProVaultFailure) {
                lockVault(cancelJob = false)
                notice = e.message ?: "Vault could not be unlocked."
            } catch (_: Exception) {
                lockVault(cancelJob = false)
                notice = "Vault could not be opened. Existing encrypted files were kept."
            } finally {
                busy = false
            }
        }
    }
    val credential = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        credentialPending = false
        if (result.resultCode == Activity.RESULT_OK) loadVault()
        else { selected = null; notice = "Vault stayed locked." }
    }
    fun requestCredential() {
        val intent = store.credentialIntent()
        if (intent == null) {
            notice = "Set a device screen lock first, or try Android verification again."
            return
        }
        credentialPending = true
        credential.launch(intent)
    }
    val browse = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val label = withContext(Dispatchers.IO) { store.label(uri) }
            selected = uri to label
            if (session == null) requestCredential()
        }
    }

    val latestLock by rememberUpdatedState { lockVault(preserveSelection = credentialPending) }
    DisposableEffect(window, owner) {
        val previousSecure = ((window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val lifecycle = (owner as? LifecycleOwner)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) latestLock()
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            latestLock()
            if (!previousSecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    Dialog(
        onDismissRequest = { if (playback != null) playback = null else closeVault() },
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        val active = session
        val video = playback
        if (video != null && active != null) key(video.id) { ProVaultPlayer(video, active) { playback = null } }
        else Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Private Vault", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = ::closeVault) { Text("Close") }
                }
                notice?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (active == null) {
                    Text("Encrypted videos stay inside Lumina. Your device screen lock protects access.")
                    Text("Uninstalling Lumina or losing access to the device key can make these copies unrecoverable. Keep originals you need.")
                    Button(enabled = !busy && !credentialPending, onClick = {
                        if (!store.isDeviceSecure()) notice = "Set a PIN, pattern or password in Android’s screen lock settings first."
                        else requestCredential()
                    }) { Text("Unlock with device credential") }
                } else {
                    Text("Vault locks when you leave Lumina. Importing never deletes the original.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy, onClick = { browse.launch(arrayOf("video/*")) }) { Text("Import video") }
                        OutlinedButton(onClick = { lockVault() }) { Text("Lock") }
                    }
                    val entries = remember(active, revision) { active.items }
                    if (entries.isEmpty() && !busy) Text("No videos in the Vault yet.")
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(entries, key = { it.id.toString() }) { item ->
                            Card(Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { playback = item }, enabled = !busy, modifier = Modifier.weight(1f)) {
                                        Text(item.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                    TextButton(onClick = { removing = item }, enabled = !busy) { Text("Remove") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val item = selected
    val access = session
    if (item != null && access != null) AlertDialog(
        onDismissRequest = { selected = null },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("Import encrypted copy?") },
        text = { Text("Copy “${item.second}” into Lumina’s Vault. The original remains wherever it is now and can still be visible to other apps.") },
        dismissButton = { TextButton(onClick = { selected = null }) { Text("Cancel") } },
        confirmButton = { Button(onClick = {
            selected = null
            busy = true
            job = scope.launch {
                try {
                    store.importVideo(item.first, item.second, access)
                    revision++
                    notice = "Encrypted copy saved. The original was kept."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ProVaultFailure) {
                    notice = e.message
                } catch (_: Exception) {
                    notice = "Import failed. The original was not changed."
                } finally { busy = false }
            }
        }) { Text("Import copy") } },
    )
    val removal = removing
    if (removal != null && access != null) AlertDialog(
        onDismissRequest = { removing = null },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("Remove encrypted copy?") },
        text = { Text("This deletes the copy in Lumina’s Vault. Any separate original is not touched.") },
        dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = {
            removing = null
            busy = true
            job = scope.launch {
                try { store.remove(removal, access); revision++ }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { notice = "Could not remove the encrypted copy." }
                finally { busy = false }
            }
        }) { Text("Remove copy") } },
    )
}

@Composable
private fun ProVaultPlayer(item: ProVaultEntry, session: ProVaultSession, onBack: () -> Unit) {
    val context = LocalContext.current
    val player = remember(item.id, session) {
        val uri = Uri.parse("lumina-vault://private/${item.id}")
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            setMediaSource(ProgressiveMediaSource.Factory(item.dataSourceFactory(session)).createMediaSource(MediaItem.fromUri(uri)))
        }
    }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { failed = true }
        }
        player.addListener(listener)
        player.prepare()
        player.playWhenReady = true
        onDispose { player.removeListener(listener); player.release() }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back to Vault", color = MaterialTheme.colorScheme.primary) }
            Text(item.label, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { PlayerView(it).apply { this.player = player } }, modifier = Modifier.fillMaxSize())
            if (failed) Surface(Modifier.align(Alignment.Center).padding(16.dp)) {
                Text("Cannot play this encrypted video. The format may be unsupported, or the copy may be damaged.", Modifier.padding(16.dp))
            }
        }
    }
}

private tailrec fun findVaultActivity(context: android.content.Context): Activity? = when (context) {
    is Activity -> context
    is android.content.ContextWrapper -> if (context.baseContext === context) null else findVaultActivity(context.baseContext)
    else -> null
}
