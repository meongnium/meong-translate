package com.comiclivetranslate.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceLanguageTest {

    @Test
    fun `nextReadyLanguage cycles only through Ready languages and wraps around`() {
        val ready = setOf(SourceLanguage.KOREAN, SourceLanguage.SPANISH, SourceLanguage.PORTUGUESE)

        assertEquals(SourceLanguage.SPANISH, SourceLanguage.nextReadyLanguage(SourceLanguage.KOREAN, ready))
        assertEquals(SourceLanguage.PORTUGUESE, SourceLanguage.nextReadyLanguage(SourceLanguage.SPANISH, ready))
        assertEquals(SourceLanguage.KOREAN, SourceLanguage.nextReadyLanguage(SourceLanguage.PORTUGUESE, ready))
    }

    @Test
    fun `nextReadyLanguage returns null when zero or one language pack is ready`() {
        assertNull(SourceLanguage.nextReadyLanguage(SourceLanguage.SPANISH, emptySet()))
        assertNull(SourceLanguage.nextReadyLanguage(SourceLanguage.SPANISH, setOf(SourceLanguage.SPANISH)))
    }
}
