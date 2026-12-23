package com.melopair.app.taste

import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString.Companion.toByteString
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Spotify Authorization Code + PKCE (RFC 7636). No client secret is ever shipped:
 * the verifier stays on the device, only its SHA-256 challenge goes to Spotify.
 */
object SpotifyPkce {

    const val AUTHORIZE_ENDPOINT = "https://accounts.spotify.com/authorize"
    const val TOKEN_ENDPOINT = "https://accounts.spotify.com/api/token"

    val DEFAULT_SCOPES: List<String> = listOf(
        "user-library-read",
        "playlist-read-private",
        "user-top-read",
        "user-read-recently-played"
    )

    fun createVerifier(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(64)
        random.nextBytes(bytes)
        return base64Url(bytes)
    }

    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return base64Url(digest)
    }

    fun authorizeUrl(
        clientId: String,
        redirectUri: String,
        challenge: String,
        state: String,
        scopes: List<String> = DEFAULT_SCOPES
    ): String {
        return AUTHORIZE_ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("state", state)
            .addQueryParameter("scope", scopes.joinToString(" "))
            .build()
            .toString()
    }

    fun extractCode(callbackUri: String): String? = queryParam(callbackUri, "code")

    fun extractState(callbackUri: String): String? = queryParam(callbackUri, "state")

    // The redirect uses a custom scheme (melopair://), which OkHttp's HttpUrl does not parse.
    private fun queryParam(uri: String, name: String): String? = runCatching {
        val query = URI(uri).rawQuery ?: return null
        query.split("&")
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter("=")
    }.getOrNull()

    // Okio keeps this working on API 24, where java.util.Base64 does not exist.
    // Padding is stripped because PKCE requires the unpadded base64url form.
    private fun base64Url(bytes: ByteArray): String = bytes.toByteString().base64Url().trimEnd('=')
}
