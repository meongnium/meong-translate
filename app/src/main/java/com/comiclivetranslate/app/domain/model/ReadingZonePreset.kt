package com.comiclivetranslate.app.domain.model

enum class ReadingZonePreset(val key: String) {
    BROWSER_ADAPTIVE("browser"),
    FULLSCREEN("fullscreen"),
    CUSTOM("custom");

    fun resolveTopCropPercent(isPortrait: Boolean, manualTopPercent: Int): Int {
        return when (this) {
            BROWSER_ADAPTIVE -> if (isPortrait) BROWSER_PORTRAIT_TOP_PERCENT else BROWSER_LANDSCAPE_TOP_PERCENT
            FULLSCREEN -> 0
            CUSTOM -> manualTopPercent.coerceIn(0, MAX_TOP_CROP_PERCENT)
        }
    }

    fun resolveBottomCropPercent(manualBottomPercent: Int): Int {
        return when (this) {
            BROWSER_ADAPTIVE, FULLSCREEN -> 0
            CUSTOM -> manualBottomPercent.coerceIn(0, MAX_BOTTOM_CROP_PERCENT)
        }
    }

    companion object {
        const val BROWSER_PORTRAIT_TOP_PERCENT = 10
        const val BROWSER_LANDSCAPE_TOP_PERCENT = 16
        const val MAX_TOP_CROP_PERCENT = 25
        const val MAX_BOTTOM_CROP_PERCENT = 20

        fun fromKey(key: String?, fallbackTop: Int, fallbackBottom: Int): ReadingZonePreset {
            entries.firstOrNull { it.key == key }?.let { return it }
            return when {
                key == null -> FULLSCREEN
                fallbackTop == 0 && fallbackBottom == 0 -> FULLSCREEN
                fallbackTop == BROWSER_LANDSCAPE_TOP_PERCENT && fallbackBottom == 0 -> BROWSER_ADAPTIVE
                fallbackTop == BROWSER_PORTRAIT_TOP_PERCENT && fallbackBottom == 0 -> BROWSER_ADAPTIVE
                else -> CUSTOM
            }
        }
    }
}
