package org.jetbrains.research.benchmark.assistant.vcs.search.filters

import org.jetbrains.research.benchmark.assistant.vcs.repository.Repository
import org.jetbrains.research.benchmark.assistant.vcs.search.repository.RepositoryFilter

class EnglishLanguageFilter : RepositoryFilter() {

    /**
     * Validates whether the given repository description has fewer (or equal) non-English characters than [allowed][ALLOWED_NON_ENGLISH_CHARS_THRESHOLD].
     * English characters are considered anything within the ASCII range (0x00 [ALLOWED_ASCII_MIN] to 0x7E [ALLOWED_ASCII_MAX]).
     * See https://ss64.com/ascii.html for reference to an ASCII character set.
     * Additionally, we try to ignore any emoji-like characters that could be used. This part was generated with an AI agent, so it might not be complete.
     *
     * @param item The repository to be validated.
     * @return True if less than or equal to [ALLOWED_NON_ENGLISH_CHARS_THRESHOLD] of the characters in the
     * repository description are outside ASCII english range (0x00 [ALLOWED_ASCII_MIN] to 0x7E [ALLOWED_ASCII_MAX]),
     * false otherwise. See [https://ss64.com/ascii.html](https://ss64.com/ascii.html) for reference to an ASCII character set.
     */
    override suspend fun validate(item: Repository): Boolean {
        val description = item.description
        if (description.isNullOrEmpty()) return false

        val codePoints = description.codePoints().toArray()
        if (codePoints.isEmpty()) return false

        //Count the number of characters excluding emoji like ones.
        val totalNonEmoji = codePoints.count { !isEmojiLike(it) }
        if (totalNonEmoji == 0) return true // description is effectively only emoji/emoji-joiners/etc.

        //Count the number of characters inside the english ascii ranged.
        // English Ascii range - see https://ss64.com/ascii.html for reference.
        val insideAscii = codePoints.count { cp ->
            !isEmojiLike(cp) && cp in ALLOWED_ASCII_MIN..ALLOWED_ASCII_MAX
        }

        val nonEnglishChars = totalNonEmoji - insideAscii
        return nonEnglishChars / totalNonEmoji.toDouble() <= ALLOWED_NON_ENGLISH_CHARS_THRESHOLD
    }

    /**
     * Checks if the specified Unicode code point corresponds to an emoji-like character.
     * Function and ranges are written by an AI agent, hence might not be complete.
     *
     * @param codePoint The Unicode code point to be evaluated.
     * @return True if the specified code point is considered emoji-like, false otherwise.
     */
    private fun isEmojiLike(codePoint: Int): Boolean {
        // Common emoji blocks + components needed for emoji sequences.
        return codePoint in 0x1F300..0x1F5FF || // Misc Symbols and Pictographs
                codePoint in 0x1F600..0x1F64F || // Emoticons
                codePoint in 0x1F680..0x1F6FF || // Transport and Map Symbols
                codePoint in 0x1F700..0x1F77F || // Alchemical Symbols (some shown as emoji)
                codePoint in 0x1F780..0x1F7FF || // Geometric Shapes Extended
                codePoint in 0x1F800..0x1F8FF || // Supplemental Arrows-C
                codePoint in 0x1F900..0x1F9FF || // Supplemental Symbols and Pictographs
                codePoint in 0x1FA00..0x1FA6F || // Chess Symbols, etc.
                codePoint in 0x1FA70..0x1FAFF || // Symbols and Pictographs Extended-A
                codePoint in 0x2600..0x26FF ||   // Misc symbols (many rendered as emoji)
                codePoint in 0x2700..0x27BF ||   // Dingbats
                codePoint in 0x1F1E6..0x1F1FF || // Regional indicator symbols (flags)
                codePoint in 0x1F3FB..0x1F3FF || // Skin tone modifiers
                codePoint == 0x200D ||           // ZWJ (emoji sequences)
                codePoint == 0xFE0F              // Variation Selector-16 (emoji presentation)
    }

    companion object {
        private const val ALLOWED_ASCII_MIN = 0x00
        private const val ALLOWED_ASCII_MAX = 0x7E
        private const val ALLOWED_NON_ENGLISH_CHARS_THRESHOLD = 0.05
    }
}