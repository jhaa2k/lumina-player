package com.lumina.player

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.net.ProtocolException
import java.net.URI
import java.net.UnknownHostException
import java.security.KeyStore
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLException
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val NET_PREFS = "lumina_network_v1"
private const val NET_KEY_ALIAS = "lumina-network-history-aes-v1"
private const val NET_HISTORY_LIMIT = 30
private const val NET_FAVORITE_LIMIT = 50

internal data class ProNetworkAddress(val uri: URI) {
    val secure: Boolean get() = uri.scheme.equals("https", ignoreCase = true)
    val rtsp: Boolean get() = uri.scheme.equals("rtsp", ignoreCase = true)
    val displayHost: String get() {
        val host = uri.host
        return if (uri.port == -1) host else "$host:${uri.port}"
    }
    // A query or fragment can be a short-lived signed credential. Play it, never remember it.
    val rememberable get() = secure && uri.rawQuery == null && uri.rawFragment == null
    val playbackUri get() = Uri.parse(uri.toASCIIString()).normalizeScheme()
}

internal fun proNetworkParse(raw: String): ProNetworkAddress? {
    val value = raw.trim()
    if (value.isEmpty() || value.length > 4096 || value.any { it.isISOControl() || it == '\\' }) return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (uri.isOpaque || uri.scheme?.lowercase(Locale.ROOT) !in setOf("https", "http", "rtsp") ||
        uri.host.isNullOrBlank() || uri.rawUserInfo != null ||
        (uri.port !in 1..65535 && uri.port != -1) || uri.rawAuthority?.endsWith(":") == true) return null
    return ProNetworkAddress(uri)
}

internal enum class ProNetworkBuffer(
    val label: String,
    val start: Int,
    val min: Int,
    val max: Int,
    val rebuffer: Int
) {
    AUTO("Auto", 2500, 10000, 40000, 3500),
    LOW("Low · 2 s startup", 2000, 4000, 12000, 3000),
    MEDIUM("Medium · 5 s startup", 5000, 10000, 30000, 7500),
    HIGH("High · 10 s startup", 10000, 20000, 60000, 15000);
}

private fun proNetworkPrefs(context: Context) = context.applicationContext.getSharedPreferences(NET_PREFS, Context.MODE_PRIVATE)
private fun proNetworkBuffer(context: Context): ProNetworkBuffer =
    runCatching { ProNetworkBuffer.valueOf(proNetworkPrefs(context).getString("buffer", null).orEmpty()) }
        .getOrDefault(ProNetworkBuffer.AUTO)

internal fun proNetworkRetryDelay(replyCode: Int?, transientFailure: Boolean, errorCount: Int, enabled: Boolean): Long? {
    if (!enabled || errorCount !in 1..3 || !transientFailure) return null
    if (replyCode != null && replyCode != 408 && replyCode !in 500..599) return null
    return 1000L shl (errorCount - 1)
}

private class ProNetworkRetryPolicy(private val enabled: Boolean) : DefaultLoadErrorHandlingPolicy(3) {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val failure = info.exception
        // Retain Media3's fatal parser/unsupported-content exclusions.
        if (super.getRetryDelayMsFor(info) == C.TIME_UNSET) return C.TIME_UNSET
        val response = (failure as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        val fatal = generateSequence<Throwable>(failure) { it.cause }.take(12).any {
            it is SSLException || it is UnknownHostException || it is ProtocolException ||
                it is java.io.FileNotFoundException || it is androidx.media3.common.ParserException
        }
        return proNetworkRetryDelay(response, !fatal, info.errorCount, enabled)
            ?.let { it + Random.nextLong(0L, 251L) } ?: C.TIME_UNSET
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun proNetworkConfigure(builder: ExoPlayer.Builder, context: Context, uri: Uri): ExoPlayer.Builder {
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme == "rtsp") return builder.setMediaSourceFactory(
        RtspMediaSource.Factory().setForceUseRtpTcp(true).setTimeoutMs(10_000L)
    )
    if (scheme !in setOf("http", "https")) return builder
    val buffer = proNetworkBuffer(context)
    val http = DefaultHttpDataSource.Factory()
        .setConnectTimeoutMs(10000)
        .setReadTimeoutMs(20000)
        .setAllowCrossProtocolRedirects(false)
    val source = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http))
        .setLoadErrorHandlingPolicy(ProNetworkRetryPolicy(proNetworkPrefs(context).getBoolean("retry", true)))
    return builder
        .setLoadControl(DefaultLoadControl.Builder()
            .setBufferDurationsMs(buffer.min, buffer.max, buffer.start, buffer.rebuffer)
            .setTargetBufferBytes(48 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build())
        .setMediaSourceFactory(source)
}

