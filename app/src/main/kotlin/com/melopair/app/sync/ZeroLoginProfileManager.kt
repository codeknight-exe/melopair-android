package com.melopair.app.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.auth.blockstore.Blockstore
import com.google.android.gms.auth.blockstore.RetrieveBytesRequest
import com.google.android.gms.auth.blockstore.StoreBytesData
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melopair.app.db.MeloPairDatabase
import com.melopair.app.model.Track
import com.melopair.app.network.CloudflareConfig
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.security.SecurityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.coroutines.resume

data class ZeroLoginCredentials(
    val profileId: String,
    val syncToken: String
)

class ZeroLoginProfileManager(
    private val context: Context,
    private val database: MeloPairDatabase
) {
    companion object {
        private const val TAG = "ZeroLoginProfileMgr"
        private const val PREFS_NAME = "melopair_zero_login_profile"
        private const val KEY_PROFILE_ID = "profile_id"
        private const val KEY_SYNC_TOKEN = "sync_token"
        private const val BLOCKSTORE_KEY = "com.melopair.app.zero_login_profile_v1"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val client = MeloPairNetwork.okHttpClient
    private val appContext = context.applicationContext
    private val backupPrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val tastePrefs = appContext.getSharedPreferences("melopair_taste_scoring", Context.MODE_PRIVATE)

    private val _syncMessage = MutableStateFlow("Ready")
    val syncMessage: StateFlow<String> = _syncMessage.asStateFlow()

    private fun readLocalCredentials(): ZeroLoginCredentials? {
        val sec = SecurityManager.getEncryptedPrefs(appContext)
        val pid = sec.getString(KEY_PROFILE_ID, null) ?: backupPrefs.getString(KEY_PROFILE_ID, null)
        val tok = sec.getString(KEY_SYNC_TOKEN, null) ?: backupPrefs.getString(KEY_SYNC_TOKEN, null)
        return if (!pid.isNullOrBlank() && !tok.isNullOrBlank()) ZeroLoginCredentials(pid, tok) else null
    }

    private suspend fun saveCredentials(creds: ZeroLoginCredentials) {
        runCatching {
            SecurityManager.getEncryptedPrefs(appContext).edit()
                .putString(KEY_PROFILE_ID, creds.profileId)
                .putString(KEY_SYNC_TOKEN, creds.syncToken)
                .apply()
        }
        backupPrefs.edit()
            .putString(KEY_PROFILE_ID, creds.profileId)
            .putString(KEY_SYNC_TOKEN, creds.syncToken)
            .apply()
        saveToBlockStore(creds)
    }

    private suspend fun retrieveFromBlockStore(): ZeroLoginCredentials? =
        suspendCancellableCoroutine { cont ->
            runCatching {
                val bs = Blockstore.getClient(appContext)
                val req = RetrieveBytesRequest.Builder()
                    .setKeys(listOf(BLOCKSTORE_KEY))
                    .build()
                bs.retrieveBytes(req)
                    .addOnSuccessListener { response ->
                        val bytes = response.blockstoreDataMap[BLOCKSTORE_KEY]?.bytes
                        val creds = bytes?.let {
                            runCatching {
                                val obj = JsonParser.parseString(String(it, Charsets.UTF_8)).asJsonObject
                                val pid = obj.get("profileId")?.asString.orEmpty()
                                val tok = obj.get("syncToken")?.asString.orEmpty()
                                if (pid.isNotBlank() && tok.isNotBlank()) ZeroLoginCredentials(pid, tok) else null
                            }.getOrNull()
                        }
                        if (cont.isActive) cont.resume(creds)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        }

    private suspend fun saveToBlockStore(creds: ZeroLoginCredentials) {
        suspendCancellableCoroutine<Unit> { cont ->
            runCatching {
                val bs = Blockstore.getClient(appContext)
                val payload = JsonObject().apply {
                    addProperty("profileId", creds.profileId)
                    addProperty("syncToken", creds.syncToken)
                }.toString().toByteArray(Charsets.UTF_8)
                val data = StoreBytesData.Builder()
                    .setKey(BLOCKSTORE_KEY)
                    .setBytes(payload)
                    .setShouldBackupToCloud(true)
                    .build()
                bs.storeBytes(data)
                    .addOnCompleteListener { if (cont.isActive) cont.resume(Unit) }
            }.onFailure {
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }

    suspend fun ensureProfile(): ZeroLoginCredentials? = withContext(Dispatchers.IO) {
        readLocalCredentials()?.let { return@withContext it }
        retrieveFromBlockStore()?.let { restored ->
            saveCredentials(restored)
            return@withContext restored
        }
        runCatching {
            val req = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/api/profile/init")
                .post("{}".toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val pid = obj.get("profileId")?.asString.orEmpty()
                val tok = obj.get("syncToken")?.asString.orEmpty()
                if (pid.isNotBlank() && tok.isNotBlank()) {
                    val created = ZeroLoginCredentials(pid, tok)
                    saveCredentials(created)
                    created
                } else null
            }
        }.onFailure { Log.w(TAG, "ensureProfile failed", it) }.getOrNull()
    }

    suspend fun syncNow(): Boolean = withContext(Dispatchers.IO) {
        val creds = ensureProfile() ?: return@withContext false
        _syncMessage.value = "Syncing…"
        val result = runCatching {
            val tasteJson = JsonObject().apply {
                tastePrefs.all.forEach { (k, v) ->
                    when (v) {
                        is String -> addProperty(k, v)
                        is Number -> addProperty(k, v)
                        is Boolean -> addProperty(k, v)
                    }
                }
            }
            val likedIds = JsonArray().apply {
                database.getLikedTracks().forEach { add(it.id) }
            }
            val historyArr = JsonArray().apply {
                database.getHistory(100).forEach { h ->
                    add(JsonObject().apply {
                        addProperty("videoId", h.id)
                        addProperty("title", h.title)
                        addProperty("artist", h.artist)
                        addProperty("playCount", 1)
                        addProperty("lastPlayedAt", h.playedAt)
                    })
                }
            }
            val body = JsonObject().apply {
                add("taste", tasteJson)
                add("likedIds", likedIds)
                add("skippedIds", JsonArray())
                add("history", historyArr)
            }
            val req = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/api/profile/sync")
                .header("X-Profile-Id", creds.profileId)
                .header("X-Sync-Token", creds.syncToken)
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        _syncMessage.value = if (result) "Synced to Cloud" else "Sync failed"
        result
    }

    suspend fun hydrateFromCloud(): Boolean = withContext(Dispatchers.IO) {
        val creds = ensureProfile() ?: return@withContext false
        runCatching {
            val req = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/api/profile/hydrate")
                .header("X-Profile-Id", creds.profileId)
                .header("X-Sync-Token", creds.syncToken)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                applyHydratedJson(obj)
                true
            }
        }.getOrDefault(false)
    }

    private suspend fun applyHydratedJson(obj: JsonObject) {
        val tasteObj = obj.getAsJsonObject("taste")
        if (tasteObj != null) {
            val editor = tastePrefs.edit()
            tasteObj.entrySet().forEach { (k, v) ->
                if (v.isJsonPrimitive) {
                    val p = v.asJsonPrimitive
                    when {
                        p.isBoolean -> editor.putBoolean(k, p.asBoolean)
                        p.isNumber -> editor.putFloat(k, p.asFloat)
                        p.isString -> editor.putString(k, p.asString)
                    }
                }
            }
            editor.apply()
        }
        val historyArr = obj.getAsJsonArray("history")
        if (historyArr != null) {
            for (el in historyArr) {
                if (!el.isJsonObject) continue
                val h = el.asJsonObject
                val vid = h.get("videoId")?.asString?.takeIf { it.isNotBlank() } ?: continue
                val title = h.get("title")?.asString.orEmpty()
                val artist = h.get("artist")?.asString.orEmpty()
                if (title.isNotBlank()) {
                    database.recordHistoryPlay(
                        Track(
                            id = vid,
                            videoId = vid,
                            title = title,
                            artist = artist,
                            durationSec = 0L,
                            thumbnail = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                            artwork = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                        )
                    )
                }
            }
        }
        _syncMessage.value = "Profile hydrated"
    }

    suspend fun generatePairCode(): String? = withContext(Dispatchers.IO) {
        val creds = ensureProfile() ?: return@withContext null
        syncNow()
        runCatching {
            val req = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/api/pair/init")
                .header("X-Profile-Id", creds.profileId)
                .header("X-Sync-Token", creds.syncToken)
                .post("{}".toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                obj.get("code")?.asString
            }
        }.getOrNull()
    }

    suspend fun claimPairCode(rawCode: String): Boolean = withContext(Dispatchers.IO) {
        val code = rawCode.filter { it.isDigit() }.take(6)
        if (code.length != 6) return@withContext false
        runCatching {
            val body = JsonObject().apply { addProperty("code", code) }
            val req = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/api/pair/claim")
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val pid = obj.get("profileId")?.asString.orEmpty()
                val tok = obj.get("syncToken")?.asString.orEmpty()
                if (pid.isBlank() || tok.isBlank()) return@use false
                saveCredentials(ZeroLoginCredentials(pid, tok))
                obj.getAsJsonObject("profile")?.let { applyHydratedJson(it) }
                true
            }
        }.getOrDefault(false)
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val creds = ensureProfile()
        val tasteObj = JsonObject().apply {
            tastePrefs.all.forEach { (k, v) ->
                when (v) {
                    is String -> addProperty(k, v)
                    is Number -> addProperty(k, v)
                    is Boolean -> addProperty(k, v)
                }
            }
        }
        val likedArr = JsonArray().apply {
            database.getLikedTracks().forEach {
                add(JsonObject().apply {
                    addProperty("id", it.id)
                    addProperty("videoId", it.videoId)
                    addProperty("title", it.title)
                    addProperty("artist", it.artist)
                    addProperty("durationSec", it.durationSec)
                    addProperty("thumbnail", it.thumbnail)
                })
            }
        }
        val historyArr = JsonArray().apply {
            database.getHistory(200).forEach {
                add(JsonObject().apply {
                    addProperty("videoId", it.id)
                    addProperty("title", it.title)
                    addProperty("artist", it.artist)
                    addProperty("lastPlayedAt", it.playedAt)
                })
            }
        }
        JsonObject().apply {
            addProperty("version", 1)
            addProperty("exportedAt", System.currentTimeMillis())
            if (creds != null) {
                addProperty("profileId", creds.profileId)
                addProperty("syncToken", creds.syncToken)
            }
            add("taste", tasteObj)
            add("likedTracks", likedArr)
            add("history", historyArr)
        }.toString()
    }

    suspend fun importBackupJson(jsonText: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val obj = JsonParser.parseString(jsonText).asJsonObject
            val pid = obj.get("profileId")?.asString.orEmpty()
            val tok = obj.get("syncToken")?.asString.orEmpty()
            if (pid.isNotBlank() && tok.isNotBlank()) {
                saveCredentials(ZeroLoginCredentials(pid, tok))
            }
            applyHydratedJson(obj)
            val likedArr = obj.getAsJsonArray("likedTracks")
            if (likedArr != null) {
                val tracks = likedArr.mapNotNull { el ->
                    if (!el.isJsonObject) return@mapNotNull null
                    val t = el.asJsonObject
                    val id = t.get("id")?.asString?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val thumb = t.get("thumbnail")?.asString ?: t.get("artworkUrl")?.asString.orEmpty()
                    Track(
                        id = id,
                        videoId = t.get("videoId")?.asString ?: id,
                        title = t.get("title")?.asString.orEmpty(),
                        artist = t.get("artist")?.asString.orEmpty(),
                        durationSec = t.get("durationSec")?.asLong ?: ((t.get("durationMs")?.asLong ?: 0L) / 1000L),
                        thumbnail = thumb,
                        artwork = thumb
                    )
                }
                if (tracks.isNotEmpty()) database.insertLikedTracksBatch(tracks)
            }
            true
        }.getOrDefault(false)
    }
}
