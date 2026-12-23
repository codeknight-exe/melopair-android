package com.melopair.app.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyTokenJsonTest {

    @Test
    fun `parses access refresh and expiry with a safety skew`() {
        val tokens = SpotifyTokenJson.parse(
            """{"access_token":"a","refresh_token":"r","expires_in":3600}""",
            nowMs = 1_000_000L
        )
        assertEquals("a", tokens?.accessToken)
        assertEquals("r", tokens?.refreshToken)
        assertEquals(1_000_000L + 3_600_000L - 60_000L, tokens?.expiresAtMs)
    }

    @Test
    fun `refresh response without a new refresh token keeps it null`() {
        val tokens = SpotifyTokenJson.parse("""{"access_token":"a2","expires_in":3600}""", nowMs = 0L)
        assertEquals("a2", tokens?.accessToken)
        assertNull(tokens?.refreshToken)
    }

    @Test
    fun `missing access token is rejected`() {
        assertNull(SpotifyTokenJson.parse("""{"expires_in":3600}""", nowMs = 0L))
        assertNull(SpotifyTokenJson.parse("not json", nowMs = 0L))
    }
}
