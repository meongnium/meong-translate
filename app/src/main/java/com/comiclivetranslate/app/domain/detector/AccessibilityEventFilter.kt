package com.comiclivetranslate.app.domain.detector

enum class AccessibilityFilterAction {
    IGNORE,
    SCROLL,
    APP_SWITCHED,
    CONTENT_CHANGED,
    SYSTEM_OVERLAY_OPENED,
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
    private var systemOverlayOpen: Boolean = false

    fun evaluate(
        eventPackage: String?,
        isScrollEvent: Boolean,
        isWindowStateChanged: Boolean,
        isWindowContentChanged: Boolean = false,
        contentChangeTypes: Int = 0,
        eventTimeMs: Long = 0L,
        eventClassName: String? = null,
    ): AccessibilityFilterAction {
        val pkg = eventPackage?.trim()
        if (pkg.isNullOrEmpty()) return AccessibilityFilterAction.IGNORE
        if (pkg == ownPackageName) return AccessibilityFilterAction.IGNORE
        if (isImeOrKeyboardPackage(pkg)) return AccessibilityFilterAction.IGNORE

        // SystemUI / OEM screenshot / SmartPanel:
        // - ALWAYS ignore content/scroll events (clock ticks, battery, network speed)
        // - Catch TYPE_WINDOW_STATE_CHANGED when Notification Shade / QS / Screenshot UI opens
        if (pkg == SYSTEM_UI_PACKAGE || isSystemOverlayPackage(pkg)) {
            if (!isWindowStateChanged) return AccessibilityFilterAction.IGNORE
            if (isSystemOverlayPackage(pkg) || isSystemOverlayClassName(eventClassName)) {
                systemOverlayOpen = true
                return AccessibilityFilterAction.SYSTEM_OVERLAY_OPENED
            }
            return AccessibilityFilterAction.IGNORE
        }

        if (isScrollEvent) {
            systemOverlayOpen = false
            lastActivePackage = pkg
            if (eventTimeMs > 0L) lastScrollOrContentMs = eventTimeMs
            return AccessibilityFilterAction.SCROLL
        }

        if (isWindowStateChanged) {
            val wasSystemOverlayOpen = systemOverlayOpen
            systemOverlayOpen = false
            val prev = lastActivePackage
            if (wasSystemOverlayOpen) {
                lastActivePackage = pkg
                return AccessibilityFilterAction.APP_SWITCHED
            }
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
        systemOverlayOpen = false
    }

    fun isTrackableAppPackage(pkg: String?): Boolean {
        val trimmed = pkg?.trim() ?: return false
        if (trimmed.isEmpty() || trimmed == ownPackageName || trimmed == SYSTEM_UI_PACKAGE) return false
        if (isSystemOverlayPackage(trimmed) || isImeOrKeyboardPackage(trimmed)) return false
        return true
    }

    private fun isSystemOverlayPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower.contains("screenshot") ||
            lower.contains("smartpanel") ||
            lower.contains("transsion.screen")
    }

    private fun isSystemOverlayClassName(className: String?): Boolean {
        val lower = className?.lowercase() ?: return false
        return SYSTEM_OVERLAY_CLASS_TOKENS.any { lower.contains(it) }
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

        private val SYSTEM_OVERLAY_CLASS_TOKENS = listOf(
            "notificationshade",
            "statusbar",
            "quicksettings",
            "recents",
            "screenshot",
            "volumedialog",
            "globalactions",
            "panel",
            "systemdialog",
        )
    }
}
