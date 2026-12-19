package com.melopair.app

import com.melopair.app.lyrics.LyricsEmojiEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsEmojiEngineTest {

    @Test
    fun testPunjabiSentencePreservesDilIntactAndAddsEmojis() {
        val rawSentence = "ਓ ਜਿੱਦ ਦਾ ਗਭਰੂ ਦਾ ਦਿਲ ਟੁੱਟਿਆ ਚਿੱਟੇ ਕੁੜਤੇ ਦੀ ਟੁੱਟਗੀ ਕਰੀਜ਼ ਨਖਰੋ"
        val decorated = LyricsEmojiEngine.decorateLine(rawSentence, autoEmoji = true)

        // 1. Must preserve "ਦਿਲ" completely intact without missing vowel or replacement
        assertTrue("Output must preserve Punjabi word ਦਿਲ intact", decorated.contains("ਦਿਲ"))

        // 2. Must NEVER corrupt "ਦਿਲ" into "ਦਲ"
        assertFalse("Output must never corrupt ਦਿਲ into ਦਲ", decorated.contains("ਦਲ"))

        // 3. Must NEVER produce replacement character \uFFFD
        assertFalse("Output must not contain unicode replacement character", decorated.contains("\uFFFD"))

        // 4. Must inject heart ❤️ for "ਦਿਲ"
        assertTrue("Output must inject heart emoji for dil", decorated.contains("❤️"))

        // 5. Must inject broken heart 💔 for "ਟੁੱਟਿਆ"
        assertTrue("Output must inject broken heart emoji for broken/tuttiya", decorated.contains("💔"))

        // 6. Must maintain original word integrity
        assertTrue("Word ਟੁੱਟਿਆ must remain intact", decorated.contains("ਟੁੱਟਿਆ"))
        assertTrue("Word ਗਭਰੂ must remain intact", decorated.contains("ਗਭਰੂ"))
    }

    @Test
    fun testWordNormalizationPreservesIndicCombiningMarks() {
        // Trailing vowel sign \u0A40 (Bihari)
        assertEquals("ਗੱਡੀ", LyricsEmojiEngine.normalizeWord("ਗੱਡੀ!"))
        // Initial / medial vowel sign \u0A3F (Sihari)
        assertEquals("ਦਿਲ", LyricsEmojiEngine.normalizeWord("(ਦਿਲ)"))
        // Devanagari vowel sign
        assertEquals("दिल", LyricsEmojiEngine.normalizeWord("दिल..."))
        assertEquals("प्यार", LyricsEmojiEngine.normalizeWord("प्यार?"))
    }

    @Test
    fun testDisabledAutoEmojiReturnsOriginalText() {
        val raw = "ਓ ਜਿੱਦ ਦਾ ਗਭਰੂ ਦਾ ਦਿਲ ਟੁੱਟਿਆ"
        assertEquals(raw, LyricsEmojiEngine.decorateLine(raw, autoEmoji = false))
    }

    @Test
    fun testMultilingualLineWithExistingEmojisAndMatrasPreservesAll() {
        val rawSentence = "Dil ❤️ dil की बात 🔥"
        val decorated = LyricsEmojiEngine.decorateLine(rawSentence, autoEmoji = true)

        // 1. Must preserve both pre-existing emojis intact
        assertTrue("Output must preserve ❤️ intact", decorated.contains("❤️"))
        assertTrue("Output must preserve 🔥 intact", decorated.contains("🔥"))

        // 2. Must preserve Devanagari words and matras (की, बात) intact
        assertTrue("Output must preserve Devanagari word की intact", decorated.contains("की"))
        assertTrue("Output must preserve Devanagari word बात intact", decorated.contains("बात"))

        // 3. Must preserve English words
        assertTrue("Output must preserve English word Dil intact", decorated.contains("Dil"))

        // 4. Must not introduce any unicode replacement character \uFFFD
        assertFalse("Output must not contain unicode replacement character", decorated.contains("\uFFFD"))
    }
}
