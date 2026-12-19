package com.melopair.app.lyrics

/**
 * LyricsEmojiEngine.kt - Unified Multilingual Auto-Emoji Engine
 *
 * Provides 100% Unicode-safe keyword-to-emoji mapping across Punjabi Gurmukhi,
 * Hindi Devanagari, Hinglish, and English lyrics.
 *
 * Unicode Safety:
 * - Always includes combining marks (\p{M}) alongside letters (\p{L}) and numbers (\p{N})
 * - Never uses \b, \W, or index-based slicing that detaches vowel signs (such as Sihari \u0A3F in "ਦਿਲ")
 * - Prepends matched emoji with a space before the word, capped at 1-2 emojis per line
 */
object LyricsEmojiEngine {

    data class EmojiEntry(
        val emoji: String,
        val keywords: List<String>
    )

    val EMOJI_DICTIONARY: List<EmojiEntry> = listOf(
        // 1. Broken Heart / Separation / Breakup
        EmojiEntry(
            emoji = "💔",
            keywords = listOf(
                "broken", "heartbreak", "heartbroken", "toot", "tuta", "tut", "tutgi", "tutiya",
                "ਟੁੱਟ", "ਟੁੱਟਿਆ", "ਟੁੱਟਗੀ", "ਟੁੱਟੇ", "ਟੁੱਟਾ", "ਟੁਟਿਆ", "ਟੁਟਗੀ",
                "टूट", "टूटा", "टूटी", "टूटते"
            )
        ),
        // 2. Love / Romance
        EmojiEntry(
            emoji = "💘",
            keywords = listOf(
                "pyar", "pyaar", "love", "ishq", "mohabbat",
                "ਪਿਆਰ", "प्यार", "ਇਸ਼ਕ", "मोहब्बत"
            )
        ),
        // 3. Heart / Soul / Life
        EmojiEntry(
            emoji = "❤️",
            keywords = listOf(
                "heart", "dil", "jaan", "wanna", "yours", "baby", "babe", "babydoll", "kiss",
                "sweetheart", "darling", "sohniye",
                "ਦਿਲ", "ਜਾਨ", "ਸੋਹਣੀਏ", "ਸੋਹਣੀ", "दिल", "जान", "सोनिया"
            )
        ),
        // 4. Fire / Flame / Burn / Passion
        EmojiEntry(
            emoji = "🔥",
            keywords = listOf(
                "fire", "burn", "flame", "aag", "junoon", "jalna",
                "ਅੱਗ", "ਅੱਗਾਂ", "ਜਨੂਨ", "ਜਲਨਾ", "आग", "जुनून", "जलना"
            )
        ),
        // 5. Night / Moon / Sky / Stars
        EmojiEntry(
            emoji = "🌙",
            keywords = listOf(
                "night", "moon", "star", "stars", "sky", "dark", "raat", "chaand", "chand", "sitare", "aasmaan",
                "ਰਾਤ", "ਚੰਦ", "ਤਾਰੇ", "ਅਸਮਾਨ", "रात", "चाँद", "तारे", "सितारे", "आसमान"
            )
        ),
        // 6. King / Crown / Boss / Pride
        EmojiEntry(
            emoji = "👑",
            keywords = listOf(
                "king", "crown", "queen", "boss", "badshah", "hukum", "sher", "rani", "raja",
                "ਤਾਜ", "ਸ਼ੇਰ", "ਰਾਜਾ", "ਰਾਣੀ", "ਜਿੱਤ", "ਜਿੱਤਾਂ", "राजा", "रानी", "बादशाह", "ताज", "शेर"
            )
        ),
        // 7. Time / Clock / Waiting
        EmojiEntry(
            emoji = "⏳",
            keywords = listOf(
                "time", "wait", "clock", "forever", "waqt", "samay", "pal", "lamha", "ghadi", "deir", "intezaar",
                "ਸਮਾਂ", "ਵਕਤ", "ਪਲ", "ਲੰਘਿਆ", "ਇੰਤਜ਼ਾਰ", "समय", "वक्त", "वक़्त", "पल", "लम्हा", "इंतज़ार"
            )
        ),
        // 8. Eyes / Sight / Vision
        EmojiEntry(
            emoji = "👀",
            keywords = listOf(
                "eyes", "eye", "see", "look", "watch", "aankh", "aankhein", "aankhen", "nazar", "naina", "akh", "akhan",
                "ਅੱਖ", "ਅੱਖਾਂ", "ਆਖ", "नज़र", "आँखें", "आँख", "आंख", "नयना", "नयन"
            )
        ),
        // 9. Home / Village / House
        EmojiEntry(
            emoji = "🏡",
            keywords = listOf(
                "home", "house", "room", "pind", "village", "ghar", "kamra", "vacuum", "cleaner",
                "ਪਿੰਡ", "ਪਿੰਡਾਂ", "ਘਰ", "ਕਮਰਾ", "घर", "कमरा", "मकान", "गांव", "गाँव"
            )
        ),
        // 10. Car / Vehicle / Road / Travel
        EmojiEntry(
            emoji = "🚘",
            keywords = listOf(
                "car", "drive", "ride", "road", "highway", "ford", "gaadi", "gaddi", "sadak",
                "ਗੱਡੀ", "ਸੜਕ", "ਕਾਰ", "गाड़ी", "सड़क", "कार"
            )
        ),
        // 11. Money / Wealth / Cash
        EmojiEntry(
            emoji = "💸",
            keywords = listOf(
                "money", "cash", "rich", "dollar", "dollars", "paisa", "paise", "crore", "lakh", "daulat", "rupaye",
                "ਪੈਸਾ", "ਪੈਸੇ", "ਦੌਲਤ", "ਕਰੋੜ", "पैसा", "पैसे", "रुपया", "दौलत"
            )
        ),
        // 12. God / Blessing / Faith / Prayer
        EmojiEntry(
            emoji = "🙏",
            keywords = listOf(
                "god", "rab", "rabb", "babe", "baba", "waheguru", "bhagwan", "bless", "prayer", "dua",
                "ਰੱਬ", "ਰੱਬਾ", "ਬਾਬੇ", "ਬਾਬਾ", "ਵਾਹਿਗੁਰੂ", "भगवान", "रब", "दुआ", "प्रार्थना"
            )
        ),
        // 13. Music / Song / Melody / Beat
        EmojiEntry(
            emoji = "🎵",
            keywords = listOf(
                "music", "song", "sing", "beat", "rhythm", "gaana", "geet", "dhun", "sangeet",
                "ਸੰਗੀਤ", "ਗੀਤ", "ਗਾਣਾ", "ਧੁਨ", "संगीत", "गाना", "गीत", "धुन"
            )
        ),
        // 14. Clothing / Fashion
        EmojiEntry(
            emoji = "👕",
            keywords = listOf(
                "shirt", "blouse", "dress", "coat", "sweater", "kapde", "kurta", "ਕੱਪੜੇ", "ਕੁੜਤਾ", "कपड़े", "कुर्ता"
            )
        ),
        // 15. Coffee / Tea
        EmojiEntry(
            emoji = "☕",
            keywords = listOf("coffee", "hot", "tea", "cup", "chai", "ਚਾਹ", "चाय", "कॉफ़ी")
        ),
        // 16. Breath / Wind / Air
        EmojiEntry(
            emoji = "💨",
            keywords = listOf(
                "breathin", "breathe", "dust", "air", "wind", "hawa", "saans", "ਹਵਾ", "ਸਾਹ", "हवा", "साँस", "सांस"
            )
        ),
        // 17. Rain / Tears / Sadness
        EmojiEntry(
            emoji = "🌧️",
            keywords = listOf(
                "rust", "rain", "tears", "cry", "sad", "pain", "baarish", "barsaat", "aansu", "dard", "rona",
                "ਮੀਂਹ", "ਅੱਥਰੂ", "ਦਰਦ", "ਰੋਣਾ", "बारिश", "आँसू", "दर्द", "रोना", "बरसात"
            )
        ),
        // 18. Secrets / Mind / Dreams / Thoughts
        EmojiEntry(
            emoji = "💭",
            keywords = listOf(
                "secrets", "mind", "think", "thought", "dream", "head", "khwab", "sapna", "soch",
                "ਸੋਚ", "ਸੁਪਨਾ", "ਖ਼ਵਾਬ", "सोचा", "ख्वाब", "सपना", "सोच"
            )
        ),
        // 19. Sun / Morning / Light
        EmojiEntry(
            emoji = "✨",
            keywords = listOf(
                "sun", "morning", "light", "shine", "subah", "dhoop", "roshni", "ਸੂਰਜ", "ਰੋਸ਼ਨੀ", "ਸਵੇਰ", "सूरज", "रोशनी", "धूप", "सुबह"
            )
        ),
        // 20. Dance / Move / Party
        EmojiEntry(
            emoji = "💃",
            keywords = listOf(
                "dance", "move", "groove", "party", "nach", "nachna", "bhangra", "ਨੱਚ", "ਭੰਗੜਾ", "ਨਾਚ", "डांस", "भांगड़ा"
            )
        ),
        // 21. Phone / Call / Talking
        EmojiEntry(
            emoji = "📱",
            keywords = listOf(
                "phone", "call", "calling", "ring", "ringing", "dial", "number", "fone", "phon",
                "hello", "talk", "gal", "baat", "bol", "bolna", "sun", "suno", "awaaz",
                "ਗੱਲ", "ਬੋਲ", "ਸੁਣ", "ਆਵਾਜ਼", "कॉल", "बात", "फोन", "फ़ोन"
            )
        ),
        // 22. Guns / Weapons / Street Power
        EmojiEntry(
            emoji = "🔫",
            keywords = listOf(
                "asle", "asla", "gun", "guns", "shot", "bullet", "bullets", "shoot",
                "rifle", "pistol", "bandook", "goli", "raund", "hathyar", "gang", "jatt", "dabka", "shonk", "bandookan",
                "ਸ਼ੌਂਕ", "ਸ਼ੌਂਕੀ", "ਅਸਲਾ", "ਬੰਦੂਕ", "ਜੱਟ", "ਹਥਿਆਰ"
            )
        ),
        // 23. Friends / Brotherhood / Mother / Family
        EmojiEntry(
            emoji = "🫂",
            keywords = listOf(
                "bebe", "maa", "mom", "mother", "baapu", "papa", "dad", "family",
                "yaar", "yaari", "dost", "dosti", "bhai", "veere", "bro", "friends", "crew",
                "ਬੇਬੇ", "ਮਾਂ", "ਬਾਪੂ", "ਯਾਰ", "ਯਾਰੀ", "ਵੀਰੇ", "ਦੋਸਤ"
            )
        ),
        // 24. Drink / Cheers / Party
        EmojiEntry(
            emoji = "🥂",
            keywords = listOf(
                "drink", "drinks", "peg", "daru", "daaru", "wine", "beer", "sharab", "bottle", "glass", "cheers",
                "ਦਾਰੂ", "ਸ਼ਰਾਬ", "ਪੈੱਗ", "नशा", "दारू", "शराब"
            )
        ),
        // 25. Vibe / Chill / Calm / Glow
        EmojiEntry(
            emoji = "✨",
            keywords = listOf(
                "vibe", "chill", "sukoon", "magic", "shining", "glow", "easy", "behave", "shanti", "सुकून", "शांति",
                "ਹੱਸ", "ਹੱਸਕੇ", "ਰੌਣਕ"
            )
        )
    )

