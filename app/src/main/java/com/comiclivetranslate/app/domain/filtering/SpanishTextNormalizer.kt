package com.comiclivetranslate.app.domain.filtering

import com.comiclivetranslate.app.domain.model.SourceLanguage
import java.util.Locale

/**
 * Normalizes ALL-CAPS Latin/Romance comic lettering (ES, PT, FR, IT — e.g. "ENTONCES, ¿QUÉ PASA?",
 * "¿ES ESO...?", "¡NO PUEDE SER!", "NÃO SEI!") and stray ALL-CAPS words in mixed-OCR output
 * into natural sentence case before sending to on-device ML Kit Translate.
 */
object SpanishTextNormalizer {

    private const val LATIN_ACCENTED_LETTERS =
        "áéíóúüñÁÉÍÓÚÜÑçÇãÃõÕâÂêÊîÎôÔûÛàÀèÈìÌòÒùÙëËïÏÿŸœŒæÆ"

    fun normalizeForTextTranslation(
        rawText: String,
        sourceLanguage: SourceLanguage = SourceLanguage.SPANISH,
    ): String {
        val text = rawText.trim()
        if (text.isEmpty()) return text

        var letterCount = 0
        var upperCount = 0
        for (ch in text) {
            if (isLatinSpanishLetter(ch)) {
                letterCount++
                if (ch.isUpperCase()) upperCount++
            }
        }

        if (letterCount < 2) return text

        val locale = Locale(sourceLanguage.code)
        if (upperCount.toFloat() / letterCount.toFloat() >= 0.60f) {
            return toSentenceCase(text, locale)
        }

        return normalizeStrayAllCapsWords(text, locale)
    }

    private fun toSentenceCase(text: String, locale: Locale): String {
        val lowered = text.lowercase(locale)
        val out = StringBuilder(lowered.length)
        var capitalizeNext = true

        for (i in lowered.indices) {
            val ch = lowered[i]
            if (capitalizeNext && isLatinSpanishLetter(ch)) {
                out.append(ch.toString().uppercase(locale))
                capitalizeNext = false
            } else {
                out.append(ch)
                if (ch == '?' || ch == '!') {
                    capitalizeNext = true
                } else if (ch == '.') {
                    val isPartOfEllipsis =
                        (i > 0 && lowered[i - 1] == '.') ||
                            (i + 1 < lowered.length && lowered[i + 1] == '.')
                    if (!isPartOfEllipsis) {
                        capitalizeNext = true
                    }
                }
            }
        }
        return out.toString()
    }

    private fun normalizeStrayAllCapsWords(text: String, locale: Locale): String {
        val out = StringBuilder(text.length)
        var i = 0
        var atSentenceStart = true

        while (i < text.length) {
            val ch = text[i]
            if (isLatinSpanishLetter(ch)) {
                val start = i
                while (i < text.length && isLatinSpanishLetter(text[i])) {
                    i++
                }
                val word = text.substring(start, i)
                val allUpper = word.length >= 2 && word.all { it.isUpperCase() }
                if (allUpper) {
                    val lowerWord = word.lowercase(locale)
                    if (atSentenceStart) {
                        out.append(lowerWord.substring(0, 1).uppercase(locale))
                        out.append(lowerWord.substring(1))
                    } else {
                        out.append(lowerWord)
                    }
                } else {
                    out.append(word)
                }
                atSentenceStart = false
            } else {
                out.append(ch)
                if (ch == '?' || ch == '!') {
                    atSentenceStart = true
                } else if (ch == '.') {
                    val isPartOfEllipsis =
                        (i > 0 && text[i - 1] == '.') ||
                            (i + 1 < text.length && text[i + 1] == '.')
                    if (!isPartOfEllipsis) {
                        atSentenceStart = true
                    }
                }
                i++
            }
        }
        return out.toString()
    }

    fun isLatinSpanishLetter(ch: Char): Boolean {
        return ch in 'A'..'Z' ||
            ch in 'a'..'z' ||
            ch in LATIN_ACCENTED_LETTERS
    }
}
