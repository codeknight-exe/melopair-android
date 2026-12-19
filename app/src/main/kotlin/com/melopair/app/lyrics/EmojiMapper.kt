package com.melopair.app.lyrics

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import kotlin.math.abs

/**
 * Exact 1:1 Kotlin port of EchoPlayerDesktop's emojiMapper.js dictionary
 * with single-leading-emoji placement and editorial italic final-word emphasis.
 */
object EmojiMapper {

    private data class EmojiGroup(val emoji: String, val keywords: Set<String>)

    private val EMOJI_DICTIONARY = listOf(
        // 1. Broken Heart / Separation / Breakup
        EmojiGroup(
            "💔",
            setOf(
                "broken", "heartbreak", "heartbroken", "toot", "tuta", "tut", "tutgi", "tutiya",
                "ਟੁੱਟ", "ਟੁੱਟਿਆ", "ਟੁੱਟਗੀ", "ਟੁੱਟੇ", "ਟੁੱਟਾ", "ਟੁਟਿਆ", "ਟੁਟਗੀ",
                "टूट", "टूटा", "टूटी", "टूटते"
            )
        ),
        // 2. Love / Romance
        EmojiGroup(
            "💘",
            setOf("pyar", "pyaar", "love", "ishq", "mohabbat", "ਪਿਆਰ", "प्यार", "ਇਸ਼ਕ", "मोहब्बत")
        ),
        // 3. Heart / Soul / Life
        EmojiGroup(
            "❤️",
            setOf(
                "heart", "dil", "jaan", "wanna", "yours", "baby", "babe", "babydoll", "kiss",
                "sweetheart", "darling", "sohniye",
                "ਦਿਲ", "ਜਾਨ", "ਸੋਹਣੀਏ", "ਸੋਹਣੀ", "दिल", "जान", "सोनिया"
            )
        ),
        // 4. Fire / Flame / Burn / Passion
        EmojiGroup(
            "🔥",
            setOf(
                "fire", "burn", "flame", "aag", "junoon", "jalna",
                "ਅੱਗ", "ਅੱਗਾਂ", "ਜਨੂਨ", "ਜਲਨਾ", "आग", "जुनून", "जलना"
            )
        ),
        // 5. Night / Moon / Sky / Stars
        EmojiGroup(
            "🌙",
            setOf(
                "night", "moon", "star", "stars", "sky", "dark", "raat", "chaand", "chand", "sitare", "aasmaan",
                "ਰਾਤ", "ਚੰਦ", "ਤਾਰੇ", "ਅਸਮਾਨ", "रात", "चाँद", "तारे", "सितारे", "आसमान"
            )
        ),
        // 6. King / Crown / Boss / Pride
        EmojiGroup(
            "👑",
            setOf(
                "king", "crown", "queen", "boss", "badshah", "hukum", "sher", "rani", "raja",
                "ਤਾਜ", "ਸ਼ੇਰ", "ਰਾਜਾ", "ਰਾਣੀ", "ਜਿੱਤ", "ਜਿੱਤਾਂ", "राजा", "रानी", "बादशाह", "ताज", "शेर"
            )
        ),
        // 7. Time / Clock / Waiting
        EmojiGroup(
            "⏳",
            setOf(
                "time", "wait", "clock", "forever", "waqt", "samay", "pal", "lamha", "ghadi", "deir", "intezaar",
                "ਸਮਾਂ", "ਵਕਤ", "ਪਲ", "ਲੰਘਿਆ", "ਇੰਤਜ਼ਾਰ", "समय", "वक्त", "वक़्त", "पल", "लम्हा", "इंतज़ार"
            )
        ),
        // 8. Eyes / Sight / Vision
        EmojiGroup(
            "👀",
            setOf(
                "eyes", "eye", "see", "look", "watch", "aankh", "aankhein", "aankhen", "nazar", "naina", "akh", "akhan",
                "ਅੱਖ", "ਅੱਖਾਂ", "ਆਖ", "नज़र", "आँखें", "आँख", "आंख", "नयना", "नयन"
            )
        ),
        // 9. Home / Village / House
        EmojiGroup(
            "🏡",
            setOf(
                "home", "house", "room", "pind", "village", "ghar", "kamra", "vacuum", "cleaner",
                "ਪਿੰਡ", "ਪਿੰਡਾਂ", "ਘਰ", "ਕਮਰਾ", "घर", "कमरा", "मकान", "गांव", "गाँव"
            )
        ),
        // 10. Car / Vehicle / Road / Travel
        EmojiGroup(
            "🚘",
            setOf(
                "car", "drive", "ride", "road", "highway", "ford", "gaadi", "gaddi", "sadak",
                "ਗੱਡੀ", "ਸੜਕ", "ਕਾਰ", "गाड़ी", "सड़क", "कार"
            )
        ),
        // 11. Money / Wealth / Cash
        EmojiGroup(
            "💸",
            setOf(
                "money", "cash", "rich", "dollar", "dollars", "paisa", "paise", "crore", "lakh", "daulat", "rupaye",
                "ਪੈਸਾ", "ਪੈਸੇ", "ਦੌਲਤ", "ਕਰੋੜ", "पैसा", "पैसे", "रुपया", "दौलत"
            )
        ),
        // 12. God / Blessing / Faith / Prayer
        EmojiGroup(
            "🙏",
            setOf(
                "god", "rab", "rabb", "babe", "baba", "waheguru", "bhagwan", "bless", "prayer", "dua",
                "ਰੱਬ", "ਰੱਬਾ", "ਬਾਬੇ", "ਬਾਬਾ", "ਵਾਹਿਗੁਰੂ", "भगवान", "रब", "दुआ", "प्रार्थना"
            )
        ),
        // 13. Music / Song / Melody / Beat
        EmojiGroup(
            "🎵",
            setOf(
                "music", "song", "sing", "beat", "rhythm", "gaana", "geet", "dhun", "sangeet",
                "ਸੰਗੀਤ", "ਗੀਤ", "ਗਾਣਾ", "ਧੁਨ", "संगीत", "गाना", "गीत", "धुन"
            )
        ),
        // 14. Clothing / Fashion
        EmojiGroup(
            "👕",
            setOf("shirt", "blouse", "dress", "coat", "sweater", "kapde", "kurta", "ਕੱਪੜੇ", "ਕੁੜਤਾ", "कपड़े", "कुर्ता")
        ),
        // 15. Coffee / Tea
        EmojiGroup(
            "☕",
            setOf("coffee", "hot", "tea", "cup", "chai", "ਚਾਹ", "चाय", "कॉफ़ी")
        ),
        // 16. Breath / Wind / Air
        EmojiGroup(
            "💨",
            setOf("breathin", "breathe", "dust", "air", "wind", "hawa", "saans", "ਹਵਾ", "ਸਾਹ", "हवा", "साँस", "सांस")
        ),
        // 17. Rain / Tears / Sadness
        EmojiGroup(
            "🌧️",
            setOf(
                "rust", "rain", "tears", "cry", "sad", "pain", "baarish", "barsaat", "aansu", "dard", "rona",
                "ਮੀਂਹ", "ਅੱਥਰੂ", "ਦਰਦ", "ਰੋਣਾ", "बारिश", "आँसू", "दर्द", "रोना", "बरसात"
            )
        ),
        // 18. Secrets / Mind / Dreams / Thoughts
        EmojiGroup(
            "💭",
            setOf(
                "secrets", "mind", "think", "thought", "dream", "head", "khwab", "sapna", "soch",
                "ਸੋਚ", "ਸੁਪਨਾ", "ਖ਼ਵਾਬ", "सोचा", "ख्वाब", "सपना", "सोच"
            )
        ),
        // 19. Sun / Morning / Light
        EmojiGroup(
            "✨",
            setOf("sun", "morning", "light", "shine", "subah", "dhoop", "roshni", "ਸੂਰਜ", "ਰੋਸ਼ਨੀ", "ਸਵੇਰ", "सूरज", "रोशनी", "धूप", "सुबह")
        ),
        // 20. Dance / Move / Party
        EmojiGroup(
            "💃",
            setOf("dance", "move", "groove", "party", "nach", "nachna", "bhangra", "ਨੱਚ", "ਭੰਗੜਾ", "ਨਾਚ", "डांस", "भांगड़ा")
        ),
        // 21. Phone / Call / Talking
        EmojiGroup(
            "📱",
            setOf(
                "phone", "call", "calling", "ring", "ringing", "dial", "number", "fone", "phon",
                "hello", "talk", "gal", "baat", "bol", "bolna", "sun", "suno", "awaaz",
                "ਗੱਲ", "ਬੋਲ", "ਸੁਣ", "ਆਵਾਜ਼", "कॉल", "बात", "फोन", "फ़ोन"
            )
        ),
        // 22. Guns / Weapons / Street Power
        EmojiGroup(
            "🔫",
            setOf(
                "asle", "asla", "gun", "guns", "shot", "bullet", "bullets", "shoot",
                "rifle", "pistol", "bandook", "goli", "raund", "hathyar", "gang", "jatt", "dabka", "shonk", "bandookan",
                "ਸ਼ੌਂਕ", "ਸ਼ੌਂਕੀ", "ਅਸਲਾ", "ਬੰਦੂਕ", "ਜੱਟ", "ਹਥਿਆਰ"
            )
        ),
        // 23. Friends / Brotherhood / Mother / Family
        EmojiGroup(
            "🫂",
            setOf(
                "bebe", "maa", "mom", "mother", "baapu", "papa", "dad", "family",
                "yaar", "yaari", "dost", "dosti", "bhai", "veere", "bro", "friends", "crew",
                "ਬੇਬੇ", "ਮਾਂ", "ਬਾਪੂ", "ਯਾਰ", "ਯਾਰੀ", "ਵੀਰੇ", "ਦੋਸਤ"
            )
        ),
        // 24. Drink / Cheers / Party
        EmojiGroup(
            "🥂",
            setOf(
                "drink", "drinks", "peg", "daru", "daaru", "wine", "beer", "sharab", "bottle", "glass", "cheers",
                "ਦਾਰੂ", "ਸ਼ਰਾਬ", "ਪੈੱਗ", "नशा", "दारू", "शराब"
            )
        ),
        // 25. Vibe / Chill / Calm / Glow
        EmojiGroup(
            "✨",
            setOf("vibe", "chill", "sukoon", "magic", "shining", "glow", "easy", "behave", "shanti", "सुकून", "शांति", "ਹੱਸ", "ਹੱਸਕੇ", "ਰੌਣਕ")
        )
    )

