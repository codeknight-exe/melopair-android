package com.melopair.app.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerTubeTasteParsingTest {

    private val browseJson = """
        {
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicShelfRenderer": {
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": {"videoId": "fNnQN8dfJrA"},
                              "flexColumns": [
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Kesariya"}]}}},
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Arijit Singh"}, {"text": " • "}, {"text": "4:29"}]}}}
                              ]
                            }
                          }, {
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": {"videoId": "jNQXAC9IVRw"},
                              "flexColumns": [
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Tu Hai"}]}}},
                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Darshan Raval • 4:01"}]}}}
                              ]
                            }
                          }],
                          "continuations": [{"nextContinuationData": {"continuation": "TOKEN-1"}}]
                        }
                      }]
                    }
                  }
                }
              }]
            }
          }
        }
    """.trimIndent()

    @Test
    fun `parses library items from a browse response`() {
        val items = InnerTubeLibraryParser.parseItems(browseJson)
        assertEquals(2, items.size)
        assertEquals("fNnQN8dfJrA", items[0].videoId)
        assertEquals("Kesariya", items[0].title)
        assertEquals("Arijit Singh", items[0].artist)
        assertEquals(269_000L, items[0].durationMs)
        assertEquals("Darshan Raval", items[1].artist)
    }

    @Test
    fun `continuation token is found`() {
        assertEquals("TOKEN-1", InnerTubeLibraryParser.continuationToken(browseJson))
        assertNull(InnerTubeLibraryParser.continuationToken("""{"contents":{}}"""))
    }

    @Test
    fun `garbage responses degrade to empty`() {
        assertTrue(InnerTubeLibraryParser.parseItems("not json").isEmpty())
        assertTrue(InnerTubeLibraryParser.parseItems("""{"contents":{"weird":true}}""").isEmpty())
    }

    @Test
    fun `sapisidhash matches the documented scheme`() {
        val header = SapisidHash.authorizationHeader(
            sapisid = "abc123",
            timestampSeconds = 1_700_000_000L
        )
        assertEquals(
            "SAPISIDHASH 1700000000_597a8411c1c01f9c14cea84b6ec377b76d93be6e",
            header
        )
    }

    @Test
    fun `cookie parsing requires all auth cookies`() {
        val full = "SID=a; HSID=b; SSID=c; APISID=d; SAPISID=e; OTHER=f"
        assertEquals("e", InnerTubeCookieStore.parseCookie(full, "SAPISID"))
        assertTrue(InnerTubeCookieStore.hasAuthCookies(full))
        assertFalse(InnerTubeCookieStore.hasAuthCookies("SID=a; HSID=b"))
        assertNull(InnerTubeCookieStore.parseCookie(full, "MISSING"))
    }
}
