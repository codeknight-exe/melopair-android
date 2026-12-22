package com.melopair.app.auth

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.widget.Toast
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melopair.app.model.Track
import com.melopair.app.network.CloudflareConfig
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.security.SecurityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

data class AuthUser(
    val uid: String = "",
    val email: String? = null,
    val displayName: String = "Guest Listener",
    val isAnonymous: Boolean = true,
    val idToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L
)

sealed class AuthState {
    object Idle : AuthState()
    object Loading : AuthState()
    data class Authenticated(val user: AuthUser) : AuthState()
    data class Error(val message: String) : AuthState()
}

class AuthRepository(private val context: Context, private val scope: CoroutineScope) {

    companion object {
        private const val TAG = "AuthRepository"
        private const val KEY_UID = "auth_uid"
        private const val KEY_EMAIL = "auth_email"
        private const val KEY_DISPLAY_NAME = "auth_display_name"
        private const val KEY_TOKEN = "auth_token"
        private const val KEY_REFRESH = "auth_refresh_token"
        private const val KEY_EXPIRES_AT = "auth_expires_at_ms"
        private const val KEY_ANONYMOUS = "auth_is_anonymous"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        // Refresh the session 60s before the server-issued JWT actually expires.
        private const val EXPIRY_SKEW_MS = 60_000L

        private const val MIN_PASSWORD_LENGTH = 8
        private const val MAX_PASSWORD_LENGTH = 200
        private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$")

        // Shown when Google Play services refuses the request because this APK's
        // package + signing fingerprint is not a registered Android OAuth client.
        private const val MISCONFIGURED_MESSAGE =
            "Google Sign-In is misconfigured for this build: package name or SHA-1 signing " +
                "fingerprint is not registered as an Android OAuth client (error 28444). " +
                "Removing and reinstalling the app after Google updates its config also helps."

        /**
         * Play services reports the "Developer console is not set up correctly" failure
         * (code 28444, formerly 10 / DEVELOPER_ERROR) as a plain cancellation, so a broken
         * OAuth registration was indistinguishable from the user closing the picker.
         */
        private fun isPlayServicesSetupError(raw: String): Boolean {
            val lower = raw.lowercase()
            return raw.contains("28444") ||
                lower.contains("developer_error") ||
                lower.contains("developer console is not set up")
        }
    }

    // Keystore-backed prefs are expensive to open; keep them off the main thread and
    // out of construction so app startup never blocks on disk/keystore I/O.
    private val prefs: SharedPreferences by lazy { SecurityManager.getEncryptedPrefs(context) }
    private val client = MeloPairNetwork.okHttpClient

    // Serialises refresh calls so several concurrent sync/presence requests do not
    // each burn a single-use refresh token.
    private val refreshMutex = Mutex()

