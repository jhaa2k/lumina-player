package com.lumina.player

import android.net.Uri
import android.util.Xml
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val DAV_NS = "DAV:"
private const val MAX_DAV_XML = 2 * 1024 * 1024
private const val MAX_DAV_ROWS = 1000
private const val MAX_DAV_RESPONSES = 2500
private const val DAV_NAME_LIMIT = 160
private val DAV_PROPS = """
    <?xml version="1.0" encoding="UTF-8"?>
    <D:propfind xmlns:D="DAV:"><D:prop><D:resourcetype/><D:displayname/><D:getcontenttype/></D:prop></D:propfind>
""".trimIndent().toRequestBody("application/xml; charset=utf-8".toMediaType())
private val DAV_VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mkv", "webm", "mov", "ts", "m2ts", "avi", "3gp", "mpg", "mpeg")

internal fun proWebDavRoot(input: String): HttpUrl? {
    val text = input.trim()
    if (text.length !in 1..2048 || !text.startsWith("https://", ignoreCase = true) ||
        text.any { it.isISOControl() || it == '\\' } ||
        text.substringAfter("://").substringBefore('/').contains('@')) return null
    val url = text.toHttpUrlOrNull() ?: return null
    if (!davCleanUrl(url)) return null
    return if (url.encodedPath.endsWith("/")) url else url.newBuilder().addPathSegment("").build()
}

private fun davCleanUrl(url: HttpUrl): Boolean =
    url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null &&
        url.pathSegments.none { segment -> segment.any { it.isISOControl() || it == '/' || it == '\\' || it == '%' } || segment == "." || segment == ".." }

private fun davSegments(url: HttpUrl): List<String> =
    if (url.pathSegments.lastOrNull() == "") url.pathSegments.dropLast(1) else url.pathSegments

internal fun proWebDavWithin(root: HttpUrl, url: HttpUrl): Boolean {
    if (!davCleanUrl(root) || !davCleanUrl(url) || root.host != url.host || root.port != url.port) return false
    val base = davSegments(root)
    val child = davSegments(url)
    return child.size >= base.size && child.take(base.size) == base
}

internal fun proWebDavChild(folder: HttpUrl, href: String): HttpUrl? {
    val value = href.trim()
    if (value.length !in 1..4096 || value.any { it.isISOControl() || it == '\\' }) return null
    if (value.startsWith("//") || value.substringBefore('/').contains('@')) return null
    if (value.matches(Regex("(?i)^https?://[^/]*@.*"))) return null
    val url = folder.resolve(value) ?: return null
    return url.takeIf { proWebDavWithin(folder, it) && davSegments(it).size == davSegments(folder).size + 1 }
}

internal class ProWebDavPlayback internal constructor(
    private val url: HttpUrl,
    val title: String,
    private val client: OkHttpClient,
) {
    val uri: Uri get() = Uri.parse(url.toString())

    @OptIn(UnstableApi::class)
    fun mediaSource(): MediaSource =
        ProgressiveMediaSource.Factory(OkHttpDataSource.Factory(client))
            .createMediaSource(MediaItem.fromUri(uri))
}

private data class DavEntry(val url: HttpUrl, val title: String, val folder: Boolean)
private data class DavListing(val entries: List<DavEntry>, val truncated: Boolean)
private class DavProblem(val detail: String) : IOException(detail)

private class DavConnection(val root: HttpUrl, credential: String?) {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { call ->
            val req = call.request()
            // Only requests to the exact HTTPS origin and granted path are allowed,
            // including future seeks/range reads. Redirect destinations are never followed.
            if (!proWebDavWithin(root, req.url)) throw DavProblem("Redirect or path outside the selected WebDAV source.")
            val scoped = req.newBuilder().removeHeader("Authorization").removeHeader("Cookie")
            if (credential != null) scoped.header("Authorization", credential)
            call.proceed(scoped.build())
        }.build()

    fun playback(entry: DavEntry): ProWebDavPlayback = ProWebDavPlayback(entry.url, entry.title, client)

    suspend fun browse(folder: HttpUrl): DavListing = suspendCancellableCoroutine { result ->
        val req = Request.Builder().url(folder)
            .method("PROPFIND", DAV_PROPS)
            .header("Depth", "1")
            .header("Accept", "application/xml, text/xml")
            .build()
        // A full PROPFIND has a deadline, while progressive playback keeps a
        // per-read timeout and may correctly stream much longer than 15 seconds.
        val call = client.newCall(req)
        call.timeout().timeout(15, TimeUnit.SECONDS)
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (result.isActive) result.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val output = runCatching {
                    response.use {
                        when (it.code) {
                            207 -> Unit
                            401 -> throw DavProblem("Sign-in failed. Check the username and password.")
                            403 -> throw DavProblem("This account cannot browse the selected folder.")
                            404 -> throw DavProblem("The WebDAV folder was not found. Check the address.")
                            in 300..399 -> throw DavProblem("The server redirected. Enter its final HTTPS folder address.")
                            else -> throw DavProblem("The server did not return a WebDAV listing (HTTP ${it.code}).")
                        }
                        val body = it.body ?: throw DavProblem("The server returned an empty response.")
                        if (body.contentLength() > MAX_DAV_XML) throw DavProblem("Folder listing is too large.")
                        parseDav(folder, body.byteStream())
                    }
                }
                if (result.isActive) output.fold({ result.resume(it) }, { result.resumeWithException(it) })
            }
        })
    }
}

