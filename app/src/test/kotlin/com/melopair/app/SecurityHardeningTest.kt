package com.melopair.app

import com.melopair.app.security.SecurityManager
import com.melopair.app.security.SecurityValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityHardeningTest {

    @Test
    fun testValidVideoIdRejectsPathTraversal() {
        // Valid 11-char YouTube Video IDs
        assertTrue(SecurityValidator.isValidVideoId("dQw4w9WgXcQ"))
        assertTrue(SecurityValidator.isValidVideoId("k_16_mH2eX8"))
        assertTrue(SecurityValidator.isValidVideoId("34Na4j8AVgA"))

        // Malicious Path Traversal attempts
        assertFalse(SecurityValidator.isValidVideoId("../evil"))
        assertFalse(SecurityValidator.isValidVideoId("../../etc/passwd"))
        assertFalse(SecurityValidator.isValidVideoId("abc;rm -rf"))
        assertFalse(SecurityValidator.isValidVideoId("track/.."))
        assertFalse(SecurityValidator.isValidVideoId(""))
        assertFalse(SecurityValidator.isValidVideoId(null))
        assertFalse(SecurityValidator.isValidVideoId("too_short"))
        assertFalse(SecurityValidator.isValidVideoId("way_too_long_identifier_exceeding_standard"))
    }

    @Test
    fun testValidRoomCodeRejectsPathInjection() {
        // Valid party room codes
        assertTrue(SecurityValidator.isValidRoomCode("MP-1234"))
        assertTrue(SecurityValidator.isValidRoomCode("MP-9A2F"))
        assertTrue(SecurityValidator.isValidRoomCode("MP-TEST88"))

        // Malicious Firebase RTDB path injection attempts
        assertFalse(SecurityValidator.isValidRoomCode("MP-1234/../users"))
        assertFalse(SecurityValidator.isValidRoomCode("MP-1234/state/tracks"))
        assertFalse(SecurityValidator.isValidRoomCode("ROOM-1234"))
        assertFalse(SecurityValidator.isValidRoomCode("1234"))
        assertFalse(SecurityValidator.isValidRoomCode("MP-"))
        assertFalse(SecurityValidator.isValidRoomCode(""))
        assertFalse(SecurityValidator.isValidRoomCode(null))
    }

    @Test
    fun testTokenRedactorStripsCredentials() {
        val rawLog = "User signed in: idToken=eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.secret and apiKey=AIzaSyCJ7_dwZ175vkMFXIUs1Kjgj57OFqHdQ04 with password=SuperSecretPassword123"
        val redacted = SecurityManager.redactSecrets(rawLog)

        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.secret"))
        assertFalse(redacted.contains("AIzaSyCJ7_dwZ175vkMFXIUs1Kjgj57OFqHdQ04"))
        assertFalse(redacted.contains("SuperSecretPassword123"))
        assertTrue(redacted.contains("idToken=[REDACTED]"))
        assertTrue(redacted.contains("apiKey=[REDACTED]"))
        assertTrue(redacted.contains("password=[REDACTED]"))
    }

    @Test
    fun testTokenRedactorStripsUrlSignatures() {
        val streamUrl = "https://rr3---sn-4g5edn6s.googlevideo.com/videoplayback?expire=1771869800&ei=sample&sig=AOq0QJ8wRAIgO9_sample_sig_signature_value&ratebypass=yes"
        val redacted = SecurityManager.redactSecrets(streamUrl)

        assertFalse(redacted.contains("AOq0QJ8wRAIgO9_sample_sig_signature_value"))
        assertTrue(redacted.contains("sig=[REDACTED]"))
    }

    @Test
    fun testSearchQuerySanitization() {
        val rawQuery = "Arijit Singh \u0000\u0007\u001F Hits"
        val sanitized = SecurityValidator.sanitizeSearchQuery(rawQuery)
        assertEquals("Arijit Singh  Hits", sanitized)

        val longQuery = "a".repeat(200)
        val trimmed = SecurityValidator.sanitizeSearchQuery(longQuery)
        assertEquals(120, trimmed.length)
    }

    @Test
    fun testHttpsValidationRejectsCleartext() {
        assertTrue(SecurityValidator.isHttpsUrl("https://music.youtube.com"))
        assertTrue(SecurityValidator.isHttpsUrl("https://identitytoolkit.googleapis.com"))
        assertFalse(SecurityValidator.isHttpsUrl("http://insecure-stream.com/audio.mp3"))
        assertFalse(SecurityValidator.isHttpsUrl("ftp://files.example.com"))
        assertFalse(SecurityValidator.isHttpsUrl(""))
        assertFalse(SecurityValidator.isHttpsUrl(null))
    }
}