    private val _authState = MutableStateFlow<AuthState>(AuthState.Idle)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _currentUser = MutableStateFlow<AuthUser?>(null)
    val currentUser: StateFlow<AuthUser?> = _currentUser.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) { restoreSession() }
    }

    private fun restoreSession() {
        val savedUid = prefs.getString(KEY_UID, null)
        if (!savedUid.isNullOrBlank()) {
            val user = AuthUser(
                uid = savedUid,
                email = prefs.getString(KEY_EMAIL, null),
                displayName = prefs.getString(KEY_DISPLAY_NAME, "MeloPair User") ?: "MeloPair User",
                isAnonymous = prefs.getBoolean(KEY_ANONYMOUS, true),
                idToken = prefs.getString(KEY_TOKEN, "") ?: "",
                refreshToken = prefs.getString(KEY_REFRESH, "") ?: "",
                expiresAtMs = prefs.getLong(KEY_EXPIRES_AT, 0L)
            )
            _currentUser.value = user
            _authState.value = if (!user.isAnonymous && isTokenExpired(user)) {
                AuthState.Error(
                    "Your session expired. Sign in with Google again to resume cloud sync."
                )
            } else {
                AuthState.Authenticated(user)
            }
        } else {
            scope.launch { signInAnonymously() }
        }
    }

    private fun isTokenExpired(user: AuthUser): Boolean {
        if (user.isAnonymous || user.idToken.isBlank()) return false
        if (user.expiresAtMs <= 0L) return false
        return System.currentTimeMillis() >= user.expiresAtMs - EXPIRY_SKEW_MS
    }

    /**
     * Returns a JWT that is still valid, or null when the caller must treat the user
     * as signed out. Previously this handed back expired tokens forever, which turned
     * every /sync/push and presence call into a silent 401 once the JWT aged out.
     */
    suspend fun getValidIdToken(forceRefresh: Boolean = false): String? = withContext(Dispatchers.IO) {
        val user = _currentUser.value ?: return@withContext null
        if (user.isAnonymous || user.idToken.isBlank()) return@withContext null
        if (forceRefresh || isTokenExpired(user)) {
            if (refreshSession()) {
                val refreshed = _currentUser.value
                if (refreshed != null && refreshed.idToken.isNotBlank()) {
                    return@withContext refreshed.idToken
                }
            }
            Log.w(TAG, "Session token expired and could not be refreshed; sign-in required")
            expireSession(user)
            return@withContext null
        }
        user.idToken
    }

    /**
     * Exchanges the stored single-use refresh token for a new session.
     * Returns false when the user has to authenticate again.
     */
    suspend fun refreshSession(): Boolean = withContext(Dispatchers.IO) {
        refreshMutex.withLock {
            val user = _currentUser.value ?: return@withLock false
            if (user.isAnonymous || user.refreshToken.isBlank()) return@withLock false
            try {
                val payload = JsonObject().apply { addProperty("refreshToken", user.refreshToken) }
                val (code, body) = postAuthJson("/auth/refresh", payload)
                if (code !in 200..299) {
                    Log.w(TAG, "Token refresh rejected (HTTP $code)")
                    return@withLock false
                }
                val refreshed = parseSession(body)
                saveSession(refreshed)
                _currentUser.value = refreshed
                _authState.value = AuthState.Authenticated(refreshed)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Token refresh failed: ${e.message}")
                false
            }
        }
    }

    private fun expireSession(user: AuthUser) {
        prefs.edit()
            .putString(KEY_TOKEN, "")
            .putString(KEY_REFRESH, "")
            .putLong(KEY_EXPIRES_AT, 0L)
            .apply()
        val expired = user.copy(idToken = "", refreshToken = "", expiresAtMs = 0L)
        _currentUser.value = expired
        _authState.value = AuthState.Error(
            "Your session expired. Sign in with Google again to resume cloud sync."
        )
    }

    suspend fun signInWithEmail(email: String, pass: String): Result<AuthUser> =
        authenticateWithEmail("/auth/login", email, pass, isRegistration = false)

    suspend fun signUpWithEmail(email: String, pass: String): Result<AuthUser> =
        authenticateWithEmail("/auth/register", email, pass, isRegistration = true)

    private suspend fun authenticateWithEmail(
        path: String,
        email: String,
        password: String,
        isRegistration: Boolean
    ): Result<AuthUser> {
        val cleanEmail = email.trim().lowercase()
        val validationError = when {
            !EMAIL_REGEX.matches(cleanEmail) -> "Enter a valid email address."
            password.isEmpty() -> "Enter your password."
            isRegistration && password.length < MIN_PASSWORD_LENGTH ->
                "Password must be at least $MIN_PASSWORD_LENGTH characters."
            password.length > MAX_PASSWORD_LENGTH -> "Password is too long."
            else -> null
        }
        if (validationError != null) {
            _authState.value = AuthState.Error(validationError)
            return Result.failure(IllegalArgumentException(validationError))
        }

        _authState.value = AuthState.Loading
        return withContext(Dispatchers.IO) {
            try {
                val payload = JsonObject().apply {
                    addProperty("email", cleanEmail)
                    addProperty("password", password)
                }
                val (code, body) = postAuthJson(path, payload)
                if (code !in 200..299) {
                    val message = errorMessageFrom(body, code)
                    Log.w(TAG, "Email auth failed (HTTP $code): $message")
                    _authState.value = AuthState.Error(message)
                    return@withContext Result.failure(IllegalStateException(message))
                }
                val user = parseSession(body)
                saveSession(user)
                _currentUser.value = user
                _authState.value = AuthState.Authenticated(user)
                Log.i(TAG, "Signed in as ${user.email ?: user.uid}")
                Result.success(user)
            } catch (e: Exception) {
                val message = "Sign-in failed: ${e.localizedMessage ?: e.message ?: "unknown error"}"
                Log.e(TAG, message, e)
                _authState.value = AuthState.Error(message)
                Result.failure(e)
            }
        }
    }

    private suspend fun postAuthJson(path: String, payload: JsonObject): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}$path")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { res ->
                res.code to res.body?.string().orEmpty()
            }
        }

    private fun parseSession(body: String): AuthUser {
        val json = JsonParser.parseString(body).asJsonObject
        val jwt = json.get("token")?.takeIf { !it.isJsonNull }?.asString
            ?: throw IllegalStateException("Auth response did not include a token")
        val userObj = json.getAsJsonObject("user")
            ?: throw IllegalStateException("Auth response did not include a user")
        val uid = userObj.get("uid")?.takeIf { !it.isJsonNull }?.asString
            ?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Auth response did not include a uid")
        val email = userObj.get("email")?.takeIf { !it.isJsonNull }?.asString
        val serverName = userObj.get("name")?.takeIf { !it.isJsonNull }?.asString
            ?.takeIf { it.isNotBlank() }
        return AuthUser(
            uid = uid,
            email = email,
            displayName = serverName ?: email?.substringBefore('@') ?: "MeloPair User",
            isAnonymous = false,
            idToken = jwt,
            refreshToken = json.get("refreshToken")?.takeIf { !it.isJsonNull }?.asString ?: "",
            expiresAtMs = json.get("expiresAtMs")?.takeIf { !it.isJsonNull }?.asLong
                ?: (System.currentTimeMillis() + 30L * 86400_000L)
        )
    }

    private fun errorMessageFrom(body: String, code: Int): String {
        val serverMessage = runCatching {
            if (body.length in 1..400 && body.trimStart().startsWith("{")) {
                JsonParser.parseString(body).asJsonObject.get("error")
                    ?.takeIf { !it.isJsonNull }?.asString
            } else {
                null
            }
        }.getOrNull()
        if (!serverMessage.isNullOrBlank()) return serverMessage
        return when (code) {
            401 -> "Wrong email or password."
            404 -> "Email sign-in is not deployed on the server yet."
            409 -> "That email is already registered. Try signing in instead."
            429 -> "Too many attempts. Wait a minute and try again."
            in 500..599 -> "Server error ($code). Try again shortly."
            else -> "Sign-in failed (HTTP $code)."
        }
    }

    suspend fun signInAnonymously(): Result<AuthUser> = withContext(Dispatchers.IO) {
        // Never downgrade a verified Google session to a guest one: the post-restore
        // guest sign-in could otherwise land after a successful sign-in and wipe the JWT.
        val existing = _currentUser.value
        if (existing != null && !existing.isAnonymous && getValidIdToken() != null) {
            return@withContext Result.success(existing)
        }
        val guestUid = prefs.getString(KEY_UID, null)?.takeIf { it.startsWith("guest_") }
            ?: "guest_${UUID.randomUUID()}"
        val user = AuthUser(
            uid = guestUid,
            email = null,
            displayName = "Guest Listener",
            isAnonymous = true,
            idToken = "",
            expiresAtMs = 0L
        )
        saveSession(user)
        _currentUser.value = user
        _authState.value = AuthState.Authenticated(user)
        Result.success(user)
    }

    suspend fun signInWithGoogle(activity: Activity): Result<AuthUser> = withContext(Dispatchers.Main) {
        _authState.value = AuthState.Loading
        try {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(CloudflareConfig.GOOGLE_WEB_CLIENT_ID)
                .setAutoSelectEnabled(false)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val credentialManager = CredentialManager.create(activity)
            val result = try {
                credentialManager.getCredential(activity, request)
            } catch (e: NoCredentialException) {
                Log.w(TAG, "GetGoogleIdOption returned NoCredentialException; falling back to GetSignInWithGoogleOption", e)
                val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(CloudflareConfig.GOOGLE_WEB_CLIENT_ID)
                    .build()
                val fallbackRequest = GetCredentialRequest.Builder()
                    .addCredentialOption(signInWithGoogleOption)
                    .build()
                credentialManager.getCredential(activity, fallbackRequest)
            }
            val credential = result.credential

            val idToken = when {
                credential is GoogleIdTokenCredential -> credential.idToken
                credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL ->
                    GoogleIdTokenCredential.createFrom(credential.data).idToken
                else -> throw IllegalStateException("Unexpected credential type: ${credential.javaClass.name}")
            }

            Toast.makeText(activity, "Exchanging Google token...", Toast.LENGTH_SHORT).show()

            // Exchange Google ID Token with Cloudflare Worker POST /auth/google
            val authUser = withContext(Dispatchers.IO) {
                val payload = JsonObject().apply { addProperty("idToken", idToken) }
                val req = Request.Builder()
                    .url("${CloudflareConfig.BASE_URL}/auth/google")
                    .post(payload.toString().toRequestBody(JSON_MEDIA))
                    .build()
                val res = client.newCall(req).execute()
                val body = res.body?.string().orEmpty()
                res.close()
                if (!res.isSuccessful) {
                    throw IllegalStateException("Cloudflare auth failed (HTTP ${res.code}): $body")
                }
                val json = JsonParser.parseString(body).asJsonObject
                val jwt = json.get("token")?.asString ?: throw IllegalStateException("Missing JWT")
                val expiresAtMs = json.get("expiresAtMs")?.asLong ?: (System.currentTimeMillis() + 30L * 86400_000L)
                val userObj = json.getAsJsonObject("user")
                AuthUser(
                    uid = userObj.get("uid").asString,
                    email = userObj.get("email")?.asString,
                    displayName = userObj.get("name")?.asString ?: "MeloPair User",
                    isAnonymous = false,
                    idToken = jwt,
                    refreshToken = json.get("refreshToken")?.asString ?: "",
                    expiresAtMs = expiresAtMs
                )
            }

            saveSession(authUser)
            _currentUser.value = authUser
            _authState.value = AuthState.Authenticated(authUser)
            Toast.makeText(activity, "Signed in as ${authUser.email ?: authUser.displayName}", Toast.LENGTH_SHORT).show()
            Result.success(authUser)
        } catch (e: GetCredentialCancellationException) {
            val raw = e.localizedMessage ?: e.message ?: ""
            if (isPlayServicesSetupError(raw)) {
                Log.e(TAG, MISCONFIGURED_MESSAGE, e)
                _authState.value = AuthState.Error(MISCONFIGURED_MESSAGE)
                Toast.makeText(activity, MISCONFIGURED_MESSAGE, Toast.LENGTH_LONG).show()
            } else {
                // The picker closed without choosing an account. Restore the previous state so
                // the sheet stops spinning, and say so instead of silently doing nothing.
                _authState.value = _currentUser.value?.let { AuthState.Authenticated(it) } ?: AuthState.Idle
                Toast.makeText(activity, "Google sign-in cancelled", Toast.LENGTH_SHORT).show()
            }
            Result.failure(e)
        } catch (e: Exception) {
            val raw = e.localizedMessage ?: e.message ?: "Unknown error"
            val friendly = when {
                e is NoCredentialException || e.javaClass.simpleName == "NoCredentialException" ->
                    "No Google account is set up on this device. Add one in Android Settings > Accounts."
                // 28444 (Credential Manager) and 10 (legacy SDK) both mean DEVELOPER_ERROR:
                // the Android OAuth client for this package + SHA-1 is missing.
                isPlayServicesSetupError(raw) || raw.contains(": 10") ->
                    MISCONFIGURED_MESSAGE
                raw.contains(": 7") || raw.contains("NETWORK_ERROR", true) ->
                    "Network error during Google Sign-In. Check your connection and retry."
                raw.contains("12501") -> "Sign-in cancelled."
                raw.contains("12500") ->
                    "Google Sign-In is not allowed for this app (client ID not recognised). Verify GOOGLE_WEB_CLIENT_ID."
                raw.contains("HTTP 401") || raw.contains("HTTP 403") ->
                    "The server rejected the Google token (HTTP 401/403). The Worker's expected Web client ID does not match GOOGLE_WEB_CLIENT_ID."
                else -> "Google sign-in failed: $raw"
            }
            Log.e(TAG, friendly, e)
            _authState.value = AuthState.Error(friendly)
            Toast.makeText(activity, friendly, Toast.LENGTH_LONG).show()
            Result.failure(e)
        }
    }

    fun signOut() {
        scope.launch(Dispatchers.IO) {
            prefs.edit().clear().apply()
            signInAnonymously()
        }
    }

    suspend fun syncLikedTrackToCloud(track: Track, isLiked: Boolean) = withContext(Dispatchers.IO) {
        val token = getValidIdToken() ?: return@withContext
        try {
            val item = JsonObject().apply {
                addProperty("track_id", track.effectiveId)
                addProperty("title", track.title)
                addProperty("artist", track.artist)
                addProperty("artwork_url", track.effectiveArtwork)
                addProperty("duration_ms", track.durationSec * 1000L)
                addProperty("source", "youtube")
                addProperty("added_at", System.currentTimeMillis())
                addProperty("deleted", if (isLiked) 0 else 1)
            }
            val payload = JsonObject().apply {
                add("liked_songs", com.google.gson.JsonArray().apply { add(item) })
            }
            val req = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/sync/push")
                .header("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().close()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to sync liked track to Cloudflare", e)
        }
    }

    private fun saveSession(user: AuthUser) {
        prefs.edit()
            .putString(KEY_UID, user.uid)
            .putString(KEY_EMAIL, user.email)
            .putString(KEY_DISPLAY_NAME, user.displayName)
            .putString(KEY_TOKEN, user.idToken)
            .putString(KEY_REFRESH, user.refreshToken)
            .putLong(KEY_EXPIRES_AT, user.expiresAtMs)
            .putBoolean(KEY_ANONYMOUS, user.isAnonymous)
            .apply()
    }
}
