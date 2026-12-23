package com.melopair.app.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import com.melopair.app.model.Track
import com.melopair.app.taste.MatchedTasteItem
import com.melopair.app.taste.RawTasteItem
import com.melopair.app.taste.TasteImportJob
import com.melopair.app.taste.TasteImportStatus
import com.melopair.app.taste.TasteMatchStatus
import com.melopair.app.taste.TasteProfile
import com.melopair.app.taste.TasteReviewItem
import com.melopair.app.taste.TasteSignal
import com.melopair.app.taste.TasteSourceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Entity representing a user-favorited track.
 */
data class LikedTrackEntity(
    val id: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val durationString: String,
    val thumbnail: String,
    val addedAt: Long = System.currentTimeMillis()
) {
    fun toTrack(): Track = Track(
        id = id,
        videoId = videoId,
        title = title,
        artist = artist,
        durationSec = durationSec,
        durationString = durationString,
        thumbnail = thumbnail,
        artwork = thumbnail,
        isSong = true
    )

    companion object {
        fun fromTrack(track: Track): LikedTrackEntity = LikedTrackEntity(
            id = track.effectiveId,
            videoId = track.effectiveId,
            title = track.title,
            artist = track.artist,
            durationSec = track.durationSec,
            durationString = track.durationString,
            thumbnail = track.effectiveArtwork
        )
    }
}

/**
 * Entity representing play history.
 */
data class HistoryEntity(
    val id: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val durationString: String,
    val thumbnail: String,
    val playedAt: Long = System.currentTimeMillis(),
    val playCount: Int = 1
) {
    fun toTrack(): Track = Track(
        id = id,
        videoId = videoId,
        title = title,
        artist = artist,
        durationSec = durationSec,
        durationString = durationString,
        thumbnail = thumbnail,
        artwork = thumbnail,
        isSong = true
    )
}

/**
 * Entity representing downloaded offline audio files.
 */
data class OfflineTrackEntity(
    val id: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val durationString: String,
    val thumbnail: String,
    val localFilePath: String,
    val fileSize: Long,
    val downloadedAt: Long = System.currentTimeMillis()
) {
    fun toTrack(): Track = Track(
        id = id,
        videoId = videoId,
        title = title,
        artist = artist,
        durationSec = durationSec,
        durationString = durationString,
        thumbnail = thumbnail,
        artwork = thumbnail,
        localUri = localFilePath,
        isSong = true
    )
}

/**
 * Entity representing user-created playlists.
 */
