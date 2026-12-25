package com.comiclivetranslate.app.domain.detector

enum class AccessibilityFilterAction {
    IGNORE,
    SCROLL,
    APP_SWITCHED,
    CONTENT_CHANGED,
}

/**
 * Filters Android AccessibilityEvents so our own app, SystemUI, keyboards/IME, non-visual
 * accessibility metadata ticks, and in-app transient dialogs never trigger spurious clears or loops.
 */
class AccessibilityEventFilter(
    private val ownPackageName: String,
    private val contentChangeThrottleMs: Long = DEFAULT_CONTENT_CHANGE_THROTTLE_MS,
) {
    private var lastActivePackage: String? = null
    private var lastScrollOrContentMs: Long = Long.MIN_VALUE / 2

    fun evaluate(
        eventPackage: String?,
        isScrollEvent: Boolean,
        isWindowStateChanged: Boolean,
        isWindowContentChanged: Boolean = false,
        contentChangeTypes: Int = 0,
        eventTimeMs: Long = 0L,
    ): AccessibilityFilterAction {
        val pkg = eventPackage?.trim()
        if (pkg.isNullOrEmpty()) return AccessibilityFilterAction.IGNORE
        if (pkg == ownPackageName) return AccessibilityFilterAction.IGNORE
        if (pkg == SYSTEM_UI_PACKAGE) return AccessibilityFilterAction.IGNORE
        if (isImeOrKeyboardPackage(pkg)) return AccessibilityFilterAction.IGNORE

        if (isScrollEvent) {
            lastActivePackage = pkg
            if (eventTimeMs > 0L) lastScrollOrContentMs = eventTimeMs
            return AccessibilityFilterAction.SCROLL
        }

        if (isWindowStateChanged) {
            val prev = lastActivePackage
            if (prev == null) {
                lastActivePackage = pkg
                return AccessibilityFilterAction.IGNORE
            }
            if (pkg != prev) {
                lastActivePackage = pkg
                return AccessibilityFilterAction.APP_SWITCHED
            }
            return AccessibilityFilterAction.IGNORE
        }

        if (isWindowContentChanged) {
            // Ignore strictly non-visual content changes (contentDescription, stateDescription, paneTitle, etc.)
            if (contentChangeTypes != 0 && (contentChangeTypes and VISUAL_CONTENT_CHANGE_MASK) == 0) {
                return AccessibilityFilterAction.IGNORE
            }
            if (eventTimeMs > 0L && (eventTimeMs - lastScrollOrContentMs) < contentChangeThrottleMs) {
                return AccessibilityFilterAction.IGNORE
            }
            lastActivePackage = pkg
            if (eventTimeMs > 0L) lastScrollOrContentMs = eventTimeMs
            return AccessibilityFilterAction.CONTENT_CHANGED
        }

        return AccessibilityFilterAction.IGNORE
    }

    fun reset() {
        lastActivePackage = null
        lastScrollOrContentMs = Long.MIN_VALUE / 2
    }

    private fun isImeOrKeyboardPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower.contains("inputmethod") ||
            lower.contains("keyboard") ||
            lower.contains("gboard") ||
            lower.contains(".ime.") ||
            lower.endsWith(".ime")
    }

    companion object {
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        const val DEFAULT_CONTENT_CHANGE_THROTTLE_MS: Long = 250L

        // SUBTREE (1) | TEXT (2) | PANE_APPEARED (8) | PANE_DISAPPEARED (32)
        private const val VISUAL_CONTENT_CHANGE_MASK: Int = 1 or 2 or 8 or 32
    }
}