private data class DavProps(var title: String = "", var mime: String = "", var folder: Boolean = false)
private class DavResponse {
    var href: String = ""
    var resultCode: Int? = null
    var props: DavProps? = null
    var pendingCode: Int? = null
    var pending: DavProps? = null
}

private fun boundedDavXml(input: InputStream): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (out.size() + read > MAX_DAV_XML) throw DavProblem("Folder listing is too large.")
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

private fun davStatus(value: String): Int? =
    Regex("^HTTP/[^ ]+\\s+(\\d{3})(?:$|\\s)").find(value.trim())?.groupValues?.get(1)?.toIntOrNull()

private fun davTitle(text: String): String = text.filterNot { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
    .trim().take(DAV_NAME_LIMIT)

private fun parseDav(folder: HttpUrl, input: InputStream): DavListing {
    val bytes = boundedDavXml(input)
    // Decode as UTF-8 only, with DTDs/entities forbidden. The early ASCII check
    // happens before the parser can encounter any declaration.
    val prefixSafeText = bytes.toString(Charsets.UTF_8)
    if (prefixSafeText.contains("<!DOCTYPE", ignoreCase = true) ||
        prefixSafeText.contains("<!ENTITY", ignoreCase = true) || prefixSafeText.contains('\u0000')) {
        throw DavProblem("Unsupported declaration in WebDAV response.")
    }
    val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        setInput(ByteArrayInputStream(bytes), "UTF-8")
    }
    val result = LinkedHashMap<String, DavEntry>()
    var root = false
    var response: DavResponse? = null
    var responses = 0
    var truncated = false
    while (true) {
        val event = parser.nextToken()
        if (event == XmlPullParser.END_DOCUMENT) break
        if (event == XmlPullParser.DOCDECL || parser.depth > 20) throw DavProblem("Unsupported WebDAV response structure.")
        if (event != XmlPullParser.START_TAG && event != XmlPullParser.END_TAG) continue
        if (parser.namespace != DAV_NS) continue
        val depth = parser.depth
        if (event == XmlPullParser.START_TAG) {
            if (depth == 1) {
                if (parser.name != "multistatus") throw DavProblem("This endpoint did not return a WebDAV listing.")
                root = true
            }
            if (depth == 2 && parser.name == "response") {
                if (++responses > MAX_DAV_RESPONSES) { truncated = true; break }
                response = DavResponse()
            }
            val current = response ?: continue
            when {
                depth == 3 && parser.name == "href" -> current.href = parser.nextText()
                depth == 3 && parser.name == "status" -> current.resultCode = davStatus(parser.nextText())
                depth == 3 && parser.name == "propstat" -> { current.pending = DavProps(); current.pendingCode = null }
                depth == 4 && parser.name == "status" && current.pending != null -> current.pendingCode = davStatus(parser.nextText())
                depth == 5 && parser.name == "displayname" && current.pending != null -> current.pending?.title = parser.nextText()
                depth == 5 && parser.name == "getcontenttype" && current.pending != null -> current.pending?.mime = parser.nextText()
                depth == 6 && parser.name == "collection" && current.pending != null -> current.pending?.folder = true
            }
        } else {
            val current = response ?: continue
            if (depth == 3 && parser.name == "propstat") {
                val pending = current.pending
                if (pending != null && current.pendingCode?.let { it in 200..299 } == true) {
                    val props = current.props ?: DavProps().also { current.props = it }
                    if (pending.title.isNotBlank()) props.title = pending.title
                    if (pending.mime.isNotBlank()) props.mime = pending.mime
                    props.folder = props.folder || pending.folder
                }
                current.pending = null
                current.pendingCode = null
            }
            if (depth == 2 && parser.name == "response") {
                response = null
                if (current.resultCode?.let { it !in 200..299 } == true) continue
                val props = current.props ?: continue
                val child = proWebDavChild(folder, current.href) ?: continue
                val fallback = davSegments(child).lastOrNull().orEmpty()
                val title = davTitle(props.title).ifBlank { davTitle(fallback) }.ifBlank { if (props.folder) "Folder" else "Video" }
                val video = props.mime.trim().startsWith("video/", ignoreCase = true) || fallback.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in DAV_VIDEO_EXTENSIONS
                if (!props.folder && !video) continue
                val url = if (props.folder && !child.encodedPath.endsWith("/")) child.newBuilder().addPathSegment("").build() else child
                if (result.size >= MAX_DAV_ROWS && url.toString() !in result) { truncated = true; break }
                result[url.toString()] = DavEntry(url, title, props.folder)
            }
        }
    }
    if (!root) throw DavProblem("The server did not return a WebDAV listing.")
    return DavListing(result.values.sortedWith(compareBy<DavEntry>({ !it.folder }, { it.title.lowercase(java.util.Locale.ROOT) })), truncated)
}

