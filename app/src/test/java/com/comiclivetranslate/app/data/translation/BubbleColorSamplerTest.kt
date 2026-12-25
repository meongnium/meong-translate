package com.comiclivetranslate.app.data.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleColorSamplerTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        0xFF000000.toInt() or (r shl 16) or (g shl 8) or b

    @Test
    fun `snaps deep black bubble with luma at most 22 to pure black 000000 with white text`() {
        val pixels = IntArray(40) { argb(14, 14, 14) }
        val result = BubbleColorSampler.classifyPerimeterPixels(pixels)

        assertEquals(BubbleColorSampler.PURE_BLACK_OPAQUE, result.backgroundColor)
        assertEquals(BubbleColorSampler.TEXT_LIGHT, result.textColor)
        assertTrue(result.isUniformBubble)
    }

    @Test
    fun `snaps pure white bubble with luma at least 246 and low chroma to FFFFFF with dark text`() {
        val pixels = IntArray(40) { argb(249, 250, 248) }
        val result = BubbleColorSampler.classifyPerimeterPixels(pixels)

        assertEquals(BubbleColorSampler.PURE_WHITE_OPAQUE, result.backgroundColor)
        assertEquals(BubbleColorSampler.TEXT_DARK, result.textColor)
        assertTrue(result.isUniformBubble)
    }

    @Test
    fun `preserves exact median RGB for cream or gray poster backgrounds between luma 23 and 245`() {
        val creamPoster = argb(225, 220, 210)
        val pixels = IntArray(40) { creamPoster }
        val result = BubbleColorSampler.classifyPerimeterPixels(pixels)

        assertEquals(creamPoster, result.backgroundColor)
        assertEquals(BubbleColorSampler.TEXT_DARK, result.textColor)
        assertTrue(result.isUniformBubble)
    }

    @Test
    fun `preserves exact median RGB for dark tinted narration box with white WCAG contrast text`() {
        val darkBlueBox = argb(45, 50, 70)
        val pixels = IntArray(40) { darkBlueBox }
        val result = BubbleColorSampler.classifyPerimeterPixels(pixels)

        assertEquals(darkBlueBox, result.backgroundColor)
        assertEquals(BubbleColorSampler.TEXT_LIGHT, result.textColor)
        assertTrue(result.isUniformBubble)
    }
}
