package com.comiclivetranslate.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.comiclivetranslate.app.ComicTranslateApp
import com.comiclivetranslate.app.data.state.UserNavigationEventType
import com.comiclivetranslate.app.domain.detector.AccessibilityEventFilter
import com.comiclivetranslate.app.domain.detector.AccessibilityFilterAction

/**
 * Privacy-preserving AccessibilityService providing:
 * 1. On-device screenshot capture via takeScreenshot(Display.DEFAULT_DISPLAY) (canTakeScreenshot = true).
 * 2. Instant scroll hide (<16ms) via TYPE_VIEW_SCROLLED & filtered TYPE_WINDOW_CONTENT_CHANGED.
 * 3. Trusted WindowManager context for TYPE_ACCESSIBILITY_OVERLAY (100% solid opaque alpha = 1.0f).
 */
class ScrollAcceleratorAccessibilityService : AccessibilityService() {

    private val eventFilter by lazy { AccessibilityEventFilter(packageName) }

    fun hasTakeScreenshotCapability(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val caps = serviceInfo?.capabilities ?: 0
        return (caps and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT) != 0
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        eventFilter.reset()
        activeInstance = this
        Log.d(TAG, "A11Y_CONNECTED canTakeScreenshot=${hasTakeScreenshotCapability()}")
        (application as? ComicTranslateApp)
            ?.container
            ?.serviceStateHolder
            ?.setAccessibilityConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val nowMs = SystemClock.elapsedRealtime()
        val pkg = event.packageName?.toString()
        val isWindowStateChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val holder = (application as? ComicTranslateApp)?.container?.serviceStateHolder

        if (isWindowStateChanged && eventFilter.isTrackableAppPackage(pkg)) {
            holder?.setForegroundPackage(pkg)
        }

        val action = eventFilter.evaluate(
            eventPackage = pkg,
            isScrollEvent = event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED,
            isWindowStateChanged = isWindowStateChanged,
            isWindowContentChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            contentChangeTypes = event.contentChangeTypes,
            eventTimeMs = nowMs,
            eventClassName = event.className?.toString(),
        )
        val navType = when (action) {
            AccessibilityFilterAction.SCROLL -> UserNavigationEventType.SCROLL
            AccessibilityFilterAction.APP_SWITCHED -> UserNavigationEventType.WINDOW_CHANGED
            AccessibilityFilterAction.CONTENT_CHANGED -> UserNavigationEventType.CONTENT_CHANGED
            AccessibilityFilterAction.SYSTEM_OVERLAY_OPENED -> UserNavigationEventType.SYSTEM_OVERLAY_OPENED
            AccessibilityFilterAction.IGNORE -> return
        }
        holder?.notifyUserScrollOrWindowChanged(navType, nowMs, pkg)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        clearInstance()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearInstance()
        super.onDestroy()
    }

    private fun clearInstance() {
        if (activeInstance === this) {
            activeInstance = null
        }
        (application as? ComicTranslateApp)
            ?.container
            ?.serviceStateHolder
            ?.setAccessibilityConnected(false)
    }

    companion object {
        private const val TAG = "ComicLiveTranslate"

        @Volatile
        var activeInstance: ScrollAcceleratorAccessibilityService? = null
            private set
    }
}
