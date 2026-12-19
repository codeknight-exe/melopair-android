package com.melopair.app.innertube

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.melopair.app.network.CloudflareConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class InnerTubeClientSpec(
    val name: String = "",
    val version: String = "",
    val clientNumber: String = "",
    val userAgent: String = "",
    val osName: String? = null,
    val osVersion: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val androidSdkVersion: Int? = null
)

private data class RemoteClientConfigResponse(
    val version: Int = 1,
    val ttlSeconds: Long = 21600L,
    val webRemixClientVersion: String? = null,
    val clients: List<InnerTubeClientSpec> = emptyList()
)

/**
 * Fetches and caches the InnerTube player client list from Cloudflare Worker
 * (`GET /config/innertube-clients`) for 6-12 hours, falling back to the
 * bundled defaults when offline or unreachable.
 */
class InnerTubeClientConfigManager(
    context: Context,
    private val client: OkHttpClient
) {
    companion object {
        private const val TAG = "InnerTubeClientConfig"
        private const val PREFS = "melopair_innertube_client_config"
        private const val KEY_JSON = "clients_json"
        private const val KEY_FETCHED_AT = "fetched_at_ms"
        private const val KEY_TTL_MS = "ttl_ms"
        private const val DEFAULT_TTL_MS = 6L * 60 * 60 * 1000L // 6 hours
        private const val MIN_TTL_MS = 1L * 60 * 60 * 1000L     // 1 hour
        private const val MAX_TTL_MS = 12L * 60 * 60 * 1000L    // 12 hours
        private const val FORCE_REFRESH_MIN_INTERVAL_MS = 5L * 60 * 1000L

        val DEFAULT_CLIENTS: List<InnerTubeClientSpec> = listOf(
            InnerTubeClientSpec(
                name = "VISIONOS",
                version = "0.1",
                clientNumber = "101",
                userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
                osName = "visionOS",
                osVersion = "1.3.21O771",
                deviceMake = "Apple",
                deviceModel = "RealityDevice14,1"
            ),
            InnerTubeClientSpec(
                name = "ANDROID_VR",
                version = "1.65.10",
                clientNumber = "28",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                osName = "Android",
                osVersion = "12L",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                androidSdkVersion = 32
            ),
            InnerTubeClientSpec(
                name = "ANDROID",
                version = "21.03.38",
                clientNumber = "3",
                userAgent = "com.google.android.youtube/21.03.38 (Linux; U; Android 14) gzip",
                androidSdkVersion = 34
            ),
            InnerTubeClientSpec(
                name = "IOS",
                version = "21.03.1",
                clientNumber = "5",
                userAgent = "com.google.ios.youtube/21.03.1 (iPhone16,2; U; CPU iOS 18_2 like Mac OS X;)",
                osVersion = "18.2.22C152"
            )
        )
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val gson = Gson()

    @Volatile
    private var memoryClients: List<InnerTubeClientSpec>? = null

    @Volatile
    private var memoryFetchedAtMs: Long = 0L

    @Volatile
    private var memoryTtlMs: Long = DEFAULT_TTL_MS

    fun getConfigAgeMs(): Long? {
        val fetchedAt = memoryFetchedAtMs.takeIf { it > 0L } ?: prefs.getLong(KEY_FETCHED_AT, 0L)
        return if (fetchedAt > 0L) (System.currentTimeMillis() - fetchedAt).coerceAtLeast(0L) else null
    }

    fun clearCachedConfig() {
        memoryClients = null
        memoryFetchedAtMs = 0L
        memoryTtlMs = DEFAULT_TTL_MS
        prefs.edit()
            .remove(KEY_JSON)
            .remove(KEY_FETCHED_AT)
            .remove(KEY_TTL_MS)
            .apply()
        Log.i(TAG, "Cleared cached InnerTube client config")
    }

    suspend fun getClients(forceRefresh: Boolean = false): List<InnerTubeClientSpec> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val mem = memoryClients
        if (!forceRefresh && !mem.isNullOrEmpty() && (now - memoryFetchedAtMs) < memoryTtlMs) {
            return@withContext mem
        }

        val diskClients = loadFromDisk(now)
        if (!forceRefresh && diskClients != null) {
            memoryClients = diskClients
            return@withContext diskClients
        }

        if (forceRefresh && (now - memoryFetchedAtMs) < FORCE_REFRESH_MIN_INTERVAL_MS && !mem.isNullOrEmpty()) {
            return@withContext mem
        }

        val fetched = fetchRemoteClients()
        if (!fetched.isNullOrEmpty()) {
            memoryClients = fetched
            return@withContext fetched
        }

        // Worker fetch failed or returned invalid data: do not keep a stale/bad config cached.
        clearCachedConfig()
        DEFAULT_CLIENTS
    }

    private fun loadFromDisk(now: Long): List<InnerTubeClientSpec>? {
        val raw = prefs.getString(KEY_JSON, null) ?: return null
        val fetchedAt = prefs.getLong(KEY_FETCHED_AT, 0L)
        val ttl = prefs.getLong(KEY_TTL_MS, DEFAULT_TTL_MS).coerceIn(MIN_TTL_MS, MAX_TTL_MS)
        if ((now - fetchedAt) >= ttl) return null
        return runCatching {
            val parsed = gson.fromJson(raw, RemoteClientConfigResponse::class.java)
            val valid = parsed?.clients?.filter {
                it.name.isNotBlank() && it.version.isNotBlank() && it.clientNumber.isNotBlank() && it.userAgent.isNotBlank()
            }.orEmpty()
            if (valid.isNotEmpty()) {
                memoryFetchedAtMs = fetchedAt
                memoryTtlMs = ttl
                valid
            } else {
                clearCachedConfig()
                null
            }
        }.onFailure {
            clearCachedConfig()
        }.getOrNull()
    }

    private fun fetchRemoteClients(): List<InnerTubeClientSpec>? {
        return runCatching {
            val shortClient = client.newBuilder()
                .callTimeout(5, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/config/innertube-clients")
                .header("Accept", "application/json")
                .build()
            val res = shortClient.newCall(req).execute()
            val body = res.body?.string().orEmpty()
            val ok = res.isSuccessful
            res.close()
            if (!ok || body.isBlank()) return null

            val parsed = gson.fromJson(body, RemoteClientConfigResponse::class.java) ?: return null
            val valid = parsed.clients.filter {
                it.name.isNotBlank() && it.version.isNotBlank() && it.clientNumber.isNotBlank() && it.userAgent.isNotBlank()
            }
            if (valid.isEmpty()) return null

            val ttlMs = (parsed.ttlSeconds * 1000L).coerceIn(MIN_TTL_MS, MAX_TTL_MS)
            val now = System.currentTimeMillis()
            memoryFetchedAtMs = now
            memoryTtlMs = ttlMs
            prefs.edit()
                .putString(KEY_JSON, body)
                .putLong(KEY_FETCHED_AT, now)
                .putLong(KEY_TTL_MS, ttlMs)
                .apply()
            Log.i(TAG, "Loaded ${valid.size} remote InnerTube clients (ttl=${ttlMs / 3600000}h)")
            valid
        }.onFailure {
            Log.w(TAG, "Remote InnerTube client config fetch failed, using fallback: ${it.message}")
        }.getOrNull()
    }
}
