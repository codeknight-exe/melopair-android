package com.melopair.app.cache

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.network.PlayerClient
import java.io.EOFException
import java.io.File
import java.io.IOException
import kotlin.math.min

/**
 * Centralized audio cache ported from Echo-Music / ViMusic architecture.
 * Manages Media3 SimpleCache singleton, LRU eviction (capped to 250MB in Lite Mode),
 * and generates high-performance CacheDataSource instances for DualDeckAudioEngine.
 */
@UnstableApi
object MeloPairAudioCache {

    private const val TAG = "MeloPairAudioCache"
    const val MAX_CACHE_BYTES_NORMAL = 2L * 1024 * 1024 * 1024 // 2 GB
    const val MAX_CACHE_BYTES_LITE = 250L * 1024 * 1024 // 250 MB

    @Volatile
    private var simpleCache: SimpleCache? = null

    @Volatile
    private var databaseProvider: StandaloneDatabaseProvider? = null

    @Volatile
    private var isLiteModeActive: Boolean = false

    @Synchronized
    fun getSimpleCache(context: Context): SimpleCache {
        val existing = simpleCache
        if (existing != null) return existing

        val appContext = context.applicationContext
        val dbProvider = StandaloneDatabaseProvider(appContext)
        databaseProvider = dbProvider

        val cacheFolder = File(appContext.cacheDir, "melopair_media_cache").apply { mkdirs() }
        val maxBytes = if (isLiteModeActive) MAX_CACHE_BYTES_LITE else MAX_CACHE_BYTES_NORMAL
        val evictor = LeastRecentlyUsedCacheEvictor(maxBytes)

        val created = SimpleCache(cacheFolder, evictor, dbProvider)
        simpleCache = created
        Log.i(TAG, "Initialized Media3 SimpleCache at ${cacheFolder.absolutePath} (max: ${maxBytes / 1024 / 1024}MB)")
        return created
    }

    /**
     * Updates the Lite Mode budget for the cache. Media3's evictor is fixed when the
     * [SimpleCache] is created, so a change only takes effect if the cache has not been
     * opened yet; otherwise it applies on the next process start.
     */
    fun setLiteMode(enabled: Boolean) {
        val changed = isLiteModeActive != enabled
        isLiteModeActive = enabled
        val budget = if (enabled) "250MB" else "2GB"
        if (changed && simpleCache != null) {
            Log.i(TAG, "Lite Mode $enabled: cache budget $budget applies on next app start (evictor already configured)")
        } else {
            Log.i(TAG, "Lite Mode $enabled (cache budget $budget)")
        }
    }

