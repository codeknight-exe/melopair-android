package com.melopair.app.innertube

import android.content.Context
import android.util.Log
import android.util.LruCache
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.melopair.app.model.AlbumInfo
import com.melopair.app.model.ArtistInfo
import com.melopair.app.model.ChartsResult
import com.melopair.app.model.HomeFeedResult
import com.melopair.app.model.LyricLine
import com.melopair.app.model.LyricsResult
import com.melopair.app.model.PlaylistInfo
import com.melopair.app.model.StreamResult
import com.melopair.app.model.Track
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.network.PlayerClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.regex.Pattern

class InnerTubeAudioPlugin(private val context: Context) {

    companion object {
        private const val TAG = "InnerTubeAudioPlugin"
        private const val CACHE_TTL_MS = 4 * 60 * 60 * 1000L // 4 Hours TTL
        private const val EXPIRY_SAFETY_MARGIN_MS = 10 * 60 * 1000L // Invalidate 10 min before expire=
        // A just-resolved URL is trusted without an extra 1 KB pre-flight request, which
        // removes a full network round trip from every repeat tap / queue transition.
        private const val CACHE_TRUST_WINDOW_MS = 90_000L
        private const val STREAM_PREWARM_TTL_MS = 25 * 60 * 1000L // 25 Minutes Prewarm TTL
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        // Filter out non-song videos (long compilations, 10-hour loops, full album dumps, slowed, nightcore)
        private val EXCLUDE_PATTERN = Pattern.compile(
            "\\b(full\\s*album|jukebox|1\\s*hour|10\\s*hours|visualizer|slowed(\\s*\\+\\s*reverb)?|nightcore|bass\\s*boosted|8d\\s*audio|non\\s*stop)\\b",
            Pattern.CASE_INSENSITIVE
        )

        // YouTube Music Song-Only Filter Param (Songs scope)
        const val YT_MUSIC_SONGS_FILTER_PARAMS = "EgWKAQIIAWoSEAMQBBAJEAoQBRAREBAQFRAR"

        private val VISITOR_DATA_REGEX = Pattern.compile("^Cg[t|s]")
        val APP_USER_AGENT = "MeloPairAndroid/${com.melopair.app.BuildConfig.VERSION_NAME} (Linux; Android)"
    }

    private val gson = Gson()
    private val client: OkHttpClient = MeloPairNetwork.okHttpClient
    private val clientConfigManager by lazy { InnerTubeClientConfigManager(context, client) }

    // 1. In-Memory LRU Cache for Instant 0ms Access (StreamUrlCache)
    private val memoryCache = LruCache<String, StreamResult>(128)
    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Pre-resolves and caches up to 3 track stream URLs concurrently (25-minute TTL)
     * so tapping Home/Search/Queue cards skips the InnerTube API round-trip.
     */
    suspend fun prewarmStreams(tracks: List<Track>, isLiteMode: Boolean = false) {
        val candidates = tracks
            .filter { it.effectiveId.isNotBlank() }
            .distinctBy { it.effectiveId }
            .take(3)
        if (candidates.isEmpty()) return

        val now = System.currentTimeMillis()
        withContext(prewarmScope.coroutineContext) {
            candidates.map { track ->
                async {
                    val key = if (isLiteMode) "${track.effectiveId}_lite" else track.effectiveId
                    val cached = memoryCache.get(key)
                    val stillFresh = cached != null && (now - cached.timestamp) < STREAM_PREWARM_TTL_MS
                    if (!stillFresh) {
                        runCatching {
                            resolveAudioStream(
                                videoId = track.effectiveId,
                                isLiteMode = isLiteMode,
                                fallbackTitle = track.title,
                                fallbackArtist = track.artist
                            )
                        }
                    }
                }
            }.awaitAll()
        }
    }
    private val cacheDir = File(context.cacheDir, "melopair_streams").apply { mkdirs() }

    @Volatile
    private var visitorData: String? = null
    @Volatile
    private var visitorDataFetchedAtMs: Long = 0L

    init {
        CoroutineScope(Dispatchers.IO).launch {
            clearAllDiskCache()
        }
    }

    private fun clearAllDiskCache() {
        val cacheFiles = cacheDir.listFiles() ?: return
        var deleted = 0
        for (file in cacheFiles) {
            if (file.name.endsWith(".json") && file.delete()) {
                deleted++
            }
        }
        Log.i(TAG, "Discarded $deleted cached stream URL file(s) on app start")
    }

    fun getCachedStreamAgeMs(videoId: String, isLiteMode: Boolean = false): Long? {
        if (videoId.isBlank()) return null
        val key = if (isLiteMode) "${videoId}_lite" else videoId
        val cached = memoryCache.get(key) ?: return null
        return (System.currentTimeMillis() - cached.timestamp).coerceAtLeast(0L)
    }

    fun getClientConfigAgeMs(): Long? = clientConfigManager.getConfigAgeMs()

    private fun loadDiskCache() {
        val cacheFiles = cacheDir.listFiles() ?: return
        val now = System.currentTimeMillis()
        for (file in cacheFiles) {
            if (file.name.endsWith(".json")) {
                runCatching {
                    val content = file.readText()
                    val result = gson.fromJson(content, StreamResult::class.java)
                    if (result != null && now - result.timestamp < CACHE_TTL_MS) {
                        val key = file.nameWithoutExtension
                        memoryCache.put(key, result)
                    } else {
                        file.delete()
                    }
                }.onFailure {
                    file.delete()
                }
            }
        }
        Log.d(TAG, "Loaded cached stream keys: ${memoryCache.size()}")
    }

    private fun saveDiskCache(cacheKey: String, result: StreamResult) {
        try {
            val file = File(cacheDir, "$cacheKey.json")
            file.writeText(gson.toJson(result))
        } catch (e: Exception) {
            Log.w(TAG, "Failed writing stream cache for $cacheKey: ${e.message}")
        }
    }

    fun invalidateCache(videoId: String) {
        if (videoId.isBlank()) return
        memoryCache.remove(videoId)
        memoryCache.remove("${videoId}_lite")
        try {
            File(cacheDir, "$videoId.json").delete()
            File(cacheDir, "${videoId}_lite.json").delete()
            Log.d(TAG, "Invalidated stream cache for $videoId")
        } catch (e: Exception) {
            // Ignore
        }
    }

    private fun getUrlExpirationTimestampMs(url: String): Long? {
        val pattern = Pattern.compile("[?&]expire=(\\d+)")
        val matcher = pattern.matcher(url)
        return if (matcher.find()) {
            val secStr = matcher.group(1)
            val sec = secStr?.toLongOrNull()
            if (sec != null) sec * 1000L else null
        } else {
            null
        }
    }

