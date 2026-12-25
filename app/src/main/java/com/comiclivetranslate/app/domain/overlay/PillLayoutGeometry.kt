package com.comiclivetranslate.app.domain.overlay

import kotlin.math.hypot

/**
 * Pure geometry helpers for Floating Pill clamping and bottom drag-to-close hit testing.
 */
object PillLayoutGeometry {

    const val DISMISS_HIT_RADIUS_DP: Float = 88f

    /**
     * Clamps the pill's (x, y) window coordinates so the entire pill (including when expanded
     * from the far right edge of a 360dp Portrait screen) stays 100% inside the visible screen.
     */
    fun clampExpandedPosition(
        x: Int,
        y: Int,
        pillWidthPx: Int,
        pillHeightPx: Int,
        screenWidthPx: Int,
        minY: Int,
        maxY: Int,
        edgeMarginPx: Int,
    ): Pair<Int, Int> {
        val safeMaxX = (screenWidthPx - pillWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val clampedX = if (pillWidthPx + 2 * edgeMarginPx >= screenWidthPx) {
            ((screenWidthPx - pillWidthPx) / 2).coerceAtLeast(0)
        } else {
            x.coerceIn(edgeMarginPx, safeMaxX)
        }
        val clampedY = y.coerceIn(minY, maxY.coerceAtLeast(minY))
        return clampedX to clampedY
    }

    /**
     * Returns true when the pill center (in absolute screen coordinates) is within [hitRadiusPx]
     * of the bottom-center dismiss target center.
     */
    fun isInsideDismissTarget(
        pillCenterX: Float,
        pillCenterY: Float,
        targetCenterX: Float,
        targetCenterY: Float,
        hitRadiusPx: Float,
    ): Boolean {
        if (hitRadiusPx <= 0f) return false
        return hypot((pillCenterX - targetCenterX).toDouble(), (pillCenterY - targetCenterY).toDouble()) <= hitRadiusPx
    }
}
