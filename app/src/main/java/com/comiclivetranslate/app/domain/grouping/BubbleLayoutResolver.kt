package com.comiclivetranslate.app.domain.grouping

import com.comiclivetranslate.app.domain.model.TranslatedBubble
import kotlin.math.min

/**
 * Ensures translated bubble overlays stay readable, clamped inside screen bounds, and
 * do not overlap adjacent translated bubbles — even on dense panels with 12–24 bubbles.
 * Adaptively shrinks overlapping padding edges down to [minWidthPx]/[minHeightPx] BEFORE
 * shifting positions so boxes stay anchored over their speech bubbles instead of drifting
 * onto character faces.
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

        repeat(10) {
            var movedAny = false
            for (i in normalized.indices) {
                for (j in i + 1 until normalized.size) {
                    var a = normalized[i]
                    var b = normalized[j]
                    if (!intersects(a, b)) continue

                    // 1. Adaptively shrink overlapping vertical padding first (if slack above minHeightPx)
                    val overlapY = (a.bottom + gapPx) - b.top
                    if (overlapY > 0) {
                        val aSlackH = (a.height - minHeightPx).coerceAtLeast(0)
                        val bSlackH = (b.height - minHeightPx).coerceAtLeast(0)
                        if (aSlackH + bSlackH > 0) {
                            val trimA = min(aSlackH, (overlapY + 1) / 2)
                            val trimB = min(bSlackH, overlapY - trimA)
                            if (trimA > 0) {
                                a = a.copy(bottom = a.bottom - trimA)
                                normalized[i] = a
                                movedAny = true
                            }
                            if (trimB > 0) {
                                b = b.copy(top = b.top + trimB)
                                normalized[j] = b
                                movedAny = true
                            }
                        }
                    }

                    // 2. If still intersecting, shift lower bubble downward within screen bounds
                    if (intersects(a, b)) {
                        val shiftY = (a.bottom + gapPx) - b.top
                        if (shiftY > 0) {
                            val height = b.height
                            val maxTop = (screenHeight - height).coerceAtLeast(0)
                            val nextTop = (b.top + shiftY).coerceIn(0, maxTop)
                            if (nextTop != b.top) {
                                b = b.copy(top = nextTop, bottom = nextTop + height)
                                normalized[j] = b
                                movedAny = true
                            } else if (a.top > 0) {
                                // Bottom edge reached: nudge upper bubble up if space exists
                                val nudgeUp = min(a.top, shiftY)
                                if (nudgeUp > 0) {
                                    normalized[i] = a.copy(top = a.top - nudgeUp, bottom = a.bottom - nudgeUp)
                                    movedAny = true
                                }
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
