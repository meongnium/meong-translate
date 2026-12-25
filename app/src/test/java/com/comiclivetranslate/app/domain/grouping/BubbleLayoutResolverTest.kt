package com.comiclivetranslate.app.domain.grouping

import com.comiclivetranslate.app.domain.model.TranslatedBubble
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleLayoutResolverTest {

    @Test
    fun `separates overlapping bubbles vertically`() {
        val b1 = TranslatedBubble("1", "a", "Hello", 100, 200, 260, 250, 0, 0, false)
        val b2 = TranslatedBubble("2", "b", "World", 120, 230, 280, 280, 0, 0, false)

        val resolved = BubbleLayoutResolver.resolveOverlaps(
            bubbles = listOf(b1, b2),
            screenWidth = 1080,
            screenHeight = 2400,
            minWidthPx = 120,
            minHeightPx = 50,
            gapPx = 6,
        )

        val first = resolved[0]
        val second = resolved[1]
        assertTrue("Expected second bubble to shift below first", second.top >= first.bottom + 6)
    }

    @Test
    fun `resolves 12 dense adjacent bubbles with zero overlaps and all within screen bounds`() {
        val screenW = 1080
        val screenH = 2400
        val denseBubbles = (0 until 12).map { i ->
            val top = 120 + i * 75 // overlapping 100px-tall bubbles
            TranslatedBubble(
                id = "dense_$i",
                originalText = "src $i",
                translatedText = "Line $i",
                left = 100 + (i % 2) * 30,
                top = top,
                right = 520 + (i % 2) * 30,
                bottom = top + 100,
                backgroundColor = 0xFFFFFFFF.toInt(),
                textColor = 0xFF111111.toInt(),
                isVertical = false,
            )
        }

        val resolved = BubbleLayoutResolver.resolveOverlaps(
            bubbles = denseBubbles,
            screenWidth = screenW,
            screenHeight = screenH,
            minWidthPx = 120,
            minHeightPx = 56,
            gapPx = 6,
        )

        for (i in resolved.indices) {
            val a = resolved[i]
            assertTrue("Bubble $i left out of bounds", a.left >= 0)
            assertTrue("Bubble $i top out of bounds", a.top >= 0)
            assertTrue("Bubble $i right out of bounds", a.right <= screenW)
            assertTrue("Bubble $i bottom out of bounds", a.bottom <= screenH)
            for (j in i + 1 until resolved.size) {
                val b = resolved[j]
                val overlaps = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
                assertTrue("Bubbles $i and $j should not overlap", !overlaps)
            }
        }
    }
}
