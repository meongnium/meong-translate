package com.comiclivetranslate.app.domain.translation

import com.comiclivetranslate.app.domain.model.SourceLanguage

/**
 * Thread-safe in-memory LRU cache (default 300 entries per source language)
 * so repeated comic dialogue translates instantaneously and consistently offline.
 */
class TranslationCache(
    private val maxEntriesPerLanguage: Int = DEFAULT_MAX_ENTRIES,
) {
    private val buckets = HashMap<SourceLanguage, LinkedHashMap<String, String>>()

    @Synchronized
    fun get(language: SourceLanguage, sourceText: String): String? {
        return buckets[language]?.get(sourceText)
    }

    @Synchronized
    fun put(language: SourceLanguage, sourceText: String, translated: String) {
        val map = buckets.getOrPut(language) {
            object : LinkedHashMap<String, String>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
                    return size > maxEntriesPerLanguage
                }
            }
        }
        map[sourceText] = translated
    }

    @Synchronized
    fun size(language: SourceLanguage): Int {
        return buckets[language]?.size ?: 0
    }

    @Synchronized
    fun clear() {
        buckets.clear()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 300
    }
}
