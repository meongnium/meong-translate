package com.comiclivetranslate.app.data.translation

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class BubbleColors(
    val backgroundColor: Int,
    val textColor: Int,
    val isUniformBubble: Boolean,
)

/**
 * Samples ONLY the outer perimeter ring (5px..9px outside the text bounding box) so black
 * anti-aliased glyph strokes inside the box never contaminate background classification.
 * - Pure black bubbles (median luma <= 22) snap to #000000 with #FFFFFF text.
 * - Pure white bubbles (median luma >= 246 & chroma <= 14) snap to #FFFFFF with #111111 text.
 * - Colored / cream / gray posters & bubbles (luma 23..245) preserve exact median RGB (100% opaque)
 *   with WCAG relative-luminance contrast text color.
 */
object BubbleColorSampler {

    const val PURE_WHITE_OPAQUE: Int = 0xFFFFFFFF.toInt()
    const val PURE_BLACK_OPAQUE: Int = 0xFF000000.toInt()
    const val TEXT_DARK: Int = 0xFF111111.toInt()
    const val TEXT_LIGHT: Int = 0xFFFFFFFF.toInt()

    private const val UNIFORM_LUMA_MAD_THRESHOLD = 28.0
    private const val PURE_BLACK_LUMA_MAX = 22.0
    private const val PURE_WHITE_LUMA_MIN = 246.0
    private const val PURE_WHITE_CHROMA_MAX = 14
    private const val WCAG_DARK_TEXT_LUMINANCE_THRESHOLD = 0.179

    fun sample(bitmap: Bitmap, left: Int, top: Int, right: Int, bottom: Int): BubbleColors {
        val pixels = ArrayList<Int>(80)

        for (offset in intArrayOf(5, 9)) {
            val x0 = (left - offset).coerceIn(0, bitmap.width - 1)
            val x1 = (right + offset).coerceIn(0, bitmap.width - 1)
            val y0 = (top - offset).coerceIn(0, bitmap.height - 1)
            val y1 = (bottom + offset).coerceIn(0, bitmap.height - 1)
            if (x0 >= x1 || y0 >= y1) continue

            val stepX = ((x1 - x0) / 10).coerceAtLeast(1)
            val stepY = ((y1 - y0) / 10).coerceAtLeast(1)

            var x = x0
            while (x <= x1) {
                pixels.add(bitmap.getPixel(x, y0))
                pixels.add(bitmap.getPixel(x, y1))
                x += stepX
            }
            var y = y0
            while (y <= y1) {
                pixels.add(bitmap.getPixel(x0, y))
                pixels.add(bitmap.getPixel(x1, y))
                y += stepY
            }
        }

        return classifyPerimeterPixels(pixels.toIntArray())
    }

    /**
     * Pure-Kotlin ARGB classifier (no Android framework calls) for deterministic JVM unit testing.
     */
    fun classifyPerimeterPixels(argbPixels: IntArray): BubbleColors {
        if (argbPixels.isEmpty()) {
            return BubbleColors(PURE_WHITE_OPAQUE, TEXT_DARK, isUniformBubble = true)
        }

        val n = argbPixels.size
        val lumas = DoubleArray(n)
        val reds = IntArray(n)
        val greens = IntArray(n)
        val blues = IntArray(n)

        for (i in 0 until n) {
            val c = argbPixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            reds[i] = r
            greens[i] = g
            blues[i] = b
            lumas[i] = 0.299 * r + 0.587 * g + 0.114 * b
        }

        val sortedLumas = lumas.sortedArray()
        val medianLuma = sortedLumas[n / 2]
        val trimStart = n / 8
        val trimEnd = (n - trimStart).coerceAtLeast(trimStart + 1)
        var madSum = 0.0
        for (i in trimStart until trimEnd) {
            madSum += abs(sortedLumas[i] - medianLuma)
        }
        val madLuma = madSum / (trimEnd - trimStart)

        val medianR = reds.sortedArray()[n / 2]
        val medianG = greens.sortedArray()[n / 2]
        val medianB = blues.sortedArray()[n / 2]
        val chroma = max(medianR, max(medianG, medianB)) - min(medianR, min(medianG, medianB))

        if (madLuma <= UNIFORM_LUMA_MAD_THRESHOLD) {
            return when {
                medianLuma <= PURE_BLACK_LUMA_MAX -> {
                    BubbleColors(PURE_BLACK_OPAQUE, TEXT_LIGHT, isUniformBubble = true)
                }
                medianLuma >= PURE_WHITE_LUMA_MIN && chroma <= PURE_WHITE_CHROMA_MAX -> {
                    BubbleColors(PURE_WHITE_OPAQUE, TEXT_DARK, isUniformBubble = true)
                }
                else -> {
                    val opaqueMedian = 0xFF000000.toInt() or (medianR shl 16) or (medianG shl 8) or medianB
                    val textColor = pickWcagTextColor(medianR, medianG, medianB)
                    BubbleColors(opaqueMedian, textColor, isUniformBubble = true)
                }
            }
        }

        // Busy artwork behind text: opaque high-contrast card so original text never bleeds through
        val darkText = relativeLuminance(medianR, medianG, medianB) > WCAG_DARK_TEXT_LUMINANCE_THRESHOLD
        return if (darkText) {
            BubbleColors(PURE_WHITE_OPAQUE, TEXT_DARK, isUniformBubble = false)
        } else {
            BubbleColors(PURE_BLACK_OPAQUE, TEXT_LIGHT, isUniformBubble = false)
        }
    }

    private fun pickWcagTextColor(r: Int, g: Int, b: Int): Int {
        return if (relativeLuminance(r, g, b) > WCAG_DARK_TEXT_LUMINANCE_THRESHOLD) {
            TEXT_DARK
        } else {
            TEXT_LIGHT
        }
    }

    private fun relativeLuminance(r: Int, g: Int, b: Int): Double {
        return 0.2126 * linearizeChannel(r) +
            0.7152 * linearizeChannel(g) +
            0.0722 * linearizeChannel(b)
    }

    private fun linearizeChannel(channel: Int): Double {
        val s = channel / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }
}