    private val GUARANTEED_FALLBACK_EMOJIS = listOf("✨", "🔥", "❤️", "⚡", "🎵", "👑")
    private val LEAD_TRIM_REGEX = Regex("^[^\\p{L}\\p{M}\\p{N}]+")
    private val TRAIL_TRIM_REGEX = Regex("[^\\p{L}\\p{M}\\p{N}]+$")
    private val SPLIT_WS_REGEX = Regex("\\s+")

    fun normalizeWord(rawWord: String): String {
        if (rawWord.isBlank()) return ""
        return rawWord
            .replace(LEAD_TRIM_REGEX, "")
            .replace(TRAIL_TRIM_REGEX, "")
            .lowercase()
    }

    fun getEmojiForWord(word: String): String? {
        val clean = normalizeWord(word)
        if (clean.length < 2) return null
        for (group in EMOJI_DICTIONARY) {
            if (clean in group.keywords) return group.emoji
        }
        return null
    }

    /**
     * Returns at most ONE leading emoji for the line (never mid-sentence),
     * falling back to [GUARANTEED_FALLBACK_EMOJIS] when [useFallback] is true.
     */
    fun leadingEmojiForLine(text: String, lineIndex: Int, useFallback: Boolean = true): String? {
        val tokens = text.trim().split(SPLIT_WS_REGEX).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        for (token in tokens) {
            val matched = getEmojiForWord(token)
            if (matched != null) return matched
        }
        if (!useFallback) return null
        return GUARANTEED_FALLBACK_EMOJIS[abs(lineIndex) % GUARANTEED_FALLBACK_EMOJIS.size]
    }

    /**
     * Formats the active cinema line with a single leading emoji (if enabled)
     * and italicizes the final emphasis word (matching Desktop's editorial style).
     */
    fun buildStyledActiveLine(
        text: String,
        lineIndex: Int,
        emojiEnabled: Boolean
    ): AnnotatedString {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return AnnotatedString("")
        val leading = if (emojiEnabled) leadingEmojiForLine(trimmed, lineIndex, useFallback = true) else null
        val tokens = trimmed.split(SPLIT_WS_REGEX).filter { it.isNotEmpty() }
        return buildAnnotatedString {
            if (leading != null) {
                append(leading)
                append(" ")
            }
            if (tokens.size <= 1) {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black)) {
                    append(trimmed)
                }
            } else {
                val body = tokens.dropLast(1).joinToString(" ")
                append(body)
                append(" ")
                withStyle(SpanStyle(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black)) {
                    append(tokens.last())
                }
            }
        }
    }
}
