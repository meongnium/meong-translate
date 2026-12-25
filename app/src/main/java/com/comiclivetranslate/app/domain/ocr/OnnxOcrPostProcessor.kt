package com.comiclivetranslate.app.domain.ocr

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin PP-OCRv5 post-processor (zero OpenCV / Android stubs, 100% JVM unit-testable):
 * - DBNet probability map -> 4-connected BFS component extraction -> unclip -> screen coordinate scaling.
 * - CTC greedy decoder (blank token 0 skip + consecutive duplicate collapse + mean confidence).
 * - Dense-panel noise & 24-bubble cap guard.
 */
object OnnxOcrPostProcessor {

    const val DEFAULT_MAX_BUBBLES_PER_FRAME: Int = 24
    const val DEFAULT_MIN_BOX_HEIGHT_PX: Int = 12
    const val DEFAULT_MIN_CONFIDENCE: Float = 0.45f
    const val DEFAULT_UNCLIP_SCALE: Float = 0.65f

    /**
     * Greedy CTC decoding over flattened [timeSteps x vocabSize] probabilities/logits.
     * Index 0 is the CTC blank token; indices 1..dictionary.size map to dictionary[idx - 1].
     */
    fun decodeCtc(
        logits: FloatArray,
        timeSteps: Int,
        vocabSize: Int,
        dictionary: List<String>,
    ): Pair<String, Float> {
        if (timeSteps <= 0 || vocabSize <= 1 || logits.size < timeSteps * vocabSize) {
            return "" to 0f
        }

        val sb = StringBuilder(timeSteps)
        var prevIdx = 0
        var confSum = 0f
        var confCount = 0

        for (t in 0 until timeSteps) {
            val base = t * vocabSize
            var bestIdx = 0
            var bestVal = logits[base]
            for (v in 1 until vocabSize) {
                val value = logits[base + v]
                if (value > bestVal) {
                    bestVal = value
                    bestIdx = v
                }
            }

            if (bestIdx != 0 && bestIdx != prevIdx) {
                val dictIdx = bestIdx - 1
                if (dictIdx in dictionary.indices) {
                    sb.append(dictionary[dictIdx])
                    confSum += bestVal.coerceIn(0f, 1f)
                    confCount++
                }
            }
            prevIdx = bestIdx
        }

        val meanConf = if (confCount > 0) confSum / confCount else 0f
        return sb.toString().trim() to meanConf
    }

    /**
     * Extracts text-line bounding boxes from a DBNet probability map [mapW x mapH] and
     * scales coordinates accurately back to [origW x origH].
     */
    fun extractBoxesFromProbMap(
        probMap: FloatArray,
        mapW: Int,
        mapH: Int,
        origW: Int,
        origH: Int,
        pixelThreshold: Float = 0.30f,
        boxThreshold: Float = 0.55f,
        unclipScale: Float = DEFAULT_UNCLIP_SCALE,
        minComponentPixels: Int = 6,
    ): List<OcrDetectedBox> {
        if (mapW <= 0 || mapH <= 0 || origW <= 0 || origH <= 0 || probMap.size < mapW * mapH) {
            return emptyList()
        }

        val visited = BooleanArray(mapW * mapH)
        val queue = IntArray(mapW * mapH)
        val scaleX = origW.toFloat() / mapW.toFloat()
        val scaleY = origH.toFloat() / mapH.toFloat()
        val results = ArrayList<OcrDetectedBox>(16)

        for (y in 0 until mapH) {
            val rowOffset = y * mapW
            for (x in 0 until mapW) {
                val startIdx = rowOffset + x
                if (visited[startIdx] || probMap[startIdx] < pixelThreshold) continue

                var head = 0
                var tail = 0
                queue[tail++] = startIdx
                visited[startIdx] = true

                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var count = 0
                var probSum = 0f

                while (head < tail) {
                    val idx = queue[head++]
                    val cx = idx % mapW
                    val cy = idx / mapW
                    count++
                    probSum += probMap[idx]
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy

                    if (cx + 1 < mapW) {
                        val n = idx + 1
                        if (!visited[n] && probMap[n] >= pixelThreshold) {
                            visited[n] = true
                            queue[tail++] = n
                        }
                    }
                    if (cx - 1 >= 0) {
                        val n = idx - 1
                        if (!visited[n] && probMap[n] >= pixelThreshold) {
                            visited[n] = true
                            queue[tail++] = n
                        }
                    }
                    if (cy + 1 < mapH) {
                        val n = idx + mapW
                        if (!visited[n] && probMap[n] >= pixelThreshold) {
                            visited[n] = true
                            queue[tail++] = n
                        }
                    }
                    if (cy - 1 >= 0) {
                        val n = idx - mapW
                        if (!visited[n] && probMap[n] >= pixelThreshold) {
                            visited[n] = true
                            queue[tail++] = n
                        }
                    }
                }

                if (count < minComponentPixels) continue
                val meanScore = probSum / count
                if (meanScore < boxThreshold) continue

                val bw = (maxX - minX + 1)
                val bh = (maxY - minY + 1)
                val expand = (min(bw, bh) * unclipScale).coerceAtLeast(1f)

                val left = ((minX - expand) * scaleX).roundToInt().coerceIn(0, origW - 1)
                val top = ((minY - expand) * scaleY).roundToInt().coerceIn(0, origH - 1)
                val right = ((maxX + 1 + expand) * scaleX).roundToInt().coerceIn(left + 1, origW)
                val bottom = ((maxY + 1 + expand) * scaleY).roundToInt().coerceIn(top + 1, origH)
                val estLineH = min(right - left, bottom - top).coerceAtLeast(14)

                results.add(
                    OcrDetectedBox(
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        text = "",
                        estimatedLineHeight = estLineH,
                        confidence = meanScore.coerceIn(0f, 1f),
                    ),
                )
            }
        }

        return results.sortedWith(compareBy<OcrDetectedBox> { it.top }.thenBy { it.left })
    }

    /**
     * Filters out micro-noise boxes and low-confidence artifacts, and caps dense panels to
     * [maxCount] prioritized by bubble area then reading order so 20+ bubble pages stay smooth.
     */
    fun filterAndCapBoxes(
        boxes: List<OcrDetectedBox>,
        maxCount: Int = DEFAULT_MAX_BUBBLES_PER_FRAME,
        minHeightPx: Int = DEFAULT_MIN_BOX_HEIGHT_PX,
        minConfidence: Float = DEFAULT_MIN_CONFIDENCE,
    ): List<OcrDetectedBox> {
        val cleaned = boxes.filter { box ->
            box.text.isNotBlank() &&
                max(box.width, box.height) >= minHeightPx &&
                min(box.width, box.height) >= (minHeightPx / 2).coerceAtLeast(6) &&
                box.confidence >= minConfidence
        }
        if (cleaned.size <= maxCount) return cleaned
        return cleaned
            .sortedByDescending { it.width.toLong() * it.height.toLong() }
            .take(maxCount)
            .sortedWith(compareBy<OcrDetectedBox> { it.top }.thenBy { it.left })
    }
}