    /**
     * Builds a CacheDataSource.Factory that wraps OkHttpDataSource.Factory.
     * Hits local cache with 0ms latency, streams over network if missing,
     * and automatically caches received chunks into SimpleCache.
     */
    fun createCacheDataSourceFactory(
        context: Context,
        userAgent: String? = null,
        streamUrl: String? = null
    ): DataSource.Factory {
        val cache = getSimpleCache(context)

        val activeClient = if (!streamUrl.isNullOrBlank()) {
            PlayerClient.forStreamUrl(streamUrl)
        } else {
            PlayerClient.VISIONOS
        }

        val resolvedUserAgent = userAgent ?: activeClient.userAgent

        val okHttpFactory = OkHttpDataSource.Factory(MeloPairNetwork.okHttpClient)
            .setUserAgent(resolvedUserAgent)

        val defaultHeaders = mutableMapOf(
            "User-Agent" to resolvedUserAgent,
            "Accept" to "*/*"
        )
        activeClient.origin?.let {
            defaultHeaders["Origin"] = it
            defaultHeaders["Referer"] = "$it/"
        }
        okHttpFactory.setDefaultRequestProperties(defaultHeaders)

        val chunkedUpstreamFactory = DataSource.Factory {
            ChunkedGoogleVideoDataSource(okHttpFactory.createDataSource())
        }

        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(chunkedUpstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * Checks if a stream key is already cached locally.
     */
    fun isStreamCached(context: Context, key: String): Boolean {
        return try {
            val cache = getSimpleCache(context)
            cache.isCached(key, 0, 64 * 1024)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Removes cached audio entries matching a track ID or stream URL (e.g., on HTTP 403/410).
     */
    fun removeTrackEntries(context: Context, trackId: String, streamUrl: String? = null) {
        if (trackId.isBlank() && streamUrl.isNullOrBlank()) return
        try {
            val cache = getSimpleCache(context)
            val matching = cache.keys.filter { key ->
                (!streamUrl.isNullOrBlank() && key == streamUrl) ||
                    (trackId.isNotBlank() && key.contains(trackId))
            }
            for (k in matching) {
                cache.removeResource(k)
            }
            Log.i(TAG, "Removed ${matching.size} cached audio entries for trackId=$trackId")
        } catch (e: Exception) {
            Log.w(TAG, "Error removing cached audio entries for $trackId: ${e.message}")
        }
    }

    /**
     * Clears all cached media chunks to free storage.
     */
    fun clearCache(context: Context) {
        try {
            val cache = getSimpleCache(context)
            val keys = cache.keys
            for (k in keys) {
                cache.removeResource(k)
            }
            Log.i(TAG, "Cleared ${keys.size} cached audio items")
        } catch (e: Exception) {
            Log.w(TAG, "Error clearing SimpleCache: ${e.message}")
        }
    }
}

/**
 * Splits open-ended or oversized (>512 KB) HTTP reads for `googlevideo.com` URLs into
 * bounded 512 KB byte-range requests. YouTube's IOS/mobile CDN endpoints return HTTP 403
 * on un-ranged GETs or >1 MB Range requests while serving 206 Partial Content for <=512 KB chunks.
 */
@UnstableApi
private class ChunkedGoogleVideoDataSource(
    private val upstream: HttpDataSource
) : DataSource {

    companion object {
        private const val CHUNK_BYTES = 512L * 1024L // 512 KB
    }

    private var baseSpec: DataSpec? = null
    private var isChunked = false
    private var currentPosition = 0L
    private var bytesRemainingInRequest = C.LENGTH_UNSET.toLong()
    private var totalContentLength = C.LENGTH_UNSET.toLong()
    private var chunkBytesRemaining = 0L
    private var upstreamOpened = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        close()
        baseSpec = dataSpec
        val host = dataSpec.uri.host?.lowercase().orEmpty()
        val needsChunking = host.endsWith("googlevideo.com") &&
            (dataSpec.length == C.LENGTH_UNSET.toLong() || dataSpec.length > CHUNK_BYTES)

        if (!needsChunking) {
            isChunked = false
            upstreamOpened = true
            return upstream.open(dataSpec)
        }

        isChunked = true
        currentPosition = dataSpec.position
        bytesRemainingInRequest = dataSpec.length
        totalContentLength = dataSpec.uri.getQueryParameter("clen")?.toLongOrNull() ?: C.LENGTH_UNSET.toLong()

        openNextChunk()

        return if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else if (totalContentLength != C.LENGTH_UNSET.toLong()) {
            (totalContentLength - currentPosition).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }
    }

    @Throws(IOException::class)
    private fun openNextChunk() {
        val spec = baseSpec ?: throw IOException("DataSpec is null")
        if (upstreamOpened) {
            upstream.close()
            upstreamOpened = false
        }

        var nextLen = CHUNK_BYTES
        if (bytesRemainingInRequest != C.LENGTH_UNSET.toLong()) {
            nextLen = min(nextLen, bytesRemainingInRequest)
        }
        if (totalContentLength != C.LENGTH_UNSET.toLong()) {
            val avail = totalContentLength - currentPosition
            if (avail <= 0L) {
                chunkBytesRemaining = 0L
                return
            }
            nextLen = min(nextLen, avail)
        }

        val chunkSpec = spec.buildUpon()
            .setPosition(currentPosition)
            .setLength(nextLen)
            .build()

        val openedLen = upstream.open(chunkSpec)
        upstreamOpened = true

        // Parse Content-Range: bytes start-end/total to learn totalContentLength if clen was absent.
        if (totalContentLength == C.LENGTH_UNSET.toLong()) {
            val contentRange = upstream.responseHeaders["Content-Range"]?.firstOrNull()
                ?: upstream.responseHeaders["content-range"]?.firstOrNull()
            if (contentRange != null) {
                val slashIdx = contentRange.lastIndexOf('/')
                if (slashIdx >= 0 && slashIdx + 1 < contentRange.length) {
                    contentRange.substring(slashIdx + 1).trim().toLongOrNull()?.let { total ->
                        totalContentLength = total
                    }
                }
            }
        }

        chunkBytesRemaining = if (openedLen != C.LENGTH_UNSET.toLong()) openedLen else nextLen
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!isChunked) {
            return upstream.read(buffer, offset, length)
        }
        if (bytesRemainingInRequest == 0L) return C.RESULT_END_OF_INPUT
        if (totalContentLength != C.LENGTH_UNSET.toLong() && currentPosition >= totalContentLength) {
            return C.RESULT_END_OF_INPUT
        }

        if (chunkBytesRemaining == 0L) {
            try {
                openNextChunk()
            } catch (e: EOFException) {
                return C.RESULT_END_OF_INPUT
            }
            if (chunkBytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        }

        val toRead = if (chunkBytesRemaining > 0L) {
            min(length.toLong(), chunkBytesRemaining).toInt()
        } else {
            length
        }

        val read = upstream.read(buffer, offset, toRead)
        if (read == C.RESULT_END_OF_INPUT) {
            if (totalContentLength != C.LENGTH_UNSET.toLong() && currentPosition < totalContentLength) {
                openNextChunk()
                return if (chunkBytesRemaining == 0L) C.RESULT_END_OF_INPUT else read(buffer, offset, length)
            }
            return C.RESULT_END_OF_INPUT
        }

        if (read > 0) {
            currentPosition += read
            if (chunkBytesRemaining > 0L) chunkBytesRemaining -= read
            if (bytesRemainingInRequest != C.LENGTH_UNSET.toLong()) bytesRemainingInRequest -= read
        }
        return read
    }

    override fun getUri(): Uri? = upstream.uri ?: baseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    @Throws(IOException::class)
    override fun close() {
        baseSpec = null
        isChunked = false
        chunkBytesRemaining = 0L
        if (upstreamOpened) {
            upstreamOpened = false
            upstream.close()
        }
    }
}
