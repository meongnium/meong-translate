package com.comiclivetranslate.app.domain.filtering

import org.junit.Assert.assertEquals
import org.junit.Test

class SpanishTextNormalizerTest {

    @Test
    fun `normalizes ALL-CAPS Spanish comic dialogue to natural sentence case preserving accents and inverted punctuation`() {
        assertEquals(
            "Entonces, ¿qué pasa?",
            SpanishTextNormalizer.normalizeForTextTranslation("ENTONCES, ¿QUÉ PASA?"),
        )
        assertEquals(
            "¿Ustedes también vinieron tras de mí?",
            SpanishTextNormalizer.normalizeForTextTranslation("¿USTEDES TAMBIÉN VINIERON TRAS DE MÍ?"),
        )
        assertEquals(
            "¡No! ¡Detente!",
            SpanishTextNormalizer.normalizeForTextTranslation("¡NO! ¡DETENTE!"),
        )
    }

    @Test
    fun `normalizes punctuation-attached ALL-CAPS Spanish like ES ESO and NO PUEDE SER`() {
        assertEquals(
            "¿Es eso...?",
            SpanishTextNormalizer.normalizeForTextTranslation("¿ES ESO...?"),
        )
        assertEquals(
            "¿Es eso...?",
            SpanishTextNormalizer.normalizeForTextTranslation("¿Es ESO...?"),
        )
        assertEquals(
            "¡No puede ser!",
            SpanishTextNormalizer.normalizeForTextTranslation("¡NO PUEDE SER!"),
        )
        assertEquals(
            "¡No!",
            SpanishTextNormalizer.normalizeForTextTranslation("¡NO!"),
        )
    }

    @Test
    fun `keeps already mixed-case Spanish text and proper nouns unchanged`() {
        val mixed = "¿Qué estás haciendo aquí, Carlos?"
        assertEquals(mixed, SpanishTextNormalizer.normalizeForTextTranslation(mixed))
    }
}
