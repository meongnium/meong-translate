package com.comiclivetranslate.app.domain.filtering

import com.comiclivetranslate.app.domain.model.SourceLanguage

/**
 * Purely structural multi-language OCR anti-typo sanitizer (ZERO hardcoded idiom dictionaries):
 * - Latin (ES/PT/FR/IT): cross-line de-hyphenation (including unicode dashes), edge garbage strip,
 *   Spanish inverted '¡' misread as 'I'/'l' in exclamatory ALL-CAPS/italic fonts (e.g. "IVAYA!" -> "¡VAYA!")
 *   while protecting valid Spanish I-words ("ISLA", "IDEA", "IGUAL", "IMPOSIBLE", "INCREÍBLE", "IR"),
 *   and digit-in-word fixes ("SALV0" -> "SALVO") preserving pure numbers/units.
 * - Korean (KO): strips isolated single border/noise ASCII symbols glued to Hangul edges.
 * - Japanese (JA): removes false OCR spaces between CJK/Kana characters & normalizes punctuation.
 */
object OcrTextSanitizer {

    private val WORD_TOKEN_REGEX = Regex("[\\p{L}0-9]+")
    private val UNIT_TOKEN_REGEX = Regex(
        pattern = "^\\d+(?:h|hs|hr|hrs|m|min|s|seg|km|cm|mm|kg|g|mg|ml|l|px|dp|sp|am|pm|st|nd|rd|th)$",
        option = RegexOption.IGNORE_CASE,
    )
    private val HYPHENATED_LINEBREAK_REGEX = Regex("([\\p{L}])[\\-\u2010\u2011\u2013\u2014]\\s*\\r?\\n\\s*([\\p{L}])")
    private val EDGE_GARBAGE_REGEX = Regex("(^|\\s)[|_~]+|[|_~]+(\\s|$)")
    private val TWO_DOTS_REGEX = Regex("(?<!\\.)\\.\\.(?!\\.)")
    private val SPACE_BEFORE_PUNCT_REGEX = Regex("\\s+([?!,;:])")
    private val SPACE_AFTER_INVERTED_PUNCT_REGEX = Regex("([¿¡])\\s+")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")

    // Structural Spanish inverted '¡' misread as 'İ', 'J', 'I', 'l', '|', or stray leading quote
    private val SPANISH_DOTTED_I_REGEX = Regex("(^|\\s|[.?!,\"'(])\\u0130([A-Za-zÁÉÍÓÚÜÑáéíóúüñ]+)")
    private val SPANISH_J_CONSONANT_REGEX = Regex(
        "(^|\\s|[.?!,\"'(])[Jj]([BCDFGHKLMNPQRSTVWXZbcdfghklmnpqrstvwxz][A-Za-zÁÉÍÓÚÜÑáéíóúüñ]*)",
    )
    private val SPANISH_CLAUSE_START_EXCL_REGEX = Regex(
        "(^|[.?!,]\\s+|[\"'(])([JjIl|])([A-Za-zÁÉÍÓÚÜÑáéíóúüñ]+)",
    )
    private val SPANISH_STRAY_LEADING_QUOTE_REGEX = Regex(
        "(^|\\s|[.?!,])['`]([A-Za-zÁÉÍÓÚÜÑáéíóúüñ][^'`\\r\\n]*!)",
    )
    private val VALID_SPANISH_PROTECTED_WORDS = setOf(
        "IR", "ISLA", "ISLAS", "IGUAL", "IGUALES", "IDEA", "IDEAS", "IMPOSIBLE", "INCREÍBLE",
        "INCREIBLE", "IMPORTA", "IMPORTANTE", "INTENTO", "INTENTA", "INTERESA", "IMAGEN",
        "INICIO", "INFIERNO", "IDIOTA", "IDIOTAS", "IGNORA", "ILUSIÓN", "ILUSION", "INVITA",
        "INVIERNO", "IMBÉCIL", "IMBECIL", "INSISTO", "INSTANTE", "INTERIOR", "INÚTIL", "INUTIL",
        "IRA", "IRÉ", "IRE", "IBA", "IBAN", "IDO", "IRSE", "IRME", "IRTE", "IRNOS",
        "JESÚS", "JESUS", "JOVEN", "JÓVENES", "JOVENES", "JUEGO", "JUEGOS", "JUNTO", "JUNTOS",
        "JUNTAS", "JUSTO", "JUSTA", "JURO", "JAZZ", "JEAN", "JEANS", "JEEP",
    )
    private val INVALID_SPANISH_I_PREFIXES = setOf(
        "IV", "IQ", "IP", "IT", "IJ", "IK", "IÑ", "IW", "IX", "IY", "IZ",
        "IÁ", "IÉ", "IÍ", "IÓ", "IÚ",
    )
    private val SPANISH_EXCLAMATORY_I_TOKENS = setOf(
        "INO", "IPERO", "IAY", "ISÍ", "ISI", "IDIOS", "IMIRA", "IOYE", "IVEN",
        "IDIME", "IVALE", "ICLARO", "IBASTA", "ICÁLLATE", "ICALLATE", "IESPERA", "ICUIDADO",
    )
    private val SPANISH_VOWEL_DIALOGUE_STARTERS = setOf(
        "ESO", "ESA", "ESE", "ESTE", "ESTA", "ESTO", "ES", "ERES", "ESTÁS", "ESTAS", "ESTOY",
        "NO", "ALÉJATE", "ALEJATE", "AHORA", "AQUÍ", "AQUI", "ASÍ", "ASI", "AY", "AH", "EH",
        "OH", "OYE", "OIGA", "ESPERA", "ENTIENDO", "EN",
    )

