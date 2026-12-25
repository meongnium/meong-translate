package com.comiclivetranslate.app.domain.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PillLayoutGeometryTest {

    @Test
    fun `clampExpandedPosition keeps expanded pill inside 360dp portrait screen when opened from right edge`() {
        // 360dp screen at 3x density = 1080px; expanded 2-row pill ~268dp = 804px; margin = 24px
        val screenW = 1080
        val pillW = 804
        val pillH = 270
        val margin = 24

        val (clampedX, clampedY) = PillLayoutGeometry.clampExpandedPosition(
            x = 950,
            y = 500,
            pillWidthPx = pillW,
            pillHeightPx = pillH,
            screenWidthPx = screenW,
            minY = 120,
            maxY = 1900,
            edgeMarginPx = margin,
        )

        assertTrue("Expanded pill right edge must stay inside screen", clampedX + pillW <= screenW - margin)
        assertEquals(screenW - pillW - margin, clampedX)
        assertEquals(500, clampedY)
    }

    @Test
    fun `isInsideDismissTarget detects pill center inside and outside 88dp hit radius`() {
        val hitRadiusPx = 88f * 3f // 264px at 3x density
        val targetX = 540f
        val targetY = 2150f

        assertTrue(
            PillLayoutGeometry.isInsideDismissTarget(
                pillCenterX = 540f,
                pillCenterY = 2150f,
                targetCenterX = targetX,
                targetCenterY = targetY,
                hitRadiusPx = hitRadiusPx,
            ),
        )
        assertTrue(
            PillLayoutGeometry.isInsideDismissTarget(
                pillCenterX = 680f,
                pillCenterY = 2000f,
                targetCenterX = targetX,
                targetCenterY = targetY,
                hitRadiusPx = hitRadiusPx,
            ),
        )
        assertFalse(
            PillLayoutGeometry.isInsideDismissTarget(
                pillCenterX = 540f,
                pillCenterY = 1600f,
                targetCenterX = targetX,
                targetCenterY = targetY,
                hitRadiusPx = hitRadiusPx,
            ),
        )
    }
}
