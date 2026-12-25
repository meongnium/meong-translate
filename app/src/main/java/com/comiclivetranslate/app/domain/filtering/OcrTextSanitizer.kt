package com.comiclivetranslate.app.domain.filtering

import com.comiclivetranslate.app.domain.model.SourceLanguage

/**
 * Fixes common bold-comic-font OCR digit-for-letter confusions in Latin/Spanish text
 * (e.g. "A SALV0." -> "A SALVO.", "L0" -> "LO", "M1" -> "MI") while preserving pure numbers
 * ("195", "2024", "03") and measurement/unit tokens ("24h", "100km", "1st").
 */
object OcrTextSanitizer {

    private val WORD_TOKEN_REGEX = Regex("[\\p{L}0-9]+")
    private val UNIT_TOKEN_REGEX = Regex(
        pattern = "^\\d+(?:h|hs|hr|hrs|m|min|s|seg|km|cm|mm|kg|g|mg|ml|l|px|dp|sp|am|pm|st|nd|rd|th)$",
        option = RegexOption.IGNORE_CASE,
    )

    fun sanitize(rawText: String, sourceLanguage: SourceLanguage): String {
        if (!sourceLanguage.isLatinScript || rawText.isBlank()) return rawText

        return WORD_TOKEN_REGEX.replace(rawText) { match ->
            sanitizeLatinToken(match.value)
        }
    }

    private fun sanitizeLatinToken(token: String): String {
        var letterCount = 0
        var lowerCount = 0
        var hasZeroOrOne = false
        var hasOtherDigit = false

        for (ch in token) {
            when {
                SpanishTextNormalizer.isLatinSpanishLetter(ch) -> {
                    letterCount++
                    if (ch.isLowerCase()) lowerCount++
                }
                ch == '0' || ch == '1' -> hasZeroOrOne = true
                ch in '2'..'9' -> hasOtherDigit = true
            }
        }

        // Pure numbers ("195", "2024", "03"), tokens with digits 2..9 ("24h"), or unit tokens stay intact
        if (letterCount == 0 || !hasZeroOrOne || hasOtherDigit) return token
        if (UNIT_TOKEN_REGEX.matches(token)) return token

        val preferLower = lowerCount > (letterCount - lowerCount)
        val out = StringBuilder(token.length)
        for (ch in token) {
            when (ch) {
                '0' -> out.append(if (preferLower) 'o' else 'O')
                '1' -> out.append(if (preferLower) 'i' else 'I')
                else -> out.append(ch)
            }
        }
        return out.toString()
    }
}
