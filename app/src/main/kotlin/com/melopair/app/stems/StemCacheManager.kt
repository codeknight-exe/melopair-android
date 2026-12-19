package com.melopair.app.stems

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Set of separated 16-bit PCM stereo 44.1 kHz WAV stem files for a single track.
 */
data class StemFileSet(
    val trackId: String,
    val directory: File,
    val vocalsFile: File,
    val drumsFile: File,
    val bassFile: File,
    val otherFile: File,
    val meta: StemMetadata
)

data class StemMetadata(
    val trackId: String,
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    val durationMs: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis(),
    var lastAccessedAtMs: Long = System.currentTimeMillis(),
    val totalBytes: Long = 0L
)

/**
 * Manages cached 4-stem WAV audio files in `context.cacheDir/melopair_stems/{trackId}/`
 * with LRU eviction capped at 500 MB (normal) or 150 MB (lite mode).
 */
class StemCacheManager(context: Context) {

    companion object {
        private const val TAG = "StemCacheManager"
        private const val ROOT_DIR_NAME = "melopair_stems"
        const val MAX_CACHE_BYTES_NORMAL = 500L * 1024L * 1024L // 500 MB
        const val MAX_CACHE_BYTES_LITE = 150L * 1024L * 1024L   // 150 MB

        const val FILE_VOCALS = "vocals.wav"
        const val FILE_DRUMS = "drums.wav"
        const val FILE_BASS = "bass.wav"
        const val FILE_OTHER = "other.wav"
        const val FILE_META = "meta.json"
        private const val MIN_VALID_WAV_BYTES = 44L + 4096L

        fun sanitizeTrackId(trackId: String): String {
            return trackId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "unknown_track" }
        }

