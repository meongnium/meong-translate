package com.comiclivetranslate.app.domain.filtering

import com.comiclivetranslate.app.domain.model.SourceLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrTextSanitizerTest {

    @Test
    fun `fixes digit 0 and 1 inside Spanish alphabetic comic words`() {
        assertEquals(
            "A SALVO.",
            OcrTextSanitizer.sanitize("A SALV0.", SourceLanguage.SPANISH),
        )
        assertEquals(
            "LO SÉ",
            OcrTextSanitizer.sanitize("L0 SÉ", SourceLanguage.SPANISH),
        )
        assertEquals(
            "MI CASA",
            OcrTextSanitizer.sanitize("M1 CASA", SourceLanguage.SPANISH),
        )
        assertEquals(
            "salvo",
            OcrTextSanitizer.sanitize("salv0", SourceLanguage.SPANISH),
        )
    }

    @Test
    fun `preserves pure numbers and measurement units untouched`() {
        assertEquals("195", OcrTextSanitizer.sanitize("195", SourceLanguage.SPANISH))
        assertEquals("2024", OcrTextSanitizer.sanitize("2024", SourceLanguage.SPANISH))
        assertEquals("03", OcrTextSanitizer.sanitize("03", SourceLanguage.SPANISH))
        assertEquals("24h", OcrTextSanitizer.sanitize("24h", SourceLanguage.SPANISH))
        assertEquals("100km", OcrTextSanitizer.sanitize("100km", SourceLanguage.SPANISH))
        assertEquals("En 2024 había 195 personas.", OcrTextSanitizer.sanitize("En 2024 había 195 personas.", SourceLanguage.SPANISH))
    }
}
