package com.lumina.player

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class ProLibraryMedia(
    val id: String,
    val uri: Uri?,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val playedAtMs: Long?,
    val favorite: Boolean,
    val complete: Boolean,
) {
    val resumeMs: Long get() = positionMs.takeIf { !complete && it >= 3000 } ?: 0
}
internal data class ProLibraryPlaylist(val id: String, val name: String, val items: List<ProLibraryMedia>)
internal data class ProLibrarySnapshot(
    val history: List<ProLibraryMedia>,
    val favorites: List<ProLibraryMedia>,
    val playlists: List<ProLibraryPlaylist>,
)

/** One owned instance, passed to the library and playback layer. No UI thread database access. */
internal class ProLibraryStore(context: Context) {
    private val db = object : SQLiteOpenHelper(context.applicationContext, "lumina-library.db", null, 1) {
        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            db.setForeignKeyConstraintsEnabled(true)
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""CREATE TABLE media (
                id TEXT PRIMARY KEY, title TEXT NOT NULL, uri_local TEXT, uri_encrypted BLOB,
                position INTEGER NOT NULL DEFAULT 0, duration INTEGER NOT NULL DEFAULT 0,
                last_played INTEGER, complete INTEGER NOT NULL DEFAULT 0,
                favorite INTEGER NOT NULL DEFAULT 0 CHECK(favorite IN(0,1))
            )""")
            db.execSQL("CREATE INDEX media_played ON media(last_played DESC)")
            db.execSQL("CREATE INDEX media_favorite ON media(favorite, title)")
            db.execSQL("""CREATE TABLE playlist (
                id TEXT PRIMARY KEY, name TEXT NOT NULL, created INTEGER NOT NULL
            )""")
            db.execSQL("""CREATE TABLE playlist_item (
                id TEXT PRIMARY KEY, playlist_id TEXT NOT NULL REFERENCES playlist(id) ON DELETE CASCADE,
                media_id TEXT NOT NULL REFERENCES media(id), rank INTEGER NOT NULL
            )""")
            db.execSQL("CREATE INDEX playlist_item_order ON playlist_item(playlist_id, rank)")
            db.execSQL("""CREATE TABLE history (
                id TEXT PRIMARY KEY, media_id TEXT NOT NULL REFERENCES media(id),
                played_at INTEGER NOT NULL, position INTEGER NOT NULL,
                duration INTEGER NOT NULL, complete INTEGER NOT NULL
            )""")
            db.execSQL("CREATE INDEX history_played ON history(played_at DESC)")
            db.execSQL("CREATE INDEX history_media ON history(media_id, played_at DESC)")
            db.execSQL("CREATE TABLE migration (id TEXT PRIMARY KEY)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("Missing Lumina library migration from $oldVersion to $newVersion")
        }
    }

    private fun identifier(uri: Uri): String = MessageDigest.getInstance("SHA-256")
        .digest(uri.normalizeScheme().toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun hasNetwork(uri: Uri): Boolean =
        uri.scheme?.lowercase() in setOf("http", "https", "rtsp", "smb", "webdav", "ftp", "ftps")

    private val keyLock = Any()
    private fun secretKey(): SecretKey = synchronized(keyLock) {
        val alias = "lumina_library_url_v1"
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    private fun seal(value: String, id: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        return cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
    }

    private fun unseal(value: ByteArray, id: String): String? = runCatching {
        require(value.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, value.copyOf(12)))
        }
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        cipher.doFinal(value, 12, value.size - 12).toString(Charsets.UTF_8)
    }.getOrNull()

    private fun SQLiteDatabase.mediaId(uri: Uri, title: String): String {
        val id = identifier(uri)
        if (rawQuery("SELECT 1 FROM media WHERE id=?", arrayOf(id)).use { it.moveToFirst() }) return id
        val network = hasNetwork(uri)
        val safeTitle = if (network) uri.host ?: "Network stream" else title.take(250).ifBlank { "Video" }
        val values = ContentValues().apply {
            put("id", id)
            put("title", safeTitle)
            if (network) put("uri_encrypted", seal(uri.toString(), id)) else put("uri_local", uri.toString())
        }
        insertWithOnConflict("media", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        return id
    }

    private suspend fun <T> read(block: SQLiteDatabase.() -> T): T =
        withContext(Dispatchers.IO) { db.readableDatabase.block() }

    private suspend fun <T> write(block: SQLiteDatabase.() -> T): T = withContext(Dispatchers.IO) {
        val connection = db.writableDatabase
        connection.beginTransaction()
        try {
            connection.block().also { connection.setTransactionSuccessful() }
        } finally {
            connection.endTransaction()
        }
    }

    suspend fun migrateLegacy(prefs: SharedPreferences) = write {
        if (rawQuery("SELECT 1 FROM migration WHERE id='legacy_resume'", null).use { it.moveToFirst() }) return@write
        val uri = prefs.getString("recent_uri", null)?.let(Uri::parse)
        val position = prefs.getLong("recent_position", 0)
        val duration = prefs.getLong("recent_duration", 0)
        if (uri?.scheme == "content" && duration > 0 && position in 0..duration) {
            val id = mediaId(uri, prefs.getString("recent_title", "Video") ?: "Video")
            rawQuery("SELECT last_played FROM media WHERE id=?", arrayOf(id)).use {
                if (it.moveToFirst() && it.isNull(0)) {
                    applyCheckpoint(id, position, duration, System.currentTimeMillis(), "legacy-$id")
                }
            }
        }
        execSQL("INSERT INTO migration(id) VALUES('legacy_resume')")
    }

    suspend fun record(uri: Uri, title: String, positionMs: Long, durationMs: Long, sessionId: String? = null,
                       atMs: Long = System.currentTimeMillis()) {
        if (durationMs <= 0 || positionMs < 0 || !(uri.scheme == "content" || uri.scheme == "file" || hasNetwork(uri))) return
        write {
            val id = mediaId(uri, title)
            val existing = rawQuery("SELECT last_played FROM media WHERE id=?", arrayOf(id)).use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
            }
            if (atMs < existing) return@write
            val historyId = sessionId?.let { "$id:$it" } ?: rawQuery(
                "SELECT id FROM history WHERE media_id=? AND played_at>=? ORDER BY played_at DESC LIMIT 1",
                arrayOf(id, (atMs - 30 * 60 * 1000L).toString())
            ).use { if (it.moveToFirst()) it.getString(0) else UUID.randomUUID().toString() }
            applyCheckpoint(id, positionMs.coerceAtMost(durationMs), durationMs, atMs, historyId)
        }
    }

    private fun SQLiteDatabase.applyCheckpoint(id: String, position: Long, duration: Long, at: Long, historyId: String) {
        val complete = position > 0 && duration - position <= 2000
        update("media", ContentValues().apply {
            put("position", position); put("duration", duration); put("last_played", at); put("complete", if (complete) 1 else 0)
        }, "id=?", arrayOf(id))
        insertWithOnConflict("history", null, ContentValues().apply {
            put("id", historyId); put("media_id", id); put("played_at", at)
            put("position", position); put("duration", duration); put("complete", if (complete) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        delete("history", "played_at<?", arrayOf((at - 90 * 24 * 60 * 60 * 1000L).toString()))
    }

    suspend fun resume(uri: Uri): Long = read {
        rawQuery("SELECT position,complete FROM media WHERE id=?", arrayOf(identifier(uri))).use {
            if (it.moveToFirst() && it.getInt(1) == 0 && it.getLong(0) >= 3000) it.getLong(0) else 0L
        }
    }

    suspend fun toggleFavorite(uri: Uri, title: String): Boolean = write {
        val id = mediaId(uri, title)
        execSQL("UPDATE media SET favorite=1-favorite WHERE id=?", arrayOf(id))
        rawQuery("SELECT favorite FROM media WHERE id=?", arrayOf(id)).use { it.moveToFirst() && it.getInt(0) != 0 }
    }

    suspend fun clearHistory() = write { delete("history", null, null); Unit }
    suspend fun removeHistory(mediaId: String) = write { delete("history", "media_id=?", arrayOf(mediaId)); Unit }
    suspend fun markUnwatched(mediaId: String) = write {
        execSQL("UPDATE media SET position=0, complete=0 WHERE id=?", arrayOf(mediaId))
        execSQL("UPDATE history SET position=0, complete=0 WHERE media_id=?", arrayOf(mediaId))
    }

    private fun SQLiteDatabase.newPlaylist(name: String): String {
        val id = UUID.randomUUID().toString()
        val normalized = name.trim()
        require(normalized.length in 1..80)
        execSQL("INSERT INTO playlist(id,name,created) VALUES(?,?,?)", arrayOf(id, normalized, System.currentTimeMillis()))
        return id
    }

    suspend fun createPlaylist(name: String): String = write { newPlaylist(name) }

    suspend fun createImportedPlaylist(name: String, entries: List<Pair<Uri, String>>): String = write {
        require(entries.size in 1..5000)
        val id = newPlaylist(name)
        entries.forEachIndexed { rank, (uri, title) ->
            check(hasNetwork(uri))
            val mediaId = mediaId(uri, title)
            execSQL("INSERT INTO playlist_item(id,playlist_id,media_id,rank) VALUES(?,?,?,?)",
                arrayOf(UUID.randomUUID().toString(), id, mediaId, rank))
        }
        id
    }
    suspend fun renamePlaylist(id: String, name: String) = write {
        val normalized = name.trim()
        require(normalized.length in 1..80)
        execSQL("UPDATE playlist SET name=? WHERE id=?", arrayOf(normalized, id))
    }
    suspend fun removePlaylist(id: String) = write { delete("playlist", "id=?", arrayOf(id)); Unit }

    suspend fun addToPlaylist(playlistId: String, uri: Uri, title: String): Boolean = write {
        val rank = rawQuery("SELECT COALESCE(MAX(rank),-1)+1, COUNT(*) FROM playlist_item WHERE playlist_id=?", arrayOf(playlistId)).use {
            it.moveToFirst()
            if (it.getInt(1) >= 5000) return@write false
            it.getInt(0)
        }
        val mediaId = mediaId(uri, title)
        // Keep repeat entries distinct; the caller can add the same video deliberately.
        execSQL("INSERT INTO playlist_item(id,playlist_id,media_id,rank) VALUES(?,?,?,?)",
            arrayOf(UUID.randomUUID().toString(), playlistId, mediaId, rank))
        true
    }
    private fun SQLiteDatabase.orderFor(playlistId: String): List<Pair<String, Int>> =
        rawQuery("SELECT id, rank FROM playlist_item WHERE playlist_id=? ORDER BY rank,id", arrayOf(playlistId))
            .use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0) to rows.getInt(1)) } }

    suspend fun movePlaylistItem(playlistId: String, index: Int, direction: Int) = write {
        val ids = orderFor(playlistId)
        val target = index + direction
        if (index in ids.indices && target in ids.indices && direction in listOf(-1, 1)) {
            val (first, firstRank) = ids[index]
            val (second, secondRank) = ids[target]
            execSQL("UPDATE playlist_item SET rank=? WHERE id=?", arrayOf(secondRank, first))
            execSQL("UPDATE playlist_item SET rank=? WHERE id=?", arrayOf(firstRank, second))
        }
    }
    suspend fun removePlaylistItem(playlistId: String, index: Int) = write {
        orderFor(playlistId).getOrNull(index)?.let { delete("playlist_item", "id=?", arrayOf(it.first)) }
        Unit
    }

    private fun Cursor.asMedia(): ProLibraryMedia {
        val id = getString(getColumnIndexOrThrow("id"))
        val local = getColumnIndexOrThrow("uri_local")
        val encrypted = getColumnIndexOrThrow("uri_encrypted")
        val ref = when {
            !isNull(local) -> getString(local)
            !isNull(encrypted) -> unseal(getBlob(encrypted), id)
            else -> null
        }
        val last = getColumnIndexOrThrow("last_played")
        return ProLibraryMedia(id, ref?.let(Uri::parse), getString(getColumnIndexOrThrow("title")),
            getLong(getColumnIndexOrThrow("position")), getLong(getColumnIndexOrThrow("duration")),
            if (isNull(last)) null else getLong(last), getInt(getColumnIndexOrThrow("favorite")) != 0,
            getInt(getColumnIndexOrThrow("complete")) != 0)
    }

    private fun SQLiteDatabase.mediaRows(sql: String, args: Array<String>? = null): List<ProLibraryMedia> =
        rawQuery(sql, args).use { rows ->
            buildList {
                val resolved = mutableMapOf<String, ProLibraryMedia>()
                while (rows.moveToNext()) {
                    val id = rows.getString(rows.getColumnIndexOrThrow("id"))
                    add(resolved.getOrPut(id) { rows.asMedia() })
                }
            }
        }

    suspend fun snapshot(): ProLibrarySnapshot = read {
        val history = mediaRows("""SELECT m.*, MAX(h.played_at) AS recent_t FROM media m
            JOIN history h ON h.media_id=m.id WHERE h.played_at>=?
            GROUP BY m.id ORDER BY recent_t DESC LIMIT 500""",
            arrayOf((System.currentTimeMillis() - 90 * 24 * 60 * 60 * 1000L).toString()))
        val favorites = mediaRows("SELECT * FROM media WHERE favorite=1 ORDER BY title COLLATE NOCASE,id")
        val names = rawQuery("SELECT id,name FROM playlist ORDER BY created DESC,id", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1)) }
        }
        val playlists = names.map { (id, name) -> ProLibraryPlaylist(id, name,
            mediaRows("""SELECT m.* FROM playlist_item p JOIN media m ON m.id=p.media_id
                    WHERE p.playlist_id=? ORDER BY p.rank,p.id""", arrayOf(id))) }
        ProLibrarySnapshot(history, favorites, playlists)
    }
}
