package com.comiclivetranslate.app.domain.model

enum class OcrScript {
    LATIN,
    KOREAN,
    JAPANESE,
}

enum class SourceLanguage(
    val code: String,
    val mlKitCode: String,
    val shortTag: String,
    val displayName: String,
    val ocrScript: OcrScript,
) {
    KOREAN(code = "ko", mlKitCode = "ko", shortTag = "KR", displayName = "Korean", ocrScript = OcrScript.KOREAN),
    SPANISH(code = "es", mlKitCode = "es", shortTag = "ES", displayName = "Spanish", ocrScript = OcrScript.LATIN),
    JAPANESE(code = "ja", mlKitCode = "ja", shortTag = "JP", displayName = "Japanese", ocrScript = OcrScript.JAPANESE),
    PORTUGUESE(code = "pt", mlKitCode = "pt", shortTag = "PT", displayName = "Portuguese", ocrScript = OcrScript.LATIN),
    FRENCH(code = "fr", mlKitCode = "fr", shortTag = "FR", displayName = "French", ocrScript = OcrScript.LATIN),
    ITALIAN(code = "it", mlKitCode = "it", shortTag = "IT", displayName = "Italian", ocrScript = OcrScript.LATIN);

    val isLatinScript: Boolean
        get() = ocrScript == OcrScript.LATIN

    companion object {
        fun fromCode(code: String?): SourceLanguage =
            entries.firstOrNull { it.code == code } ?: JAPANESE

        /**
         * Cycles ONLY through languages whose offline pack is Ready.
         * Returns null if 0 or 1 language is ready (caller prompts user to download more packs).
         */
        fun nextReadyLanguage(
            current: SourceLanguage,
            readyLanguages: Set<SourceLanguage>,
        ): SourceLanguage? {
            val readyOrdered = entries.filter { it in readyLanguages }
            if (readyOrdered.size <= 1) return null
            val currentIdx = readyOrdered.indexOf(current)
            return if (currentIdx == -1) {
                readyOrdered.first()
            } else {
                readyOrdered[(currentIdx + 1) % readyOrdered.size]
            }
        }
    }
}
