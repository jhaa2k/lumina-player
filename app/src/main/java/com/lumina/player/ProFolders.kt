package com.lumina.player

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DateFormat
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

internal data class ProFolderRoot(
    val id: String, val tree: Uri, val documentId: String, val label: String,
    val ownsGrant: Boolean, val scannedAt: Long?, val partial: Boolean,
)
internal data class ProFolderFile(
    val documentId: String, val parentId: String, val label: String,
    val folder: Boolean, val size: Long?,
)
internal data class ProFolderScan(val folders: Int, val videos: Int, val partial: Boolean, val unavailable: Boolean)

internal class ProFolderStore(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val storage = object : SQLiteOpenHelper(app, "lumina-folders.db", null, 1) {
        override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""CREATE TABLE folder_root(
                id TEXT PRIMARY KEY, tree TEXT NOT NULL UNIQUE, doc TEXT NOT NULL, label TEXT NOT NULL,
                own INTEGER NOT NULL, scanned INTEGER, partial INTEGER NOT NULL DEFAULT 0
            )""")
            db.execSQL("""CREATE TABLE folder_entry(
                root TEXT NOT NULL REFERENCES folder_root(id) ON DELETE CASCADE,
                doc TEXT NOT NULL, parent TEXT NOT NULL, label TEXT NOT NULL, folder INTEGER NOT NULL,
                size INTEGER, PRIMARY KEY(root,doc)
            )""")
            db.execSQL("CREATE INDEX folder_entry_parent ON folder_entry(root,parent,folder,label)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
            error("Missing folder index migration")
    }

    suspend fun roots(): List<ProFolderRoot> = withContext(Dispatchers.IO) {
        storage.readableDatabase.rawQuery("SELECT id,tree,doc,label,own,scanned,partial FROM folder_root ORDER BY label COLLATE NOCASE", null).use { c ->
            buildList {
                while (c.moveToNext()) add(ProFolderRoot(c.getString(0), Uri.parse(c.getString(1)), c.getString(2), c.getString(3),
                    c.getInt(4) != 0, if (c.isNull(5)) null else c.getLong(5), c.getInt(6) != 0))
            }
        }
    }

    fun accessible(root: ProFolderRoot): Boolean = ownsReadAccess(root.tree)

    private fun ownsReadAccess(uri: Uri): Boolean = runCatching {
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }.getOrDefault(false)

    suspend fun grant(uri: Uri, replacing: ProFolderRoot? = null): ProFolderRoot {
        require(uri.scheme == "content" && DocumentsContract.isTreeUri(uri))
        val docId = DocumentsContract.getTreeDocumentId(uri)
        val existing = roots()
        val matching = existing.find { it.tree == uri }
        if (matching != null && replacing != null && matching.id != replacing.id) {
            error("That folder is already listed.")
        }
        if (replacing == null && matching == null && existing.size >= 24) error("You can add up to 24 folders.")
        val alreadyGranted = ownsReadAccess(uri)
        if (!alreadyGranted) resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (!ownsReadAccess(uri)) error("This provider didn’t grant lasting access.")
        val existingRoot = replacing ?: matching
        val stored = try {
            val label = try {
                withTimeoutOrNull(4_000) {
                    query(DocumentsContract.buildDocumentUriUsingTree(uri, docId), arrayOf(Document.COLUMN_DISPLAY_NAME)) { rows, _ ->
                        if (rows.moveToFirst()) rows.getString(0) else null
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }.orEmpty().cleanLabel().ifBlank { "Granted folder" }
            val sameTree = existingRoot?.tree == uri
            val root = ProFolderRoot(
                existingRoot?.id ?: UUID.randomUUID().toString(), uri, docId, label,
                !alreadyGranted || (sameTree && existingRoot?.ownsGrant == true),
                existingRoot?.scannedAt.takeIf { sameTree }, sameTree && existingRoot?.partial == true,
            )
            withContext(Dispatchers.IO) {
                val db = storage.writableDatabase
                db.beginTransaction()
                try {
                    if (existingRoot != null && !sameTree) db.delete("folder_entry", "root=?", arrayOf(root.id))
                    val values = ContentValues().apply {
                        put("tree", uri.toString()); put("doc", docId); put("label", label)
                        put("own", if (root.ownsGrant) 1 else 0)
                        put("scanned", root.scannedAt); put("partial", if (root.partial) 1 else 0)
                    }
                    if (existingRoot != null) db.update("folder_root", values, "id=?", arrayOf(root.id))
                    else { values.put("id", root.id); db.insertOrThrow("folder_root", null, values) }
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
            root
        } catch (error: Throwable) {
            if (!alreadyGranted) runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            throw error
        }
        if (replacing != null && replacing.tree != uri && replacing.ownsGrant) release(replacing)
        return stored
    }

    suspend fun remove(root: ProFolderRoot) {
        withContext(Dispatchers.IO) { storage.writableDatabase.delete("folder_root", "id=?", arrayOf(root.id)) }
        if (root.ownsGrant) release(root)
    }

    private fun release(root: ProFolderRoot) {
        runCatching { resolver.releasePersistableUriPermission(root.tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    suspend fun children(root: ProFolderRoot, parentId: String, search: String): List<ProFolderFile> =
        withContext(Dispatchers.IO) {
            val safe = search.trim().take(160).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val where = if (safe.isBlank()) "root=? AND parent=?" else "root=? AND folder=0 AND label LIKE ? ESCAPE '\\'"
            val target = if (safe.isBlank()) parentId else "%$safe%"
            storage.readableDatabase.rawQuery(
                "SELECT doc,parent,label,folder,size FROM folder_entry WHERE $where ORDER BY folder DESC,label COLLATE NOCASE,doc LIMIT 1000",
                arrayOf(root.id, target)
            ).use { c ->
                buildList { while (c.moveToNext()) add(ProFolderFile(c.getString(0), c.getString(1), c.getString(2),
                    c.getInt(3) != 0, if (c.isNull(4)) null else c.getLong(4))) }
            }
        }

    private data class Pending(val documentId: String, val depth: Int)
    private data class Directory(val children: List<ProFolderFile>, val examined: Int, val full: Boolean)
    private val scanFields = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)

    /** Cancel preserves the last saved cache. Incomplete scans merge additions, never delete unseen files. */
    suspend fun scan(root: ProFolderRoot, progress: (Int, Int) -> Unit): ProFolderScan {
        if (!accessible(root)) return ProFolderScan(0, 0, partial = true, unavailable = true)
        val todo = ArrayDeque<Pending>().apply { add(Pending(root.documentId, 0)) }
        val known = hashSetOf(root.documentId)
        val discovered = LinkedHashMap<String, ProFolderFile>()
        var examined = 0
        var folders = 0
        var videos = 0
        var partial = false
        var unavailable = false
        val started = SystemClock.elapsedRealtime()
        while (todo.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val deadline = 25_000 - (SystemClock.elapsedRealtime() - started)
            if (deadline <= 0 || examined >= 12_000 || folders >= 400 || videos >= 5000) { partial = true; break }
            val dir = todo.removeFirst()
            if (dir.depth >= 18) { partial = true; continue }
            val children = try {
                withTimeoutOrNull(deadline) {
                    val uri = DocumentsContract.buildChildDocumentsUriUsingTree(root.tree, dir.documentId)
                    val remaining = 12_000 - examined
                    query(uri, scanFields) { cursor, signal ->
                        val entries = ArrayList<ProFolderFile>()
                        var inDir = 0
                        while (inDir < remaining && cursor.moveToNext()) {
                            signal.throwIfCanceled()
                            inDir++
                            val doc = cursor.getString(0) ?: continue
                            if (doc.isBlank() || doc == dir.documentId) continue
                            val name = (cursor.getString(1) ?: "").cleanLabel().ifBlank { "Untitled" }
                            val mime = cursor.getString(2).orEmpty()
                            val folder = mime == Document.MIME_TYPE_DIR
                            if (!folder && !isVideo(mime, name)) continue
                            val size = if (cursor.isNull(3)) null else cursor.getLong(3).takeIf { it >= 0 }
                            entries += ProFolderFile(doc, dir.documentId, name, folder, size)
                        }
                        Directory(entries, inDir, inDir >= remaining)
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                partial = true
                if (folders == 0 || !accessible(root)) unavailable = true
                if (unavailable) break
                continue
            }
            if (children == null) { partial = true; if (folders == 0) unavailable = true; break }
            folders++
            examined += children.examined
            partial = partial || children.full
            for (entry in children.children) {
                if (!known.add(entry.documentId)) continue
                if (entry.folder) {
                    todo.add(Pending(entry.documentId, dir.depth + 1))
                } else {
                    if (videos >= 5000) { partial = true; break }
                    videos++
                }
                discovered[entry.documentId] = entry
            }
            progress(folders, videos)
        }
        currentCoroutineContext().ensureActive()
        if (!unavailable || discovered.isNotEmpty()) saveScan(root, discovered.values, partial)
        return ProFolderScan(folders, videos, partial, unavailable)
    }

    private suspend fun saveScan(root: ProFolderRoot, files: Collection<ProFolderFile>, partial: Boolean) = withContext(Dispatchers.IO) {
        val db = storage.writableDatabase
        db.beginTransaction()
        try {
            val stillCurrent = db.rawQuery("SELECT 1 FROM folder_root WHERE id=? AND tree=?", arrayOf(root.id, root.tree.toString()))
                .use { it.moveToFirst() }
            if (stillCurrent) {
                if (!partial) db.delete("folder_entry", "root=?", arrayOf(root.id))
                val insert = db.compileStatement("INSERT OR REPLACE INTO folder_entry(root,doc,parent,label,folder,size) VALUES(?,?,?,?,?,?)")
                insert.use {
                    for (file in files) {
                        currentCoroutineContext().ensureActive()
                        insert.bindString(1, root.id); insert.bindString(2, file.documentId)
                        insert.bindString(3, file.parentId); insert.bindString(4, file.label)
                        insert.bindLong(5, if (file.folder) 1 else 0)
                        if (file.size == null) insert.bindNull(6) else insert.bindLong(6, file.size)
                        insert.executeInsert()
                    }
                }
                db.execSQL("UPDATE folder_root SET scanned=?,partial=? WHERE id=?",
                    arrayOf(System.currentTimeMillis(), if (partial) 1 else 0, root.id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Validate a cached record through its granted URI; never manufacture a filesystem path. */
    suspend fun open(root: ProFolderRoot, item: ProFolderFile): Uri? {
        if (item.folder || !accessible(root)) return null
        val uri = DocumentsContract.buildDocumentUriUsingTree(root.tree, item.documentId)
        return withTimeoutOrNull(4000) {
            query(uri, arrayOf(Document.COLUMN_DOCUMENT_ID)) { cursor, _ ->
                if (cursor.moveToFirst() && cursor.getString(0) == item.documentId) uri else null
            }
        }
    }

    private suspend fun <T> query(uri: Uri, fields: Array<String>, consume: (Cursor, CancellationSignal) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            val future = providerQueries.submit {
                val result = runCatching {
                    resolver.query(uri, fields, null, null, null, signal)?.use { consume(it, signal) }
                        ?: error("This folder provider did not return a listing.")
                }
                continuation.resumeWith(result)
            }
            continuation.invokeOnCancellation { signal.cancel(); future.cancel(true) }
        }

    private fun String.cleanLabel(): String = filterNot { it.isISOControl() }.trim().take(250)
    private fun isVideo(mime: String, label: String): Boolean = mime.startsWith("video/") ||
        (mime.isBlank() || mime == "application/octet-stream") &&
            label.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions

    companion object {
        private val providerQueries = Executors.newFixedThreadPool(2)
        private val extensions = setOf("mp4", "m4v", "mkv", "mov", "avi", "webm", "ts", "m2ts", "3gp", "mpeg", "mpg", "flv", "wmv", "vob", "ogv")
    }
}

@Composable
internal fun ProFoldersPanel(
    onOpen: (Uri, String, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember(context.applicationContext) { ProFolderStore(context) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var roots by remember { mutableStateOf<List<ProFolderRoot>>(emptyList()) }
    var activeId by remember { mutableStateOf<String?>(null) }
    var crumbs by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var children by remember { mutableStateOf<List<ProFolderFile>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var activityText by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    var scanRevision by remember { mutableIntStateOf(0) }
    var opening by remember { mutableStateOf(false) }
    var relink by remember { mutableStateOf<ProFolderRoot?>(null) }
    var remove by remember { mutableStateOf<ProFolderRoot?>(null) }
    val active = roots.firstOrNull { it.id == activeId }
    val hasAccess = active?.let(store::accessible) == true

    fun enter(root: ProFolderRoot) {
        activeId = root.id
        search = ""
        crumbs = listOf(root.documentId to root.label)
    }
    fun startScan(root: ProFolderRoot) {
        val runId = ++scanRevision
        scanJob?.cancel()
        activityText = "Reading folders…"
        status = null
        scanJob = scope.launch {
            try {
                val result = store.scan(root) { folders, videos ->
                    if (runId == scanRevision) activityText = "$folders folders checked · $videos videos found"
                }
                if (runId != scanRevision) return@launch
                status = when {
                    result.unavailable -> "Folder unavailable. Check the device or relink it. Cached items are kept."
                    result.partial -> "Partial scan: ${result.videos} videos found. Previously indexed items were kept."
                    else -> "${result.videos} videos indexed."
                }
                version++
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (runId == scanRevision) status = "Couldn’t rescan the folder. Your cached list is unchanged."
            } finally {
                if (runId == scanRevision) {
                    activityText = null
                    scanJob = null
                }
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val old = relink
        relink = null
        if (tree != null) scope.launch {
            try {
                val granted = store.grant(tree, old)
                roots = store.roots()
                enter(granted)
                startScan(granted)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: SecurityException) {
                status = "This provider didn’t grant lasting access. Try another device folder."
            } catch (_: Exception) {
                status = "Couldn’t add the folder. Choose a readable folder that isn’t already linked."
            }
        }
    }
    LaunchedEffect(version) {
        try { roots = store.roots() }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { status = "Couldn’t read the folder index." }
    }
    LaunchedEffect(active, crumbs, search, version) {
        children = emptyList()
        val root = active ?: return@LaunchedEffect
        val parent = crumbs.lastOrNull()?.first ?: root.documentId
        try { children = store.children(root, parent, search) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { status = "Couldn’t read the cached folder list." }
    }

    fun back() {
        when {
            search.isNotEmpty() -> search = ""
            crumbs.size > 1 -> crumbs = crumbs.dropLast(1)
            activeId != null -> { activeId = null; crumbs = emptyList() }
            else -> onDismiss()
        }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 860.dp).fillMaxWidth().fillMaxHeight().padding(horizontal = 16.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (active == null) "Device folders" else (crumbs.lastOrNull()?.second ?: active.label),
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = ::back) { Text(if (active == null) "Close" else "Back") }
                    }
                    if (active == null) {
                        Text("Add only the folders you want to browse. Android manages which internal, SD card or USB folders you can select.",
                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        Button(onClick = { relink = null; picker.launch(null) }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Add folder") }
                    } else {
                        Text(crumbs.joinToString(" / ") { it.second }, style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            val granted = hasAccess
                            TextButton(enabled = scanJob == null, onClick = {
                                if (granted) startScan(active) else { relink = active; picker.launch(active.tree) }
                            }) { Text(if (granted) "Rescan" else "Relink folder") }
                            TextButton(enabled = scanJob == null && !opening, onClick = { remove = active }) { Text("Remove folder") }
                        }
                        val date = active.scannedAt?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(it) }
                        if (!hasAccess) Text("Access revoked. Relink to open cached videos.", color = colors.error)
                        else if (date != null) Text(if (active.partial) "Partial cache · $date" else "Indexed $date", color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium)
                        OutlinedTextField(value = search, onValueChange = { if (it.length <= 160) search = it },
                            modifier = Modifier.fillMaxWidth(), label = { Text("Search videos in this root") }, singleLine = true)
                    }
                    activityText?.let {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = {
                                scanJob?.cancel()
                                activityText = null
                                status = "Scan canceled. Cached items were kept."
                            }) { Text("Cancel scan") }
                        }
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    status?.let { Text(it, Modifier.padding(vertical = 8.dp), color = colors.onSurfaceVariant) }
                    LazyColumn(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (active == null) {
                            if (roots.isEmpty()) item { Text("No folders added yet.") }
                            items(roots, key = { it.id }) { root ->
                                ProFolderRow(root.label,
                                    if (store.accessible(root)) "Open folder" else "Access unavailable · relink from folder",
                                    true, Mark.Folder, onClick = { enter(root) })
                            }
                        } else {
                            if (children.isEmpty()) item { Text(if (search.isBlank()) "No indexed folders or videos here." else "No matching videos.") }
                            items(children, key = { it.documentId }) { child ->
                                val note = if (child.folder) "Folder" else child.size?.let {
                                    android.text.format.Formatter.formatShortFileSize(context, it)
                                } ?: "Video"
                                ProFolderRow(child.label, note, child.folder || !opening && hasAccess, if (child.folder) Mark.Folder else Mark.File) {
                                    if (child.folder) {
                                        search = ""
                                        crumbs = crumbs + (child.documentId to child.label)
                                    } else {
                                        opening = true
                                        status = null
                                        scope.launch {
                                            try {
                                                val uri = store.open(active, child)
                                                if (uri == null) status = "This file is unavailable. Rescan or relink the folder."
                                                else { onDismiss(); onOpen(uri, child.label, 0L) }
                                            } catch (cancel: CancellationException) {
                                                throw cancel
                                            } catch (_: Exception) {
                                                status = "Couldn’t open this file. Check the device or rescan the folder."
                                            } finally { opening = false }
                                        }
                                    }
                                }
                            }
                            if (children.size == 1000) item { Text("Showing first 1,000 items. Refine your search to find more.") }
                        }
                    }
                }
            }
        }
    }
    remove?.let { root ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("Remove this folder?") },
            text = { Text("Lumina forgets the folder and its index. No files are deleted. Existing videos from this folder may need to be relinked.") },
            confirmButton = {
                Button(onClick = {
                    remove = null
                    scope.launch {
                        try {
                            store.remove(root)
                            activeId = null
                            crumbs = emptyList()
                            search = ""
                            version++
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) { status = "Couldn’t remove the folder." }
                    }
                }) { Text("Remove") }
            }, dismissButton = { TextButton(onClick = { remove = null }) { Text("Cancel") } })
    }
}

@Composable
private fun ProFolderRow(name: String, subtitle: String, enabled: Boolean, icon: Mark, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LuminaMark(icon, MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LuminaMark(Mark.ChevronRight, MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    HorizontalDivider()
}