        /**
         * Writes a standard 44-byte RIFF/WAVE header for 16-bit PCM at the start of [raf].
         * Call once before writing PCM data (with dataBytes = 0), then call again after
         * seeking to 0 once all PCM samples are written.
         */
        fun writeWavHeader(
            raf: RandomAccessFile,
            dataBytes: Long,
            sampleRate: Int = 44100,
            channels: Int = 2,
            bitsPerSample: Int = 16
        ) {
            val byteRate = sampleRate.toLong() * channels * bitsPerSample / 8L
            val blockAlign = channels * bitsPerSample / 8
            val riffChunkSize = (36L + dataBytes).coerceAtMost(0xFFFFFFFFL)
            val dataChunkSize = dataBytes.coerceAtMost(0xFFFFFFFFL)

            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(riffChunkSize.toInt())
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16) // PCM subchunk size
            header.putShort(1.toShort()) // AudioFormat = 1 (PCM)
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate.toInt())
            header.putShort(blockAlign.toShort())
            header.putShort(bitsPerSample.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataChunkSize.toInt())

            raf.seek(0L)
            raf.write(header.array())
        }
    }

    private val appContext = context.applicationContext
    private val rootDir = File(appContext.cacheDir, ROOT_DIR_NAME).apply { mkdirs() }
    private val gson = Gson()

    @Volatile
    private var isLiteMode: Boolean = false

    fun setLiteMode(enabled: Boolean) {
        isLiteMode = enabled
        evictIfNeeded()
    }

    fun getMaxCacheBytes(): Long =
        if (isLiteMode) MAX_CACHE_BYTES_LITE else MAX_CACHE_BYTES_NORMAL

    fun getTrackDir(trackId: String): File {
        return File(rootDir, sanitizeTrackId(trackId))
    }

    @Synchronized
    fun hasAiStems(trackId: String): Boolean {
        val dir = getTrackDir(trackId)
        if (!dir.isDirectory) return false
        val vocals = File(dir, FILE_VOCALS)
        val drums = File(dir, FILE_DRUMS)
        val bass = File(dir, FILE_BASS)
        val other = File(dir, FILE_OTHER)
        val meta = File(dir, FILE_META)
        return vocals.length() >= MIN_VALID_WAV_BYTES &&
            drums.length() >= MIN_VALID_WAV_BYTES &&
            bass.length() >= MIN_VALID_WAV_BYTES &&
            other.length() >= MIN_VALID_WAV_BYTES &&
            meta.exists()
    }

    @Synchronized
    fun getStemFiles(trackId: String): StemFileSet? {
        if (!hasAiStems(trackId)) return null
        val dir = getTrackDir(trackId)
        val metaFile = File(dir, FILE_META)
        val meta = runCatching {
            gson.fromJson(metaFile.readText(), StemMetadata::class.java)
        }.getOrNull() ?: StemMetadata(trackId = trackId)

        // Update LRU access timestamp
        meta.lastAccessedAtMs = System.currentTimeMillis()
        runCatching {
            metaFile.writeText(gson.toJson(meta))
        }

        return StemFileSet(
            trackId = trackId,
            directory = dir,
            vocalsFile = File(dir, FILE_VOCALS),
            drumsFile = File(dir, FILE_DRUMS),
            bassFile = File(dir, FILE_BASS),
            otherFile = File(dir, FILE_OTHER),
            meta = meta
        )
    }

    /**
     * Commits completed stem files (moved/written into [trackId]'s directory) and writes `meta.json`,
     * then enforces LRU cache size limits.
     */
    @Synchronized
    fun commitStems(
        trackId: String,
        tempDir: File,
        sampleRate: Int,
        channels: Int,
        durationMs: Long
    ): StemFileSet {
        val targetDir = getTrackDir(trackId)
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        targetDir.mkdirs()

        val stemNames = listOf(FILE_VOCALS, FILE_DRUMS, FILE_BASS, FILE_OTHER)
        var totalBytes = 0L
        for (name in stemNames) {
            val src = File(tempDir, name)
            val dst = File(targetDir, name)
            if (!src.exists() || src.length() < MIN_VALID_WAV_BYTES) {
                throw IllegalStateException("Missing or invalid stem file: $name")
            }
            if (!src.renameTo(dst)) {
                src.copyTo(dst, overwrite = true)
                src.delete()
            }
            totalBytes += dst.length()
        }

        val meta = StemMetadata(
            trackId = trackId,
            sampleRate = sampleRate,
            channels = channels,
            durationMs = durationMs,
            createdAtMs = System.currentTimeMillis(),
            lastAccessedAtMs = System.currentTimeMillis(),
            totalBytes = totalBytes
        )
        val metaFile = File(targetDir, FILE_META)
        metaFile.writeText(gson.toJson(meta))

        runCatching { tempDir.deleteRecursively() }
        evictIfNeeded(protectedTrackId = trackId)

        return StemFileSet(
            trackId = trackId,
            directory = targetDir,
            vocalsFile = File(targetDir, FILE_VOCALS),
            drumsFile = File(targetDir, FILE_DRUMS),
            bassFile = File(targetDir, FILE_BASS),
            otherFile = File(targetDir, FILE_OTHER),
            meta = meta
        )
    }

    @Synchronized
    fun deleteStems(trackId: String) {
        val dir = getTrackDir(trackId)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    @Synchronized
    fun getTotalCacheBytes(): Long {
        val dirs = rootDir.listFiles() ?: return 0L
        var sum = 0L
        for (dir in dirs) {
            if (dir.isDirectory) {
                sum += directorySizeBytes(dir)
            }
        }
        return sum
    }

    @Synchronized
    fun evictIfNeeded(protectedTrackId: String? = null) {
        val maxBytes = getMaxCacheBytes()
        val entries = (rootDir.listFiles() ?: return)
            .filter { it.isDirectory }
            .map { dir ->
                val metaFile = File(dir, FILE_META)
                val lastAccess = runCatching {
                    if (metaFile.exists()) {
                        gson.fromJson(metaFile.readText(), StemMetadata::class.java)?.lastAccessedAtMs
                    } else null
                }.getOrNull() ?: dir.lastModified()
                Triple(dir, lastAccess, directorySizeBytes(dir))
            }
            .sortedBy { it.second } // oldest accessed first

        var currentTotal = entries.sumOf { it.third }
        if (currentTotal <= maxBytes) return

        val protectedFolderName = protectedTrackId?.let { sanitizeTrackId(it) }
        for ((dir, _, size) in entries) {
            if (currentTotal <= maxBytes) break
            if (protectedFolderName != null && dir.name == protectedFolderName) continue
            if (dir.deleteRecursively()) {
                currentTotal -= size
                Log.i(TAG, "LRU evicted stem cache dir: ${dir.name} (${size / (1024 * 1024)} MB)")
            }
        }
    }

    private fun directorySizeBytes(dir: File): Long {
        val files = dir.listFiles() ?: return 0L
        var total = 0L
        for (f in files) {
            total += if (f.isDirectory) directorySizeBytes(f) else f.length()
        }
        return total
    }
}
