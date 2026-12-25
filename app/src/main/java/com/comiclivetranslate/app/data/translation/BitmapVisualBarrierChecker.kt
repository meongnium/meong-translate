package com.comiclivetranslate.app.data.translation

import android.graphics.Bitmap
import android.graphics.Color
import com.comiclivetranslate.app.domain.grouping.RawTextBox
import com.comiclivetranslate.app.domain.grouping.VisualBarrierChecker
import kotlin.math.abs

/**
 * Samples pixels along the connecting segment between two OCR boxes on the capture Bitmap.
 * Forbids merging when a dark bubble outline / panel border or drastic background color shift
 * (e.g., dark Chrome bar -> white webtoon canvas) lies between them.
 */
class BitmapVisualBarrierChecker(
    private val bitmap: Bitmap,
) : VisualBarrierChecker {

    override fun hasBarrier(a: RawTextBox, b: RawTextBox): Boolean {
        if (bitmap.isRecycled || bitmap.width <= 2 || bitmap.height <= 2) return false

        val startX = a.centerX.coerceIn(0, bitmap.width - 1)
        val startY = a.centerY.coerceIn(0, bitmap.height - 1)
        val endX = b.centerX.coerceIn(0, bitmap.width - 1)
        val endY = b.centerY.coerceIn(0, bitmap.height - 1)

        val startBgLuma = sampleBorderLuma(a)
        val endBgLuma = sampleBorderLuma(b)
        if (abs(startBgLuma - endBgLuma) > BG_LUMA_JUMP_THRESHOLD) {
            return true
        }

        val eitherBright = startBgLuma > BRIGHT_BG_THRESHOLD || endBgLuma > BRIGHT_BG_THRESHOLD
        if (!eitherBright) return false

        // Walk from facing edges rather than inside glyphs
        val samples = 12
        var consecutiveDark = 0
        for (i in 1 until samples) {
            val t = i.toFloat() / samples.toFloat()
            val x = (startX + (endX - startX) * t).toInt().coerceIn(0, bitmap.width - 1)
            val y = (startY + (endY - startY) * t).toInt().coerceIn(0, bitmap.height - 1)
            // Skip points strictly inside either text box (those may hit text glyphs)
            if (isInside(x, y, a) || isInside(x, y, b)) {
                consecutiveDark = 0
                continue
            }
            val luma = pixelLuma(bitmap.getPixel(x, y))
            if (luma < DARK_BORDER_LUMA) {
                consecutiveDark++
                if (consecutiveDark >= 2) return true
            } else {
                consecutiveDark = 0
            }
        }
        return false
    }

    private fun sampleBorderLuma(box: RawTextBox): Int {
        val cx = box.centerX.coerceIn(0, bitmap.width - 1)
        val topY = (box.top - 2).coerceIn(0, bitmap.height - 1)
        val botY = (box.bottom + 2).coerceIn(0, bitmap.height - 1)
        return (pixelLuma(bitmap.getPixel(cx, topY)) + pixelLuma(bitmap.getPixel(cx, botY))) / 2
    }

    private fun isInside(x: Int, y: Int, box: RawTextBox): Boolean {
        return x in box.left..box.right && y in box.top..box.bottom
    }

    private fun pixelLuma(pixel: Int): Int {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return (77 * r + 150 * g + 29 * b) shr 8
    }

    companion object {
        private const val BG_LUMA_JUMP_THRESHOLD = 80
        private const val BRIGHT_BG_THRESHOLD = 160
        private const val DARK_BORDER_LUMA = 65
    }
}
