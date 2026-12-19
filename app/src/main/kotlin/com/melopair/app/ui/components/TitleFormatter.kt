package com.melopair.app.ui.components

private val PRESERVED_PAREN_REGEX = Regex(
    pattern = """\b(remix|slowed|reverb|lo-fi|lofi|feat\.?|ft\.?|featuring|sped\s*up|acoustic|unplugged|instrumental|nightcore|vip)\b""",
    option = RegexOption.IGNORE_CASE
)

private val NOISY_PAREN_REGEX = Regex(
    pattern = """^(from\s+["'“”]?.*|official\b.*|lyric(s)?\b.*|audio\b.*|video\b.*|music\s+video.*|full\s+(song|audio|video).*|hd\b.*|4k\b.*)$""",
    option = RegexOption.IGNORE_CASE
)

/**
 * Strips noisy YouTube/movie tags — `(From "...")`, `(Official ...)`, `(Lyric ...)`,
 * `(Audio)`, `[...]`, and trailing `| ...` segments — into an optional secondary subtitle,
 * while preserving meaningful version tags such as `(Remix)`, `(Slowed + Reverb)`,
 * `(Lo-Fi)`, and `(feat. ...)`.
 */
fun formatTrackTitle(rawTitle: String): Pair<String, String?> {
    val trimmed = rawTitle.trim()
    if (trimmed.isEmpty()) return "" to null

    val strippedParts = mutableListOf<String>()

    // 1. Strip trailing `| ...` segments
    val pipeIndex = trimmed.indexOf('|')
    var working = if (pipeIndex >= 0) {
        val trailing = trimmed.substring(pipeIndex + 1).trim()
        if (trailing.isNotEmpty()) strippedParts.add(trailing)
        trimmed.substring(0, pipeIndex).trim()
    } else {
        trimmed
    }

    // 2. Strip `[...]` segments (unless they are purely a preserved version tag)
    working = Regex("""\[([^\]]+)]""").replace(working) { match ->
        val inner = match.groupValues[1].trim()
        if (PRESERVED_PAREN_REGEX.containsMatchIn(inner) && !NOISY_PAREN_REGEX.matches(inner)) {
            match.value
        } else {
            if (inner.isNotEmpty()) strippedParts.add(inner)
            ""
        }
    }

    // 3. Strip noisy `(...)` segments while preserving allowlisted version tags
    working = Regex("""\(([^)]+)\)""").replace(working) { match ->
        val inner = match.groupValues[1].trim()
        val isNoisy = NOISY_PAREN_REGEX.matches(inner)
        val isPreserved = PRESERVED_PAREN_REGEX.containsMatchIn(inner)
        if (isNoisy || !isPreserved) {
            // Only strip if it's explicitly noisy; if it's neither noisy nor preserved (e.g. "(2024)" or "(Movie)"),
            // check if it looks like a year/movie/remaster tag or keep short meaningful tags?
            // Prompt: strips noisy YouTube/movie tags—specifically (From "..."), (Official ...), (Lyric ...), (Audio), [...], and trailing | ...
            // while preserving meaningful version tags like (Remix), (Slowed + Reverb), (Lo-Fi), and (feat. ...).
            if (isNoisy) {
                if (inner.isNotEmpty()) strippedParts.add(inner)
                ""
            } else {
                match.value
            }
        } else {
            match.value
        }
    }

    val cleanTitle = working.replace(Regex("""\s{2,}"""), " ").trim().trimEnd('-', '•', ' ').trim()
    val finalTitle = cleanTitle.ifEmpty { trimmed }
    val subtitle = strippedParts
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(" • ")
        .ifEmpty { null }

    return finalTitle to subtitle
}
