package com.lumina.player

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private const val maxSubtitleFontBytes = 10 * 1024 * 1024
private fun fontLocation(context: Context) = File(context.filesDir, "lumina-subtitle-font.otf")

internal suspend fun importLuminaSubtitleFont(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    val target = fontLocation(context)
    val temporary = File.createTempFile("subtitle-font-", ".tmp", context.filesDir)
    try {
        val resolver = context.contentResolver
        resolver.openInputStream(uri)?.use { input ->
            temporary.outputStream().use { output ->
                val bytes = ByteArray(65_536)
                var total = 0
                while (true) {
                    val read = input.read(bytes)
                    if (read < 0) break
                    total += read
                    require(total <= maxSubtitleFontBytes) { "Font is larger than 10 MB" }
                    output.write(bytes, 0, read)
                }
            }
        } ?: throw IOException("Font could not be opened")
        val signature = temporary.inputStream().use { stream -> ByteArray(4).also { if (stream.read(it) != 4) throw IOException("Invalid font") } }
        require(signature.contentEquals(byteArrayOf(0,1,0,0)) ||
            signature.contentEquals("OTTO".toByteArray()) || signature.contentEquals("true".toByteArray())) { "Choose a valid TTF or OTF font" }
        Typeface.createFromFile(temporary)
        check(temporary.renameTo(target)) { "Could not save the font" }
        val name = runCatching { resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0)?.take(100) else null } }.getOrNull() ?: "Custom font"
        context.getSharedPreferences("lumina_subtitle_tools", Context.MODE_PRIVATE).edit()
            .putString("custom_font_name", name).putLong("custom_font_generation", System.currentTimeMillis()).apply()
        name
    } finally { temporary.delete() }
}

@Composable
internal fun rememberLuminaSubtitleTypeface(selected: String): Typeface? {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences("lumina_subtitle_tools", Context.MODE_PRIVATE) }
    var generation by remember { mutableLongStateOf(prefs.getLong("custom_font_generation", 0)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "custom_font_generation") generation = prefs.getLong(key, 0)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val face by produceState<Typeface?>(null, selected, generation) {
        value = if (selected == "Custom") withContext(Dispatchers.IO) {
            runCatching { Typeface.createFromFile(fontLocation(context)) }.getOrNull()
        } else null
    }
    return if (selected == "Custom") face else null
}
