package com.melopair.app.stems

import android.content.Context
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melopair.app.innertube.InnerTubeAudioPlugin
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.network.PlayerClient
import com.melopair.app.offline.OfflineDownloadManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Cloud & LAN 4-stem separator:
 * 1. Checks [StemCacheManager.getStemFiles] first (0 ms local load).
 * 2. Priority 1: Checks if EchoPlayerDesktop is reachable on local Wi-Fi (`:38472/api/separate-stems`)
 *    for RTX 3050 GPU separation (~4–6s).
 * 3. Priority 2: Falls back to Cloudflare Worker (`/api/stems/separate` -> ZeroGPU `htdemucs`).
 * 4. Downloads all 4 stems (`vocals`, `drums`, `bass`, `other`) in parallel, validates sizes,
 *    and commits them to [StemCacheManager].
 */
class CloudStemRepository(
    private val context: Context,
    private val stemCacheManager: StemCacheManager = StemCacheManager(context)
) {
    companion object {
        private const val TAG = "CloudStemRepository"
        private const val CLOUD_STEMS_ENDPOINT =
            "https://melopair-cloudflare.melopair.workers.dev/api/stems/separate"
        private const val MIN_VALID_STEM_BYTES = 10_240L // 10 KB floor
    }

    private val appContext = context.applicationContext

    private val lanClient by lazy {
        MeloPairNetwork.okHttpClient.newBuilder()
            .connectTimeout(1500, TimeUnit.MILLISECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val cloudClient by lazy {
        MeloPairNetwork.okHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    suspend fun separateTrack(
        trackId: String,
        trackTitle: String = "",
        localAudioPath: String? = null,
        streamUrl: String? = null
    ): Result<StemFileSet> = withContext(Dispatchers.IO) {
        stemCacheManager.getStemFiles(trackId)?.let { cached ->
            OnnxStemSeparator.updateJobState(StemJobState.Completed(trackId, cached, trackTitle))
            return@withContext Result.success(cached)
        }

        val workDir = File(
            appContext.cacheDir,
            "melopair_stems_tmp_${StemCacheManager.sanitizeTrackId(trackId)}"
        )
        if (workDir.exists()) workDir.deleteRecursively()
        workDir.mkdirs()

        try {
            currentCoroutineContext().ensureActive()

            // Priority 1: Local Wi-Fi offload to Desktop RTX 3050 if reachable
            val lanResult = tryDesktopLanSeparation(trackId, trackTitle, workDir)
            if (lanResult != null) {
                OnnxStemSeparator.updateJobState(StemJobState.Completed(trackId, lanResult, trackTitle))
                return@withContext Result.success(lanResult)
            }

            // Priority 2: Cloud Worker Pipeline
            OnnxStemSeparator.updateJobState(
                StemJobState.Preparing(trackId, "Separating 4 stems in cloud (~15s)...", trackTitle)
            )

            var uploadFile = localAudioPath
                ?.takeIf { it.isNotBlank() }
                ?.let { File(it) }
                ?.takeIf { it.exists() && it.length() > 0L }
                ?: OfflineDownloadManager(appContext).getDownloadedFile(trackId)?.takeIf { it.exists() && it.length() > 0L }

            if (uploadFile == null) {
                OnnxStemSeparator.updateJobState(
                    StemJobState.Preparing(trackId, "Fetching audio for cloud separation...", trackTitle)
                )
                val resolved = runCatching {
                    InnerTubeAudioPlugin(appContext).resolveAudioStream(
                        videoId = trackId,
                        fallbackTitle = trackTitle
                    )
                }.getOrNull()

                val targetUrl = resolved?.url?.takeIf { it.isNotBlank() } ?: streamUrl?.takeIf { it.isNotBlank() }
                if (targetUrl != null) {
                    val tempAudio = File(workDir, "source_audio.m4a")
                    val headers = if (resolved != null) {
                        buildMap {
                            put("User-Agent", resolved.userAgent)
                            putAll(resolved.headers)
                        }
                    } else if (targetUrl.contains("googlevideo.com", ignoreCase = true)) {
                        PlayerClient.forStreamUrl(targetUrl).mediaHeaders()
                    } else {
                        emptyMap()
                    }
                    if (runCatching { downloadAudioToFile(targetUrl, headers, tempAudio) }.isSuccess &&
                        tempAudio.exists() && tempAudio.length() > 0L
                    ) {
                        uploadFile = tempAudio
                    }
                }
            }

            val requestBody = if (uploadFile != null) {
                MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart(
                        "audio",
                        uploadFile.name,
                        uploadFile.asRequestBody("audio/*".toMediaType())
                    )
                    .build()
            } else {
                val payload = JsonObject().apply {
                    addProperty("videoId", trackId)
                }
                payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            }

            val request = Request.Builder()
                .url(CLOUD_STEMS_ENDPOINT)
                .post(requestBody)
                .build()

            OnnxStemSeparator.updateJobState(
                StemJobState.Separating(
                    trackId = trackId,
                    progressPercent = 25,
                    chunkIndex = 1,
                    totalChunks = 4,
                    trackTitle = trackTitle
                )
            )

            val stemUrls = cloudClient.newCall(request).execute().use { res ->
                val bodyStr = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val errMsg = runCatching {
                        JsonParser.parseString(bodyStr).asJsonObject.get("error")?.asString
                    }.getOrNull() ?: "Cloud stem API error (HTTP ${res.code})"
                    throw IllegalStateException(errMsg)
                }
                parseStemUrls(bodyStr, baseUrl = null)
            }

            OnnxStemSeparator.updateJobState(
                StemJobState.Separating(
                    trackId = trackId,
                    progressPercent = 65,
                    chunkIndex = 2,
                    totalChunks = 4,
                    trackTitle = trackTitle
                )
            )

            downloadAllStemsParallel(stemUrls, workDir, cloudClient)

            val committed = stemCacheManager.commitStems(
                trackId = trackId,
                tempDir = workDir,
                sampleRate = 44100,
                channels = 2,
                durationMs = 0L
            )
            OnnxStemSeparator.updateJobState(StemJobState.Completed(trackId, committed, trackTitle))
            Result.success(committed)
        } catch (ce: CancellationException) {
            OnnxStemSeparator.updateJobState(StemJobState.Cancelled(trackId))
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Cloud stem separation failed for $trackId: ${t.message}", t)
            OnnxStemSeparator.updateJobState(
                StemJobState.Failed(trackId, t.message ?: "Cloud stem separation failed", trackTitle)
            )
            Result.failure(t)
        } finally {
            runCatching { workDir.deleteRecursively() }
        }
    }

    private suspend fun tryDesktopLanSeparation(
        trackId: String,
        trackTitle: String,
        workDir: File
    ): StemFileSet? {
        val rawHost = appContext
            .getSharedPreferences("melopair_settings", Context.MODE_PRIVATE)
            .getString("lastDesktopHostAddress", null)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return null

        val hostWithPort = if (rawHost.contains(":")) rawHost else "$rawHost:38472"
        val baseUrl = "http://$hostWithPort"

        return runCatching {
            OnnxStemSeparator.updateJobState(
                StemJobState.Preparing(trackId, "Offloading to Desktop GPU ($hostWithPort)...", trackTitle)
            )
            val payload = JsonObject().apply {
                addProperty("videoId", trackId)
                if (trackTitle.isNotBlank()) addProperty("title", trackTitle)
            }
            val req = Request.Builder()
                .url("$baseUrl/api/separate-stems")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val stemUrls = lanClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val bodyStr = res.body?.string().orEmpty()
                parseStemUrls(bodyStr, baseUrl = baseUrl)
            }

            OnnxStemSeparator.updateJobState(
                StemJobState.Separating(
                    trackId = trackId,
                    progressPercent = 70,
                    chunkIndex = 3,
                    totalChunks = 4,
                    trackTitle = trackTitle
                )
            )
            downloadAllStemsParallel(stemUrls, workDir, lanClient)
            stemCacheManager.commitStems(
                trackId = trackId,
                tempDir = workDir,
                sampleRate = 44100,
                channels = 2,
                durationMs = 0L
            )
        }.onFailure {
            Log.d(TAG, "Desktop LAN offload unavailable ($hostWithPort): ${it.message}")
        }.getOrNull()
    }

    private fun parseStemUrls(bodyStr: String, baseUrl: String?): List<Pair<String, String>> {
        val json = JsonParser.parseString(bodyStr).asJsonObject
        fun resolveUrl(raw: String): String {
            if (raw.isBlank()) return ""
            return if (raw.startsWith("http://") || raw.startsWith("https://") || baseUrl == null) {
                raw
            } else {
                val sep = if (raw.startsWith("/")) "" else "/"
                "$baseUrl$sep$raw"
            }
        }

        val vocals = resolveUrl(json.get("vocalsUrl")?.asString.orEmpty())
        val drums = resolveUrl(json.get("drumsUrl")?.asString.orEmpty())
        val bass = resolveUrl(json.get("bassUrl")?.asString.orEmpty())
        val other = resolveUrl(json.get("otherUrl")?.asString.orEmpty())

        if (vocals.isBlank() || drums.isBlank() || bass.isBlank() || other.isBlank()) {
            throw IllegalStateException(
                "Stem endpoint did not return all 4 stems (vocals=${vocals.isNotBlank()}, drums=${drums.isNotBlank()}, bass=${bass.isNotBlank()}, other=${other.isNotBlank()})"
            )
        }

        return listOf(
            StemCacheManager.FILE_VOCALS to vocals,
            StemCacheManager.FILE_DRUMS to drums,
            StemCacheManager.FILE_BASS to bass,
            StemCacheManager.FILE_OTHER to other
        )
    }

    private suspend fun downloadAllStemsParallel(
        stemUrls: List<Pair<String, String>>,
        workDir: File,
        client: okhttp3.OkHttpClient
    ) = coroutineScope {
        val sizes = stemUrls.map { (fileName, url) ->
            async(Dispatchers.IO) {
                val dest = File(workDir, fileName)
                downloadStemFile(url, dest, client)
                val len = dest.length()
                if (len < MIN_VALID_STEM_BYTES) {
                    throw IllegalStateException("Downloaded stem $fileName is invalid/too small ($len bytes)")
                }
                fileName to len
            }
        }.awaitAll()
        Log.i(TAG, "Downloaded 4 stems in parallel: ${sizes.joinToString { "${it.first}=${it.second}B" }}")
    }

    private fun downloadAudioToFile(url: String, headers: Map<String, String>, destFile: File) {
        val reqBuilder = Request.Builder().url(url).get()
        headers.forEach { (k, v) ->
            if (!k.equals("host", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        cloudClient.newCall(reqBuilder.build()).execute().use { res ->
            if (!res.isSuccessful) {
                throw IllegalStateException("Source audio fetch failed (${res.code})")
            }
            val body = res.body ?: throw IllegalStateException("Empty source audio body")
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                    output.flush()
                }
            }
        }
    }

    private fun downloadStemFile(url: String, destFile: File, client: okhttp3.OkHttpClient) {
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw IllegalStateException("Failed to download ${destFile.name} (HTTP ${res.code})")
            }
            val body = res.body ?: throw IllegalStateException("Empty stem download body for ${destFile.name}")
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                    output.flush()
                }
            }
        }
    }
}
