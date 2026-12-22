package com.melopair.app.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.melopair.app.db.MeloPairDatabase
import com.melopair.app.db.OfflineTrackEntity
import com.melopair.app.innertube.InnerTubeAudioPlugin
import com.melopair.app.model.Track
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.network.PlayerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

data class DownloadedTrackItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val durationString: String,
    val thumbnail: String,
    val localFilePath: String,
    val downloadedAt: Long,
    val fileSize: Long
) {
    fun toTrack(): Track = Track(
        id = id,
        title = title,
        artist = artist,
        durationSec = durationSec,
        durationString = durationString,
        thumbnail = thumbnail,
        artwork = thumbnail,
        videoId = id,
        localUri = localFilePath,
        isSong = true
    )
}

/**
 * Manages permanent offline downloads in MeloPair Android,
 * ported from Echo-Music offline capability. Tracks downloaded here
 * play with zero internet, zero buffering, and persist across app restarts.
 */
class OfflineDownloadManager(private val context: Context) {

    companion object {
        private const val TAG = "OfflineDownloadManager"
        private const val INDEX_FILE = "downloads_index.json"

        /** Audio under this size is a truncated/error response, not a real track. */
        private const val MIN_VALID_BYTES = 40_000L
        private val AUDIO_EXTENSIONS = setOf("m4a", "mp3", "webm", "opus", "ogg", "flac", "wav", "aac")
    }

    private val gson = Gson()
    private val downloadsDir = File(context.filesDir, "melopair_downloads").apply { mkdirs() }
    private val indexFile = File(downloadsDir, INDEX_FILE)
    private val downloadsIndex = ConcurrentHashMap<String, DownloadedTrackItem>()
    private val database by lazy { MeloPairDatabase.getInstance(context) }
    private val innerTube by lazy { InnerTubeAudioPlugin(context) }

    init {
        runCatching {
            downloadsDir.listFiles { _, name -> name.endsWith(".tmp") }?.forEach { it.delete() }
        }
        loadIndex()
    }

    @Synchronized
    private fun loadIndex() {
        if (!indexFile.exists()) return
        try {
            val json = indexFile.readText()
            val type = object : TypeToken<Map<String, DownloadedTrackItem>>() {}.type
            val map: Map<String, DownloadedTrackItem> = gson.fromJson(json, type) ?: emptyMap()
            downloadsIndex.clear()
            for ((key, item) in map) {
                if (File(item.localFilePath).exists()) {
                    downloadsIndex[key] = item
                }
            }
            Log.i(TAG, "Loaded ${downloadsIndex.size} verified offline tracks")
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading download index: ${e.message}")
        }
    }

    /**
     * Writes the index back to disk. Entries already on disk that this instance does not
     * know about (another OfflineDownloadManager instance, e.g. the playback service, or
     * a previous process) are preserved instead of being wiped by a stale in-memory map.
     */
    @Synchronized
    private fun saveIndex() {
        try {
            val onDisk: MutableMap<String, DownloadedTrackItem> = if (indexFile.exists()) {
                runCatching {
                    val type = object : TypeToken<Map<String, DownloadedTrackItem>>() {}.type
                    val map: Map<String, DownloadedTrackItem>? = gson.fromJson(indexFile.readText(), type)
                    map?.toMutableMap() ?: mutableMapOf()
                }.getOrElse { mutableMapOf() }
            } else {
                mutableMapOf()
            }
            for ((key, item) in downloadsIndex) {
                if (File(item.localFilePath).exists()) onDisk[key] = item
            }
            // Drop entries whose file has disappeared, so the tab never shows ghosts.
            onDisk.entries.removeAll { !File(it.value.localFilePath).exists() }
            indexFile.writeText(gson.toJson(onDisk))
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving download index: ${e.message}")
        }
    }

