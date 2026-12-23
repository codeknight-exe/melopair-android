package com.melopair.app.taste

import java.security.MessageDigest

/**
 * Google's `SAPISIDHASH` authorization scheme, used only on-device for the opt-in
 * YouTube Music import. Signed with the local SAPISID cookie; nothing is uploaded.
 */
object SapisidHash {

    const val ORIGIN = "https://music.youtube.com"

    fun authorizationHeader(
        sapisid: String,
        timestampSeconds: Long = System.currentTimeMillis() / 1000L,
        origin: String = ORIGIN
    ): String {
        val hash = sha1Hex("$timestampSeconds $sapisid $origin")
        return "SAPISIDHASH ${timestampSeconds}_$hash"
    }

    fun sha1Hex(input: String): String =
        MessageDigest.getInstance("SHA-1")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