    private val PREFIX_PUNCTUATION_REGEX = Regex("^[^\\p{L}\\p{M}\\p{N}\\p{So}\\p{Sk}\\u200D\\uFE0F]+")
    private val SUFFIX_PUNCTUATION_REGEX = Regex("[^\\p{L}\\p{M}\\p{N}\\p{So}\\p{Sk}\\u200D\\uFE0F]+$")
    private val WHITESPACE_REGEX = Regex("\\s+")

    // Precomputed keyword-to-emoji mapping for O(1) keyword lookup
    private val KEYWORD_MAP: Map<String, String> = buildMap {
        for (entry in EMOJI_DICTIONARY) {
            for (keyword in entry.keywords) {
                val clean = normalizeWord(keyword)
                if (clean.isNotEmpty() && !containsKey(clean)) {
                    put(clean, entry.emoji)
                }
            }
        }
    }

    /**
     * Unicode-aware word normalization. Strips surrounding punctuation while strictly
     * preserving all letters (\p{L}), numbers (\p{N}), and combining marks (\p{M})
     * such as Gurmukhi Sihari, Bihari, Tippi, Adhak, etc.
     */
    fun normalizeWord(rawWord: String): String {
        if (rawWord.isEmpty()) return ""
        return rawWord
            .replace(PREFIX_PUNCTUATION_REGEX, "")
            .replace(SUFFIX_PUNCTUATION_REGEX, "")
            .lowercase()
    }

