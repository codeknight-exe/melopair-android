package com.melopair.app.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyPkceTest {

    @Test
    fun `challenge matches the RFC 7636 test vector`() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", SpotifyPkce.challenge(verifier))
    }

    @Test
    fun `verifier is url safe and long enough`() {
        repeat(20) {
            val verifier = SpotifyPkce.createVerifier()
            assertTrue("length ${verifier.length}", verifier.length in 43..128)
            assertTrue(verifier.matches(Regex("[A-Za-z0-9._~-]+")))
        }
    }

    @Test
    fun `authorize url carries the pkce parameters`() {
        val url = SpotifyPkce.authorizeUrl(
            clientId = "client-123",
            redirectUri = "melopair://spotify-callback",
            challenge = "challenge-abc",
            state = "state-xyz",
            scopes = listOf("user-library-read", "user-top-read")
        )
        assertTrue(url.startsWith(SpotifyPkce.AUTHORIZE_ENDPOINT))
        assertTrue(url.contains("client_id=client-123"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("code_challenge=challenge-abc"))
        assertTrue(url.contains("state=state-xyz"))
        assertTrue(url.contains("user-library-read"))
        assertTrue(url.contains("redirect_uri=melopair%3A%2F%2Fspotify-callback"))
    }

    @Test
    fun `callback code and state are extracted`() {
        val callback = "melopair://spotify-callback?code=abc123&state=state-xyz"
        assertEquals("abc123", SpotifyPkce.extractCode(callback))
        assertEquals("state-xyz", SpotifyPkce.extractState(callback))
        assertNull(SpotifyPkce.extractCode("melopair://spotify-callback?error=access_denied"))
        assertNull(SpotifyPkce.extractCode(""))
    }
}
