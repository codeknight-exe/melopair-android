package com.melopair.app.rooms

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomProtocolTest {

    @Test
    fun `parses deep link room codes`() {
        val target = RoomProtocol.parseJoinTarget("melopair://room/123456")
        assertEquals(RoomTransport.CLOUD_RELAY, target?.transport)
        assertEquals("123456", target?.roomCode)
        val named = RoomProtocol.parseJoinTarget("melopair://room/MP-9A2F")
        assertEquals("MP-9A2F", named?.roomCode)
    }

    @Test
    fun `parses https cloudflare join url`() {
        val target = RoomProtocol.parseJoinTarget("https://melopair-cloudflare.melopair.workers.dev/join/ab12cd")
        assertEquals(RoomTransport.CLOUD_RELAY, target?.transport)
        assertEquals("AB12CD", target?.roomCode)
        assertEquals("", target?.hostAddress)
    }

    @Test
    fun `parses desktop join url with host`() {
        val target = RoomProtocol.parseJoinTarget("http://192.168.1.7:38472/room/ECHO-123")
        assertEquals(RoomTransport.DESKTOP_HOST, target?.transport)
        assertEquals("ECHO-123", target?.roomCode)
        assertEquals("192.168.1.7:38472", target?.hostAddress)
    }

    @Test
    fun `parses host and code typed separately`() {
        val target = RoomProtocol.parseJoinTarget("192.168.1.7:38472  93411")
        assertEquals(RoomTransport.DESKTOP_HOST, target?.transport)
        assertEquals("93411", target?.roomCode)
        assertEquals("192.168.1.7:38472", target?.hostAddress)
    }

    @Test
    fun `parses desktop snapshot with nested track and seconds`() {
        val json = JsonParser.parseString(
            """
            {
              "type": "state_sync",
              "track": { "id": "abc", "title": "Song", "artist": "Artist", "duration": 210 },
              "position": 42.5,
              "isPlaying": true,
              "hostTime": 1000000,
              "sequenceId": 3
            }
            """.trimIndent()
        ).asJsonObject

        val state = RoomProtocol.parseRoomState(json, 1_000_000L, clockOffsetMs = 0L)
        assertNotNull(state)
        assertEquals("abc", state?.track?.effectiveId)
        assertEquals(42_500L, state?.positionMs)
        assertTrue(state?.isPlaying == true)
    }

    @Test
    fun `parses android snapshot with flat track fields and millis`() {
        val json = JsonParser.parseString(
            """
            {
              "type": "play",
              "trackId": "xyz",
              "title": "T",
              "artist": "A",
              "positionMs": 12345,
              "isPlaying": true,
              "updatedAtServerMs": 5000
            }
            """.trimIndent()
        ).asJsonObject

        val state = RoomProtocol.parseRoomState(json, 6000L, clockOffsetMs = 0L)
        assertEquals("xyz", state?.track?.effectiveId)
        assertEquals(12345L, state?.positionMs)
    }

    @Test
    fun `extrapolates expected position from host anchor`() {
        val state = RemoteRoomState(
            track = null,
            positionMs = 30_000L,
            isPlaying = true,
            anchorLocalMs = System.currentTimeMillis() - 500L,
            receivedAtLocalMs = System.currentTimeMillis(),
            sequenceId = 1,
            karaokeMode = false
        )
        val expected = state.expectedPositionMs()
        assertTrue("expected ~30500 but was $expected", expected >= 30_400L)
    }

    @Test
    fun `classifies drift thresholds`() {
        assertEquals(RoomDriftAction.NONE, RoomProtocol.classifyDrift(12L))
        assertEquals(RoomDriftAction.NUDGE, RoomProtocol.classifyDrift(120L))
        assertEquals(RoomDriftAction.NUDGE, RoomProtocol.classifyDrift(-120L))
        assertEquals(RoomDriftAction.SEEK, RoomProtocol.classifyDrift(400L))
    }

    @Test
    fun `nudge speed stays inside the silent disco window`() {
        assertEquals(1.02f, RoomProtocol.nudgeSpeed(5_000L), 0.0001f)
        assertEquals(0.98f, RoomProtocol.nudgeSpeed(-5_000L), 0.0001f)
        assertTrue(RoomProtocol.nudgeSpeed(60L) in 0.98f..1.02f)
    }

    @Test
    fun `survives state payloads with wrong json types`() {
        // Room payloads are authored by other devices. Gson's asString/asLong/asBoolean and
        // getAsJsonArray throw on a type mismatch, and that exception ran on the OkHttp
        // callback thread, which kills the process. Parsing must degrade instead.
        val json = JsonParser.parseString(
            """
            {
              "type": "state_sync",
              "track": ["not", "an", "object"],
              "trackId": { "bad": true },
              "positionMs": "not-a-number",
              "position": [],
              "hostTime": {},
              "sequenceId": [1, 2],
              "karaokeMode": 7,
              "incomingTrack": "nope",
              "incomingPosition": "x"
            }
            """.trimIndent()
        ).asJsonObject

        val state = RoomProtocol.parseRoomState(json, 1_000L, clockOffsetMs = 0L)
        assertNotNull(state)
        assertEquals(0L, state?.positionMs)
        assertNull(state?.track)
        assertNull(state?.incomingTrack)
        assertEquals(0L, state?.sequenceId)
        assertTrue(state?.karaokeMode == false)
    }

    @Test
    fun `queue item parsing ignores wrong json types`() {
        val json = JsonParser.parseString(
            """{"videoId":"abc","title":123,"durationSec":"x","upvotedBy":{"a":1},"upvotes":"many"}"""
        ).asJsonObject

        val item = RoomProtocol.parseQueueItem(json)
        assertEquals("abc", item?.videoId)
        assertEquals(0L, item?.durationSec)
        assertEquals(0, item?.upvotes)
    }

    @Test
    fun `rejects non state messages`() {
        val json = JsonParser.parseString("""{"type":"member_join"}""").asJsonObject
        assertNull(RoomProtocol.parseRoomState(json, 0L))
    }

    @Test
    fun `lan join url carries the host capability token`() {
        val target = RoomProtocol.parseJoinTarget(
            "http://192.168.1.7:38472/room/MP-1234?token=deadbeef1234"
        )
        assertEquals(RoomTransport.DESKTOP_HOST, target?.transport)
        assertEquals("MP-1234", target?.roomCode)
        assertEquals("192.168.1.7:38472", target?.hostAddress)
        assertEquals("deadbeef1234", target?.hostToken)
    }

    @Test
    fun `lan join url without token still parses`() {
        val target = RoomProtocol.parseJoinTarget("http://192.168.1.7:38472/room/93411")
        assertEquals(RoomTransport.DESKTOP_HOST, target?.transport)
        assertEquals("93411", target?.roomCode)
        assertEquals("", target?.hostToken)
        assertEquals("", RoomProtocol.hostTokenFrom("http://192.168.1.7:38472/room/93411"))
    }
}
