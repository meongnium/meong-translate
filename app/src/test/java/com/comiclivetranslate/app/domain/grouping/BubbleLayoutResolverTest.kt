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
}
