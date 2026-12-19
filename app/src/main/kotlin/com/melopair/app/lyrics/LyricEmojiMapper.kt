package com.melopair.app.lyrics

/**
 * One emoji plus every lyric word that should trigger it.
 */
internal data class EmojiGroup(val emoji: String, val keywords: List<String>)

object LyricEmojiMapper {

    /**
     * Maximum emojis added to a single lyric line, so a line never turns into
     * pure emoji spam. Raise this for a denser look.
     */
    private const val MAX_EMOJIS_PER_LINE = 6

    /** How many lyric words currently resolve to an emoji. */
    val mappedKeywords: Int get() = exactWordMap.size
    private val coreExactWordMap: Map<String, String> = mapOf(
        // Love & Affection
        "love" to "❤️", "pyaar" to "❤️", "ishq" to "❤️🔥", "mohabbat" to "💖",
        "dil" to "💓", "jaan" to "💞", "sanam" to "💕", "dilruba" to "💘",
        "kiss" to "💋", "hug" to "🫂", "forever" to "♾️", "soul" to "✨",
        "angel" to "👼", "queen" to "👑", "king" to "👑", "baby" to "💐",
        "rab" to "🙏", "darling" to "💕", "romance" to "❤️", "heart" to "💓",
        // Heartbreak & Pain
        "broken" to "💔", "toota" to "💔", "dard" to "🥀", "pain" to "🩹",
        "judai" to "💔", "yaad" to "💭", "miss" to "🙏", "alone" to "🌑",
        "tanha" to "🌑", "bewafa" to "🗡️", "cry" to "💧", "crying" to "💧",
        "tears" to "💧", "aansu" to "💧", "goodbye" to "👋", "alvida" to "🥀",
        "hurt" to "🩹", "scars" to "⛓️", "lonely" to "🌑", "leave" to "👋",
        // Night, Sky & Nature
        "night" to "🌙", "raat" to "🌙", "midnight" to "🌌", "moon" to "🌕",
        "chaand" to "🌙", "stars" to "⭐", "taare" to "✨", "sky" to "☁️",
        "aasmaan" to "🌌", "sun" to "☀️", "sooraj" to "🌅", "rain" to "🌧️",
        "baarish" to "🌧️", "saawan" to "🌦️", "storm" to "⛈️", "toofan" to "🌪️",
        "wind" to "🍃", "hawa" to "🌬️", "ocean" to "🌊", "samundar" to "🌊",
        "flower" to "🌸", "phool" to "🌺", "rose" to "🌹", "gulaab" to "🌹",
        "clouds" to "☁️", "cloud" to "☁️", "bheegi" to "🌧️",
        // Hype, Phonk, Cars & Energy
        "fire" to "🔥", "aag" to "🔥", "burn" to "🔥", "lit" to "⚡",
        "thunder" to "⚡", "bijli" to "⚡", "bass" to "🔊", "beat" to "🥁",
        "music" to "🎶", "gaana" to "🎵", "dhun" to "🎼", "song" to "🎤",
        "sing" to "🎙️", "dance" to "💃", "naach" to "🕺", "party" to "🎉",
        "club" to "🪩", "car" to "🏎️", "gaadi" to "🚘", "drive" to "🛣️",
        "speed" to "💨", "raftaar" to "🚀", "money" to "💸", "paisa" to "💰",
        "gold" to "🪙", "sona" to "✨", "diamond" to "💎", "heera" to "💎",
        "lion" to "🦁", "sher" to "🦁", "tiger" to "🐯", "wolf" to "🐺",
        "crown" to "👑", "win" to "🏆", "jeet" to "🏆", "boss" to "🕶️",
        "gang" to "🖤", "shadow" to "👤", "dark" to "🖤", "andhera" to "🌑",
        "ghost" to "👻", "devil" to "🌶️", "hell" to "🔥", "heaven" to "🕊️",
        "jannat" to "✨", "phonk" to "⚡", "drift" to "🏎️", "beast" to "🦁",
        // Time, Dreams & Emotions
        "dream" to "💭", "khwaab" to "💫", "sapna" to "🌠", "eyes" to "👀",
        "aankhein" to "👁️", "naina" to "✨", "smile" to "🌤️", "muskaan" to "🌤️",
        "laugh" to "🎈", "hasi" to "🌻", "drink" to "🥂", "jaam" to "🍷",
        "sharab" to "🍾", "coffee" to "☕", "time" to "⏳", "waqt" to "⌛",
        "world" to "🌍", "duniya" to "🌎", "home" to "🏠", "ghar" to "🏡",
        "city" to "🌃", "shehar" to "🌆"
    )

    /**
     * The large themed dictionary, built from the EmojiGroups* files. Later
     * entries win, so these extend and override the hand-written core above.
     */
    private val generatedWordMap: Map<String, String> = buildMap {
        for (group in emojiGroupsHeart + emojiGroupsWorld + emojiGroupsEnergy) {
            for (keyword in group.keywords) put(keyword, group.emoji)
        }
    }

    private val exactWordMap: Map<String, String> = coreExactWordMap + generatedWordMap

