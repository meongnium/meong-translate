package com.comiclivetranslate.app.domain.filtering

import com.comiclivetranslate.app.domain.model.SourceLanguage

/**
 * Filters out UI chrome, URLs, scanlation watermarks (including vertical side-margin
 * watermarks like TEMPLESCANESP.NET / "Emplesc anespne"), timestamps, pure numbers,
 * non-target scripts, and unmistakably English system/VPN UI strings in Latin-script modes.
 */
object ScriptTextFilter {

    private val URL_REGEX = Regex(
        pattern = "(https?://|www\\.|\\b[a-z0-9-]+\\.(com|net|org|io|co|jp|kr|es|me|tv|gg|app|cc|xyz)(/|\\b))",
        option = RegexOption.IGNORE_CASE,
    )
    private val WATERMARK_DOMAIN_OR_BRAND_REGEX = Regex(
        pattern = "(?:scans?|scanesp|toon|manga|manhwa|webtoon|temple|discord|patreon|raws|asura|reaper|olympus|lectortmo)",
        option = RegexOption.IGNORE_CASE,
    )
    private val WATERMARK_TLD_REGEX = Regex(
        pattern = "(?:\\.net|\\.com|\\.org|\\.cc|\\.xyz|\\.io|\\.gg|\\.tv)\\b",
        option = RegexOption.IGNORE_CASE,
    )
    private val SCANLATION_BANNER_REGEX = Regex(
        pattern = "(?:lee\\s+antes\\s+en|leia\\s+antes\\s+em|read\\s+first\\s+at|read\\s+before|visita\\s+nuestr[ao])",
        option = RegexOption.IGNORE_CASE,
    )
    private val SPACED_DOMAIN_REGEX = Regex(
        pattern = "\\b[a-z0-9]{4,}\\s+(?:com|net|org|cc|xyz)\\b",
        option = RegexOption.IGNORE_CASE,
    )
    private val LONG_WATERMARK_FRAGMENT_REGEX = Regex(
        pattern = "(?:scan|ranlation|lation|toon|manga|manhwa|webtoon)",
        option = RegexOption.IGNORE_CASE,
    )
    private val CLOCK_REGEX = Regex("^\\d{1,2}:\\d{2}(:\\d{2})?(\\s?[AaPp][Mm])?$")
    private val PURE_NUMBERS_OR_SYMBOLS_REGEX = Regex("^[\\d\\s.,:%/+\\-_=|~•·!?¿¡@#$^&*()\\[\\]{}<>\"'`]+$")
    private val LATIN_WORD_REGEX = Regex("[a-záéíóúüñçãõâêîôûàèìòùëïœæ]+")

    private const val ROMANCE_SPECIFIC_CHARS =
        "¿¡ñÑáéíóúüÁÉÍÓÚÜçÇãÃõÕâÂêÊîÎôÔûÛàÀèÈìÌòÒùÙëËïÏœŒ"

    private val ROMANCE_WORDS = setOf(
        // Spanish
        "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "al",
        "que", "es", "eso", "esa", "ese", "esta", "este", "esto", "por", "para",
        "con", "sin", "pero", "como", "entonces", "ustedes", "ellos", "ellas",
        "yo", "tu", "mi", "mis", "te", "se", "si", "no", "muy", "mas", "todo",
        "todos", "nada", "aqui", "alli", "quien", "cuando", "donde", "porque",
        "tambien", "hola", "gracias", "bueno", "malo", "ahora", "despues", "antes",
        "soy", "eres", "somos", "son", "tengo", "tienes", "vamos", "puedo", "puede",
        "quiero", "quiere", "haces", "hace", "dices", "dice", "creo", "sabes", "sabe",
        "verdad", "favor", "espera", "detente", "cuidado", "oye", "mira", "dime",
        "claro", "nunca", "siempre", "maldicion", "senor", "tiempo", "vida", "mundo",
        // Portuguese
        "nao", "voce", "voces", "isso", "isto", "esse", "essa", "com", "uma", "muito",
        "quem", "tudo", "obrigado", "obrigada", "entao", "tambem", "agora", "aqui",
        "estou", "esta", "estao", "fazer", "sei", "sabe", "quero", "pode", "bem",
        // French
        "je", "il", "elle", "nous", "vous", "ils", "elles", "est", "pas", "mais",
        "pour", "dans", "avec", "quoi", "oui", "non", "tout", "tous", "ici", "merci",
        "bien", "mal", "suis", "sont", "faire", "peux", "veux", "cest", "quest",
        // Italian
        "che", "per", "sono", "cosa", "qui", "tutto", "questo", "questa", "quello",
        "quella", "ciao", "grazie", "bene", "male", "perche", "dove", "quando",
        "posso", "voglio", "sei", "siamo", "anche", "allora", "sempre", "mai",
    )

    private val ENGLISH_UI_AND_STOPWORDS = setOf(
        "the", "is", "are", "was", "were", "your", "you", "their", "our", "this",
        "that", "these", "those", "with", "from", "have", "has", "had", "will",
        "would", "should", "could", "what", "when", "where", "why", "who", "how",
        "wrong", "connected", "disconnected", "internet", "private", "encrypted",
        "quantum", "settings", "battery", "network", "wifi", "loading", "search",
        "share", "cancel", "confirm", "allow", "deny", "continue", "enable",
        "disable", "update", "install", "download", "error", "warning", "incognito",
        "tabs", "bookmarks", "history", "post", "turn", "off", "did", "also",
        "come", "after", "youre", "whats", "dont", "cant", "wont", "isnt", "arent",
    )

