package com.comiclivetranslate.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingZonePresetTest {

    @Test
    fun `BROWSER_ADAPTIVE uses 10 percent in Portrait and 16 percent in Landscape`() {
        assertEquals(
            10,
            ReadingZonePreset.BROWSER_ADAPTIVE.resolveTopCropPercent(isPortrait = true, manualTopPercent = 16),
        )
        assertEquals(
            16,
            ReadingZonePreset.BROWSER_ADAPTIVE.resolveTopCropPercent(isPortrait = false, manualTopPercent = 10),
        )
        assertEquals(0, ReadingZonePreset.BROWSER_ADAPTIVE.resolveBottomCropPercent(manualBottomPercent = 8))
    }

    @Test
    fun `FULLSCREEN always resolves to 0 percent`() {
        assertEquals(0, ReadingZonePreset.FULLSCREEN.resolveTopCropPercent(isPortrait = true, manualTopPercent = 14))
        assertEquals(0, ReadingZonePreset.FULLSCREEN.resolveTopCropPercent(isPortrait = false, manualTopPercent = 14))
        assertEquals(0, ReadingZonePreset.FULLSCREEN.resolveBottomCropPercent(manualBottomPercent = 10))
    }

    @Test
    fun `CUSTOM respects manual values clamped to safe bounds`() {
        assertEquals(12, ReadingZonePreset.CUSTOM.resolveTopCropPercent(isPortrait = true, manualTopPercent = 12))
        assertEquals(25, ReadingZonePreset.CUSTOM.resolveTopCropPercent(isPortrait = false, manualTopPercent = 40))
        assertEquals(20, ReadingZonePreset.CUSTOM.resolveBottomCropPercent(manualBottomPercent = 30))
    }
}
