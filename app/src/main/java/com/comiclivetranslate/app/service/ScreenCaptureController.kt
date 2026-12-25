package com.comiclivetranslate.app.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import com.comiclivetranslate.app.domain.detector.FrameDiffCalculator

data class CapturedCrop(
    val bitmap: Bitmap,
    val cropTopPx: Int,
    val scaleToScreenX: Float,
    val scaleToScreenY: Float,
)

/**
 * Event-driven MediaProjection + VirtualDisplay + ImageReader controller:
 * - Uses ImageReader.OnImageAvailableListener on a dedicated HandlerThread (0% CPU when idle!).
 * - Lightly throttles frame processing to ~65ms during continuous scrolling while draining
 *   stale images so SurfaceFlinger never stalls.
 * - Caps OCR crop width at 1080px (preserving aspect ratio & exact coordinate scaling) for fast OCR.
 */
class ScreenCaptureController(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val projectionManager =
        context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var frameCallback: ((ByteArray, Long) -> Unit)? = null

    private var screenWidth: Int = 0
    private var screenHeight: Int = 0
    private var screenDensityDpi: Int = 0

    // Single pre-allocated reusable buffers
    private val sampleBuffer = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT)
    private var lastLumaSample: ByteArray? = null
    private var latestFullBitmap: Bitmap? = null
    private var latestPaddedBitmap: Bitmap? = null
    private var lastProcessedMs: Long = 0L

    @Volatile
    var frameGeneration: Long = 0L
        private set

    @Volatile
    var lastFrameTimestampNs: Long = 0L
        private set

    @Volatile
    var awaitingCleanCapture: Boolean = false

    private val lock = Any()

    private val imageAvailableListener = ImageReader.OnImageAvailableListener { reader ->
        val now = SystemClock.elapsedRealtime()
        val shouldProcess = awaitingCleanCapture || (now - lastProcessedMs) >= MIN_FRAME_INTERVAL_MS
        if (!shouldProcess) {
            runCatching { reader.acquireLatestImage()?.close() }
            return@OnImageAvailableListener
        }

        val sample = processLatestImage(reader)
        if (sample != null) {
            lastProcessedMs = now
            frameGeneration++
            frameCallback?.invoke(sample, now)
        }
    }

    fun start(
        resultCode: Int,
        resultData: Intent,
        onFrameAvailable: (sample: ByteArray, timestampMs: Long) -> Unit,
        onProjectionStopped: () -> Unit,
    ): Boolean {
        stop()
        val projection = try {
            projectionManager.getMediaProjection(resultCode, resultData)
        } catch (_: SecurityException) {
            null
        } ?: return false

        val (width, height, densityDpi) = resolveDisplayMetrics()
        if (width <= 0 || height <= 0) {
            projection.stop()
            return false
        }

        val thread = HandlerThread("ComicCaptureListener").apply { start() }
        val handler = Handler(thread.looper)

        screenWidth = width
        screenHeight = height
        screenDensityDpi = densityDpi
        frameCallback = onFrameAvailable
        lastProcessedMs = 0L
        frameGeneration = 0L

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                onProjectionStopped()
            }
        }
        projection.registerCallback(callback, mainHandler)

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).apply {
            setOnImageAvailableListener(imageAvailableListener, handler)
        }
        val display = projection.createVirtualDisplay(
            "ComicLiveTranslateCapture",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            null,
        )

        synchronized(lock) {
            captureThread = thread
            captureHandler = handler
            mediaProjection = projection
            projectionCallback = callback
            imageReader = reader
            virtualDisplay = display
        }
        Log.d(TAG, "CAPTURE_STARTED ${width}x${height} dpi=$densityDpi (event-driven)")
        return true
    }

    fun getScreenSize(): Pair<Int, Int> = synchronized(lock) {
        screenWidth to screenHeight
    }

    fun getLastSample(): ByteArray? = synchronized(lock) {
        lastLumaSample?.copyOf()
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

    fun handleDisplayChange(): Boolean = synchronized(lock) {
        val display = virtualDisplay ?: return false
        val handler = captureHandler ?: return false
        val (newW, newH, newDpi) = resolveDisplayMetrics()
        if (newW <= 0 || newH <= 0) return false
        if (newW == screenWidth && newH == screenHeight && newDpi == screenDensityDpi) return false

        val oldReader = imageReader
        val newReader = ImageReader.newInstance(newW, newH, PixelFormat.RGBA_8888, 2).apply {
            setOnImageAvailableListener(imageAvailableListener, handler)
        }
        display.resize(newW, newH, newDpi)
        display.setSurface(newReader.surface)
        oldReader?.setOnImageAvailableListener(null, null)
        oldReader?.close()

        imageReader = newReader
        screenWidth = newW
        screenHeight = newH
        screenDensityDpi = newDpi
        recycleCachedBitmapsLocked()
        Log.d(TAG, "DISPLAY_RESIZED ${newW}x${newH} dpi=$newDpi")
        true
    }

    private fun processLatestImage(reader: ImageReader): ByteArray? = synchronized(lock) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return null

        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val imgWidth = image.width
            val imgHeight = image.height
            val sampleSize = FrameDiffCalculator.SAMPLE_SIZE

            var dstIdx = 0
            for (sy in 0 until sampleSize) {
                val srcY = (sy * imgHeight) / sampleSize
                val rowOffset = srcY * rowStride
                for (sx in 0 until sampleSize) {
                    val srcX = (sx * imgWidth) / sampleSize
                    val offset = rowOffset + srcX * pixelStride
                    val r = buffer.get(offset).toInt() and 0xFF
                    val g = buffer.get(offset + 1).toInt() and 0xFF
                    val b = buffer.get(offset + 2).toInt() and 0xFF
                    val luma = (77 * r + 150 * g + 29 * b) shr 8
                    sampleBuffer[dstIdx++] = luma.toByte()
                }
            }

            val rowPadding = rowStride - pixelStride * imgWidth
            val paddedWidth = imgWidth + rowPadding / pixelStride
            buffer.rewind()

            if (paddedWidth == imgWidth) {
                val target = ensureBitmap(latestFullBitmap, imgWidth, imgHeight)
                latestFullBitmap = target
                target.copyPixelsFromBuffer(buffer)
            } else {
                val padded = ensureBitmap(latestPaddedBitmap, paddedWidth, imgHeight)
                latestPaddedBitmap = padded
                padded.copyPixelsFromBuffer(buffer)

                latestFullBitmap?.recycle()
                latestFullBitmap = Bitmap.createBitmap(padded, 0, 0, imgWidth, imgHeight)
            }

            val copy = sampleBuffer.copyOf()
            lastLumaSample = copy
            lastFrameTimestampNs = SystemClock.elapsedRealtimeNanos()
            copy
        } catch (e: Exception) {
            Log.w(TAG, "Image sample error: ${e.message}")
            null
        } finally {
            image.close()
        }
    }

    /**
     * Crops ONLY the active reading zone [cropTopPx..cropBottomPx] and downscales whenever
     * width > 1080px (or height > 1920px) for fast ML Kit OCR, returning exact scale factors.
     * Caller MUST recycle [CapturedCrop.bitmap] in finally.
     */
    fun captureCroppedReadingZone(cropTopPx: Int, cropBottomPx: Int): CapturedCrop? = synchronized(lock) {
        val source = latestFullBitmap ?: return null
        if (source.isRecycled) return null

        val srcW = source.width
        val srcH = source.height
        val safeTop = cropTopPx.coerceIn(0, (srcH - 64).coerceAtLeast(0))
        val safeBottom = cropBottomPx.coerceIn((safeTop + 64).coerceAtMost(srcH), srcH)
        val cropH = (safeBottom - safeTop).coerceAtLeast(1)

        var cropped: Bitmap? = null
        return try {
            val crop = Bitmap.createBitmap(source, 0, safeTop, srcW, cropH)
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

            CapturedCrop(
                bitmap = finalBitmap,
                cropTopPx = safeTop,
                scaleToScreenX = srcW.toFloat() / finalBitmap.width.toFloat(),
                scaleToScreenY = cropH.toFloat() / finalBitmap.height.toFloat(),
            )
        } catch (e: Exception) {
            cropped?.recycle()
            Log.w(TAG, "Crop capture failed: ${e.message}")
            null
        }
    }

    /**
     * Drains all queued pre-hide images from ImageReader and invalidates the cached full bitmap
     * so pre-hide frames containing our own overlay can NEVER be fed back into OCR.
     */
    fun drainPendingImages() = synchronized(lock) {
        val reader = imageReader
        if (reader != null) {
            runCatching {
                while (true) {
                    val img = reader.acquireNextImage() ?: break
                    img.close()
                }
            }
        }
        latestFullBitmap?.recycle()
        latestFullBitmap = null
        lastFrameTimestampNs = 0L
    }

    fun tryAcquireFreshImageNow(): Boolean {
        val reader = synchronized(lock) { imageReader } ?: return false
        val sample = processLatestImage(reader)
        if (sample != null) {
            frameGeneration++
            return true
        }
        return false
    }

    fun hasCleanFrameAfter(minTimestampNs: Long): Boolean = synchronized(lock) {
        val bmp = latestFullBitmap
        bmp != null && !bmp.isRecycled && lastFrameTimestampNs >= minTimestampNs
    }

    fun clearCachedBitmap() = synchronized(lock) {
        recycleCachedBitmapsLocked()
    }

    fun stop() = synchronized(lock) {
        frameCallback = null
        awaitingCleanCapture = false

        virtualDisplay?.release()
        virtualDisplay = null

        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null

        val proj = mediaProjection
        val cb = projectionCallback
        mediaProjection = null
        projectionCallback = null

        if (proj != null) {
            if (cb != null) {
                runCatching { proj.unregisterCallback(cb) }
            }
            runCatching { proj.stop() }
        }

        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        recycleCachedBitmapsLocked()
    }

    private fun ensureBitmap(existing: Bitmap?, width: Int, height: Int): Bitmap {
        if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
            return existing
        }
        existing?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }

    private fun recycleCachedBitmapsLocked() {
        latestFullBitmap?.recycle()
        latestFullBitmap = null
        latestPaddedBitmap?.recycle()
        latestPaddedBitmap = null
        lastLumaSample = null
    }

    private fun resolveDisplayMetrics(): Triple<Int, Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), context.resources.configuration.densityDpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }
    }

    companion object {
        private const val TAG = "ComicLiveTranslate"
        private const val MIN_FRAME_INTERVAL_MS = 65L
        private const val MAX_OCR_WIDTH_PX = 1200
        private const val MAX_OCR_HEIGHT_PX = 2000
    }
}
