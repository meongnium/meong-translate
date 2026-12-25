package com.comiclivetranslate.app.domain.grouping

import com.comiclivetranslate.app.domain.model.TranslatedBubble

/**
 * Ensures translated bubble overlays stay readable, clamped inside screen bounds, and
 * do not overlap adjacent translated bubbles.
 */
object BubbleLayoutResolver {

    fun resolveOverlaps(
        bubbles: List<TranslatedBubble>,
        screenWidth: Int,
        screenHeight: Int,
        minWidthPx: Int,
        minHeightPx: Int,
        gapPx: Int = 6,
    ): List<TranslatedBubble> {
        if (bubbles.isEmpty() || screenWidth <= 0 || screenHeight <= 0) return bubbles

        val normalized = bubbles.map { b ->
            val targetW = b.width.coerceAtLeast(minWidthPx).coerceAtMost(screenWidth)
            val targetH = b.height.coerceAtLeast(minHeightPx).coerceAtMost(screenHeight)
            val centerX = (b.left + b.right) / 2
            val newLeft = (centerX - targetW / 2).coerceIn(0, (screenWidth - targetW).coerceAtLeast(0))
            val newTop = b.top.coerceIn(0, (screenHeight - targetH).coerceAtLeast(0))
            b.copy(
                left = newLeft,
                top = newTop,
                right = newLeft + targetW,
                bottom = newTop + targetH,
            )
        }.sortedWith(compareBy<TranslatedBubble> { it.top }.thenBy { it.left }).toMutableList()

        repeat(6) {
            var movedAny = false
            for (i in normalized.indices) {
                for (j in i + 1 until normalized.size) {
                    val a = normalized[i]
                    val b = normalized[j]
                    if (intersects(a, b)) {
                        val shiftY = (a.bottom + gapPx) - b.top
                        if (shiftY > 0) {
                            val height = b.height
                            val nextTop = (b.top + shiftY).coerceIn(0, (screenHeight - height).coerceAtLeast(0))
                            if (nextTop != b.top) {
                                normalized[j] = b.copy(top = nextTop, bottom = nextTop + height)
                                movedAny = true
                            }
                        }
                    }
                }
            }
            if (!movedAny) return normalized
        }

        return normalized
    }

    private fun intersects(a: TranslatedBubble, b: TranslatedBubble): Boolean {
        return a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
    }
}
