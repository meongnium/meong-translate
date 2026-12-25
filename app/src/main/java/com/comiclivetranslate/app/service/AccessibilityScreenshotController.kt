package com.comiclivetranslate.app.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi
import com.comiclivetranslate.app.domain.detector.AccessibilityScreenshotGuard
import com.comiclivetranslate.app.domain.detector.FrameDiffCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.coroutines.resume

sealed interface AccessibilityCaptureOutcome {
    data class Success(
        val crop: CapturedCrop,
        val fullLumaSample: ByteArray,
        val screenWidth: Int,
        val screenHeight: Int,
    ) : AccessibilityCaptureOutcome

    data object NoAccessibilityAccess : AccessibilityCaptureOutcome
    data object SecureWindowBlocked : AccessibilityCaptureOutcome
    data class Failed(val errorCode: Int, val reason: String) : AccessibilityCaptureOutcome
}

private sealed interface RawScreenshotResult {
    data class Success(val bitmap: Bitmap) : RawScreenshotResult
    data object NoAccessibilityAccess : RawScreenshotResult
    data object SecureWindow : RawScreenshotResult
    data object IntervalTooShort : RawScreenshotResult
    data class Error(val code: Int, val reason: String) : RawScreenshotResult
}

/**
 * Default zero-red-timer, 0%-GPU-streaming screenshot controller powered by
 * AccessibilityService.takeScreenshot(Display.DEFAULT_DISPLAY, ...) on Android 11+ (API 30+).
 * - Strictly passes Display.DEFAULT_DISPLAY (safe on Android 15/16+).
 * - Verifies CAPABILITY_CAN_TAKE_SCREENSHOT before invoking takeScreenshot.
 * - Enforces >= 350ms throttle + 1 automatic retry after 360ms on ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT.
 * - Immediately copies HardwareBuffer to software ARGB_8888 and ALWAYS closes HardwareBuffer in finally.
 */