private data class ProNetworkEntry(val url: String, val timestamp: Long, val favorite: Boolean)
private enum class ProNetworkWrite { DONE, FULL, FAILED }
private object ProNetworkStore {
    private fun key(): SecretKey? {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keystore.getKey(NET_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        // The first encrypted write will generate a fresh device key; no plaintext fallback.
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(NET_KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private fun read(context: Context): List<ProNetworkEntry> {
        val encoded = proNetworkPrefs(context).getString("entries_gcm", null) ?: return emptyList()
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        check(payload.size >= 30 && payload[0].toInt() == 1)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, checkNotNull(key()), GCMParameterSpec(128, payload.copyOfRange(1, 13)))
        cipher.updateAAD(NET_PREFS.toByteArray(Charsets.UTF_8))
        val data = JSONArray(cipher.doFinal(payload, 13, payload.size - 13).toString(Charsets.UTF_8))
        return (0 until data.length()).mapNotNull { index ->
            val row = data.optJSONObject(index) ?: return@mapNotNull null
            val url = row.optString("url")
            if (proNetworkParse(url)?.rememberable != true) null
            else ProNetworkEntry(url, row.optLong("playedAt"), row.optBoolean("favorite"))
        }
    }

    private fun write(context: Context, entries: List<ProNetworkEntry>): Boolean {
        val favorite = entries.filter { it.favorite }
        val recent = entries.filter { !it.favorite && it.timestamp > 0 }.sortedByDescending { it.timestamp }.take(NET_HISTORY_LIMIT)
        val content = JSONArray()
        (favorite + recent).forEach { item ->
            content.put(JSONObject().put("url", item.url).put("playedAt", item.timestamp).put("favorite", item.favorite))
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, checkNotNull(key()))
        cipher.updateAAD(NET_PREFS.toByteArray(Charsets.UTF_8))
        check(cipher.iv.size == 12)
        val encrypted = byteArrayOf(1) + cipher.iv + cipher.doFinal(content.toString().toByteArray(Charsets.UTF_8))
        return proNetworkPrefs(context).edit().putString("entries_gcm", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()
    }

    @Synchronized
    fun entries(context: Context): List<ProNetworkEntry>? = runCatching { read(context) }.getOrNull()

    @Synchronized
    fun update(context: Context, address: ProNetworkAddress, favorite: Boolean? = null): ProNetworkWrite {
        if (!address.rememberable) return ProNetworkWrite.FAILED
        return runCatching {
            val url = address.playbackUri.toString()
            val rows = read(context)
            val prior = rows.firstOrNull { it.url == url }
            if (favorite == true && prior?.favorite != true && rows.count { it.favorite } >= NET_FAVORITE_LIMIT) {
                ProNetworkWrite.FULL
            } else {
                val now = System.currentTimeMillis()
                val next = ProNetworkEntry(
                    url, if (favorite == null && (prior == null || now - prior.timestamp > 30_000L)) now else prior?.timestamp ?: 0L,
                    favorite ?: prior?.favorite ?: false
                )
                if (next == prior || write(context, rows.filterNot { it.url == url } + next)) ProNetworkWrite.DONE
                else ProNetworkWrite.FAILED
            }
        }.getOrDefault(ProNetworkWrite.FAILED)
    }

    @Synchronized
    fun clearRecent(context: Context): Boolean = runCatching {
        write(context, read(context).filter { it.favorite }.map { it.copy(timestamp = 0L) })
    }.getOrDefault(false)
}

suspend fun proNetworkRememberPlayback(context: Context, uri: Uri, incognito: Boolean = false) {
    if (incognito || !proNetworkPrefs(context).getBoolean("history", true)) return
    val address = proNetworkParse(uri.toString()) ?: return
    if (address.rememberable) withContext(Dispatchers.IO) { ProNetworkStore.update(context.applicationContext, address) }
}

@Composable
fun ProNetworkDialog(onDismiss: () -> Unit, onPlay: (Uri) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val settings = remember(context) { proNetworkPrefs(context) }
    // Do not save a raw signed URL in a process-state Bundle.
    var input by remember { mutableStateOf("") }
    var attempted by remember { mutableStateOf(false) }
    var buffer by remember { mutableStateOf(proNetworkBuffer(context)) }
    var retry by remember { mutableStateOf(settings.getBoolean("retry", true)) }
    var history by remember { mutableStateOf(settings.getBoolean("history", true)) }
    var menuOpen by remember { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf(emptyList<ProNetworkEntry>()) }
    var storeError by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val address = remember(input) { proNetworkParse(input) }
    suspend fun refresh() {
        val result = withContext(Dispatchers.IO) { ProNetworkStore.entries(context) }
        entries = result.orEmpty()
        storeError = result == null
    }
    LaunchedEffect(context) { refresh() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open stream") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { if (it.length <= 4096) input = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    label = { Text("Video URL") },
                    placeholder = { Text("https://example.com/video.mp4") },
                    isError = attempted && address == null,
                    supportingText = {
                        Text(when {
                            attempted && address == null -> "Enter an HTTP, HTTPS, or RTSP URL without a username or password."
                            address?.rtsp == true -> "RTSP uses TCP and is not encrypted. Play only if you trust this source. This URL won’t be saved."
                            address?.secure == false -> "HTTP is not encrypted. Play only if you trust this source. This URL won't be saved."
                            address?.rememberable == false -> "Links with query details aren't saved. Copy it securely if you need it again."
                            else -> "HTTP(S) video, HLS, DASH, or RTSP"
                        })
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (address?.rememberable == true) {
                    val isFavorite = entries.any { it.url == address.playbackUri.toString() && it.favorite }
                    TextButton(onClick = {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { ProNetworkStore.update(context, address, !isFavorite) }
                            notice = when (result) {
                                ProNetworkWrite.DONE -> if (isFavorite) "Favorite removed." else "Favorite saved."
                                ProNetworkWrite.FULL -> "You have 50 favorites. Remove one first."
                                ProNetworkWrite.FAILED -> "Could not save the favorite securely."
                            }
                            refresh()
                        }
                    }) { Text(if (isFavorite) "Remove favorite" else "Save favorite") }
                }
                if (storeError) Text("Saved links could not be opened securely on this device. Streaming still works.",
                    style = MaterialTheme.typography.bodySmall)
                notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                val favorites = entries.filter { it.favorite }
                val recent = entries.filter { it.timestamp > 0 }.sortedByDescending { it.timestamp }.take(NET_HISTORY_LIMIT)
                if (favorites.isNotEmpty()) {
                    Text("Favorites", style = MaterialTheme.typography.titleSmall)
                    favorites.forEach { entry -> ProNetworkEntryButton(entry) { input = entry.url } }
                }
                if (recent.isNotEmpty()) {
                    Text("Recent streams", style = MaterialTheme.typography.titleSmall)
                    recent.forEach { entry -> ProNetworkEntryButton(entry) { input = entry.url } }
                }
                HorizontalDivider()
                TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide stream settings" else "Stream settings") }
                if (advanced) {
                    TextButton(onClick = { menuOpen = true }) { Text("Buffer: ${buffer.label}") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        ProNetworkBuffer.values().forEach { option ->
                            DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                buffer = option
                                menuOpen = false
                                settings.edit().putString("buffer", option.name).apply()
                            })
                        }
                    }
                    Text("Buffer changes apply when you open the next stream.", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Retry temporary errors", Modifier.weight(1f))
                        Switch(checked = retry, onCheckedChange = { retry = it; settings.edit().putBoolean("retry", it).apply() })
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Remember secure streams", Modifier.weight(1f))
                        Switch(checked = history, onCheckedChange = { history = it; settings.edit().putBoolean("history", it).apply() })
                    }
                    if (recent.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear recent streams") }
                }
            }
        },
        confirmButton = { Button(onClick = {
            attempted = true
            address?.let { onPlay(it.playbackUri) }
        }) { Text("Play") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear recent streams?") },
        text = { Text("Favorites stay saved.") },
        confirmButton = { TextButton(onClick = {
            confirmClear = false
            scope.launch {
                val cleared = withContext(Dispatchers.IO) { ProNetworkStore.clearRecent(context) }
                notice = if (cleared) "Recent streams cleared." else "Could not clear recent streams."
                refresh()
            }
        }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
}

@Composable
private fun ProNetworkEntryButton(entry: ProNetworkEntry, onClick: () -> Unit) {
    val address = remember(entry.url) { proNetworkParse(entry.url) } ?: return
    // A secret can be in a URL path, too; don't render paths in a history list.
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(address.displayHost, style = MaterialTheme.typography.bodyMedium)
            if (entry.timestamp > 0) Text(
                remember(entry.timestamp) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.timestamp)) },
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