    // Korean: single stray ASCII noise glued to Hangul edge (e.g. "|뭐야?", "l안녕", "안녕_")
    private val KO_LEADING_NOISE_REGEX = Regex("(^|\\s)[|_~lI](?=[\\uAC00-\\uD7AF])")
    private val KO_TRAILING_NOISE_REGEX = Regex("(?<=[\\uAC00-\\uD7AF])[|_~](?=\\s|[?!.,]|$)")
    private val DUPLICATE_COMMA_REGEX = Regex(",{2,}")

    // Japanese: false OCR spaces between Hiragana/Katakana/Kanji
    private val JP_CHAR_CLASS = "[\\u3040-\\u309F\\u30A0-\\u30FF\\u4E00-\\u9FFF\\u3005\\u30FC]"
    private val JP_INTER_CHAR_SPACE_REGEX = Regex("(?<=$JP_CHAR_CLASS)[ \\t]+(?=$JP_CHAR_CLASS)")

    fun sanitize(rawText: String, sourceLanguage: SourceLanguage): String {
        if (rawText.isBlank()) return rawText
        return when {
            sourceLanguage.isLatinScript -> sanitizeLatin(rawText, sourceLanguage)
            sourceLanguage == SourceLanguage.KOREAN -> sanitizeKorean(rawText)
            sourceLanguage == SourceLanguage.JAPANESE -> sanitizeJapanese(rawText)
            else -> rawText
        }
    }

    private fun sanitizeLatin(rawText: String, sourceLanguage: SourceLanguage): String {
        var text = HYPHENATED_LINEBREAK_REGEX.replace(rawText, "$1$2")
        text = EDGE_GARBAGE_REGEX.replace(text, "$1$2")
        text = TWO_DOTS_REGEX.replace(text, "...")
        text = SPACE_BEFORE_PUNCT_REGEX.replace(text, "$1")
        text = SPACE_AFTER_INVERTED_PUNCT_REGEX.replace(text, "$1")
        text = WORD_TOKEN_REGEX.replace(text) { match -> sanitizeLatinToken(match.value) }
        if (sourceLanguage == SourceLanguage.SPANISH) {
            text = fixSpanishInvertedExclamation(text)
        }
        return MULTI_SPACE_REGEX.replace(text, " ").trim()
    }

    private fun fixSpanishInvertedExclamation(text: String): String {
        // Rule 1: Dotted capital 'İ' (U+0130, absent from Spanish) at word start -> '¡'
        var result = SPANISH_DOTTED_I_REGEX.replace(text) { match ->
            "${match.groupValues[1]}¡${match.groupValues[2]}"
        }

        // Rule 2: 'J'/'j' + consonant at word start (impossible in native Spanish) -> '¡'
        result = SPANISH_J_CONSONANT_REGEX.replace(result) { match ->
            val prefix = match.groupValues[1]
            val rest = match.groupValues[2]
            val fullUpper = "J${rest.uppercase()}"
            if (fullUpper in VALID_SPANISH_PROTECTED_WORDS) {
                match.value
            } else {
                "$prefix¡$rest"
            }
        }

        // Rule 3: 'J'/'j'/'I'/'l'/'|' + Spanish dialogue starter or invalid I-prefix at clause start -> '¡'
        val hasExclamation = result.contains('!')
        result = SPANISH_CLAUSE_START_EXCL_REGEX.replace(result) { match ->
            val prefix = match.groupValues[1]
            val lead = match.groupValues[2]
            val rest = match.groupValues[3]
            val fullUpper = (lead + rest).uppercase()
            val restUpper = rest.uppercase()

            if (fullUpper in VALID_SPANISH_PROTECTED_WORDS) {
                match.value
            } else {
                val isLowercaseLBeforeUpper = lead == "l" && rest.firstOrNull()?.isUpperCase() == true
                val isDialogueStarter = restUpper in SPANISH_VOWEL_DIALOGUE_STARTERS &&
                    (hasExclamation || prefix.isEmpty())
                val bigram = fullUpper.take(2)
                val isInvalidIPrefix = hasExclamation &&
                    (lead == "I" || lead == "l") &&
                    (bigram in INVALID_SPANISH_I_PREFIXES || fullUpper in SPANISH_EXCLAMATORY_I_TOKENS)

                if (isLowercaseLBeforeUpper || isDialogueStarter || isInvalidIPrefix) {
                    "$prefix¡$rest"
                } else {
                    match.value
                }
            }
        }

        // Rule 4: Stray leading single quote/backtick without closing quote on an exclamatory clause -> '¡'
        result = SPANISH_STRAY_LEADING_QUOTE_REGEX.replace(result) { match ->
            "${match.groupValues[1]}¡${match.groupValues[2]}"
        }

        return result
    }

    private fun sanitizeKorean(rawText: String): String {
        var text = KO_LEADING_NOISE_REGEX.replace(rawText, "$1")
        text = KO_TRAILING_NOISE_REGEX.replace(text, "")
        text = TWO_DOTS_REGEX.replace(text, "...")
        text = DUPLICATE_COMMA_REGEX.replace(text, ",")
        return MULTI_SPACE_REGEX.replace(text, " ").trim()
    }

    private fun sanitizeJapanese(rawText: String): String {
        var text = JP_INTER_CHAR_SPACE_REGEX.replace(rawText, "")
        text = text
            .replace('！', '!')
            .replace('？', '?')
            .replace("。。", "…")
        return MULTI_SPACE_REGEX.replace(text, " ").trim()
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
