package com.melopair.app.taste

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.security.SecurityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import java.util.UUID

data class SpotifyTokens(
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtMs: Long
)

/** Parses a Spotify token endpoint response. Pure so it is unit-testable. */
object SpotifyTokenJson {
    fun parse(raw: String, nowMs: Long): SpotifyTokens? {
        val obj = TasteJson.parseObject(raw) ?: return null
        val access = obj.get("access_token").tasteString() ?: return null
        val expiresIn = obj.get("expires_in").tasteLong() ?: 3600L
        return SpotifyTokens(
            accessToken = access,
            refreshToken = obj.get("refresh_token").tasteString(),
            // Refresh a minute early so a request never races the expiry.
            expiresAtMs = nowMs + expiresIn * 1000L - 60_000L
        )
    }
}

/**
 * Spotify Authorization Code + PKCE. Tokens are kept in EncryptedSharedPreferences
 * (via [SecurityManager]) and never leave the device.
 */
class SpotifyAuth(private val context: Context, private val clientId: String) {

    companion object {
        private const val TAG = "SpotifyAuth"
        const val REDIRECT_URI = "melopair://spotify-callback"
        private const val KEY_ACCESS = "spotify_access_token"
        private const val KEY_REFRESH = "spotify_refresh_token"
        private const val KEY_EXPIRES = "spotify_expires_at"
        private const val KEY_VERIFIER = "spotify_pkce_verifier"
        private const val KEY_STATE = "spotify_oauth_state"
    }

    private val prefs: SharedPreferences by lazy { SecurityManager.getEncryptedPrefs(context) }

    fun isConfigured(): Boolean = clientId.isNotBlank()

    fun isConnected(): Boolean =
        !prefs.getString(KEY_REFRESH, null).isNullOrBlank() ||
            !prefs.getString(KEY_ACCESS, null).isNullOrBlank()

    /** Stores the PKCE verifier + state and returns the browser URL, or null if unconfigured. */
    fun prepareAuthorization(): String? {
        if (!isConfigured()) return null
        val verifier = SpotifyPkce.createVerifier()
        val state = UUID.randomUUID().toString()
        prefs.edit()
            .putString(KEY_VERIFIER, verifier)
            .putString(KEY_STATE, state)
            .apply()
        return SpotifyPkce.authorizeUrl(
            clientId = clientId,
            redirectUri = REDIRECT_URI,
            challenge = SpotifyPkce.challenge(verifier),
            state = state
        )
    }

    /** Validates the callback state, exchanges the code and stores the tokens. */
    suspend fun completeAuthorization(callbackUri: String): Boolean = withContext(Dispatchers.IO) {
        val code = SpotifyPkce.extractCode(callbackUri) ?: return@withContext false
        val verifier = prefs.getString(KEY_VERIFIER, null) ?: return@withContext false
        val expectedState = prefs.getString(KEY_STATE, null)
        val returnedState = SpotifyPkce.extractState(callbackUri)
        if (expectedState != null && returnedState != expectedState) {
            Log.w(TAG, "Spotify callback state mismatch; ignoring")
            return@withContext false
        }
        prefs.edit().remove(KEY_STATE).remove(KEY_VERIFIER).apply()

        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", REDIRECT_URI)
            .add("code_verifier", verifier)
            .build()
        val tokens = requestTokens(body) ?: return@withContext false
        save(tokens)
        true
    }

    /** A currently valid access token, refreshing it when needed. */
    suspend fun accessToken(): String? = withContext(Dispatchers.IO) {
        val access = prefs.getString(KEY_ACCESS, null)
        val expiresAt = prefs.getLong(KEY_EXPIRES, 0L)
        if (!access.isNullOrBlank() && System.currentTimeMillis() < expiresAt) {
            return@withContext access
        }
        val refresh = prefs.getString(KEY_REFRESH, null) ?: return@withContext null
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refresh)
            .build()
        val tokens = requestTokens(body) ?: return@withContext null
        save(tokens)
        tokens.accessToken
    }

    fun disconnect() {
        prefs.edit()
            .remove(KEY_ACCESS)
            .remove(KEY_REFRESH)
            .remove(KEY_EXPIRES)
            .remove(KEY_VERIFIER)
            .remove(KEY_STATE)
            .apply()
    }

    private fun requestTokens(body: FormBody): SpotifyTokens? = runCatching {
        val request = Request.Builder()
            .url(SpotifyPkce.TOKEN_ENDPOINT)
            .post(body)
            .build()
        MeloPairNetwork.okHttpClient.newCall(request).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                Log.w(TAG, "Spotify token endpoint failed: HTTP ${res.code}")
                null
            } else {
                SpotifyTokenJson.parse(raw, System.currentTimeMillis())
            }
        }
    }.getOrNull()

    private fun save(tokens: SpotifyTokens) {
        val editor = prefs.edit()
            .putString(KEY_ACCESS, tokens.accessToken)
            .putLong(KEY_EXPIRES, tokens.expiresAtMs)
        tokens.refreshToken?.let { editor.putString(KEY_REFRESH, it) }
        editor.apply()
    }
}