    /**
     * Rebuilds the in-memory index from disk and adopts any audio file in the downloads
     * folder that is missing from the JSON index (interrupted write, index clobbered by
     * another instance, file copied in manually). Without this the Offline tab could stay
     * empty even though a finished .m4a was sitting on disk.
     */
    @Synchronized
    fun refreshFromDisk() {
        loadIndex()
        val knownPaths = downloadsIndex.values.map { it.localFilePath }.toHashSet()
        val audioFiles = downloadsDir.listFiles { file ->
            file.isFile && file.length() > MIN_VALID_BYTES && file.name !in setOf(INDEX_FILE) &&
                file.extension.lowercase() in AUDIO_EXTENSIONS
        } ?: emptyArray()

        var adopted = 0
        for (file in audioFiles) {
            if (file.absolutePath in knownPaths) continue
            val id = file.nameWithoutExtension
            val meta = readAudioMetadata(file)
            downloadsIndex[id] = DownloadedTrackItem(
                id = id,
                title = meta.title.ifBlank { file.nameWithoutExtension },
                artist = meta.artist.ifBlank { "Local file" },
                durationSec = meta.durationSec,
                durationString = formatDuration(meta.durationSec),
                thumbnail = meta.artworkPath.orEmpty(),
                localFilePath = file.absolutePath,
                downloadedAt = file.lastModified(),
                fileSize = file.length()
            )
            knownPaths.add(file.absolutePath)
            adopted++
        }
        if (adopted > 0) {
            Log.i(TAG, "Adopted $adopted audio file(s) found on disk into the offline index")
            saveIndex()
        }
    }

    private data class AudioMeta(
        val title: String = "",
        val artist: String = "",
        val durationSec: Long = 0L,
        val artworkPath: String? = null
    )

