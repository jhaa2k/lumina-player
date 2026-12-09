package com.lumina.player

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

class ProDownloadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    // Finish obsolete scheduled work without fetching anything or deleting old files.
    override suspend fun doWork(): Result = Result.success()
}

private val legacyId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

private fun proLegacyOfflineVideos(context: Context): List<Pair<String, File>> =
    File(context.noBackupFilesDir, "progressive-downloads-v1").listFiles().orEmpty()
        .asSequence().filter { it.isDirectory && legacyId.matches(it.name) }
        .mapNotNull { directory ->
            runCatching {
                val file = File(directory, "video.mp4")
                if (!file.isFile || file.length() <= 0L) return@runCatching null
                val meta = AtomicFile(File(directory, "meta.json")).readFully()
                val row = JSONObject(meta.toString(Charsets.UTF_8))
                if (row.optString("status") == "DELETING") return@runCatching null
                Triple(row.optLong("createdAt"), row.optString("title", "Offline video"), file)
            }.getOrNull()
        }.sortedByDescending { it.first }.map { it.second to it.third }.toList()

internal fun proHasLegacyOfflineVideos(context: Context): Boolean = proLegacyOfflineVideos(context).isNotEmpty()

@Composable
internal fun ProSavedOfflineVideosDialog(onDismiss: () -> Unit, onPlay: (Uri, String) -> Unit) {
    val context = LocalContext.current.applicationContext
    var files by remember { mutableStateOf<List<Pair<String, File>>?>(null) }
    LaunchedEffect(context) { files = withContext(Dispatchers.IO) { proLegacyOfflineVideos(context) } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Saved offline videos") }, text = {
        Column(Modifier.heightIn(max = 376.dp).verticalScroll(rememberScrollState())) {
            val current = files
            if (current == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (current.isEmpty()) Text("No previously saved videos were found on this device.")
            else current.forEach { (title, file) ->
                TextButton(onClick = { onPlay(Uri.fromFile(file), title) }, modifier = Modifier.fillMaxWidth()) {
                    LuminaMark(Mark.Play, MaterialTheme.colorScheme.primary, Modifier.size(20.dp))
                    androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
                    Text(title)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}
