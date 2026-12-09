package com.lumina.player

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale

internal object ProLibraryM3u {
    private const val maxBytes = 2 * 1024 * 1024
    private const val maxItems = 5000
    private val publicSchemes = setOf("https", "http", "rtsp")
    private val localSuffixes = listOf(".localhost", ".local", ".lan", ".internal", ".home", ".onion", ".test", ".invalid", ".example", ".arpa", ".nip.io", ".sslip.io", ".xip.io", ".localtest.me", ".lvh.me", ".traefik.me")
    private val sensitivePath = Regex("(?i)(?:token|secret|signatur|session|apikey|access.key|credential|auth(?:orization)?)[=/]")
    internal data class Import(val entries: List<Pair<Uri, String>>, val skipped: Int)
    internal data class Export(val text: String, val included: Int, val skipped: Int)

    /**
     * Conservative sharing gate. Reject all query strings, userinfo, IP literals,
     * local/special hostnames, fragments and known credential-bearing paths.
     * No resolver or server is contacted. A domain name alone is not proof of access.
     */
    private fun shareable(raw: String): URI? {
        if (raw.length !in 1..4096 || raw.any { it.isISOControl() || it.isWhitespace() }) return null
        val parsed = runCatching { URI(raw) }.getOrNull() ?: return null
        val host = parsed.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
        val path = parsed.path ?: return null
        if (parsed.scheme?.lowercase(Locale.ROOT) !in publicSchemes ||
            parsed.rawUserInfo != null || parsed.rawQuery != null || parsed.rawFragment != null ||
            parsed.port !in -1..65535 || parsed.port == 0 ||
            '.' !in host || !host.any { it in 'a'..'z' } || ':' in host ||
            localSuffixes.any { host.endsWith(it) } ||
            path.any { it.isISOControl() } || sensitivePath.containsMatchIn(path) ||
            path.split('/').any { it.length > 40 && it.all { ch -> ch.isLetterOrDigit() || ch in "-_" } }
        ) return null
        return parsed
    }

    fun parse(text: String): Import {
        require(text.toByteArray(Charsets.UTF_8).size <= maxBytes) { "M3U file exceeds 2 MiB." }
        val accepted = ArrayList<Pair<Uri, String>>()
        var skipped = 0
        var title: String? = null
        text.removePrefix("\uFEFF").lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                title = line.substringAfter(',', "").filterNot { it.isISOControl() }.trim().take(200).takeIf { it.isNotBlank() }
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                val parsed = shareable(line)
                if (parsed == null || accepted.size >= maxItems) skipped++
                else accepted += Uri.parse(parsed.toASCIIString()) to (title ?: parsed.host)
                title = null
            }
        }
        return Import(accepted, skipped)
    }

    fun prepare(playlist: ProLibraryPlaylist): Export {
        var included = 0
        var bytes = 8 // "#EXTM3U" and newline.
        val text = buildString {
            appendLine("#EXTM3U")
            for (item in playlist.items) {
                val link = item.uri?.toString()?.let(::shareable) ?: continue
                val row = "#EXTINF:-1,${link.host}\n${link.toASCIIString()}\n"
                val size = row.toByteArray(Charsets.UTF_8).size
                if (bytes + size > maxBytes) continue
                append(row)
                bytes += size
                included++
            }
        }
        return Export(text, included, playlist.items.size - included)
    }

    suspend fun read(context: Context, uri: Uri): Import = withContext(Dispatchers.IO) {
        val source = context.contentResolver.openInputStream(uri) ?: error("The playlist couldn’t be opened.")
        val bytes = source.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                require(total <= maxBytes) { "M3U file exceeds 2 MiB." }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
        val decoded = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        parse(decoded)
    }

    suspend fun write(context: Context, uri: Uri, export: Export) = withContext(Dispatchers.IO) {
        require(export.included > 0)
        val bytes = export.text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxBytes)
        checkNotNull(context.contentResolver.openOutputStream(uri, "w")) { "Unable to open destination" }.use {
            it.write(bytes)
        }
    }
}