class AccessibilityScreenshotController(
    private val context: Context,
    val guard: AccessibilityScreenshotGuard = AccessibilityScreenshotGuard(),
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val callbackExecutor = Executors.newSingleThreadExecutor()

    fun getScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    fun getSystemBarHeights(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = windowManager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars(),
            )
            insets.top to insets.bottom
        } else {
            val statusId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            val navId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
            val statusH = if (statusId > 0) context.resources.getDimensionPixelSize(statusId) else 0
            val navH = if (navId > 0) context.resources.getDimensionPixelSize(navId) else 0
            statusH to navH
        }
    }

    suspend fun captureReadingZone(cropTopPx: Int, cropBottomPx: Int): AccessibilityCaptureOutcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Log.w(TAG, "CAPTURE_FAIL code=-10 reason=api_below_30")
            return AccessibilityCaptureOutcome.Failed(-10, "Requires Android 11+")
        }
        val service = ScrollAcceleratorAccessibilityService.activeInstance
        if (service == null) {
            Log.w(TAG, "CAPTURE_FAIL code=-11 reason=service_not_connected")
            return AccessibilityCaptureOutcome.NoAccessibilityAccess
        }
        if (!service.hasTakeScreenshotCapability()) {
            Log.w(TAG, "CAPTURE_FAIL code=NO_ACCESSIBILITY_ACCESS reason=missing_CAPABILITY_CAN_TAKE_SCREENSHOT")
            return AccessibilityCaptureOutcome.NoAccessibilityAccess
        }

        var raw = takeThrottledScreenshot(service)
        if (raw is RawScreenshotResult.IntervalTooShort) {
            Log.d(TAG, "A11Y_SCREENSHOT_RETRY_AFTER_360MS")
            delay(AccessibilityScreenshotGuard.RETRY_DELAY_MS)
            raw = takeThrottledScreenshot(service)
        }

        return when (raw) {
            is RawScreenshotResult.NoAccessibilityAccess -> {
                Log.w(TAG, "CAPTURE_FAIL code=NO_ACCESSIBILITY_ACCESS")
                AccessibilityCaptureOutcome.NoAccessibilityAccess
            }
            is RawScreenshotResult.SecureWindow -> {
                Log.w(TAG, "CAPTURE_FAIL code=SECURE_WINDOW")
                AccessibilityCaptureOutcome.SecureWindowBlocked
            }
            is RawScreenshotResult.IntervalTooShort -> {
                Log.w(TAG, "CAPTURE_FAIL code=INTERVAL_TIME_SHORT")
                AccessibilityCaptureOutcome.Failed(
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT,
                    "Interval too short",
                )
            }
            is RawScreenshotResult.Error -> {
                Log.w(TAG, "CAPTURE_FAIL code=${raw.code} reason=${raw.reason}")
                AccessibilityCaptureOutcome.Failed(raw.code, raw.reason)
            }
            is RawScreenshotResult.Success -> {
                withContext(Dispatchers.Default) {
                    processSoftwareBitmap(raw.bitmap, cropTopPx, cropBottomPx)
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun takeThrottledScreenshot(
        service: AccessibilityService,
    ): RawScreenshotResult {
        val waitMs = guard.computeWaitMs(SystemClock.elapsedRealtime())
        if (waitMs > 0L) {
            delay(waitMs)
        }
        guard.recordAttempt(SystemClock.elapsedRealtime())

        return suspendCancellableCoroutine { cont ->
            try {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    callbackExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            val hardwareBuffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            val result: RawScreenshotResult = try {
                                val wrapped = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                                if (wrapped == null) {
                                    RawScreenshotResult.Error(-1, "wrapHardwareBuffer returned null")
                                } else {
                                    val software = try {
                                        wrapped.copy(Bitmap.Config.ARGB_8888, false)
                                    } finally {
                                        wrapped.recycle()
                                    }
                                    if (software != null) {
                                        RawScreenshotResult.Success(software)
                                    } else {
                                        RawScreenshotResult.Error(-2, "Software bitmap copy returned null")
                                    }
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "HardwareBuffer copy failed: ${e.message}")
                                RawScreenshotResult.Error(-3, e.message ?: "HardwareBuffer copy failed")
                            } finally {
                                runCatching { hardwareBuffer.close() }
                            }
                            if (cont.isActive) {
                                cont.resume(result)
                            } else if (result is RawScreenshotResult.Success) {
                                result.bitmap.recycle()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            val outcome = when (errorCode) {
                                AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
                                    RawScreenshotResult.NoAccessibilityAccess
                                AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                                    RawScreenshotResult.SecureWindow
                                AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
                                    RawScreenshotResult.IntervalTooShort
                                else -> RawScreenshotResult.Error(errorCode, "Framework error $errorCode")
                            }
                            if (cont.isActive) cont.resume(outcome)
                        }
                    },
                )
            } catch (e: SecurityException) {
                Log.w(TAG, "takeScreenshot SecurityException: ${e.message}")
                if (cont.isActive) cont.resume(RawScreenshotResult.NoAccessibilityAccess)
            } catch (e: Exception) {
                Log.w(TAG, "takeScreenshot threw: ${e.message}")
                if (cont.isActive) cont.resume(RawScreenshotResult.Error(-4, e.message ?: "Exception"))
            }
        }
    }

    private fun processSoftwareBitmap(
        fullBitmap: Bitmap,
        cropTopPx: Int,
        cropBottomPx: Int,
    ): AccessibilityCaptureOutcome {
        var cropped: Bitmap? = null
        return try {
            val srcW = fullBitmap.width
            val srcH = fullBitmap.height
            val lumaSample = computeLumaSample(fullBitmap)

            val safeTop = cropTopPx.coerceIn(0, (srcH - 64).coerceAtLeast(0))
            val safeBottom = cropBottomPx.coerceIn((safeTop + 64).coerceAtMost(srcH), srcH)
            val cropH = (safeBottom - safeTop).coerceAtLeast(1)

            val crop = Bitmap.createBitmap(fullBitmap, 0, safeTop, srcW, cropH)
            cropped = crop

            val widthScale = if (srcW > MAX_OCR_WIDTH_PX) MAX_OCR_WIDTH_PX.toFloat() / srcW else 1f
            val heightScale = if (cropH > MAX_OCR_HEIGHT_PX) MAX_OCR_HEIGHT_PX.toFloat() / cropH else 1f
            val scale = minOf(widthScale, heightScale)

            val finalBitmap: Bitmap = if (scale < 1f) {
                val targetW = (srcW * scale).toInt().coerceAtLeast(1)
                val targetH = (cropH * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(crop, targetW, targetH, true).also {
                    crop.recycle()
                    cropped = null
                }
            } else {
                cropped = null
                crop
            }

            Log.d(TAG, "CAPTURE_OK w=$srcW h=$srcH crop=${finalBitmap.width}x${finalBitmap.height}")
            AccessibilityCaptureOutcome.Success(
                crop = CapturedCrop(
                    bitmap = finalBitmap,
                    cropTopPx = safeTop,
                    scaleToScreenX = srcW.toFloat() / finalBitmap.width.toFloat(),
                    scaleToScreenY = cropH.toFloat() / finalBitmap.height.toFloat(),
                ),
                fullLumaSample = lumaSample,
                screenWidth = srcW,
                screenHeight = srcH,
            )
        } catch (e: Exception) {
            cropped?.recycle()
            Log.w(TAG, "CAPTURE_FAIL code=-5 reason=${e.message}")
            AccessibilityCaptureOutcome.Failed(-5, e.message ?: "Bitmap processing failed")
        } finally {
            fullBitmap.recycle()
        }
    }

    private fun computeLumaSample(bitmap: Bitmap): ByteArray {
        val sampleSize = FrameDiffCalculator.SAMPLE_SIZE
        val out = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT)
        val w = bitmap.width
        val h = bitmap.height
        var idx = 0
        for (sy in 0 until sampleSize) {
            val srcY = (sy * h) / sampleSize
            for (sx in 0 until sampleSize) {
                val srcX = (sx * w) / sampleSize
                val pixel = bitmap.getPixel(srcX, srcY)
                val r = (pixel ushr 16) and 0xFF
                val g = (pixel ushr 8) and 0xFF
                val b = pixel and 0xFF
                val luma = (77 * r + 150 * g + 29 * b) shr 8
                out[idx++] = luma.toByte()
            }
        }
        return out
    }

    fun shutdown() {
        runCatching { callbackExecutor.shutdownNow() }
    }

    companion object {
        private const val TAG = "ComicLiveTranslate"
        private const val MAX_OCR_WIDTH_PX = 1280
        private const val MAX_OCR_HEIGHT_PX = 2400
    }
}
