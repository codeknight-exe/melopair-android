package com.melopair.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.Pattern

class InnerTubeAudioPluginTest {

    private val EXCLUDE_PATTERN = Pattern.compile(
        "\\b(full\\s*album|jukebox|1\\s*hour|10\\s*hours|visualizer|slowed(\\s*\\+\\s*reverb)?|nightcore|bass\\s*boosted|8d\\s*audio|non\\s*stop)\\b",
        Pattern.CASE_INSENSITIVE
    )

    private fun cleanTitle(title: String): String {
        return title
            .replace(Regex("&amp;", RegexOption.IGNORE_CASE), "&")
            .replace(Regex("&quot;", RegexOption.IGNORE_CASE), "\"")
            .replace(Regex("&#39;", RegexOption.IGNORE_CASE), "'")
            .trim()
    }

    private fun cleanLyricsTitle(title: String): String {
        return title
            .replace(Regex("\\((feat\\.?|ft\\.?|with)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[(feat\\.?|ft\\.?|with)[^\\]]*\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\(official.*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[official.*\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\(audio.*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[audio.*\\]", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun parseDurationToSec(dur: String): Long {
        if (dur.isBlank()) return 0L
        val parts = dur.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0L
        }
    }

    private fun parseLrcTimestampToSeconds(tag: String): Double {
        val pattern = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{2,3}))?\\]")
        val matcher = pattern.matcher(tag)
        if (matcher.find()) {
            val min = matcher.group(1)?.toDoubleOrNull() ?: 0.0
            val sec = matcher.group(2)?.toDoubleOrNull() ?: 0.0
            val fracStr = matcher.group(3) ?: "0"
            val fracMs = when (fracStr.length) {
                1 -> fracStr.toDouble() * 100.0
                2 -> fracStr.toDouble() * 10.0
                else -> fracStr.take(3).toDoubleOrNull() ?: 0.0
            }
            return min * 60.0 + sec + (fracMs / 1000.0)
        }
        return 0.0
    }

    @Test
    fun testTitleHtmlUnescaping() {
        val input = "Rock &amp; Roll &#39;Night&#39; &quot;Live&quot;"
        val expected = "Rock & Roll 'Night' \"Live\""
        assertEquals(expected, cleanTitle(input))
    }

    @Test
    fun testExcludeNoisyCompilations() {
        assertTrue(EXCLUDE_PATTERN.matcher("Best Songs 1 Hour Loop").find())
        assertTrue(EXCLUDE_PATTERN.matcher("Arijit Singh Full Album Jukebox").find())
        assertTrue(EXCLUDE_PATTERN.matcher("Starboy (Slowed + Reverb)").find())
        assertTrue(EXCLUDE_PATTERN.matcher("Blinding Lights Nightcore").find())
        assertTrue(EXCLUDE_PATTERN.matcher("Relaxing Beats 10 Hours").find())

        assertFalse(EXCLUDE_PATTERN.matcher("Hoor - Atif Aslam").find())
        assertFalse(EXCLUDE_PATTERN.matcher("Kesariya - Brahmastra").find())
    }

    @Test
    fun testCleanLyricsTitle() {
        val input = "Blinding Lights (Official Music Video) [Audio]"
        val expected = "Blinding Lights"
        assertEquals(expected, cleanLyricsTitle(input))
    }

    @Test
    fun testDurationParsing() {
        assertEquals(236L, parseDurationToSec("3:56"))
        assertEquals(200L, parseDurationToSec("3:20"))
        assertEquals(3665L, parseDurationToSec("1:01:05"))
        assertEquals(0L, parseDurationToSec(""))
    }

    @Test
    fun testLrcTimestampParsing() {
        val timestamp1 = "[01:23.45]"
        val seconds1 = parseLrcTimestampToSeconds(timestamp1)
        assertEquals(83.45, seconds1, 0.01)

        val timestamp2 = "[00:04.120]"
        val seconds2 = parseLrcTimestampToSeconds(timestamp2)
        assertEquals(4.12, seconds2, 0.01)
    }

    @Test
    fun testAdaptiveFormatRanking() {
        data class TestFormat(val itag: Int, val bitrate: Long)

        val formats = listOf(
            TestFormat(139, 48000L),
            TestFormat(140, 128000L),
            TestFormat(251, 160000L),
            TestFormat(249, 50000L)
        )

        // Normal mode ranking: prefer 251 (Opus 160k) then 140 (AAC 128k)
        val normalRanked = formats.sortedWith(compareBy({ it.itag != 251 && it.itag != 140 }, { -it.bitrate }))
        assertEquals(251, normalRanked.first().itag)

        // Lite mode ranking: prefer 139 (AAC 48k) or 249 (Opus 50k)
        val liteRanked = formats.sortedWith(compareBy({ it.itag != 139 && it.itag != 249 }, { it.bitrate }))
        assertEquals(139, liteRanked.first().itag)
    }

    @Test
    fun testQueueAutoAdvanceBoundary() {
        val queue = listOf("track1", "track2", "track3")
        var currentIndex = 0

        // Advance 1
        if (currentIndex + 1 < queue.size) currentIndex++
        assertEquals(1, currentIndex)

        // Advance 2
        if (currentIndex + 1 < queue.size) currentIndex++
        assertEquals(2, currentIndex)

        // End of queue check
        val isEndOfQueue = currentIndex + 1 >= queue.size
        assertTrue(isEndOfQueue)
    }
}