    private fun readAudioMetadata(file: File, idForArtwork: String? = null): AudioMeta {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val title = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty()
            val artist = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
            val durationMs = retriever
                .extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val artPath = runCatching {
                retriever.embeddedPicture?.let { bytes ->
                    val artFile = File(downloadsDir, "art_${idForArtwork ?: file.nameWithoutExtension}.jpg")
                    artFile.writeBytes(bytes)
                    "file://${artFile.absolutePath}"
                }
            }.getOrNull()
            AudioMeta(title, artist, durationMs / 1000L, artPath)
        } catch (e: Exception) {
            Log.w(TAG, "Could not read audio metadata for ${file.name}: ${e.message}")
            AudioMeta()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun formatDuration(totalSeconds: Long): String {
        if (totalSeconds <= 0L) return "--:--"
        val m = totalSeconds / 60
        val s = totalSeconds % 60
        return "%d:%02d".format(m, s)
    }

    /** Copies a picked local audio file into the offline folder. */
    suspend fun importLocalFile(uri: android.net.Uri, displayName: String? = null): Track? =
        withContext(Dispatchers.IO) {
            try {
                val resolver = context.contentResolver
                val mime = resolver.getType(uri).orEmpty()
                val extension = when {
                    mime.contains("mpeg") -> "mp3"
                    mime.contains("mp4") || mime.contains("m4a") -> "m4a"
                    mime.contains("ogg") || mime.contains("opus") -> "opus"
                    mime.contains("wav") -> "wav"
                    mime.contains("flac") -> "flac"
                    else -> "m4a"
                }
                val baseName = (displayName ?: uri.lastPathSegment ?: "local").substringAfterLast('/')
                val safeBase = baseName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), "").ifBlank { "local" }
                val id = "local_" + (safeBase.hashCode().toUInt() and 0xFFFFFFu).toString(16) +
                    "_" + System.currentTimeMillis().toString(36)
                val target = File(downloadsDir, "${id}.${extension}")

                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output, 64 * 1024) }
                } ?: return@withContext null

                if (target.length() <= MIN_VALID_BYTES) {
                    target.delete()
                    return@withContext null
                }

                val meta = readAudioMetadata(target, id)
                val item = DownloadedTrackItem(
                    id = id,
                    title = meta.title.ifBlank { safeBase },
                    artist = meta.artist.ifBlank { "Local file" },
                    durationSec = meta.durationSec,
                    durationString = formatDuration(meta.durationSec),
                    thumbnail = meta.artworkPath.orEmpty(),
                    localFilePath = target.absolutePath,
                    downloadedAt = System.currentTimeMillis(),
                    fileSize = target.length()
                )
                downloadsIndex[id] = item
                saveIndex()
                runCatching {
                    database.insertOfflineTrack(
                        OfflineTrackEntity(
                            id = id,
                            videoId = id,
                            title = item.title,
                            artist = item.artist,
                            durationSec = item.durationSec,
                            durationString = item.durationString,
                            thumbnail = item.thumbnail,
                            localFilePath = item.localFilePath,
                            fileSize = item.fileSize,
                            downloadedAt = item.downloadedAt
                        )
                    )
                }
                item.toTrack()
            } catch (e: Exception) {
                Log.e(TAG, "Local import failed for $uri: ${e.message}", e)
                null
            }
        }

    suspend fun deleteAllDownloads(): Int = withContext(Dispatchers.IO) {
        val removed = downloadsIndex.size
        val ids = downloadsIndex.keys.toList()
        for (id in ids) {
            deleteDownload(id)
        }
        downloadsDir.listFiles { f -> f.isFile && f.name != INDEX_FILE }?.forEach { it.delete() }
        downloadsIndex.clear()
        saveIndex()
        removed
    }

    fun isDownloaded(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        val item = downloadsIndex[videoId] ?: return false
        return File(item.localFilePath).exists()
    }

    fun getDownloadedFile(videoId: String): File? {
        val item = downloadsIndex[videoId] ?: return null
        val file = File(item.localFilePath)
        return if (file.exists()) file else null
    }

    fun getDownloadedTracks(): List<Track> {
        refreshFromDisk()
        return downloadsIndex.values.sortedByDescending { it.downloadedAt }.map { it.toTrack() }
    }

    fun getDownloadedItems(): List<DownloadedTrackItem> {
        refreshFromDisk()
        return downloadsIndex.values.sortedByDescending { it.downloadedAt }
    }

    fun getStorageUsedBytes(): Long {
        refreshFromDisk()
        return downloadsIndex.values.sumOf { it.fileSize }
    }

    fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /**
     * Downloads an audio stream directly to disk.
     */
    suspend fun downloadTrack(
        track: Track,
        streamUrl: String,
        streamUserAgent: String? = null,
        onProgress: (Float) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        val videoId = track.effectiveId
        if (videoId.isBlank() || !com.melopair.app.security.SecurityValidator.isSafeDownloadId(videoId)) {
            Log.e(TAG, "Refusing download for invalid or path-traversing videoId: $videoId")
            return@withContext false
        }

        val targetFile = File(downloadsDir, "${videoId}.m4a")
        val tempFile = File(downloadsDir, "${videoId}.tmp")

        try {
            val client = MeloPairNetwork.okHttpClient
            var activeUrl = streamUrl
            var activeClient = PlayerClient.forStreamUrl(activeUrl)

            fun buildRequest(url: String, pc: PlayerClient): Request {
                // googlevideo binds a stream URL to the client that requested it; using the
                // engine's resolved UA (instead of guessing from the URL) avoids HTTP 403.
                val rb = Request.Builder()
                    .url(url)
                    .header("User-Agent", streamUserAgent?.takeIf { it.isNotBlank() } ?: pc.userAgent)
                    .header("X-YouTube-Client-Name", pc.clientName)
                    .header("X-YouTube-Client-Version", pc.clientVersion)
                    .header("Accept", "*/*")
                pc.origin?.let {
                    rb.header("Origin", it)
                    rb.header("Referer", "$it/")
                }
                return rb.build()
            }

            var response = client.newCall(buildRequest(activeUrl, activeClient)).execute()
            if (response.code == 403 || response.code == 401) {
                response.close()
                Log.w(TAG, "Stream URL expired (HTTP ${response.code}), refreshing for $videoId")
                val refreshed = innerTube.resolveAudioStream(videoId)?.url ?: innerTube.searchAndResolveSaavnFallback(track.title, track.artist, false)?.url
                if (!refreshed.isNullOrBlank()) {
                    activeUrl = refreshed
                    activeClient = PlayerClient.forStreamUrl(activeUrl)
                    response = client.newCall(buildRequest(activeUrl, activeClient)).execute()
                }
            }
            if (!response.isSuccessful) {
                Log.e(TAG, "Download request failed: HTTP ${response.code}")
                response.close()
                return@withContext false
            }

            val body = response.body ?: run {
                response.close()
                return@withContext false
            }

            val totalBytes = body.contentLength()
            var downloadedBytes = 0L

            body.byteStream().use { input: InputStream ->
                FileOutputStream(tempFile).use { output: FileOutputStream ->
                    val buffer = ByteArray(32 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        if (totalBytes > 0) {
                            val prog = downloadedBytes.toFloat() / totalBytes
                            onProgress(prog)
                        }
                    }
                    output.flush()
                }
            }
            response.close()

            if (tempFile.length() <= MIN_VALID_BYTES) {
                Log.e(TAG, "Download produced only ${tempFile.length()} bytes for $videoId; discarding")
                tempFile.delete()
                return@withContext false
            }

            // A leftover file from an earlier attempt makes renameTo() fail silently, which
            // used to look like a finished download that never appeared in the Offline tab.
            if (targetFile.exists()) targetFile.delete()
            val moved = tempFile.renameTo(targetFile) || runCatching {
                tempFile.copyTo(targetFile, overwrite = true).delete()
                true
            }.getOrDefault(false)

            if (moved) {
                val item = DownloadedTrackItem(
                    id = videoId,
                    title = track.title,
                    artist = track.artist,
                    durationSec = track.durationSec,
                    durationString = track.durationString,
                    thumbnail = track.effectiveArtwork,
                    localFilePath = targetFile.absolutePath,
                    downloadedAt = System.currentTimeMillis(),
                    fileSize = targetFile.length()
                )
                downloadsIndex[videoId] = item
                saveIndex()

                // Sync with persistent SQLite database
                try {
                    database.insertOfflineTrack(
                        OfflineTrackEntity(
                            id = videoId,
                            videoId = videoId,
                            title = track.title,
                            artist = track.artist,
                            durationSec = track.durationSec,
                            durationString = track.durationString,
                            thumbnail = track.effectiveArtwork,
                            localFilePath = targetFile.absolutePath,
                            fileSize = targetFile.length(),
                            downloadedAt = System.currentTimeMillis()
                        )
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Database offline track insert failed: ${e.message}")
                }

                Log.i(TAG, "Successfully downloaded offline track: ${track.title} (${targetFile.length() / 1024} KB)")
                return@withContext true
            } else {
                tempFile.delete()
                return@withContext false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error downloading track ${track.title}: ${e.message}", e)
            if (tempFile.exists()) tempFile.delete()
            false
        }
    }

    /**
     * Batch downloads an entire playlist or album.
     */
    suspend fun downloadBatch(
        tracks: List<Track>,
        wifiOnly: Boolean = false,
        onProgress: (completed: Int, total: Int, currentTrack: Track) -> Unit = { _, _, _ -> },
        onComplete: (successCount: Int, failCount: Int) -> Unit = { _, _ -> }
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        if (wifiOnly && !isWifiConnected()) {
            Log.w(TAG, "Batch download aborted: Wi-Fi only mode active and Wi-Fi not connected.")
            onComplete(0, tracks.size)
            return@withContext Pair(0, tracks.size)
        }

        var successCount = 0
        var failCount = 0

        tracks.forEachIndexed { index, track ->
            val vid = track.effectiveId
            if (isDownloaded(vid)) {
                successCount++
                onProgress(index + 1, tracks.size, track)
                return@forEachIndexed
            }

            val knownStreamUrl = track.streamUrl
            val streamUrl = if (!knownStreamUrl.isNullOrBlank()) {
                knownStreamUrl
            } else {
                innerTube.resolveAudioStream(vid, isLiteMode = false, fallbackTitle = track.title, fallbackArtist = track.artist)?.url.orEmpty()
            }

            if (streamUrl.isNotBlank()) {
                val ok = downloadTrack(track, streamUrl)
                if (ok) successCount++ else failCount++
            } else {
                failCount++
            }

            onProgress(index + 1, tracks.size, track)
        }

        onComplete(successCount, failCount)
        Pair(successCount, failCount)
    }

    suspend fun deleteDownload(videoId: String): Boolean = withContext(Dispatchers.IO) {
        val item = downloadsIndex.remove(videoId) ?: return@withContext false
        // Delete the file first: saveIndex() preserves on-disk entries whose file still
        // exists, so writing the index before removing the audio would resurrect it.
        val file = File(item.localFilePath)
        val deleted = if (file.exists()) file.delete() else true
        item.thumbnail.removePrefix("file://").takeIf { it.contains("art_") }?.let { File(it).delete() }
        saveIndex()
        try {
            database.deleteOfflineTrack(videoId)
        } catch (e: Exception) {
            // Ignore
        }
        deleted
    }
}
