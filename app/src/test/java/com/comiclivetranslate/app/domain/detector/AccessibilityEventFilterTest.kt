package com.comiclivetranslate.app.domain.detector

import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibilityEventFilterTest {

    private val ownPkg = "com.comiclivetranslate.app"

    @Test
    fun `ignores own package, SystemUI, IME keyboards, and blank packages`() {
        val filter = AccessibilityEventFilter(ownPkg)

        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate(ownPkg, isScrollEvent = true, isWindowStateChanged = false),
        )
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate(ownPkg, isScrollEvent = false, isWindowStateChanged = true),
        )
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate("com.android.systemui", isScrollEvent = false, isWindowStateChanged = true),
        )
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate("com.google.android.inputmethod.latin", isScrollEvent = false, isWindowStateChanged = true),
        )
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate("com.android.inputmethod.pinyin", isScrollEvent = true, isWindowStateChanged = false),
        )
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate(null, isScrollEvent = true, isWindowStateChanged = false),
        )
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate("   ", isScrollEvent = false, isWindowStateChanged = true),
        )
    }

    @Test
    fun `triggers APP_SWITCHED only when package genuinely changes and ignores same-app dialogs`() {
        val filter = AccessibilityEventFilter(ownPkg)

        // First observed window establishes baseline without spurious reset
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate("com.android.chrome", isScrollEvent = false, isWindowStateChanged = true),
        )
        // Transient dialog / toolbar inside Chrome -> ignored
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate("com.android.chrome", isScrollEvent = false, isWindowStateChanged = true),
        )
        // Switching to another app -> APP_SWITCHED
        assertEquals(
            AccessibilityFilterAction.APP_SWITCHED,
            filter.evaluate("com.cloudflare.onedotonedotonedotone", isScrollEvent = false, isWindowStateChanged = true),
        )
        // Switching back to Chrome -> APP_SWITCHED
        assertEquals(
            AccessibilityFilterAction.APP_SWITCHED,
            filter.evaluate("com.android.chrome", isScrollEvent = false, isWindowStateChanged = true),
        )
    }

    @Test
    fun `triggers SCROLL for target app scroll events`() {
        val filter = AccessibilityEventFilter(ownPkg)

        assertEquals(
            AccessibilityFilterAction.SCROLL,
            filter.evaluate("com.android.chrome", isScrollEvent = true, isWindowStateChanged = false),
        )
    }

    @Test
    fun `filters non-visual content changes and throttles rapid visual content changes`() {
        val filter = AccessibilityEventFilter(ownPkg, contentChangeThrottleMs = 250L)

        // Non-visual contentDescription change (4) -> ignored
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate(
                eventPackage = "com.android.chrome",
                isScrollEvent = false,
                isWindowStateChanged = false,
                isWindowContentChanged = true,
                contentChangeTypes = 4,
                eventTimeMs = 1000L,
            ),
        )

        // Visual SUBTREE change (1) -> accepted
        assertEquals(
            AccessibilityFilterAction.CONTENT_CHANGED,
            filter.evaluate(
                eventPackage = "com.android.chrome",
                isScrollEvent = false,
                isWindowStateChanged = false,
                isWindowContentChanged = true,
                contentChangeTypes = 1,
                eventTimeMs = 1000L,
            ),
        )

        // Rapid repeat within 250ms -> throttled/ignored
        assertEquals(
            AccessibilityFilterAction.IGNORE,
            filter.evaluate(
                eventPackage = "com.android.chrome",
                isScrollEvent = false,
                isWindowStateChanged = false,
                isWindowContentChanged = true,
                contentChangeTypes = 1,
                eventTimeMs = 1150L,
            ),
        )

        // After 250ms -> accepted again
        assertEquals(
            AccessibilityFilterAction.CONTENT_CHANGED,
            filter.evaluate(
                eventPackage = "com.android.chrome",
                isScrollEvent = false,
                isWindowStateChanged = false,
                isWindowContentChanged = true,
                contentChangeTypes = 1,
                eventTimeMs = 1260L,
            ),
        )
    }
}