    // Stem/substring rules for Devanagari Hindi & inflected Romanized Hindi/Punjabi/English
    private val stemRules: List<Pair<String, String>> = listOf(
        "समुंदर" to "🌊", "सागर" to "🌊", "samundar" to "🌊",
        "आँख" to "👀", "आंख" to "👀", "नैन" to "👀", "aankh" to "👀", "nain" to "👀",
        "याद" to "💭", "yaad" to "💭", "memory" to "💭",
        "जानाँ" to "💕", "जान" to "💕", "साहिबा" to "💕", "सनम" to "💕", "sahiba" to "💕",
        "रात" to "🌙", "शब" to "🌙", "चाँद" to "🌙", "चांद" to "🌙", "raat" to "🌙", "shab" to "🌙", "chaand" to "🌙",
        "ख़्वाब" to "💫", "ख्वाब" to "💫", "सपना" to "💫", "khwaab" to "💫", "sapna" to "💫",
        "दिल" to "💓", "सीने" to "💓", "seene" to "💓",
        "टूट" to "💔", "दर्द" to "💔", "जुदाई" to "💔", "कमी" to "💔", "dard" to "💔", "judai" to "💔",
        "प्यार" to "❤️🔥", "इश्क़" to "❤️🔥", "इश्क" to "❤️🔥", "मोहब्बत" to "❤️🔥",
        "बारिश" to "🌧️", "आँसू" to "🌧️", "अश्क" to "🌧️", "baarish" to "🌧️", "aansu" to "🌧️",
        "शोर" to "🎶", "धुन" to "🎶", "गाना" to "🎶", "संगीत" to "🎶", "dhun" to "🎶",
        "आग" to "🔥", "जुनून" to "🔥", "रफ़्तार" to "🔥", "junoon" to "🔥",
        "नींद" to "☁️", "सुकून" to "☁️", "आराम" to "☁️", "neend" to "☁️", "sukoon" to "☁️",
        "दिन" to "☀️", "सूरज" to "☀️", "सुबह" to "☀️", "morning" to "☀️",
        "वादे" to "🤞", "वफ़ा" to "🤞", "waade" to "🤞", "promise" to "🤞",
        "दुनिया" to "🌍", "जहाँ" to "🌍", "शहर" to "🌍", "duniya" to "🌍", "shehar" to "🌍"
    )

    // Include \p{M} so Devanagari vowel matras stay attached to their base characters
    private val tokenRegex = Regex("([\\p{L}\\p{M}\\p{N}']+)([^\\p{L}\\p{M}\\p{N}'\\s]*)")

    fun enrichLine(line: String, enabled: Boolean = true): String {
        if (!enabled) return line
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed == "♪" || trimmed == "🎵") return line

        val usedEmojis = HashSet<String>()
        var emojiCount = 0
        val sb = StringBuilder()
        var lastEnd = 0

        for (match in tokenRegex.findAll(line)) {
            sb.append(line, lastEnd, match.range.first)
            val word = match.groupValues[1]
            val punct = match.groupValues[2]
            val lower = word.lowercase()
            val emoji = if (emojiCount < MAX_EMOJIS_PER_LINE) lookup(lower) else null
            if (emoji != null && usedEmojis.add(emoji)) {
                sb.append(word).append(' ').append(emoji).append(punct)
                emojiCount++
            } else {
                sb.append(match.value)
            }
            lastEnd = match.range.last + 1
        }
        if (lastEnd < line.length) {
            sb.append(line, lastEnd, line.length)
        }

        // Lines where no single word matched still get a mood emoji when the line as a
        // whole contains a known keyword, so emojis are spread across the song instead
        // of clustering on the few lines with obvious trigger words.
        if (emojiCount == 0) {
            lineFallbackEmoji(trimmed.lowercase())?.let { sb.append(' ').append(it) }
        }
        return sb.toString()
    }

    private fun lookup(word: String): String? = exactWordMap[word] ?: stemEmoji(word)

    /**
     * Inflected forms only: a stem must be a prefix of the word with at most three
     * trailing characters (dil -> dilbar, raat -> raaton). Bare substring matching used
     * to attach emojis to unrelated words ("tooth" -> 💔) and looked like a mismatched
     * emoji. Devanagari keeps substring matching because of postposition suffixes.
     */
    private fun stemEmoji(word: String): String? {
        val isAscii = word.all { it.code < 128 }
        if (word.length < if (isAscii) 3 else 2) return null
        for ((stem, emoji) in stemRules) {
            if (word == stem) return emoji
            if (!isAscii && stem.length >= 3 && word.contains(stem)) return emoji
            if (word.startsWith(stem) && word.length - stem.length <= 3) return emoji
        }
        return null
    }

    private val lineFallbackKeywords: List<Pair<String, String>> by lazy {
        (exactWordMap + stemRules.toMap())
            .entries
            .filter { it.key.length >= 4 }
            .sortedByDescending { it.key.length }
            .map { it.key to it.value }
    }

    private fun lineFallbackEmoji(line: String): String? {
        for ((keyword, emoji) in lineFallbackKeywords) {
            if (containsWholeWord(line, keyword)) return emoji
        }
        return null
    }

    private fun containsWholeWord(haystack: String, needle: String): Boolean {
        var idx = haystack.indexOf(needle)
        while (idx >= 0) {
            val before = if (idx == 0) null else haystack[idx - 1]
            val afterIdx = idx + needle.length
            val after = if (afterIdx >= haystack.length) null else haystack[afterIdx]
            if ((before == null || !before.isLetter()) && (after == null || !after.isLetter())) return true
            idx = haystack.indexOf(needle, idx + 1)
        }
        return false
    }
}