data class PlaylistEntity(
    val id: String,
    val name: String,
    val trackCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Native, persistent SQLite Database for MeloPair Android.
 * Replaces volatile WebView localStorage with 100% crash-safe, native disk storage.
 * Works seamlessly across Android 7.0–16 without KSP compiler version incompatibilities.
 */
class MeloPairDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val TAG = "MeloPairDatabase"
        const val DB_NAME = "melopair_native.db"
        // v2: Bring Your Taste import tables.
        const val DB_VERSION = 2

        @Volatile
        private var instance: MeloPairDatabase? = null

        fun getInstance(context: Context): MeloPairDatabase {
            return instance ?: synchronized(this) {
                instance ?: MeloPairDatabase(context.applicationContext).also { instance = it }
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS liked_tracks (
                id TEXT PRIMARY KEY,
                videoId TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                durationSec INTEGER NOT NULL,
                durationString TEXT,
                thumbnail TEXT,
                addedAt INTEGER NOT NULL
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playback_history (
                id TEXT PRIMARY KEY,
                videoId TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                durationSec INTEGER NOT NULL,
                durationString TEXT,
                thumbnail TEXT,
                playedAt INTEGER NOT NULL,
                playCount INTEGER NOT NULL DEFAULT 1
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS offline_tracks (
                id TEXT PRIMARY KEY,
                videoId TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                durationSec INTEGER NOT NULL,
                durationString TEXT,
                thumbnail TEXT,
                localFilePath TEXT NOT NULL,
                fileSize INTEGER NOT NULL,
                downloadedAt INTEGER NOT NULL
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlists (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlist_tracks (
                playlistId TEXT NOT NULL,
                trackId TEXT NOT NULL,
                position INTEGER NOT NULL,
                title TEXT,
                artist TEXT,
                durationSec INTEGER,
                durationString TEXT,
                thumbnail TEXT,
                addedAt INTEGER NOT NULL,
                PRIMARY KEY (playlistId, trackId)
            );
            """.trimIndent()
        )

        createTasteTables(db)
        Log.i(TAG, "MeloPair native SQLite database tables initialized.")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Safe forward migration without data loss
        if (oldVersion < 2) {
            createTasteTables(db)
            Log.i(TAG, "Migrated database to v2: taste import tables added.")
        }
    }

    /**
     * Bring Your Taste tables. Raw imported items are immutable; matching results
     * reference them and can be recomputed later without re-importing.
     */
    private fun createTasteTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS taste_import_job (
                id TEXT PRIMARY KEY,
                source TEXT NOT NULL,
                status TEXT NOT NULL,
                totalItems INTEGER NOT NULL DEFAULT 0,
                matchedItems INTEGER NOT NULL DEFAULT 0,
                lastOffset INTEGER NOT NULL DEFAULT 0,
                errorMessage TEXT,
                startedAt INTEGER NOT NULL,
                finishedAt INTEGER
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS taste_imported_item (
                id TEXT PRIMARY KEY,
                jobId TEXT NOT NULL,
                source TEXT NOT NULL,
                sourceId TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT,
                durationMs INTEGER NOT NULL DEFAULT 0,
                context TEXT,
                playedAt INTEGER,
                weight REAL NOT NULL DEFAULT 1.0,
                UNIQUE(source, sourceId)
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS taste_matched_item (
                id TEXT PRIMARY KEY,
                importedItemId TEXT NOT NULL,
                trackId TEXT NOT NULL,
                confidence REAL NOT NULL,
                status TEXT NOT NULL DEFAULT 'auto',
                FOREIGN KEY(importedItemId) REFERENCES taste_imported_item(id) ON DELETE CASCADE
            );
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS taste_profile (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                version INTEGER NOT NULL,
                vectorJson TEXT NOT NULL,
                updatedAt INTEGER NOT NULL
            );
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_taste_item_job ON taste_imported_item(jobId);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_taste_match_status ON taste_matched_item(status);")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_taste_match_track ON taste_matched_item(trackId);")
    }

    // =========================================================================
    // 1. LIKED TRACKS DAO
    // =========================================================================
    suspend fun getLikedTracks(): List<LikedTrackEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<LikedTrackEntity>()
        val db = readableDatabase
        val cursor = db.query(
            "liked_tracks",
            null, null, null, null, null,
            "addedAt DESC"
        )
        cursor.use {
            while (it.moveToNext()) {
                list.add(
                    LikedTrackEntity(
                        id = it.getString(it.getColumnIndexOrThrow("id")),
                        videoId = it.getString(it.getColumnIndexOrThrow("videoId")),
                        title = it.getString(it.getColumnIndexOrThrow("title")),
                        artist = it.getString(it.getColumnIndexOrThrow("artist")),
                        durationSec = it.getLong(it.getColumnIndexOrThrow("durationSec")),
                        durationString = it.getString(it.getColumnIndexOrThrow("durationString")) ?: "",
                        thumbnail = it.getString(it.getColumnIndexOrThrow("thumbnail")) ?: "",
                        addedAt = it.getLong(it.getColumnIndexOrThrow("addedAt"))
                    )
                )
            }
        }
        list
    }

    suspend fun isLiked(id: String): Boolean = withContext(Dispatchers.IO) {
        val db = readableDatabase
        val cursor = db.query(
            "liked_tracks",
            arrayOf("id"),
            "id = ?",
            arrayOf(id),
            null, null, null
        )
        cursor.use { it.count > 0 }
    }

    suspend fun toggleLike(track: Track): Boolean = withContext(Dispatchers.IO) {
        val id = track.effectiveId
        val db = writableDatabase
        if (isLiked(id)) {
            db.delete("liked_tracks", "id = ?", arrayOf(id))
            false
        } else {
            val values = ContentValues().apply {
                put("id", id)
                put("videoId", id)
                put("title", track.title)
                put("artist", track.artist)
                put("durationSec", track.durationSec)
                put("durationString", track.durationString)
                put("thumbnail", track.effectiveArtwork)
                put("addedAt", System.currentTimeMillis())
            }
            db.insertWithOnConflict("liked_tracks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            true
        }
    }

    suspend fun insertLikedTracksBatch(tracks: List<Track>) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (track in tracks) {
                val id = track.effectiveId
                if (id.isNotBlank()) {
                    val values = ContentValues().apply {
                        put("id", id)
                        put("videoId", id)
                        put("title", track.title)
                        put("artist", track.artist)
                        put("durationSec", track.durationSec)
                        put("durationString", track.durationString)
                        put("thumbnail", track.effectiveArtwork)
                        put("addedAt", System.currentTimeMillis())
                    }
                    db.insertWithOnConflict("liked_tracks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // =========================================================================
    // 2. PLAYBACK HISTORY DAO
    // =========================================================================
    suspend fun getHistory(limit: Int = 50): List<HistoryEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<HistoryEntity>()
        val db = readableDatabase
        val cursor = db.query(
            "playback_history",
            null, null, null, null, null,
            "playedAt DESC",
            limit.toString()
        )
        cursor.use {
            while (it.moveToNext()) {
                list.add(
                    HistoryEntity(
                        id = it.getString(it.getColumnIndexOrThrow("id")),
                        videoId = it.getString(it.getColumnIndexOrThrow("videoId")),
                        title = it.getString(it.getColumnIndexOrThrow("title")),
                        artist = it.getString(it.getColumnIndexOrThrow("artist")),
                        durationSec = it.getLong(it.getColumnIndexOrThrow("durationSec")),
                        durationString = it.getString(it.getColumnIndexOrThrow("durationString")) ?: "",
                        thumbnail = it.getString(it.getColumnIndexOrThrow("thumbnail")) ?: "",
                        playedAt = it.getLong(it.getColumnIndexOrThrow("playedAt")),
                        playCount = it.getInt(it.getColumnIndexOrThrow("playCount"))
                    )
                )
            }
        }
        list
    }

    suspend fun recordHistoryPlay(track: Track) = withContext(Dispatchers.IO) {
        val id = track.effectiveId
        if (id.isBlank()) return@withContext
        val db = writableDatabase

        var count = 1
        val checkCursor = db.query("playback_history", arrayOf("playCount"), "id = ?", arrayOf(id), null, null, null)
        checkCursor.use {
            if (it.moveToFirst()) {
                count = it.getInt(0) + 1
            }
        }

        val values = ContentValues().apply {
            put("id", id)
            put("videoId", id)
            put("title", track.title)
            put("artist", track.artist)
            put("durationSec", track.durationSec)
            put("durationString", track.durationString)
            put("thumbnail", track.effectiveArtwork)
            put("playedAt", System.currentTimeMillis())
            put("playCount", count)
        }
        db.insertWithOnConflict("playback_history", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    suspend fun clearHistory() = withContext(Dispatchers.IO) {
        writableDatabase.delete("playback_history", null, null)
    }

    // =========================================================================
    // 3. OFFLINE TRACKS DAO
    // =========================================================================
    suspend fun getOfflineTracks(): List<OfflineTrackEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<OfflineTrackEntity>()
        val db = readableDatabase
        val cursor = db.query("offline_tracks", null, null, null, null, null, "downloadedAt DESC")
        cursor.use {
            while (it.moveToNext()) {
                list.add(
                    OfflineTrackEntity(
                        id = it.getString(it.getColumnIndexOrThrow("id")),
                        videoId = it.getString(it.getColumnIndexOrThrow("videoId")),
                        title = it.getString(it.getColumnIndexOrThrow("title")),
                        artist = it.getString(it.getColumnIndexOrThrow("artist")),
                        durationSec = it.getLong(it.getColumnIndexOrThrow("durationSec")),
                        durationString = it.getString(it.getColumnIndexOrThrow("durationString")) ?: "",
                        thumbnail = it.getString(it.getColumnIndexOrThrow("thumbnail")) ?: "",
                        localFilePath = it.getString(it.getColumnIndexOrThrow("localFilePath")),
                        fileSize = it.getLong(it.getColumnIndexOrThrow("fileSize")),
                        downloadedAt = it.getLong(it.getColumnIndexOrThrow("downloadedAt"))
                    )
                )
            }
        }
        list
    }

    suspend fun insertOfflineTrack(item: OfflineTrackEntity) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", item.id)
            put("videoId", item.videoId)
            put("title", item.title)
            put("artist", item.artist)
            put("durationSec", item.durationSec)
            put("durationString", item.durationString)
            put("thumbnail", item.thumbnail)
            put("localFilePath", item.localFilePath)
            put("fileSize", item.fileSize)
            put("downloadedAt", item.downloadedAt)
        }
        writableDatabase.insertWithOnConflict("offline_tracks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    suspend fun deleteOfflineTrack(id: String): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete("offline_tracks", "id = ?", arrayOf(id)) > 0
    }

    suspend fun isOffline(id: String): Boolean = withContext(Dispatchers.IO) {
        val cursor = readableDatabase.query("offline_tracks", arrayOf("id"), "id = ?", arrayOf(id), null, null, null)
        cursor.use { it.count > 0 }
    }

    // =========================================================================
    // 4. PLAYLISTS DAO
    // =========================================================================
    suspend fun getPlaylists(): List<PlaylistEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<PlaylistEntity>()
        val db = readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT p.id, p.name, p.createdAt, p.updatedAt, COUNT(pt.trackId) as trackCount
            FROM playlists p
            LEFT JOIN playlist_tracks pt ON p.id = pt.playlistId
            GROUP BY p.id
            ORDER BY p.updatedAt DESC
            """.trimIndent(),
            null
        )
        cursor.use {
            while (it.moveToNext()) {
                list.add(
                    PlaylistEntity(
                        id = it.getString(0),
                        name = it.getString(1),
                        createdAt = it.getLong(2),
                        updatedAt = it.getLong(3),
                        trackCount = it.getInt(4)
                    )
                )
            }
        }
        list
    }

    suspend fun createPlaylist(name: String): PlaylistEntity = withContext(Dispatchers.IO) {
        val id = "pl_" + System.currentTimeMillis()
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("id", id)
            put("name", name)
            put("createdAt", now)
            put("updatedAt", now)
        }
        writableDatabase.insert("playlists", null, values)
        PlaylistEntity(id, name, 0, now, now)
    }

    suspend fun deletePlaylist(playlistId: String): Boolean = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.delete("playlist_tracks", "playlistId = ?", arrayOf(playlistId))
        db.delete("playlists", "id = ?", arrayOf(playlistId)) > 0
    }

    suspend fun getPlaylistTracks(playlistId: String): List<Track> = withContext(Dispatchers.IO) {
        val list = mutableListOf<Track>()
        val db = readableDatabase
        val cursor = db.query(
            "playlist_tracks",
            null,
            "playlistId = ?",
            arrayOf(playlistId),
            null, null,
            "position ASC"
        )
        cursor.use {
            while (it.moveToNext()) {
                list.add(
                    Track(
                        id = it.getString(it.getColumnIndexOrThrow("trackId")),
                        videoId = it.getString(it.getColumnIndexOrThrow("trackId")),
                        title = it.getString(it.getColumnIndexOrThrow("title")) ?: "",
                        artist = it.getString(it.getColumnIndexOrThrow("artist")) ?: "",
                        durationSec = it.getLong(it.getColumnIndexOrThrow("durationSec")),
                        durationString = it.getString(it.getColumnIndexOrThrow("durationString")) ?: "",
                        thumbnail = it.getString(it.getColumnIndexOrThrow("thumbnail")) ?: "",
                        artwork = it.getString(it.getColumnIndexOrThrow("thumbnail")) ?: "",
                        isSong = true
                    )
                )
            }
        }
        list
    }

    suspend fun addTrackToPlaylist(playlistId: String, track: Track) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val countCursor = db.rawQuery("SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = ?", arrayOf(playlistId))
        val pos = countCursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }

        val values = ContentValues().apply {
            put("playlistId", playlistId)
            put("trackId", track.effectiveId)
            put("position", pos)
            put("title", track.title)
            put("artist", track.artist)
            put("durationSec", track.durationSec)
            put("durationString", track.durationString)
            put("thumbnail", track.effectiveArtwork)
            put("addedAt", System.currentTimeMillis())
        }
        db.insertWithOnConflict("playlist_tracks", null, values, SQLiteDatabase.CONFLICT_REPLACE)

        val updatePl = ContentValues().apply { put("updatedAt", System.currentTimeMillis()) }
        db.update("playlists", updatePl, "id = ?", arrayOf(playlistId))
    }

    // =========================================================================
    // 5. BRING YOUR TASTE DAO
    // =========================================================================

    suspend fun createTasteImportJob(job: TasteImportJob) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", job.id)
            put("source", job.source.wire)
            put("status", job.status.name)
            put("totalItems", job.totalItems)
            put("matchedItems", job.matchedItems)
            put("lastOffset", job.lastOffset)
            put("errorMessage", job.errorMessage)
            put("startedAt", job.startedAtMs)
            put("finishedAt", job.finishedAtMs)
        }
        writableDatabase.insertWithOnConflict("taste_import_job", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        Unit
    }

    suspend fun updateTasteImportJob(
        jobId: String,
        status: TasteImportStatus,
        totalItems: Int? = null,
        matchedItems: Int? = null,
        lastOffset: Int? = null,
        errorMessage: String? = null,
        finishedAtMs: Long? = null
    ) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("status", status.name)
            totalItems?.let { put("totalItems", it) }
            matchedItems?.let { put("matchedItems", it) }
            lastOffset?.let { put("lastOffset", it) }
            if (errorMessage != null) put("errorMessage", errorMessage)
            finishedAtMs?.let { put("finishedAt", it) }
        }
        writableDatabase.update("taste_import_job", values, "id = ?", arrayOf(jobId))
        Unit
    }

    /** Stores raw items idempotently. Returns how many were new. */
    suspend fun insertImportedTasteItems(jobId: String, items: List<RawTasteItem>): Int =
        withContext(Dispatchers.IO) {
            val db = writableDatabase
            var inserted = 0
            db.beginTransaction()
            try {
                for (item in items) {
                    if (item.sourceId.isBlank()) continue
                    val values = ContentValues().apply {
                        put("id", "${item.source.wire}:${item.sourceId}")
                        put("jobId", jobId)
                        put("source", item.source.wire)
                        put("sourceId", item.sourceId)
                        put("title", item.title)
                        put("artist", item.artist)
                        put("album", item.album)
                        put("durationMs", item.durationMs)
                        put("context", item.context)
                        put("playedAt", item.playedAtMs)
                        put("weight", item.weight)
                    }
                    val row = db.insertWithOnConflict(
                        "taste_imported_item", null, values, SQLiteDatabase.CONFLICT_IGNORE
                    )
                    if (row != -1L) {
                        inserted++
                    } else {
                        // Already imported: keep the raw data, but let the newest job own it
                        // so a re-import can still match and rebuild its profile.
                        db.update(
                            "taste_imported_item",
                            ContentValues().apply { put("jobId", jobId) },
                            "source = ? AND sourceId = ?",
                            arrayOf(item.source.wire, item.sourceId)
                        )
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            inserted
        }

    suspend fun countImportedTasteItems(jobId: String): Int = withContext(Dispatchers.IO) {
        val cursor = readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM taste_imported_item WHERE jobId = ?",
            arrayOf(jobId)
        )
        cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    suspend fun getImportedTasteItems(jobId: String): List<RawTasteItem> = withContext(Dispatchers.IO) {
        val list = mutableListOf<RawTasteItem>()
        val cursor = readableDatabase.query(
            "taste_imported_item", null, "jobId = ?", arrayOf(jobId), null, null, "playedAt DESC"
        )
        cursor.use {
            while (it.moveToNext()) {
                val source = TasteSourceId.fromWire(
                    it.getString(it.getColumnIndexOrThrow("source"))
                ) ?: continue
                list.add(
                    RawTasteItem(
                        source = source,
                        sourceId = it.getString(it.getColumnIndexOrThrow("sourceId")),
                        title = it.getString(it.getColumnIndexOrThrow("title")),
                        artist = it.getString(it.getColumnIndexOrThrow("artist")),
                        album = it.getString(it.getColumnIndexOrThrow("album")),
                        durationMs = it.getLong(it.getColumnIndexOrThrow("durationMs")),
                        context = it.getString(it.getColumnIndexOrThrow("context")),
                        playedAtMs = it.getLong(it.getColumnIndexOrThrow("playedAt")).takeIf { v -> v > 0L },
                        weight = it.getDouble(it.getColumnIndexOrThrow("weight"))
                    )
                )
            }
        }
        list
    }

    suspend fun saveMatchedTasteItem(match: MatchedTasteItem) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", match.id)
            put("importedItemId", match.importedItemId)
            put("trackId", match.trackId)
            put("confidence", match.confidence)
            put("status", match.status.name)
        }
        writableDatabase.insertWithOnConflict(
            "taste_matched_item", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
        Unit
    }

    suspend fun getTasteMatches(status: TasteMatchStatus? = null): List<MatchedTasteItem> =
        withContext(Dispatchers.IO) {
            val list = mutableListOf<MatchedTasteItem>()
            val cursor = if (status == null) {
                readableDatabase.query("taste_matched_item", null, null, null, null, null, "confidence DESC")
            } else {
                readableDatabase.query(
                    "taste_matched_item", null, "status = ?", arrayOf(status.name),
                    null, null, "confidence DESC"
                )
            }
            cursor.use {
                while (it.moveToNext()) {
                    list.add(
                        MatchedTasteItem(
                            id = it.getString(it.getColumnIndexOrThrow("id")),
                            importedItemId = it.getString(it.getColumnIndexOrThrow("importedItemId")),
                            trackId = it.getString(it.getColumnIndexOrThrow("trackId")),
                            confidence = it.getDouble(it.getColumnIndexOrThrow("confidence")),
                            status = TasteMatchStatus.fromName(
                                it.getString(it.getColumnIndexOrThrow("status"))
                            )
                        )
                    )
                }
            }
            list
        }

    suspend fun updateTasteMatchStatus(matchId: String, status: TasteMatchStatus) =
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply { put("status", status.name) }
            writableDatabase.update("taste_matched_item", values, "id = ?", arrayOf(matchId))
            Unit
        }

    /** Low-confidence matches waiting for the user's decision. */
    suspend fun getTasteReviewItems(): List<TasteReviewItem> = withContext(Dispatchers.IO) {
        val list = mutableListOf<TasteReviewItem>()
        val cursor = readableDatabase.rawQuery(
            """
            SELECT m.id, m.trackId, m.confidence, i.title, i.artist
            FROM taste_matched_item m
            JOIN taste_imported_item i ON i.id = m.importedItemId
            WHERE m.status = 'REVIEW'
            ORDER BY m.confidence DESC
            """.trimIndent(),
            null
        )
        cursor.use {
            while (it.moveToNext()) {
                list.add(
                    TasteReviewItem(
                        matchId = it.getString(0),
                        trackId = it.getString(1),
                        confidence = it.getDouble(2),
                        title = it.getString(3),
                        artist = it.getString(4)
                    )
                )
            }
        }
        list
    }

    /** Signals that may shape the profile: accepted matches only. */
    suspend fun getAcceptedTasteSignals(): List<TasteSignal> = withContext(Dispatchers.IO) {
        val list = mutableListOf<TasteSignal>()
        val cursor = readableDatabase.rawQuery(
            """
            SELECT m.trackId, i.title, i.artist, i.weight, i.playedAt
            FROM taste_matched_item m
            JOIN taste_imported_item i ON i.id = m.importedItemId
            WHERE m.status = 'AUTO'
            """.trimIndent(),
            null
        )
        cursor.use {
            while (it.moveToNext()) {
                list.add(
                    TasteSignal(
                        trackId = it.getString(0),
                        title = it.getString(1),
                        artist = it.getString(2),
                        baseWeight = it.getDouble(3),
                        playedAtMs = it.getLong(4).takeIf { v -> v > 0L }
                    )
                )
            }
        }
        list
    }

    suspend fun getTasteProfile(): TasteProfile? = withContext(Dispatchers.IO) {
        val cursor = readableDatabase.query(
            "taste_profile", null, "id = 1", null, null, null, null
        )
        cursor.use {
            if (it.moveToFirst()) {
                TasteProfile(
                    version = it.getInt(it.getColumnIndexOrThrow("version")),
                    vectorJson = it.getString(it.getColumnIndexOrThrow("vectorJson")),
                    updatedAtMs = it.getLong(it.getColumnIndexOrThrow("updatedAt"))
                )
            } else {
                null
            }
        }
    }

    suspend fun saveTasteProfile(profile: TasteProfile) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", 1)
            put("version", profile.version)
            put("vectorJson", profile.vectorJson)
            put("updatedAt", profile.updatedAtMs)
        }
        writableDatabase.insertWithOnConflict(
            "taste_profile", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
        Unit
    }

    /** Wipes every imported item, match, job and profile for this user. */
    suspend fun deleteAllTasteData() = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("taste_matched_item", null, null)
            db.delete("taste_imported_item", null, null)
            db.delete("taste_import_job", null, null)
            db.delete("taste_profile", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        Unit
    }
}