private fun davError(e: Throwable): String = when (e) {
    is DavProblem -> e.detail
    is SSLException -> "The HTTPS certificate could not be verified."
    is UnknownHostException -> "The server could not be found. Check the network and hostname."
    is SocketTimeoutException, is java.io.InterruptedIOException -> "The server did not answer in time."
    is org.xmlpull.v1.XmlPullParserException -> "The server returned an unreadable WebDAV listing."
    else -> "Could not reach this WebDAV folder. Check the network and server settings."
}

/** Credentials and connection state are deliberately not saved or exported. */
@Composable
internal fun ProWebDavPanel(onDismiss: () -> Unit, onPlay: (ProWebDavPlayback) -> Unit) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var connection by remember { mutableStateOf<DavConnection?>(null) }
    var trail by remember { mutableStateOf<List<HttpUrl>>(emptyList()) }
    var listing by remember { mutableStateOf<DavListing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun browse(access: DavConnection, destination: List<HttpUrl>) {
        if (running || destination.isEmpty()) return
        running = true
        error = null
        job = scope.launch {
            try {
                val found = access.browse(destination.last())
                connection = access
                trail = destination
                listing = found
                password = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = davError(e)
            } finally {
                running = false
            }
        }
    }

    AlertDialog(onDismissRequest = onDismiss, title = { Text("WebDAV source") }, text = {
        val access = connection
        val scroll = if (access == null) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(Modifier.heightIn(max = 480.dp).then(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (access == null) {
                Text("Open a private HTTPS WebDAV folder. Credentials stay in this session and are not saved.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(input, { if (it.length <= 2048) input = it }, Modifier.fillMaxWidth(), enabled = !running,
                    singleLine = true, label = { Text("HTTPS folder URL") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(username, { if (it.length <= 160) username = it }, Modifier.fillMaxWidth(), enabled = !running,
                    singleLine = true, label = { Text("Username (optional)") })
                OutlinedTextField(password, { if (it.length <= 512) password = it }, Modifier.fillMaxWidth(), enabled = !running,
                    singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            } else {
                Text(davTitle(davSegments(trail.last()).lastOrNull().orEmpty()).ifBlank { "Source root" },
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = trail.size > 1 && !running, onClick = { browse(access, trail.dropLast(1)) }) { Text("Up") }
                    TextButton(enabled = !running, onClick = { browse(access, trail) }) { Text("Refresh") }
                    TextButton(enabled = !running, onClick = {
                        connection = null; trail = emptyList(); listing = null; error = null
                    }) { Text("Disconnect") }
                }
                val shown = listing
                if (shown?.truncated == true) Text("Showing a limited listing. Try a smaller folder.", style = MaterialTheme.typography.bodySmall)
                if (shown?.entries.orEmpty().isEmpty()) Text("No videos or subfolders found.", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(shown?.entries.orEmpty(), key = { it.url.toString() }) { entry ->
                        TextButton(modifier = Modifier.fillMaxWidth(), enabled = !running, onClick = {
                            if (entry.folder) {
                                if (trail.size >= 32) error = "Maximum folder depth reached. Open this folder as a new source."
                                else browse(access, trail + entry.url)
                            } else onPlay(access.playback(entry))
                        }) {
                            Text((if (entry.folder) "Folder · " else "Play · ") + entry.title,
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            if (running) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton(onClick = { job?.cancel() }) { Text("Cancel request") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }, confirmButton = {
        if (connection == null) Button(enabled = !running, onClick = {
            val root = proWebDavRoot(input)
            val user = username.trim()
            if (root == null) error = "Enter a valid HTTPS folder address without URL credentials or parameters."
            else if (user.contains(':') || user.any { it.isISOControl() } || password.any { it.isISOControl() } ||
                (user.isEmpty() && password.isNotEmpty())) error = "Enter a valid username and password."
            else {
                val header = if (user.isEmpty()) null else Credentials.basic(user, password, Charsets.UTF_8)
                browse(DavConnection(root, header), listOf(root))
            }
        }) { Text("Test and browse") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}
