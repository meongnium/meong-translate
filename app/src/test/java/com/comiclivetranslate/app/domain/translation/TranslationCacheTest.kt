package com.comiclivetranslate.app.domain.translation

import com.comiclivetranslate.app.domain.model.SourceLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranslationCacheTest {

    @Test
    fun `LRU cache evicts oldest entry per source language bucket`() {
        val cache = TranslationCache(maxEntriesPerLanguage = 2)
        cache.put(SourceLanguage.KOREAN, "하나", "One")
        cache.put(SourceLanguage.KOREAN, "둘", "Two")
        assertEquals("One", cache.get(SourceLanguage.KOREAN, "하나"))
        cache.put(SourceLanguage.KOREAN, "셋", "Three")

        assertEquals(2, cache.size(SourceLanguage.KOREAN))
        assertNull(cache.get(SourceLanguage.KOREAN, "둘"))
        assertEquals("One", cache.get(SourceLanguage.KOREAN, "하나"))
        assertEquals("Three", cache.get(SourceLanguage.KOREAN, "셋"))
    }
}