    /**
     * Look up the matching emoji for an individual word.
     */
    fun getEmojiForWord(word: String): String? {
        val clean = normalizeWord(word)
        if (clean.length < 2) return null
        return KEYWORD_MAP[clean]
    }

    /**
     * Unicode-safe string line decorator.
     * Prepends matched emoji with a space before the word, capped at 1-2 emojis per line.
     * Preserves sentence word order and never mutates or slices inside Indic characters or combining matras.
     */
    fun decorateLine(text: String, autoEmoji: Boolean = true): String {
        if (!autoEmoji || text.isBlank()) return text

        val rawTokens = text.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (rawTokens.isEmpty()) return text

        var emojiCount = 0
        val maxEmojis = 2
        val usedEmojis = mutableSetOf<String>()
        val matchedEmojis = mutableMapOf<Int, String>()

        // Pre-scan for pre-existing emojis in the line so we don't inject duplicates
        for (token in rawTokens) {
            for (entry in EMOJI_DICTIONARY) {
                if (token.contains(entry.emoji)) {
                    usedEmojis.add(entry.emoji)
                }
            }
        }

        for (i in rawTokens.indices) {
            if (emojiCount >= maxEmojis) break
            val token = rawTokens[i]
            val clean = normalizeWord(token)
            if (clean.length < 2) continue

            val emoji = KEYWORD_MAP[clean]
            if (emoji != null && !usedEmojis.contains(emoji)) {
                usedEmojis.add(emoji)
                matchedEmojis[i] = emoji
                emojiCount++
            }
        }

        if (emojiCount == 0) return text

        return rawTokens.mapIndexed { idx, token ->
            matchedEmojis[idx]?.let { emoji -> "$emoji $token" } ?: token
        }.joinToString(" ")
    }
}