    fun shouldTranslate(
        rawText: String,
        sourceLanguage: SourceLanguage,
        boxLeft: Int = 0,
        boxTop: Int = 0,
        boxRight: Int = 0,
        boxBottom: Int = 0,
        frameWidth: Int = 0,
    ): Boolean {
        val text = rawText.trim()
        if (text.isEmpty()) return false
        if (URL_REGEX.containsMatchIn(text)) return false
        if (CLOCK_REGEX.matches(text)) return false
        if (PURE_NUMBERS_OR_SYMBOLS_REGEX.matches(text)) return false

        // Reject extreme vertical Latin text blocks (side-margin scanlation watermarks)
        if (sourceLanguage.isLatinScript && boxRight > boxLeft && boxBottom > boxTop) {
            val boxW = (boxRight - boxLeft).coerceAtLeast(1)
            val boxH = (boxBottom - boxTop).coerceAtLeast(1)
            val latinLetters = text.count { SpanishTextNormalizer.isLatinSpanishLetter(it) }
            if (latinLetters >= 3) {
                if (boxH > boxW * 2.2f) return false
                if (frameWidth > 0) {
                    val inSideMargin = boxRight <= (frameWidth * 0.14f) || boxLeft >= (frameWidth * 0.86f)
                    if (inSideMargin && boxH > boxW * 1.6f) return false
                }
            }
        }

        return when (sourceLanguage) {
            SourceLanguage.KOREAN -> containsHangul(text)
            SourceLanguage.JAPANESE -> containsJapaneseScript(text)
            SourceLanguage.SPANISH,
            SourceLanguage.PORTUGUESE,
            SourceLanguage.FRENCH,
            SourceLanguage.ITALIAN,
            -> isValidLatinRomanceText(text)
        }
    }

    private fun containsHangul(text: String): Boolean {
        for (ch in text) {
            if (isHangul(ch)) return true
        }
        return false
    }

    private fun containsJapaneseScript(text: String): Boolean {
        for (ch in text) {
            if (isJapaneseChar(ch)) return true
        }
        return false
    }

    private fun isValidLatinRomanceText(text: String): Boolean {
        var latinCount = 0
        var cjkOrHangulCount = 0
        var hasRomanceSpecific = false

        for (ch in text) {
            if (ch in ROMANCE_SPECIFIC_CHARS) hasRomanceSpecific = true
            when {
                SpanishTextNormalizer.isLatinSpanishLetter(ch) -> latinCount++
                isHangul(ch) || isJapaneseChar(ch) -> cjkOrHangulCount++
            }
        }
        if (latinCount < 2) return false
        if (cjkOrHangulCount > 0 && latinCount <= cjkOrHangulCount) return false

        val lowerWords = LATIN_WORD_REGEX.findAll(text.lowercase()).map { it.value }.toList()
        if (lowerWords.isEmpty()) return false

        var romanceHits = 0
        var englishHits = 0
        for (word in lowerWords) {
            if (word in ROMANCE_WORDS) romanceHits++
            if (word in ENGLISH_UI_AND_STOPWORDS) englishHits++
        }

        // Anti-watermark guard (catches TEMPLESCANESP.NET, "Emplesc anespne", DISCORD.GG, etc.)
        if (isScanlationWatermark(text, lowerWords.size, romanceHits, hasRomanceSpecific)) {
            return false
        }

        if (hasRomanceSpecific) return true

        // Reject unmistakable English UI / VPN / echoed English text
        if (englishHits >= 1 && romanceHits == 0) return false
        if (englishHits >= 2 && englishHits > romanceHits) return false
        return true
    }

    private fun isScanlationWatermark(
        text: String,
        wordCount: Int,
        romanceHits: Int,
        hasRomanceSpecific: Boolean,
    ): Boolean {
        if (SCANLATION_BANNER_REGEX.containsMatchIn(text)) return true
        if (SPACED_DOMAIN_REGEX.containsMatchIn(text)) return true
        val tokens = text.split(Regex("\\s+"))
        for (rawTok in tokens) {
            val clean = rawTok.replace(Regex("[^A-Za-z0-9]"), "")
            if (clean.length > 13 && LONG_WATERMARK_FRAGMENT_REGEX.containsMatchIn(clean)) {
                return true
            }
        }
        val compact = text.lowercase().replace(Regex("[^a-z0-9.]"), "")
        if (WATERMARK_TLD_REGEX.containsMatchIn(compact)) return true
        if (WATERMARK_DOMAIN_OR_BRAND_REGEX.containsMatchIn(compact)) {
            val hasSentencePunct = text.contains('?') || text.contains('!') || text.contains('¿') || text.contains('¡')
            if (wordCount <= 2 && !hasSentencePunct && romanceHits == 0 && !hasRomanceSpecific) {
                return true
            }
        }
        return false
    }

    private fun isHangul(ch: Char): Boolean {
        return ch in '\uAC00'..'\uD7AF' || ch in '\u1100'..'\u11FF' || ch in '\u3130'..'\u318F'
    }

    private fun isJapaneseChar(ch: Char): Boolean {
        return ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF' || ch in '\u4E00'..'\u9FFF'
    }
}