    suspend fun refreshVisitorData(forceRefresh: Boolean = false): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!forceRefresh && !visitorData.isNullOrBlank() && (now - visitorDataFetchedAtMs) < CACHE_TTL_MS) {
            return@withContext visitorData
        }
        if (forceRefresh) {
            visitorData = null
            MeloPairNetwork.cookieJar.clear()
        }

        try {
            val request = Request.Builder()
                .url("https://music.youtube.com")
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .build()

            val response = client.newCall(request).execute()
            val body = response.body?.string() ?: ""
            response.close()

            val pattern = Pattern.compile(""""VISITOR_DATA"\s*:\s*"([^"]+)"""")
            val matcher = pattern.matcher(body)
            if (matcher.find()) {
                val found = matcher.group(1)
                if (!found.isNullOrBlank() && VISITOR_DATA_REGEX.matcher(found).find()) {
                    visitorData = found
                    visitorDataFetchedAtMs = System.currentTimeMillis()
                    MeloPairNetwork.visitorData = found
                    Log.i(TAG, "Obtained fresh YouTube visitorData: $found")
                    return@withContext found
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not fetch visitorData: ${e.message}")
        }
        visitorData
    }

    private fun validateAudioStreamUrl(url: String, headers: Map<String, String>): Boolean {
        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-1023")
                .header("Accept", "*/*")

            headers.forEach { (k, v) -> reqBuilder.header(k, v) }

            val res = client.newCall(reqBuilder.build()).execute()
            val code = res.code
            val contentType = res.header("Content-Type")?.lowercase() ?: ""
            val isSuccess = (code == 200 || code == 206) &&
                    (contentType.contains("audio") || contentType.contains("application/octet-stream") || contentType.contains("video/mp4"))

            res.close()
            isSuccess
        } catch (e: Exception) {
            Log.w(TAG, "Pre-flight validation failed: ${e.message}")
            false
        }
    }

    private fun parseAndDecipherCipher(cipherStr: String): String {
        return try {
            val pairs = cipherStr.split("&")
            var rawUrl = ""
            var sig = ""
            var sp = "sig"

            for (pair in pairs) {
                val parts = pair.split("=", limit = 2)
                if (parts.size == 2) {
                    val key = parts[0]
                    val value = URLDecoder.decode(parts[1], "UTF-8")
                    when (key) {
                        "url" -> rawUrl = value
                        "s" -> sig = value
                        "sp" -> sp = value
                    }
                }
            }

            if (rawUrl.isBlank()) return ""
            val unescapedUrl = rawUrl.replace("\\u0026", "&").replace("&amp;", "&").trim()
            val sep = if (unescapedUrl.contains("?")) "&" else "?"
            if (sig.isNotBlank()) {
                "$unescapedUrl$sep$sp=$sig"
            } else {
                unescapedUrl
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cipher parse failed: ${e.message}")
            ""
        }
    }

    /**
     * Resolves playable direct audio stream URL across multi-client cascade:
     * 1. VISIONOS (Apple RealityDevice)
     * 2. ANDROID_VR (Meta Quest 3)
     * 3. ANDROID (Official YouTube mobile client)
     * 4. IOS (Apple mobile client)
     */
    suspend fun resolveAudioStream(
        videoId: String,
        isLiteMode: Boolean = false,
        forceRefresh: Boolean = false,
        fallbackTitle: String? = null,
        fallbackArtist: String? = null
    ): StreamResult? = withContext(Dispatchers.IO) {
        var targetId = videoId.trim()

        if (targetId.isBlank() && !fallbackTitle.isNullOrBlank()) {
            val query = "$fallbackTitle ${fallbackArtist.orEmpty()}".trim()
            val found = searchMusic(query).firstOrNull()
            if (found != null && found.effectiveId.isNotBlank()) {
                targetId = found.effectiveId
                Log.i(TAG, "Found targetId for blank ID ($query) -> $targetId")
            }
        }

        if (targetId.isBlank()) return@withContext null

        val cacheKey = if (isLiteMode) "${targetId}_lite" else targetId

        // 0ms Cache Hit Check with Pre-flight Validation and Strict URL Expiration Check
        if (!forceRefresh) {
            val cached = memoryCache.get(cacheKey)
            if (cached != null) {
                val expireMs = getUrlExpirationTimestampMs(cached.url)
                val now = System.currentTimeMillis()
                val isExpired = if (expireMs != null) {
                    now >= (expireMs - EXPIRY_SAFETY_MARGIN_MS)
                } else {
                    (now - cached.timestamp) >= CACHE_TTL_MS
                }

                val freshlyResolved = (now - cached.timestamp) < CACHE_TRUST_WINDOW_MS
                if (cached.url.isNotBlank() && !isExpired && (freshlyResolved || validateAudioStreamUrl(cached.url, cached.headers))) {
                    MeloPairNetwork.activeUserAgent = cached.userAgent
                    Log.d(TAG, "⚡ Instant Cache Hit for $cacheKey (fresh=$freshlyResolved)")
                    return@withContext cached
                } else {
                    Log.w(TAG, "Cached stream URL invalid/expired for $cacheKey (isExpired=$isExpired). Purging.")
                    invalidateCache(targetId)
                }
            }
        }

        val startTime = System.currentTimeMillis()

        // 1. JioSaavn check
        if (targetId.startsWith("saavn_")) {
            val saavnStream = resolveSaavnTrack(targetId.removePrefix("saavn_"), isLiteMode)
            if (saavnStream != null && saavnStream.url.isNotBlank()) {
                memoryCache.put(cacheKey, saavnStream)
                saveDiskCache(cacheKey, saavnStream)
                Log.d(TAG, "Resolved JioSaavn stream in ${System.currentTimeMillis() - startTime}ms")
                return@withContext saavnStream
            }
        }

        // 2. Fetch visitorData if missing (or force-refresh on retry/stale session)
        val vData = refreshVisitorData(forceRefresh = forceRefresh)

        // 3. Multi-Client Cascade (dynamically fetched from Cloudflare Worker with 6-12h cache + local fallback)
        val clients = clientConfigManager.getClients(forceRefresh = forceRefresh)

        for (clientInfo in clients) {
            try {
                val payload = JsonObject().apply {
                    addProperty("videoId", targetId)
                    addProperty("contentCheckOk", true)
                    addProperty("racyCheckOk", true)
                    add("context", JsonObject().apply {
                        add("client", JsonObject().apply {
                            addProperty("clientName", clientInfo.name)
                            addProperty("clientVersion", clientInfo.version)
                            addProperty("hl", "en")
                            addProperty("gl", "IN")
                            if (!vData.isNullOrBlank()) {
                                addProperty("visitorData", vData)
                            }
                            if (clientInfo.osName != null) addProperty("osName", clientInfo.osName)
                            if (clientInfo.osVersion != null) addProperty("osVersion", clientInfo.osVersion)
                            if (clientInfo.deviceMake != null) addProperty("deviceMake", clientInfo.deviceMake)
                            if (clientInfo.deviceModel != null) addProperty("deviceModel", clientInfo.deviceModel)
                            if (clientInfo.androidSdkVersion != null) {
                                addProperty("androidSdkVersion", clientInfo.androidSdkVersion)
                            }
                        })
                    })
                }

                val reqBuilder = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                    .post(payload.toString().toRequestBody(JSON_MEDIA))
                    .header("User-Agent", clientInfo.userAgent)
                    .header("X-YouTube-Client-Name", clientInfo.clientNumber)
                    .header("X-YouTube-Client-Version", clientInfo.version)

                if (!vData.isNullOrBlank()) {
                    reqBuilder.header("X-Goog-Visitor-Id", vData)
                }

                val response = client.newCall(reqBuilder.build()).execute()
                if (!response.isSuccessful) {
                    response.close()
                    continue
                }

                val bodyStr = response.body?.string() ?: ""
                response.close()

                val json = JsonParser.parseString(bodyStr).asJsonObject

                // Check playability status
                val playability = json.getAsJsonObject("playabilityStatus")
                val playStatus = playability?.get("status")?.asString ?: "UNKNOWN"
                if (playStatus != "OK") {
                    val reason = playability?.get("reason")?.asString ?: playStatus
                    Log.w(TAG, "Client ${clientInfo.name} playability status for $targetId: $playStatus ($reason)")
                    continue
                }

                val streamingData = json.getAsJsonObject("streamingData") ?: continue
                val adaptiveFormats = streamingData.getAsJsonArray("adaptiveFormats") ?: continue

                val audioFormats = mutableListOf<ParsedFormat>()
                for (elem in adaptiveFormats) {
                    val fmt = elem.asJsonObject
                    val mimeType = fmt.get("mimeType")?.asString ?: ""
                    val rawUrl = fmt.get("url")?.asString ?: ""
                    val cipherStr = fmt.get("signatureCipher")?.asString ?: fmt.get("cipher")?.asString ?: ""

                    if (!mimeType.startsWith("audio/")) continue

                    val cleanUrl = if (rawUrl.isNotBlank()) {
                        var u = rawUrl.replace("\\u0026", "&").replace("&amp;", "&").trim()
                        if (u.startsWith("http://")) u = u.replaceFirst("http://", "https://")
                        u
                    } else if (cipherStr.isNotBlank()) {
                        parseAndDecipherCipher(cipherStr)
                    } else {
                        ""
                    }

                    if (!cleanUrl.startsWith("https://")) continue

                    val itag = fmt.get("itag")?.asInt ?: 0
                    val bitrate = fmt.get("bitrate")?.asLong ?: 0L
                    audioFormats.add(ParsedFormat(itag, mimeType, bitrate, cleanUrl))
                }

                if (audioFormats.isEmpty()) continue

                // RVX-Grade Format Priority:
                // 1. itag 774 (256kbps Opus)
                // 2. itag 251 (160kbps Opus, 48kHz - RVX Reference Standard)
                // 3. itag 141 (256kbps AAC) / itag 140 (128kbps M4A/AAC)
                // 4. Other audio-only formats ranked strictly by highest bitrate
                // 5. Low-bitrate itag 250 (70k), 249 (50k), 139 (48k) strictly as last-resort fallbacks
                fun getItagPriority(itag: Int): Int = when (itag) {
                    774 -> 0 // 256kbps Opus
                    251 -> 1 // 160kbps Opus 48kHz (RVX Standard)
                    141 -> 2 // 256kbps AAC
                    140 -> 3 // 128kbps M4A/AAC
                    250 -> 10 // 70kbps Opus (demoted fallback)
                    249 -> 11 // 50kbps Opus (demoted fallback)
                    139 -> 12 // 48kbps AAC (demoted fallback)
                    else -> 5 // Other audio formats
                }

                val candidateList = audioFormats.sortedWith(
                    compareBy<ParsedFormat> { getItagPriority(it.itag) }
                        .thenByDescending { it.bitrate }
                )

                var validatedFormat: ParsedFormat? = null
                var validatedHeaders: Map<String, String> = emptyMap()

                for (cand in candidateList) {
                    val baseHeaders = PlayerClient.forStreamUrl(cand.url).mediaHeaders().toMutableMap()
                    if (clientInfo.userAgent.isNotBlank()) {
                        baseHeaders["User-Agent"] = clientInfo.userAgent
                    }
                    if (validateAudioStreamUrl(cand.url, baseHeaders)) {
                        validatedFormat = cand
                        validatedHeaders = baseHeaders
                        break
                    }
                }

                if (validatedFormat == null) {
                    Log.w(TAG, "Client ${clientInfo.name} candidate streams failed pre-flight for $targetId")
                    continue
                }

                MeloPairNetwork.activeUserAgent = validatedHeaders["User-Agent"] ?: clientInfo.userAgent

                val streamResult = StreamResult(
                    url = validatedFormat.url,
                    userAgent = MeloPairNetwork.activeUserAgent,
                    headers = validatedHeaders,
                    source = "innertube-${clientInfo.name.lowercase()}",
                    itag = validatedFormat.itag,
                    bitrate = validatedFormat.bitrate,
                    timestamp = System.currentTimeMillis()
                )

                if (streamResult.url.isNotBlank()) {
                    memoryCache.put(cacheKey, streamResult)
                    saveDiskCache(cacheKey, streamResult)
                }

                val durationMs = System.currentTimeMillis() - startTime
                Log.i(TAG, "⚡ Validated playable stream resolved via ${clientInfo.name} in ${durationMs}ms (itag: ${validatedFormat.itag})")
                return@withContext streamResult
            } catch (e: Exception) {
                Log.w(TAG, "Client ${clientInfo.name} extraction failed for $targetId: ${e.message}")
            }
        }

        // All clients failed: purge bad cached client config, force refresh, and fall back to bundled defaults.
        if (!forceRefresh) {
            Log.w(TAG, "All InnerTube clients failed for $targetId; clearing cached config and retrying with refreshed clients.")
            clientConfigManager.clearCachedConfig()
            val refreshedClients = clientConfigManager.getClients(forceRefresh = true)
            if (refreshedClients.isNotEmpty() && refreshedClients != clients) {
                return@withContext resolveAudioStream(targetId, isLiteMode, forceRefresh = true, fallbackTitle, fallbackArtist)
            }
        } else {
            clientConfigManager.clearCachedConfig()
        }

        // Retry with alternate song ID if title/artist available
        if (!fallbackTitle.isNullOrBlank()) {
            val query = "$fallbackTitle ${fallbackArtist.orEmpty()}".trim()
            val altTracks = searchMusic(query)
            val altTrack = altTracks.firstOrNull { it.effectiveId != targetId }
            if (altTrack != null && altTrack.effectiveId.isNotBlank()) {
                Log.i(TAG, "Retrying stream resolution with alternate match: ${altTrack.title} (${altTrack.effectiveId})")
                return@withContext resolveAudioStream(altTrack.effectiveId, isLiteMode, forceRefresh, null, null)
            }
        }

        null
    }

    fun searchAndResolveSaavnFallback(title: String, artist: String, isLiteMode: Boolean): StreamResult? {
        try {
            val query = "$title $artist".trim()
            if (query.isBlank()) return null
            val searchUrl = "https://www.jiosaavn.com/api.php?__call=autocomplete.get&query=${URLEncoder.encode(query, "UTF-8")}&_format=json&_marker=0&ctx=android"
            val req = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; SM-G981B) AppleWebKit/537.36")
                .build()

            val res = client.newCall(req).execute()
            if (!res.isSuccessful) {
                res.close()
                return null
            }
            val body = res.body?.string().orEmpty()
            res.close()

            val json = JsonParser.parseString(body).asJsonObject
            val songsObj = json.getAsJsonObject("songs") ?: return null
            val dataArray = songsObj.getAsJsonArray("data") ?: return null
            if (dataArray.size() == 0) return null

            val firstSong = dataArray[0].asJsonObject
            val songId = firstSong.get("id")?.asString ?: return null
            Log.i(TAG, "Found JioSaavn fallback match for '$query': id=$songId, title=${firstSong.get("title")?.asString}")
            return resolveSaavnTrack(songId, isLiteMode)
        } catch (e: Exception) {
            Log.w(TAG, "JioSaavn search/fallback error for $title: ${e.message}")
            return null
        }
    }

    private fun resolveSaavnTrack(songId: String, isLiteMode: Boolean): StreamResult? {
        try {
            val endpoint = "https://www.jiosaavn.com/api.php?__call=song.getDetails&pids=$songId&_format=json&_marker=0&ctx=android"
            val req = Request.Builder()
                .url(endpoint)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; SM-G981B) AppleWebKit/537.36")
                .build()

            val res = client.newCall(req).execute()
            if (!res.isSuccessful) {
                res.close()
                return null
            }

            val body = res.body?.string() ?: ""
            res.close()

            val json = JsonParser.parseString(body).asJsonObject
            val songObj = json.getAsJsonObject(songId) ?: return null
            val mediaUrl = songObj.get("media_preview_url")?.asString ?: ""

            if (mediaUrl.isNotBlank()) {
                val baseCdn = mediaUrl.replace("preview.saavncdn.com", "aac.saavncdn.com")
                val candidates = if (isLiteMode) {
                    listOf(
                        baseCdn.replace("_96_p.mp4", "_160.mp4") to 160000L,
                        baseCdn.replace("_96_p.mp4", "_96.mp4") to 96000L,
                        mediaUrl to 96000L
                    )
                } else {
                    listOf(
                        baseCdn.replace("_96_p.mp4", "_320.mp4") to 320000L,
                        baseCdn.replace("_96_p.mp4", "_160.mp4") to 160000L,
                        baseCdn.replace("_96_p.mp4", "_96.mp4") to 96000L,
                        mediaUrl to 96000L
                    )
                }
                val headers = mapOf("User-Agent" to APP_USER_AGENT)
                for ((candidateUrl, bitrate) in candidates.distinctBy { it.first }) {
                    if (validateAudioStreamUrl(candidateUrl, headers)) {
                        return StreamResult(
                            url = candidateUrl,
                            userAgent = APP_USER_AGENT,
                            headers = headers,
                            source = "jiosaavn",
                            itag = 140,
                            bitrate = bitrate,
                            timestamp = System.currentTimeMillis()
                        )
                    }
                }
                Log.w(TAG, "All JioSaavn bitrate variants failed validation for $songId")
            }
        } catch (e: Exception) {
            Log.w(TAG, "JioSaavn resolver error for $songId: ${e.message}")
        }
        return null
    }

    suspend fun resolveStreamAndLyricsParallel(
        track: Track,
        isLiteMode: Boolean = false
    ): Pair<StreamResult?, LyricsResult?> = withContext(Dispatchers.IO) {
        val streamDeferred = async {
            resolveAudioStream(
                videoId = track.effectiveId,
                isLiteMode = isLiteMode,
                fallbackTitle = track.title,
                fallbackArtist = track.artist
            )
        }
        val lyricsDeferred = async {
            fetchLyrics(
                title = track.title,
                artist = track.artist,
                durationSec = track.durationSec,
                videoId = track.effectiveId
            )
        }
        Pair(streamDeferred.await(), lyricsDeferred.await())
    }

    /**
     * Multi-Tier Lyrics Resolver:
     * Tier 1: Exact LRCLIB match
     * Tier 2: LRCLIB fuzzy search
     * Tier 3: YouTube timed subtitle captions (timedtext)
     */
    suspend fun fetchLyrics(
        title: String,
        artist: String,
        durationSec: Long = 0,
        videoId: String = ""
    ): LyricsResult = withContext(Dispatchers.IO) {
        val cleanTitle = cleanLyricsTitle(title)
        val cleanArtist = getPrimaryLyricsArtist(artist)

        // Tier 1: Exact LRCLIB lookup with duration (matches within ±2s)
        if (cleanTitle.isNotBlank() && cleanArtist.isNotBlank()) {
            try {
                val durParam = if (durationSec > 0) "&duration=$durationSec" else ""
                val exactUrl = "https://lrclib.net/api/get?track_name=${URLEncoder.encode(cleanTitle, "UTF-8")}&artist_name=${URLEncoder.encode(cleanArtist, "UTF-8")}$durParam"
                val request = Request.Builder()
                    .url(exactUrl)
                    .header("User-Agent", APP_USER_AGENT)
                    .build()

                val response = client.newCall(request).execute()
                if (response.isSuccessful) {
                    val body = response.body?.string() ?: ""
                    response.close()
                    val json = JsonParser.parseString(body).asJsonObject
                    val syncedLyrics = json.get("syncedLyrics")?.asString
                    val plainLyrics = json.get("plainLyrics")?.asString

                    if (!syncedLyrics.isNullOrBlank()) {
                        return@withContext parseLrcText(syncedLyrics, "Synced LRCLIB ✓")
                    } else if (!plainLyrics.isNullOrBlank()) {
                        return@withContext LyricsResult(false, plainLyrics, "Plain Lyrics")
                    }
                } else {
                    response.close()
                }
            } catch (e: Exception) {
                Log.w(TAG, "LRCLIB exact lookup failed: ${e.message}")
            }

            // Tier 2: Search LRCLIB candidates with duration scoring
            try {
                val searchUrl = "https://lrclib.net/api/search?track_name=${URLEncoder.encode(cleanTitle, "UTF-8")}&artist_name=${URLEncoder.encode(cleanArtist, "UTF-8")}"
                val request = Request.Builder()
                    .url(searchUrl)
                    .header("User-Agent", APP_USER_AGENT)
                    .build()

                val response = client.newCall(request).execute()
                if (response.isSuccessful) {
                    val body = response.body?.string() ?: ""
                    response.close()
                    val array = JsonParser.parseString(body).asJsonArray

                    data class ScoredCandidate(val score: Double, val synced: String?, val plain: String?)
                    val candidates = mutableListOf<ScoredCandidate>()

                    for (elem in array) {
                        val item = elem.asJsonObject
                        val synced = item.get("syncedLyrics")?.asString
                        val plain = item.get("plainLyrics")?.asString
                        if (synced.isNullOrBlank() && plain.isNullOrBlank()) continue

                        val candDur = item.get("duration")?.asDouble ?: 0.0
                        var score = 0.0
                        if (!synced.isNullOrBlank()) score += 1000.0

                        if (durationSec > 0 && candDur > 0.0) {
                            val delta = kotlin.math.abs(candDur - durationSec.toDouble())
                            if (delta <= 2.0) {
                                score += 500.0
                            } else if (delta <= 4.0) {
                                score += 200.0
                            } else {
                                score -= 5000.0 // Reject / heavily penalize mismatch > 4s
                            }
                        }
                        candidates.add(ScoredCandidate(score, synced, plain))
                    }

                    candidates.sortByDescending { it.score }
                    val best = candidates.firstOrNull()
                    if (best != null) {
                        if (!best.synced.isNullOrBlank()) {
                            return@withContext parseLrcText(best.synced, "Synced LRCLIB ✓")
                        } else if (!best.plain.isNullOrBlank()) {
                            return@withContext LyricsResult(false, best.plain, "Plain Lyrics")
                        }
                    }
                } else {
                    response.close()
                }
            } catch (e: Exception) {
                Log.w(TAG, "LRCLIB search query failed: ${e.message}")
            }
        }

        // Tier 3: YouTube timed subtitle captions (timedtext) fallback
        if (videoId.isNotBlank()) {
            try {
                val timedTextUrl = "https://www.youtube.com/api/timedtext?v=$videoId&lang=en&fmt=json3"
                val request = Request.Builder()
                    .url(timedTextUrl)
                    .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                    .build()

                val response = client.newCall(request).execute()
                if (response.isSuccessful) {
                    val body = response.body?.string() ?: ""
                    response.close()
                    if (body.contains("\"events\"")) {
                        val timedResult = parseTimedTextJson(body)
                        if (timedResult.synced && timedResult.lines.isNotEmpty()) {
                            return@withContext timedResult
                        }
                    }
                } else {
                    response.close()
                }
            } catch (e: Exception) {
                Log.w(TAG, "YouTube timed subtitles lookup failed: ${e.message}")
            }
        }

        LyricsResult(false, null, "none")
    }

    private fun parseTimedTextJson(body: String): LyricsResult {
        val lines = mutableListOf<LyricLine>()
        val plainLines = mutableListOf<String>()
        try {
            val root = JsonParser.parseString(body).asJsonObject
            val events = root.getAsJsonArray("events") ?: return LyricsResult(false, null, "none")
            for (eventElem in events) {
                val event = eventElem.asJsonObject
                val startMs = event.get("tStartMs")?.asLong ?: continue
                val segs = event.getAsJsonArray("segs") ?: continue
                val textBuilder = StringBuilder()
                for (segElem in segs) {
                    val seg = segElem.asJsonObject
                    val utf8 = seg.get("utf8")?.asString ?: ""
                    textBuilder.append(utf8)
                }
                val text = textBuilder.toString().replace("\n", " ").trim()
                if (text.isNotBlank() && !text.startsWith("[") && !text.endsWith("]")) {
                    lines.add(LyricLine(time = startMs / 1000.0, text = text))
                    plainLines.add(text)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing timedtext JSON: ${e.message}")
        }
        return if (lines.isNotEmpty()) {
            LyricsResult(
                synced = true,
                lyrics = plainLines.joinToString("\n"),
                source = "YouTube Captions ✓",
                lines = lines
            )
        } else {
            LyricsResult(false, null, "none")
        }
    }

    private fun parseLrcText(lrc: String, source: String): LyricsResult {
        val lines = mutableListOf<LyricLine>()
        // Robust LRC regex matching [mm:ss.xx] (centiseconds, e.g. .45 -> 450ms) and [mm:ss.xxx] (milliseconds, e.g. .450 -> 450ms)
        val lrcRegex = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{2,3}))?\\](.*)")

        for (rawLine in lrc.lines()) {
            val matcher = lrcRegex.matcher(rawLine)
            if (matcher.find()) {
                val min = matcher.group(1)?.toDoubleOrNull() ?: 0.0
                val sec = matcher.group(2)?.toDoubleOrNull() ?: 0.0
                val fracStr = matcher.group(3) ?: "0"
                // If 2 digits, it's centiseconds (*10 for ms -> e.g. 45 -> 450ms). If 3 digits, it's milliseconds
                val fracMs = when (fracStr.length) {
                    1 -> fracStr.toDouble() * 100.0
                    2 -> fracStr.toDouble() * 10.0
                    else -> fracStr.take(3).toDoubleOrNull() ?: 0.0
                }
                val totalSec = min * 60.0 + sec + (fracMs / 1000.0)
                val text = matcher.group(4)?.trim() ?: ""
                if (text.isNotBlank() || lines.isNotEmpty()) {
                    lines.add(LyricLine(totalSec, text))
                }
            }
        }

        // Sort lines monotonically by timestamp to guarantee correct binary search lookup
        val sortedLines = lines.sortedBy { it.time }

        return if (sortedLines.isNotEmpty()) {
            LyricsResult(true, lrc, source, sortedLines)
        } else {
            LyricsResult(false, lrc, source)
        }
    }

    sealed interface SearchSuggestion {
        data class Query(val text: String) : SearchSuggestion
        data class Entity(val track: Track) : SearchSuggestion
    }

    private data class SearchExecutionResult(
        val topResult: Track? = null,
        val items: List<Track> = emptyList()
    )

    suspend fun searchSongs(query: String): List<Track> = searchMusic(query)

    suspend fun searchMusic(query: String, filter: String? = null): List<Track> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return@withContext emptyList()

        val normalizedFilter = filter?.trim()?.lowercase()
        val isSongsOrAll = normalizedFilter.isNullOrEmpty() || normalizedFilter == "all" || normalizedFilter == "songs"

        val combined = if (isSongsOrAll) {
            coroutineScope {
                val songsDeferred = async { executeSearchQuery(cleanQuery, YT_MUSIC_SONGS_FILTER_PARAMS) }
                val topResultDeferred = async { executeSearchQuery(cleanQuery, null) }

                val songsRes = songsDeferred.await()
                val topRes = topResultDeferred.await()

                val seenIds = LinkedHashSet<String>()
                val merged = mutableListOf<Track>()

                fun addUnique(track: Track) {
                    if (merged.size >= 30) return
                    val id = track.effectiveId
                    if (id.isNotBlank() && seenIds.add(id)) {
                        merged.add(track)
                    }
                }

                // 1. Top Result hero card (musicCardShelfRenderer) from unfiltered WEB_REMIX
                topRes.topResult?.let { addUnique(it) }
                // 2. Songs-filtered shelf
                songsRes.topResult?.let { addUnique(it) }
                songsRes.items.forEach { addUnique(it) }
                // 3. Unfiltered WEB_REMIX shelf (includes Videos & label-channel uploads like NorthWest Music)
                topRes.items.forEach { addUnique(it) }

                scoreAndRankSearchResults(cleanQuery, merged, topRes.topResult?.effectiveId)
            }
        } else {
            val params = when (normalizedFilter) {
                "albums" -> "EgWKAQIBAWoKEAkQBRAKEAMQBA%3D%3D"
                "artists" -> "EgWKAQIQAWoKEAkQBRAKEAMQBA%3D%3D"
                "playlists" -> "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
                else -> YT_MUSIC_SONGS_FILTER_PARAMS
            }
            val res = executeSearchQuery(cleanQuery, params)
            val list = buildList {
                res.topResult?.let { add(it) }
                addAll(res.items)
            }.distinctBy { it.effectiveId }
            scoreAndRankSearchResults(cleanQuery, list, res.topResult?.effectiveId)
        }

        combined.filter { track ->
            !EXCLUDE_PATTERN.matcher(track.title).find()
        }
    }

    private fun normalizeTitleForScoring(title: String): String {
        return title
            .replace(
                Regex(
                    "\\s*[\\(\\[]\\s*(from\\s+[^\\)\\]]+|official\\s*(audio|video|music\\s*video|lyric\\s*video)|lyrical|audio|full\\s*song|hd|4k)\\s*[\\)\\]]",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase()
    }

    private fun scoreAndRankSearchResults(
        query: String,
        tracks: List<Track>,
        topResultId: String?
    ): List<Track> {
        if (tracks.size <= 1) return tracks
        val normQuery = normalizeTitleForScoring(query)
        if (normQuery.isEmpty()) return tracks

        return tracks.mapIndexed { index, track ->
            val normTitle = normalizeTitleForScoring(track.title)
            var score = 0
            if (track.effectiveId == topResultId) score += 450
            when {
                normTitle == normQuery -> score += 1000
                normTitle.startsWith("$normQuery ") -> score += 650
                normTitle.startsWith(normQuery) -> score += 500
                normTitle.split(" ").contains(normQuery) -> score += 350
                normTitle.contains(normQuery) -> score += 150
            }
            // Slight preference for original order on ties
            Triple(track, score, index)
        }.sortedWith(
            compareByDescending<Triple<Track, Int, Int>> { it.second }
                .thenBy { it.third }
        ).map { it.first }
    }

    private fun executeSearchQuery(query: String, params: String?): SearchExecutionResult {
        var topResult: Track? = null
        val tracks = mutableListOf<Track>()
        val seenIds = mutableSetOf<String>()

        try {
            val postData = JsonObject().apply {
                add("context", createWebRemixContext())
                addProperty("query", query)
                if (!params.isNullOrBlank()) {
                    addProperty("params", params)
                }
            }

            val reqBuilder = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/search")
                .post(postData.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")

            visitorData?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("X-Goog-Visitor-Id", it) }

            val response = client.newCall(reqBuilder.build()).execute()
            if (!response.isSuccessful) {
                response.close()
                return SearchExecutionResult()
            }

            val body = response.body?.string() ?: ""
            response.close()

            val root = JsonParser.parseString(body).asJsonObject
            val tabs = root.getAsJsonObject("contents")
                ?.getAsJsonObject("tabbedSearchResultsRenderer")
                ?.getAsJsonArray("tabs") ?: return SearchExecutionResult()

            val sections = tabs[0].asJsonObject
                .getAsJsonObject("tabRenderer")
                ?.getAsJsonObject("content")
                ?.getAsJsonObject("sectionListRenderer")
                ?.getAsJsonArray("contents") ?: return SearchExecutionResult()

            for (secElem in sections) {
                val sec = secElem.asJsonObject

                // Top Result Card (musicCardShelfRenderer)
                if (sec.has("musicCardShelfRenderer")) {
                    val card = sec.getAsJsonObject("musicCardShelfRenderer")
                    val titleRuns = card.getAsJsonObject("title")?.getAsJsonArray("runs")
                    val title = titleRuns?.joinToString("") { it.asJsonObject.get("text")?.asString ?: "" }
                    var videoId = card.getAsJsonObject("onTap")?.getAsJsonObject("watchEndpoint")?.get("videoId")?.asString
                        ?: titleRuns?.firstOrNull()?.asJsonObject
                            ?.getAsJsonObject("navigationEndpoint")
                            ?.getAsJsonObject("watchEndpoint")
                            ?.get("videoId")?.asString

                    if (videoId.isNullOrBlank() && card.has("buttons")) {
                        val buttonsElem = card.get("buttons")
                        if (buttonsElem.isJsonArray) {
                            for (b in buttonsElem.asJsonArray) {
                                if (b.isJsonObject) {
                                    val vId = b.asJsonObject.getAsJsonObject("buttonRenderer")
                                        ?.getAsJsonObject("navigationEndpoint")
                                        ?.getAsJsonObject("watchEndpoint")
                                        ?.get("videoId")?.asString
                                    if (!vId.isNullOrBlank()) {
                                        videoId = vId
                                        break
                                    }
                                }
                            }
                        }
                    }

                    if (videoId.isNullOrBlank()) {
                        videoId = card.getAsJsonObject("thumbnailOverlay")
                            ?.getAsJsonObject("musicItemThumbnailOverlayRenderer")
                            ?.getAsJsonObject("content")
                            ?.getAsJsonObject("musicPlayButtonRenderer")
                            ?.getAsJsonObject("playNavigationEndpoint")
                            ?.getAsJsonObject("watchEndpoint")
                            ?.get("videoId")?.asString
                    }

                    val subtitleRuns = card.getAsJsonObject("subtitle")?.getAsJsonArray("runs")
                    val subtitle = subtitleRuns?.joinToString("") { it.asJsonObject.get("text")?.asString ?: "" } ?: ""
                    val thumbs = card.getAsJsonObject("thumbnail")?.getAsJsonObject("musicThumbnailRenderer")?.getAsJsonObject("thumbnail")?.getAsJsonArray("thumbnails")
                    val rawThumb = thumbs?.lastOrNull()?.asJsonObject?.get("url")?.asString
                    val thumbUrl = upgradeThumbnailUrl(rawThumb, videoId)

                    if (!title.isNullOrBlank() && !videoId.isNullOrBlank() && seenIds.add(videoId)) {
                        val durStr = extractDurationString(subtitle)
                        val durSec = parseDurationToSec(durStr)
                        val cardTrack = Track(
                            id = videoId,
                            videoId = videoId,
                            title = cleanTitle(title),
                            artist = cleanArtistSubtitle(subtitle),
                            duration = durSec,
                            durationSec = durSec,
                            durationString = durStr,
                            thumbnail = thumbUrl,
                            artwork = thumbUrl,
                            isSong = true,
                            isVideo = false,
                            musicVideoType = card.get("musicVideoType")?.asString ?: ""
                        )
                        if (topResult == null) {
                            topResult = cardTrack
                        } else {
                            tracks.add(0, cardTrack)
                        }
                    }
                }

                // Normal list items (musicShelfRenderer or itemSectionRenderer)
                val contents = sec.getAsJsonObject("musicShelfRenderer")?.getAsJsonArray("contents")
                    ?: sec.getAsJsonObject("itemSectionRenderer")?.getAsJsonArray("contents")
                    ?: continue

                for (itemElem in contents) {
                    val item = itemElem.asJsonObject.getAsJsonObject("musicResponsiveListItemRenderer") ?: continue
                    val track = parseResponsiveListItem(item, seenIds)
                    if (track != null) tracks.add(track)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Search InnerTube error: ${e.message}")
        }

        return SearchExecutionResult(topResult = topResult, items = tracks)
    }

    private fun parseResponsiveListItem(item: JsonObject, seenIds: MutableSet<String>): Track? {
        val flexCols = item.getAsJsonArray("flexColumns") ?: return null
        if (flexCols.size() < 2) return null

        val titleCol = flexCols[0].asJsonObject.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
        val titleRuns = titleCol.getAsJsonObject("text")?.getAsJsonArray("runs")
        val title = titleRuns?.get(0)?.asJsonObject?.get("text")?.asString ?: return null

        val subCol = flexCols[1].asJsonObject.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
        val subRuns = subCol.getAsJsonObject("text")?.getAsJsonArray("runs")
        val subtitle = subRuns?.joinToString("") { it.asJsonObject.get("text")?.asString ?: "" } ?: ""

        if (subtitle.contains("episode", ignoreCase = true) || subtitle.contains("podcast", ignoreCase = true)) {
            return null
        }

        var videoId: String? = null
        if (titleRuns.size() > 0) {
            videoId = titleRuns[0].asJsonObject
                .getAsJsonObject("navigationEndpoint")
                ?.getAsJsonObject("watchEndpoint")
                ?.get("videoId")?.asString
        }

        if (videoId.isNullOrBlank()) {
            videoId = item.getAsJsonObject("doubleTapEndpoint")?.getAsJsonObject("watchEndpoint")?.get("videoId")?.asString
                ?: item.getAsJsonObject("playlistItemData")?.get("videoId")?.asString
                ?: item.getAsJsonObject("overlay")
                    ?.getAsJsonObject("musicItemThumbnailOverlayRenderer")
                    ?.getAsJsonObject("content")
                    ?.getAsJsonObject("musicPlayButtonRenderer")
                    ?.getAsJsonObject("playNavigationEndpoint")
                    ?.getAsJsonObject("watchEndpoint")
                    ?.get("videoId")?.asString
        }

        val thumbs = item.getAsJsonObject("thumbnail")?.getAsJsonObject("musicThumbnailRenderer")
            ?.getAsJsonObject("thumbnail")?.getAsJsonArray("thumbnails")
        val rawThumb = thumbs?.lastOrNull()?.asJsonObject?.get("url")?.asString
        val thumbUrl = upgradeThumbnailUrl(rawThumb, videoId)

        if (videoId.isNullOrBlank() || !seenIds.add(videoId)) return null

        val durStr = extractDurationString(subtitle)
        val durSec = parseDurationToSec(durStr)
        val mvt = item.get("musicVideoType")?.asString ?: ""

        return Track(
            id = videoId,
            videoId = videoId,
            title = cleanTitle(title),
            artist = cleanArtistSubtitle(subtitle),
            duration = durSec,
            durationSec = durSec,
            durationString = durStr,
            thumbnail = thumbUrl,
            artwork = thumbUrl,
            isSong = true,
            isVideo = false,
            musicVideoType = mvt
        )
    }

    suspend fun getSearchSuggestions(prefix: String): List<SearchSuggestion> = withContext(Dispatchers.IO) {
        val query = prefix.trim()
        if (query.isEmpty()) return@withContext emptyList()

        try {
            val payload = JsonObject().apply {
                add("context", createWebRemixContext())
                addProperty("input", query)
            }

            val reqBuilder = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/music/get_search_suggestions")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")

            visitorData?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("X-Goog-Visitor-Id", it) }

            val response = client.newCall(reqBuilder.build()).execute()
            if (!response.isSuccessful) {
                response.close()
                return@withContext emptyList()
            }

            val body = response.body?.string() ?: ""
            response.close()

            val root = JsonParser.parseString(body).asJsonObject
            val contents = root.getAsJsonArray("contents") ?: return@withContext emptyList()
            val list = mutableListOf<SearchSuggestion>()
            val seenQueries = mutableSetOf<String>()
            val seenVideoIds = mutableSetOf<String>()

            for (secElem in contents) {
                val renderer = secElem.asJsonObject.getAsJsonObject("searchSuggestionsSectionRenderer") ?: continue
                val items = renderer.getAsJsonArray("contents") ?: continue
                for (itemElem in items) {
                    val itemObj = itemElem.asJsonObject

                    // 1. Direct playable song / entity suggestion
                    val responsive = itemObj.getAsJsonObject("musicResponsiveListItemRenderer")
                    if (responsive != null) {
                        val track = parseResponsiveListItem(responsive, seenVideoIds)
                        if (track != null) {
                            list.add(SearchSuggestion.Entity(track))
                            continue
                        }
                        // Non-playable entity (e.g. Artist) -> surface as query completion
                        val flexCols = responsive.getAsJsonArray("flexColumns")
                        val entityTitle = flexCols?.firstOrNull()?.asJsonObject
                            ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                            ?.getAsJsonObject("text")?.getAsJsonArray("runs")
                            ?.joinToString("") { it.asJsonObject.get("text")?.asString ?: "" }
                            ?.trim()
                        if (!entityTitle.isNullOrBlank() && seenQueries.add(entityTitle.lowercase())) {
                            list.add(SearchSuggestion.Query(entityTitle))
                        }
                        continue
                    }

                    // 2. Query text completion
                    val sRenderer = itemObj.getAsJsonObject("searchSuggestionRenderer")
                        ?: itemObj.getAsJsonObject("historySuggestionRenderer")
                        ?: continue
                    val navQuery = sRenderer.getAsJsonObject("navigationEndpoint")
                        ?.getAsJsonObject("searchEndpoint")
                        ?.get("query")?.asString
                    val runsText = sRenderer.getAsJsonObject("suggestion")?.getAsJsonArray("runs")
                        ?.joinToString("") { it.asJsonObject.get("text")?.asString ?: "" }
                    val text = (navQuery?.takeIf { it.isNotBlank() } ?: runsText)?.trim()
                    if (!text.isNullOrBlank() && seenQueries.add(text.lowercase())) {
                        list.add(SearchSuggestion.Query(text))
                    }
                }
            }

            list.take(10)
        } catch (e: Exception) {
            Log.e(TAG, "Search suggestions error: ${e.message}")
            emptyList()
        }
    }

    data class RadioChip(val title: String, val params: String)

    @Volatile
    var lastRadioContinuationToken: String? = null
        private set

    @Volatile
    var lastRadioChips: List<RadioChip> = emptyList()
        private set

    suspend fun fetchNextContinuation(continuationToken: String): List<Track> = withContext(Dispatchers.IO) {
        if (continuationToken.isBlank()) return@withContext emptyList()
        runCatching {
            val payload = JsonObject().apply {
                add("context", createWebRemixContext())
                addProperty("continuation", continuationToken)
                addProperty("isAudioOnly", true)
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/next")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
                .build()
            val res = client.newCall(req).execute()
            if (!res.isSuccessful) {
                res.close()
                return@withContext emptyList()
            }
            val body = res.body?.string().orEmpty()
            res.close()
            parseNextQueueJson(body, "")
        }.getOrElse { emptyList() }
    }

    suspend fun getUpNextQueue(videoId: String, artist: String, title: String): List<Track> = withContext(Dispatchers.IO) {
        val targetId = videoId.trim()
        if (targetId.isEmpty()) return@withContext emptyList()

        try {
            val payload = JsonObject().apply {
                add("context", createWebRemixContext())
                addProperty("videoId", targetId)
                addProperty("playlistId", "RDAMVM$targetId")
                addProperty("isAudioOnly", true)
                addProperty("enablePersistentPlaylistPanel", true)
                addProperty("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
            }

            val reqBuilder = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/next")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")

            visitorData?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("X-Goog-Visitor-Id", it) }

            val response = client.newCall(reqBuilder.build()).execute()
            if (!response.isSuccessful) {
                response.close()
                return@withContext emptyList()
            }

            val body = response.body?.string() ?: ""
            response.close()

            var tracks = parseNextQueueJson(body, targetId)

            // If RDAMVM returns empty or fewer than 5 tracks, fallback to RD radio endpoint
            if (tracks.size < 5) {
                Log.d(TAG, "RDAMVM returned ${tracks.size} tracks; trying fallback playlistId RD$targetId")
                val fallbackPayload = JsonObject().apply {
                    add("context", createWebRemixContext())
                    addProperty("videoId", targetId)
                    addProperty("playlistId", "RD$targetId")
                    addProperty("isAudioOnly", true)
                    addProperty("enablePersistentPlaylistPanel", true)
                    addProperty("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
                }
                val fallbackReq = reqBuilder.post(fallbackPayload.toString().toRequestBody(JSON_MEDIA)).build()
                val fallbackRes = client.newCall(fallbackReq).execute()
                if (fallbackRes.isSuccessful) {
                    val fallbackBody = fallbackRes.body?.string() ?: ""
                    fallbackRes.close()
                    val fallbackTracks = parseNextQueueJson(fallbackBody, targetId)
                    if (fallbackTracks.isNotEmpty()) {
                        tracks = fallbackTracks
                    }
                } else {
                    fallbackRes.close()
                }
            }

            tracks
        } catch (e: Exception) {
            Log.e(TAG, "getUpNextQueue failed: ${e.message}")
            emptyList()
        }
    }

    suspend fun getNextContinuation(continuationToken: String): List<Track> = withContext(Dispatchers.IO) {
        if (continuationToken.isBlank()) return@withContext emptyList()
        try {
            val payload = JsonObject().apply {
                add("context", createWebRemixContext())
                addProperty("continuation", continuationToken)
            }
            val reqBuilder = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/next")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")

            visitorData?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("X-Goog-Visitor-Id", it) }

            val response = client.newCall(reqBuilder.build()).execute()
            if (!response.isSuccessful) {
                response.close()
                return@withContext emptyList()
            }

            val body = response.body?.string() ?: ""
            response.close()
            parseContinuationQueueJson(body)
        } catch (e: Exception) {
            Log.e(TAG, "getNextContinuation failed: ${e.message}")
            emptyList()
        }
    }

    internal fun parseNextQueueJson(body: String, currentVideoId: String): List<Track> {
        val list = mutableListOf<Track>()
        try {
            val root = JsonParser.parseString(body).asJsonObject
            val tabs = root.getAsJsonObject("contents")
                ?.getAsJsonObject("singleColumnMusicWatchNextResultsRenderer")
                ?.getAsJsonObject("tabbedRenderer")
                ?.getAsJsonObject("watchNextTabbedResultsRenderer")
                ?.getAsJsonArray("tabs") ?: return emptyList()

            for (tabElem in tabs) {
                val renderer = tabElem.asJsonObject.getAsJsonObject("tabRenderer")?.getAsJsonObject("content")
                    ?.getAsJsonObject("musicQueueRenderer")?.getAsJsonObject("content")
                    ?.getAsJsonObject("playlistPanelRenderer") ?: continue

                // Extract continuation token if available
                val continuations = renderer.getAsJsonArray("continuations")
                if (continuations != null && continuations.size() > 0) {
                    val first = continuations.get(0).asJsonObject
                    lastRadioContinuationToken = first.getAsJsonObject("nextRadioContinuationData")?.get("continuation")?.asString
                        ?: first.getAsJsonObject("nextContinuationData")?.get("continuation")?.asString
                }

                val items = renderer.getAsJsonArray("contents") ?: continue
                for (itemElem in items) {
                    val panelObj = itemElem.asJsonObject
                    // Check if this item is a continuation item renderer
                    val continuationItem = panelObj.getAsJsonObject("continuationItemRenderer")
                    if (continuationItem != null && lastRadioContinuationToken == null) {
                        lastRadioContinuationToken = continuationItem.getAsJsonObject("continuationEndpoint")
                            ?.getAsJsonObject("continuationCommand")?.get("token")?.asString
                            ?: continuationItem.getAsJsonObject("nextRadioContinuationData")?.get("continuation")?.asString
                    }

                    val panelItem = panelObj.getAsJsonObject("playlistPanelVideoRenderer") ?: continue
                    val videoId = panelItem.get("videoId")?.asString ?: continue
                    if (videoId == currentVideoId) continue

                    val title = panelItem.getAsJsonObject("title")?.getAsJsonArray("runs")?.get(0)?.asJsonObject?.get("text")?.asString ?: continue
                    val longByline = panelItem.getAsJsonObject("longBylineText")?.getAsJsonArray("runs")
                    val subtitle = longByline?.joinToString("") { it.asJsonObject.get("text")?.asString ?: "" } ?: "Artist"
                    val durStr = panelItem.getAsJsonObject("lengthText")?.getAsJsonArray("runs")?.get(0)?.asJsonObject?.get("text")?.asString ?: ""
                    val thumbs = panelItem.getAsJsonObject("thumbnail")?.getAsJsonArray("thumbnails")
                    val rawThumb = thumbs?.lastOrNull()?.asJsonObject?.get("url")?.asString
                    val thumb = upgradeThumbnailUrl(rawThumb, videoId)

                    val durSec = parseDurationToSec(durStr)
                    list.add(
                        Track(
                            id = videoId,
                            videoId = videoId,
                            title = cleanTitle(title),
                            artist = cleanArtistSubtitle(subtitle),
                            duration = durSec,
                            durationSec = durSec,
                            durationString = durStr,
                            thumbnail = thumb,
                            artwork = thumb,
                            isSong = true
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing next queue json: ${e.message}")
        }
        return list
    }

    private fun parseContinuationQueueJson(body: String): List<Track> {
        val list = mutableListOf<Track>()
        try {
            val root = JsonParser.parseString(body).asJsonObject
            val playlistPanelContinuation = root.getAsJsonObject("continuationContents")
                ?.getAsJsonObject("playlistPanelContinuation") ?: return emptyList()

            // Update next continuation token
            val continuations = playlistPanelContinuation.getAsJsonArray("continuations")
            lastRadioContinuationToken = if (continuations != null && continuations.size() > 0) {
                val first = continuations.get(0).asJsonObject
                first.getAsJsonObject("nextRadioContinuationData")?.get("continuation")?.asString
                    ?: first.getAsJsonObject("nextContinuationData")?.get("continuation")?.asString
            } else null

            val items = playlistPanelContinuation.getAsJsonArray("contents") ?: return emptyList()
            for (itemElem in items) {
                val panelObj = itemElem.asJsonObject
                val continuationItem = panelObj.getAsJsonObject("continuationItemRenderer")
                if (continuationItem != null && lastRadioContinuationToken == null) {
                    lastRadioContinuationToken = continuationItem.getAsJsonObject("continuationEndpoint")
                        ?.getAsJsonObject("continuationCommand")?.get("token")?.asString
                        ?: continuationItem.getAsJsonObject("nextRadioContinuationData")?.get("continuation")?.asString
                }

                val panelItem = panelObj.getAsJsonObject("playlistPanelVideoRenderer") ?: continue
                val videoId = panelItem.get("videoId")?.asString ?: continue

                val title = panelItem.getAsJsonObject("title")?.getAsJsonArray("runs")?.get(0)?.asJsonObject?.get("text")?.asString ?: continue
                val longByline = panelItem.getAsJsonObject("longBylineText")?.getAsJsonArray("runs")
                val subtitle = longByline?.joinToString("") { it.asJsonObject.get("text")?.asString ?: "" } ?: "Artist"
                val durStr = panelItem.getAsJsonObject("lengthText")?.getAsJsonArray("runs")?.get(0)?.asJsonObject?.get("text")?.asString ?: ""
                val thumbs = panelItem.getAsJsonObject("thumbnail")?.getAsJsonArray("thumbnails")
                val rawThumb = thumbs?.lastOrNull()?.asJsonObject?.get("url")?.asString
                val thumb = upgradeThumbnailUrl(rawThumb, videoId)

                val durSec = parseDurationToSec(durStr)
                list.add(
                    Track(
                        id = videoId,
                        videoId = videoId,
                        title = cleanTitle(title),
                        artist = cleanArtistSubtitle(subtitle),
                        duration = durSec,
                        durationSec = durSec,
                        durationString = durStr,
                        thumbnail = thumb,
                        artwork = thumb,
                        isSong = true
                    )
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing continuation queue json: ${e.message}")
        }
        return list
    }

    // =========================================================================
    // DEEP CATALOG BROWSING: ALBUM, ARTIST, PLAYLIST, CHARTS
    // =========================================================================

    suspend fun getAlbum(browseId: String): AlbumInfo? = withContext(Dispatchers.IO) {
        if (browseId.isBlank()) return@withContext null
        try {
            val payload = JsonObject().apply {
                add("context", createWebRemixContext())
                addProperty("browseId", browseId)
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
            visitorData?.takeIf { it.isNotBlank() }?.let { req.header("X-Goog-Visitor-Id", it) }

            val res = client.newCall(req.build()).execute()
            if (!res.isSuccessful) { res.close(); return@withContext null }
            val body = res.body?.string() ?: ""
            res.close()

            parseAlbumJson(browseId, body)
        } catch (e: Exception) {
            Log.e(TAG, "getAlbum failed for $browseId: ${e.message}")
            null
        }
    }

    private fun parseAlbumJson(browseId: String, body: String): AlbumInfo? {
        return try {
            val root = JsonParser.parseString(body).asJsonObject
            val header = root.getAsJsonObject("header")?.getAsJsonObject("musicDetailHeaderRenderer")
                ?: root.getAsJsonObject("header")?.getAsJsonObject("musicResponsiveHeaderRenderer")

            val title = header?.getAsJsonObject("title")?.getAsJsonArray("runs")?.get(0)?.asJsonObject?.get("text")?.asString ?: "Album"
            val subRuns = header?.getAsJsonObject("subtitle")?.getAsJsonArray("runs")
            val artist = subRuns?.get(0)?.asJsonObject?.get("text")?.asString ?: "Artist"
            val year = subRuns?.lastOrNull()?.asJsonObject?.get("text")?.asString ?: ""
            val rawThumb = header?.getAsJsonObject("thumbnail")?.getAsJsonObject("croppedSquareThumbnailRenderer")
                ?.getAsJsonObject("thumbnail")?.getAsJsonArray("thumbnails")?.lastOrNull()?.asJsonObject?.get("url")?.asString
            val thumb = upgradeThumbnailUrl(rawThumb, null)

            val tracks = mutableListOf<Track>()
            val seen = mutableSetOf<String>()
            val contents = root.getAsJsonObject("contents")?.getAsJsonObject("singleColumnBrowseResultsRenderer")
                ?.getAsJsonArray("tabs")?.get(0)?.asJsonObject?.getAsJsonObject("tabRenderer")
                ?.getAsJsonObject("content")?.getAsJsonObject("sectionListRenderer")?.getAsJsonArray("contents")

            contents?.forEach { sec ->
                val shelf = sec.asJsonObject.getAsJsonObject("musicShelfRenderer") ?: return@forEach
                val items = shelf.getAsJsonArray("contents") ?: return@forEach
                for (item in items) {
                    val listItem = item.asJsonObject.getAsJsonObject("musicResponsiveListItemRenderer") ?: continue
                    val t = parseResponsiveListItem(listItem, seen)
                    if (t != null) tracks.add(t)
                }
            }

            AlbumInfo(
                browseId = browseId,
                title = cleanTitle(title),
                artist = artist,
                year = year,
                thumbnail = thumb,
                tracks = tracks
            )
        } catch (e: Exception) {
            Log.e(TAG, "parseAlbumJson error: ${e.message}")
            null
        }
    }

    suspend fun getArtist(browseId: String): ArtistInfo? = withContext(Dispatchers.IO) {
        if (browseId.isBlank()) return@withContext null
        try {
            val payload = JsonObject().apply {
                add("context", createWebRemixContext())
                addProperty("browseId", browseId)
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
            visitorData?.takeIf { it.isNotBlank() }?.let { req.header("X-Goog-Visitor-Id", it) }

            val res = client.newCall(req.build()).execute()
            if (!res.isSuccessful) { res.close(); return@withContext null }
            val body = res.body?.string() ?: ""
            res.close()

            parseArtistJson(browseId, body)
        } catch (e: Exception) {
            Log.e(TAG, "getArtist failed for $browseId: ${e.message}")
            null
        }
    }

    private fun parseArtistJson(browseId: String, body: String): ArtistInfo? {
        return try {
            val root = JsonParser.parseString(body).asJsonObject
            val header = root.getAsJsonObject("header")?.getAsJsonObject("musicVisualHeaderRenderer")
                ?: root.getAsJsonObject("header")?.getAsJsonObject("musicHeaderRenderer")

            val name = header?.getAsJsonObject("title")?.getAsJsonArray("runs")?.get(0)?.asJsonObject?.get("text")?.asString ?: "Artist"
            val rawThumb = header?.getAsJsonObject("thumbnail")?.getAsJsonObject("musicThumbnailRenderer")
                ?.getAsJsonObject("thumbnail")?.getAsJsonArray("thumbnails")?.lastOrNull()?.asJsonObject?.get("url")?.asString
            val thumb = upgradeThumbnailUrl(rawThumb, null)

            val topSongs = mutableListOf<Track>()
            val seen = mutableSetOf<String>()
            val contents = root.getAsJsonObject("contents")?.getAsJsonObject("singleColumnBrowseResultsRenderer")
                ?.getAsJsonArray("tabs")?.get(0)?.asJsonObject?.getAsJsonObject("tabRenderer")
                ?.getAsJsonObject("content")?.getAsJsonObject("sectionListRenderer")?.getAsJsonArray("contents")

            contents?.forEach { sec ->
                val shelf = sec.asJsonObject.getAsJsonObject("musicShelfRenderer") ?: return@forEach
                val items = shelf.getAsJsonArray("contents") ?: return@forEach
                for (item in items) {
                    val listItem = item.asJsonObject.getAsJsonObject("musicResponsiveListItemRenderer") ?: continue
                    val t = parseResponsiveListItem(listItem, seen)
                    if (t != null) topSongs.add(t)
                }
            }

            ArtistInfo(
                browseId = browseId,
                name = name,
                thumbnail = thumb,
                topSongs = topSongs.take(15)
            )
        } catch (e: Exception) {
            Log.e(TAG, "parseArtistJson error: ${e.message}")
            null
        }
    }

    suspend fun getPlaylist(browseId: String): PlaylistInfo? = withContext(Dispatchers.IO) {
        val effectiveId = if (browseId.startsWith("VL") || browseId.startsWith("RDCLAK")) browseId else "VL$browseId"
        try {
            val payload = JsonObject().apply {
                add("context", createWebRemixContext())
                addProperty("browseId", effectiveId)
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
            visitorData?.takeIf { it.isNotBlank() }?.let { req.header("X-Goog-Visitor-Id", it) }

            val res = client.newCall(req.build()).execute()
            if (!res.isSuccessful) { res.close(); return@withContext null }
            val body = res.body?.string() ?: ""
            res.close()

            parsePlaylistJson(effectiveId, body)
        } catch (e: Exception) {
            Log.e(TAG, "getPlaylist failed for $effectiveId: ${e.message}")
            null
        }
    }

    private fun parsePlaylistJson(browseId: String, body: String): PlaylistInfo? {
        return try {
            val root = JsonParser.parseString(body).asJsonObject
            val header = root.getAsJsonObject("header")?.getAsJsonObject("musicDetailHeaderRenderer")
                ?: root.getAsJsonObject("header")?.getAsJsonObject("musicResponsiveHeaderRenderer")

            val title = header?.getAsJsonObject("title")?.getAsJsonArray("runs")?.get(0)?.asJsonObject?.get("text")?.asString ?: "Playlist"
            val subRuns = header?.getAsJsonObject("subtitle")?.getAsJsonArray("runs")
            val author = subRuns?.get(0)?.asJsonObject?.get("text")?.asString ?: ""
            val rawThumb = header?.getAsJsonObject("thumbnail")?.getAsJsonObject("croppedSquareThumbnailRenderer")
                ?.getAsJsonObject("thumbnail")?.getAsJsonArray("thumbnails")?.lastOrNull()?.asJsonObject?.get("url")?.asString
            val thumb = upgradeThumbnailUrl(rawThumb, null)

            val tracks = mutableListOf<Track>()
            val seen = mutableSetOf<String>()
            val contents = root.getAsJsonObject("contents")?.getAsJsonObject("singleColumnBrowseResultsRenderer")
                ?.getAsJsonArray("tabs")?.get(0)?.asJsonObject?.getAsJsonObject("tabRenderer")
                ?.getAsJsonObject("content")?.getAsJsonObject("sectionListRenderer")?.getAsJsonArray("contents")

            contents?.forEach { sec ->
                val shelf = sec.asJsonObject.getAsJsonObject("musicPlaylistShelfRenderer") ?: return@forEach
                val items = shelf.getAsJsonArray("contents") ?: return@forEach
                for (item in items) {
                    val listItem = item.asJsonObject.getAsJsonObject("musicResponsiveListItemRenderer") ?: continue
                    val t = parseResponsiveListItem(listItem, seen)
                    if (t != null) tracks.add(t)
                }
            }

            PlaylistInfo(
                browseId = browseId,
                title = cleanTitle(title),
                author = author,
                trackCount = tracks.size,
                thumbnail = thumb,
                tracks = tracks
            )
        } catch (e: Exception) {
            Log.e(TAG, "parsePlaylistJson error: ${e.message}")
            null
        }
    }

    suspend fun getCharts(countryCode: String = "IN"): ChartsResult = withContext(Dispatchers.IO) {
        try {
            val payload = JsonObject().apply {
                add("context", JsonObject().apply {
                    add("client", JsonObject().apply {
                        addProperty("clientName", "WEB_REMIX")
                        addProperty("clientVersion", "1.20260213.01.00")
                        addProperty("hl", "en")
                        addProperty("gl", countryCode)
                        if (!visitorData.isNullOrBlank()) addProperty("visitorData", visitorData)
                    })
                })
                addProperty("browseId", "FEmusic_charts")
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
            visitorData?.takeIf { it.isNotBlank() }?.let { req.header("X-Goog-Visitor-Id", it) }

            val res = client.newCall(req.build()).execute()
            if (!res.isSuccessful) { res.close(); return@withContext ChartsResult(countryCode) }
            val body = res.body?.string() ?: ""
            res.close()

            parseChartsJson(countryCode, body)
        } catch (e: Exception) {
            Log.e(TAG, "getCharts failed: ${e.message}")
            ChartsResult(countryCode)
        }
    }

    suspend fun getHomeFeed(countryCode: String = "IN", moodFilter: String? = null): HomeFeedResult = withContext(Dispatchers.IO) {
        val quickPicks = mutableListOf<Track>()
        val trending = mutableListOf<Track>()
        val newReleases = mutableListOf<Track>()
        val charts = mutableListOf<Track>()
        val seen = mutableSetOf<String>()

        if (!moodFilter.isNullOrBlank()) {
            val moodSongs = searchMusic("$moodFilter songs")
            return@withContext HomeFeedResult(
                quickPicks = moodSongs.take(8),
                trending = moodSongs.drop(8).take(12),
                newReleases = moodSongs.drop(20).take(8),
                charts = moodSongs.takeLast(10)
            )
        }

        try {
            val payload = JsonObject().apply {
                add("context", JsonObject().apply {
                    add("client", JsonObject().apply {
                        addProperty("clientName", "WEB_REMIX")
                        addProperty("clientVersion", "1.20260213.01.00")
                        addProperty("hl", "en")
                        addProperty("gl", countryCode)
                        if (!visitorData.isNullOrBlank()) addProperty("visitorData", visitorData)
                    })
                })
                addProperty("browseId", "FEmusic_home")
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("User-Agent", PlayerClient.WEB_USER_AGENT)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", "1.20260213.01.00")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
            visitorData?.takeIf { it.isNotBlank() }?.let { req.header("X-Goog-Visitor-Id", it) }

            val res = client.newCall(req.build()).execute()
            if (res.isSuccessful) {
                val body = res.body?.string().orEmpty()
                res.close()
                if (body.isNotBlank()) {
                    val root = JsonParser.parseString(body).asJsonObject
                    val sections = root.getAsJsonObject("contents")
                        ?.getAsJsonObject("singleColumnBrowseResultsRenderer")
                        ?.getAsJsonArray("tabs")?.get(0)?.asJsonObject
                        ?.getAsJsonObject("tabRenderer")?.getAsJsonObject("content")
                        ?.getAsJsonObject("sectionListRenderer")?.getAsJsonArray("contents")

                    sections?.forEach { secElem ->
                        val secObj = secElem.asJsonObject
                        val carousel = secObj.getAsJsonObject("musicCarouselShelfRenderer")
                        val shelf = secObj.getAsJsonObject("musicShelfRenderer")
                        val header = carousel?.getAsJsonObject("header")?.getAsJsonObject("musicCarouselShelfBasicHeaderRenderer")
                            ?: shelf?.getAsJsonObject("header")?.getAsJsonObject("musicHeaderRenderer")
                        val titleRuns = header?.getAsJsonObject("title")?.getAsJsonArray("runs")
                        val sectionTitle = titleRuns?.get(0)?.asJsonObject?.get("text")?.asString.orEmpty().lowercase()

                        val items = carousel?.getAsJsonArray("contents") ?: shelf?.getAsJsonArray("contents")
                        if (items != null) {
                            for (itemElem in items) {
                                val listItem = itemElem.asJsonObject.getAsJsonObject("musicResponsiveListItemRenderer")
                                    ?: itemElem.asJsonObject.getAsJsonObject("musicTwoRowItemRenderer")
                                if (listItem != null) {
                                    val t = parseResponsiveListItem(listItem, seen)
                                    if (t != null) {
                                        when {
                                            sectionTitle.contains("quick") || sectionTitle.contains("listen again") || sectionTitle.contains("picked") -> quickPicks.add(t)
                                            sectionTitle.contains("trending") || sectionTitle.contains("hot") -> trending.add(t)
                                            sectionTitle.contains("new") || sectionTitle.contains("release") -> newReleases.add(t)
                                            else -> charts.add(t)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                res.close()
            }
        } catch (e: Exception) {
            Log.w(TAG, "getHomeFeed network request failed: ${e.message}")
        }

        // Tier 2 Fallback: If FEmusic_home yielded empty or few items, backfill from Charts and curated queries
        if (quickPicks.isEmpty() && trending.isEmpty()) {
            val chartData = getCharts(countryCode)
            if (chartData.topSongs.isNotEmpty()) {
                quickPicks.addAll(chartData.topSongs.take(10))
                trending.addAll(chartData.trending.ifEmpty { chartData.topSongs.drop(10) })
            }
        }

        if (quickPicks.isEmpty() || trending.isEmpty()) {
            val curated = searchMusic("Top Hits 2026")
            if (quickPicks.isEmpty()) quickPicks.addAll(curated.take(8))
            if (trending.isEmpty()) trending.addAll(curated.drop(8).take(12))
        }

        HomeFeedResult(
            quickPicks = quickPicks.distinctBy { it.effectiveId },
            trending = trending.distinctBy { it.effectiveId },
            newReleases = newReleases.distinctBy { it.effectiveId },
            charts = charts.distinctBy { it.effectiveId }
        )
    }

    private fun parseChartsJson(countryCode: String, body: String): ChartsResult {
        val topSongs = mutableListOf<Track>()
        val seen = mutableSetOf<String>()
        try {
            val root = JsonParser.parseString(body).asJsonObject
            val contents = root.getAsJsonObject("contents")?.getAsJsonObject("singleColumnBrowseResultsRenderer")
                ?.getAsJsonArray("tabs")?.get(0)?.asJsonObject?.getAsJsonObject("tabRenderer")
                ?.getAsJsonObject("content")?.getAsJsonObject("sectionListRenderer")?.getAsJsonArray("contents")

            contents?.forEach { sec ->
                val items = sec.asJsonObject.getAsJsonObject("musicCarouselShelfRenderer")?.getAsJsonArray("contents")
                    ?: sec.asJsonObject.getAsJsonObject("musicShelfRenderer")?.getAsJsonArray("contents")
                    ?: return@forEach

                for (item in items) {
                    val listItem = item.asJsonObject.getAsJsonObject("musicResponsiveListItemRenderer") ?: continue
                    val t = parseResponsiveListItem(listItem, seen)
                    if (t != null) topSongs.add(t)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "parseChartsJson error: ${e.message}")
        }
        return ChartsResult(
            country = countryCode,
            topSongs = topSongs.take(25),
            trending = topSongs.drop(25).take(25)
        )
    }

    private fun createWebRemixContext(): JsonObject {
        return JsonObject().apply {
            add("client", JsonObject().apply {
                addProperty("clientName", "WEB_REMIX")
                addProperty("clientVersion", "1.20260213.01.00")
                addProperty("hl", "en")
                addProperty("gl", "IN")
                if (!visitorData.isNullOrBlank()) {
                    addProperty("visitorData", visitorData)
                }
            })
        }
    }

    private fun upgradeThumbnailUrl(rawUrl: String?, videoId: String?): String {
        if (!rawUrl.isNullOrBlank()) {
            if (rawUrl.contains("=w") || rawUrl.contains("=s")) {
                return rawUrl.replace(Regex("=w\\d+-h\\d+.*"), "=w544-h544-l90-rj")
                    .replace(Regex("=s\\d+.*"), "=s544-c-k")
            }
            return rawUrl
        }
        return if (!videoId.isNullOrBlank()) "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" else ""
    }

    private fun cleanTitle(title: String): String {
        return title
            .replace(Regex("&amp;", RegexOption.IGNORE_CASE), "&")
            .replace(Regex("&quot;", RegexOption.IGNORE_CASE), "\"")
            .replace(Regex("&#39;", RegexOption.IGNORE_CASE), "'")
            .trim()
    }

    private fun cleanArtistSubtitle(subtitle: String): String {
        var str = subtitle
            .replace(Regex("^Song\\s*•\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^Video\\s*•\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^Episode\\s*•\\s*", RegexOption.IGNORE_CASE), "")

        val parts = str.split("•").map { it.trim() }.filter { it.isNotEmpty() }
        val dateRegex = Regex("^[A-Za-z]{3}\\s*\\d{1,2},?\\s*\\d{4}$")
        val viewRegex = Regex("^\\d+(\\.\\d+)?[BBMK]?\\s*views?$", RegexOption.IGNORE_CASE)
        val timeRegex = Regex("^\\d+:\\d+$")

        val filtered = parts.filter { !dateRegex.matches(it) && !viewRegex.matches(it) && !timeRegex.matches(it) && it != "Episode" }
        val candidate = if (filtered.isNotEmpty()) filtered[0] else (parts.firstOrNull() ?: "Artist")
        return candidate.replace(Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("VEVO$", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifEmpty { "Artist" }
    }

    private fun extractDurationString(subtitle: String): String {
        val m = Pattern.compile("(\\d{1,2}:\\d{2})").matcher(subtitle)
        return if (m.find()) m.group(1) ?: "" else ""
    }

    private fun parseDurationToSec(dur: String): Long {
        if (dur.isBlank()) return 0L
        val parts = dur.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0L
        }
    }

    private fun cleanLyricsTitle(title: String): String {
        return title
            .replace(Regex("\\|.*$"), "")
            .replace(Regex("\\((feat\\.?|ft\\.?|with)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[(feat\\.?|ft\\.?|with)[^\\]]*\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\((official|lyrics?|audio|video|visualizer).*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[(official|lyrics?|audio|video|visualizer).*?\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*-\\s*(remaster(ed)?(\\s+\\d{4})?|lyric\\s+video).*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(official(\\s+(music\\s+)?(audio|video|lyrics?))?|lyric\\s+video|lyrics?)\\b", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun getPrimaryLyricsArtist(artist: String): String {
        return artist.split(Regex("\\s+(feat\\.?|ft\\.?|with|x)\\s+|\\s*,\\s*|\\s*&\\s*", RegexOption.IGNORE_CASE))
            .firstOrNull()?.trim() ?: artist
    }

    private data class ClientContext(
        val name: String,
        val version: String,
        val clientNumber: String,
        val userAgent: String,
        val osName: String? = null,
        val osVersion: String? = null,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val androidSdkVersion: Int? = null
    )

    private data class ParsedFormat(
        val itag: Int,
        val mimeType: String,
        val bitrate: Long,
        val url: String
    )
}
