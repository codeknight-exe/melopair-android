package com.melopair.app.security

import java.util.regex.Pattern

object SecurityValidator {

    // Canonical YouTube video id: exactly 11 URL-safe characters.
    private val VIDEO_ID_REGEX = Pattern.compile("^[A-Za-z0-9_-]{11}$")

    // File-name safe identifier used by the offline store. It accepts non-YouTube ids
    // (JioSaavn fallback, imported/local tracks) of any length up to 64, but still
    // rejects path traversal (no '.', '/', '\\') and shell symbols.
    private val DOWNLOAD_ID_REGEX = Pattern.compile("^[A-Za-z0-9_-]{1,64}$")
    
    // MeloPair party room code format: e.g. MP-1234, MP-9A2F. Rejects path injection.
    private val ROOM_CODE_REGEX = Pattern.compile("^MP-[A-Za-z0-9]{4,8}$")

    /**
     * Validates that videoId conforms to safe alphanumeric identifier rules.
     * Prevents path traversal attacks in file download paths (e.g. ../../).
     */
    fun isValidVideoId(videoId: String?): Boolean {
        if (videoId.isNullOrBlank()) return false
        val clean = videoId.trim()
        return VIDEO_ID_REGEX.matcher(clean).matches()
    }

    /**
     * Validates an identifier that will become a file name on disk. Broader than
     * [isValidVideoId] so non-YouTube sources can still be downloaded, while still
     * blocking path traversal.
     */
    fun isSafeDownloadId(id: String?): Boolean {
        if (id.isNullOrBlank()) return false
        return DOWNLOAD_ID_REGEX.matcher(id.trim()).matches()
    }

    /**
     * Validates that roomCode conforms strictly to party room patterns (MP-XXXX).
     * Prevents Firebase RTDB path injection (e.g. MP-1234/../users).
     */
    fun isValidRoomCode(roomCode: String?): Boolean {
        if (roomCode.isNullOrBlank()) return false
        val clean = roomCode.trim().uppercase()
        return ROOM_CODE_REGEX.matcher(clean).matches()
    }

    /**
     * Sanitizes search queries and user inputs to prevent injection and memory bloat.
     */
    fun sanitizeSearchQuery(query: String?): String {
        if (query.isNullOrBlank()) return ""
        // Limit length to 120 characters and remove unprintable control chars
        return query.take(120).replace(Regex("[\\p{Cntrl}&&[^\r\n\t]]"), "").trim()
    }

    /**
     * Validates that an audio/media URL is HTTPS and does not use cleartext HTTP.
     */
    fun isHttpsUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.startsWith("https://", ignoreCase = true)
    }
}
