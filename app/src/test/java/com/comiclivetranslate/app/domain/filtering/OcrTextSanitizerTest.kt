package com.comiclivetranslate.app.domain.filtering

import com.comiclivetranslate.app.domain.model.SourceLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrTextSanitizerTest {

    @Test
    fun `fixes digit 0 and 1 inside Spanish alphabetic comic words`() {
        assertEquals("A SALVO.", OcrTextSanitizer.sanitize("A SALV0.", SourceLanguage.SPANISH))
        assertEquals("LO SÉ", OcrTextSanitizer.sanitize("L0 SÉ", SourceLanguage.SPANISH))
        assertEquals("MI CASA", OcrTextSanitizer.sanitize("M1 CASA", SourceLanguage.SPANISH))
        assertEquals("salvo", OcrTextSanitizer.sanitize("salv0", SourceLanguage.SPANISH))
    }

    @Test
    fun `fixes Spanish inverted exclamation misread as I or l without breaking valid Spanish I-words`() {
        assertEquals("¡VAYA!", OcrTextSanitizer.sanitize("IVAYA!", SourceLanguage.SPANISH))
        assertEquals("¡NO!", OcrTextSanitizer.sanitize("INO!", SourceLanguage.SPANISH))
        assertEquals("¡PERO!", OcrTextSanitizer.sanitize("IPERO!", SourceLanguage.SPANISH))
        assertEquals("¡QUÉ!", OcrTextSanitizer.sanitize("IQUÉ!", SourceLanguage.SPANISH))
        assertEquals("¡VAYA!", OcrTextSanitizer.sanitize("lVAYA!", SourceLanguage.SPANISH))

        // Valid Spanish words starting with I MUST NOT be corrupted
        assertEquals("ISLA", OcrTextSanitizer.sanitize("ISLA", SourceLanguage.SPANISH))
        assertEquals("IDEA!", OcrTextSanitizer.sanitize("IDEA!", SourceLanguage.SPANISH))
        assertEquals("IGUAL!", OcrTextSanitizer.sanitize("IGUAL!", SourceLanguage.SPANISH))
        assertEquals("IMPOSIBLE!", OcrTextSanitizer.sanitize("IMPOSIBLE!", SourceLanguage.SPANISH))
        assertEquals("INCREÍBLE!", OcrTextSanitizer.sanitize("INCREÍBLE!", SourceLanguage.SPANISH))
        assertEquals("IR", OcrTextSanitizer.sanitize("IR", SourceLanguage.SPANISH))
    }

    @Test
    fun `fixes real-world Spanish comic J, I, dotted I, and stray quote misreads before normalization`() {
        fun prepareSpanish(raw: String): String {
            val sanitized = OcrTextSanitizer.sanitize(raw, SourceLanguage.SPANISH)
            return SpanishTextNormalizer.normalizeForTextTranslation(sanitized, SourceLanguage.SPANISH)
        }

        assertEquals(
            "¡Eso no es cierto! ¡No estuvo tan bueno!",
            prepareSpanish("JESO NO ES CIERTO! ¡NO ESTUVO TAN BUENO!"),
        )
        assertEquals("¡Eso no es cierto!", prepareSpanish("IESO NO ES CIERTO!"))
        assertEquals("¡Deja de andar tan presumido!", prepareSpanish("JDEJA DE ANDAR TAN PRESUMIDO!"))
        assertEquals("¡Qué ambiciosa eres!", prepareSpanish("JQUÉ AMBICIOSA ERES!"))
        assertEquals("¡No otra vez...!", prepareSpanish("İNO OTRA VEZ...!"))
        assertEquals("¡Aléjate!", prepareSpanish("'ALÉJATE!"))

        // Valid Spanish J-words MUST NOT be corrupted
        assertEquals("JESÚS", OcrTextSanitizer.sanitize("JESÚS", SourceLanguage.SPANISH))
        assertEquals("JOVEN!", OcrTextSanitizer.sanitize("JOVEN!", SourceLanguage.SPANISH))
        assertEquals("JUEGO!", OcrTextSanitizer.sanitize("JUEGO!", SourceLanguage.SPANISH))
        assertEquals("JUNTO", OcrTextSanitizer.sanitize("JUNTO", SourceLanguage.SPANISH))
    }

    @Test
    fun `joins hyphenated words across line breaks including unicode dashes`() {
        assertEquals("MUCHACHO", OcrTextSanitizer.sanitize("MUCHA-\nCHO", SourceLanguage.SPANISH))
        assertEquals(
            "ELECTRODOMÉSTICOS",
            OcrTextSanitizer.sanitize("ELECTRODOMÉSTI\u2010\nCOS", SourceLanguage.SPANISH),
        )
    }

    @Test
    fun `removes false OCR spaces between Japanese characters and cleans Korean edge noise`() {
        assertEquals("お前は誰だ!", OcrTextSanitizer.sanitize("お 前 は 誰 だ！", SourceLanguage.JAPANESE))
        assertEquals("뭐야?", OcrTextSanitizer.sanitize("|뭐야?", SourceLanguage.KOREAN))
        assertEquals("안녕", OcrTextSanitizer.sanitize("l안녕_", SourceLanguage.KOREAN))
        assertEquals("3명 VIP", OcrTextSanitizer.sanitize("3명 VIP", SourceLanguage.KOREAN))
        // Natural Hangul word spacing MUST be preserved for accurate ML Kit Korean translation
        assertEquals(
            "오늘 엄마 온단 거 깜박했단 말이에요!!",
            OcrTextSanitizer.sanitize("오늘 엄마 온단 거 깜박했단 말이에요!!", SourceLanguage.KOREAN),
        )
    }

    @Test
    fun `preserves pure numbers and measurement units untouched`() {
        assertEquals("195", OcrTextSanitizer.sanitize("195", SourceLanguage.SPANISH))
        assertEquals("2024", OcrTextSanitizer.sanitize("2024", SourceLanguage.SPANISH))
        assertEquals("03", OcrTextSanitizer.sanitize("03", SourceLanguage.SPANISH))
        assertEquals("24h", OcrTextSanitizer.sanitize("24h", SourceLanguage.SPANISH))
        assertEquals("100km", OcrTextSanitizer.sanitize("100km", SourceLanguage.SPANISH))
        assertEquals(
            "En 2024 había 195 personas.",
            OcrTextSanitizer.sanitize("En 2024 había 195 personas.", SourceLanguage.SPANISH),
        )
    }
}
