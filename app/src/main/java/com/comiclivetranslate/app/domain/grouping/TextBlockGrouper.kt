package com.comiclivetranslate.app.domain.grouping

import com.comiclivetranslate.app.domain.model.SourceLanguage
import kotlin.math.max
import kotlin.math.min

data class RawTextBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val text: String,
    val estimatedLineHeight: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

data class GroupedTextCluster(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val combinedText: String,
    val isVertical: Boolean,
    val estimatedLineHeight: Int,
)

fun interface VisualBarrierChecker {
    fun hasBarrier(a: RawTextBox, b: RawTextBox): Boolean
}

/**
 * Groups nearby OCR text blocks into speech-bubble clusters using median line-height proximity,
 * optional visual barrier detection, strict max bubble size caps (<= 45% reading zone height),
 * hyphenated line-break de-hyphenation ("MISTE-\nRIOSO" -> "MISTERIOSO"), and centered short
 * tail-line capture ("MIMI") while keeping figure-8 double bubbles separated.
 */
object TextBlockGrouper {

    private val WHITESPACE_REGEX = Regex("[\\r\\n\\t\\s]+")
    private val HYPHENATED_LINEBREAK_REGEX = Regex("([\\p{L}])[\\-\u2010\u2011\u2013\u2014]\\s*\\r?\\n\\s*([\\p{L}])")
    private val ORPHAN_LEADING_PUNCT_REGEX = Regex("^(?:[,;:·•\\-_]|\\.(?!\\.\\.))+\\s*")

    fun group(
        boxes: List<RawTextBox>,
        sourceLanguage: SourceLanguage,
        frameWidth: Int,
        frameHeight: Int,
        barrierChecker: VisualBarrierChecker? = null,
    ): List<GroupedTextCluster> {
        val rawValid = boxes.filter { it.text.isNotBlank() && it.width > 4 && it.height > 4 }
        if (rawValid.isEmpty()) return emptyList()
        val valid = if (sourceLanguage == SourceLanguage.JAPANESE) {
            filterJapaneseFurigana(rawValid)
        } else {
            rawValid
        }
        if (valid.isEmpty()) return emptyList()

        val medianLineHeight = computeMedian(valid.map { it.estimatedLineHeight.coerceAtLeast(12) })
        val parent = IntArray(valid.size) { it }

        fun find(x: Int): Int {
            var curr = x
            while (parent[curr] != curr) {
                parent[curr] = parent[parent[curr]]
                curr = parent[curr]
            }
            return curr
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        val maxClusterWidth = (frameWidth * 0.60f).toInt().coerceAtLeast(180)
        val maxClusterHeight = (frameHeight * 0.45f).toInt().coerceAtLeast(120)

        for (i in valid.indices) {
            for (j in i + 1 until valid.size) {
                val a = valid[i]
                val b = valid[j]
                if (shouldMerge(a, b, sourceLanguage, medianLineHeight, maxClusterWidth, maxClusterHeight)) {
                    if (barrierChecker == null || !barrierChecker.hasBarrier(a, b)) {
                        union(i, j)
                    }
                }
            }
        }

        val grouped = LinkedHashMap<Int, MutableList<RawTextBox>>()
        for (i in valid.indices) {
            grouped.getOrPut(find(i)) { mutableListOf() }.add(valid[i])
        }

        return grouped.values.map { cluster ->
            val left = cluster.minOf { it.left }
            val top = cluster.minOf { it.top }
            val right = cluster.maxOf { it.right }
            val bottom = cluster.maxOf { it.bottom }

            val verticalVotes = cluster.count { isVerticalBox(it, sourceLanguage) }
            val isVertical = sourceLanguage == SourceLanguage.JAPANESE &&
                (verticalVotes * 2 >= cluster.size || (bottom - top) > (right - left) * 1.25f)

            val ordered = if (isVertical) {
                cluster.sortedWith(compareByDescending<RawTextBox> { it.centerX }.thenBy { it.top })
            } else {
                cluster.sortedWith(compareBy<RawTextBox> { it.top }.thenBy { it.left })
            }

            val separator = if (sourceLanguage == SourceLanguage.JAPANESE) "" else " "
            val combinedText = normalizeClusterText(
                rawParts = ordered.map { it.text },
                sourceLanguage = sourceLanguage,
                separator = separator,
            )
            val clusterLineHeight = computeMedian(cluster.map { it.estimatedLineHeight.coerceAtLeast(14) })

            GroupedTextCluster(
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                combinedText = combinedText,
                isVertical = isVertical,
                estimatedLineHeight = clusterLineHeight,
            )
        }.filter { it.combinedText.isNotBlank() }
    }

    /**
     * Joins hyphenated line breaks in Latin/Spanish ("ESTE MISTE-\nRIOSO ANUNCIO" -> "ESTE MISTERIOSO ANUNCIO"),
     * strips internal '\n' newlines (which poison ML Kit Translate), joins lines with " " for Korean/Spanish
     * or "" for Japanese, collapses whitespace, and strips orphan leading punctuation.
     */
    fun normalizeClusterText(
        rawParts: List<String>,
        sourceLanguage: SourceLanguage,
        separator: String = if (sourceLanguage == SourceLanguage.JAPANESE) "" else " ",
    ): String {
        if (sourceLanguage.isLatinScript) {
            val joinedLines = rawParts.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
                .joinToString("\n")
            val dehyphenated = HYPHENATED_LINEBREAK_REGEX.replace(joinedLines, "$1$2")
            val flattened = dehyphenated.replace(WHITESPACE_REGEX, " ").trim()
            return flattened.replace(ORPHAN_LEADING_PUNCT_REGEX, "").trim()
        }

        val cleanedParts = rawParts.mapNotNull { part ->
            val flattened = if (sourceLanguage == SourceLanguage.JAPANESE) {
                part.replace(WHITESPACE_REGEX, "")
            } else {
                part.replace(WHITESPACE_REGEX, " ").trim()
            }
            flattened.takeIf { it.isNotBlank() }
        }
        val joined = cleanedParts.joinToString(separator).trim()
        return joined.replace(ORPHAN_LEADING_PUNCT_REGEX, "").trim()
    }

    private fun isVerticalBox(box: RawTextBox, sourceLanguage: SourceLanguage): Boolean {
        return sourceLanguage == SourceLanguage.JAPANESE && box.height > box.width * 1.25f
    }

    private fun shouldMerge(
        a: RawTextBox,
        b: RawTextBox,
        sourceLanguage: SourceLanguage,
        medianLineHeight: Int,
        maxClusterWidth: Int,
        maxClusterHeight: Int,
    ): Boolean {
        val mergedWidth = max(a.right, b.right) - min(a.left, b.left)
        val mergedHeight = max(a.bottom, b.bottom) - min(a.top, b.top)
        if (mergedWidth > maxClusterWidth || mergedHeight > maxClusterHeight) return false

        val pairLineHeight = min(a.estimatedLineHeight, b.estimatedLineHeight)
        val refLineHeight = min(pairLineHeight, medianLineHeight).coerceAtLeast(12)
        val gapX = max(0, max(a.left, b.left) - min(a.right, b.right))
        val gapY = max(0, max(a.top, b.top) - min(a.bottom, b.bottom))

        val verticalPair = isVerticalBox(a, sourceLanguage) || isVerticalBox(b, sourceLanguage)
        if (verticalPair) {
            val maxHorizontalGap = (refLineHeight * 1.25f).toInt()
            val maxVerticalGap = (refLineHeight * 0.9f).toInt()
            return gapX <= maxHorizontalGap && gapY <= maxVerticalGap
        }

        val maxHorizontalGap = (refLineHeight * 0.85f).toInt()
        if (gapX > maxHorizontalGap) return false

        val overlapX = min(a.right, b.right) - max(a.left, b.left)
        val isBottomSingleWordTail = isBottomSingleWordTailPair(a, b, medianLineHeight, overlapX)
        val maxVerticalGap = if (isBottomSingleWordTail) {
            (medianLineHeight * 1.35f).toInt()
        } else {
            // Keep figure-8 connected double bubbles separated
            (refLineHeight * 1.0f).toInt()
        }

        if (gapY > maxVerticalGap) return false
        if (gapY > 0) {
            val minWidth = min(a.width, b.width).coerceAtLeast(1)
            if (overlapX < (minWidth * 0.30f).toInt()) return false
        }
        return true
    }

    /**
     * Captures a single-word closing line at the bottom of a speech bubble (e.g. "OPINIÓN." or "MIMI")
     * that sits horizontally inside the parent block's width span and within 1.35x median line height.
     */
    private fun isBottomSingleWordTailPair(
        a: RawTextBox,
        b: RawTextBox,
        medianLineHeight: Int,
        overlapX: Int,
    ): Boolean {
        val upper = if (a.top <= b.top) a else b
        val lower = if (a.top <= b.top) b else a
        val trimmed = lower.text.trim()
        if (trimmed.length !in 2..16) return false
        if (trimmed.contains(' ') || trimmed.contains('\n')) return false
        if (lower.width >= (upper.width * 0.72f).toInt()) return false
        if (lower.height > (medianLineHeight * 1.65f).toInt()) return false
        val marginTol = (medianLineHeight * 0.5f).toInt()
        val withinParentSpan = lower.left >= upper.left - marginTol && lower.right <= upper.right + marginTol
        return withinParentSpan && overlapX >= (lower.width * 0.65f).toInt()
    }

    private fun computeMedian(values: List<Int>): Int {
        if (values.isEmpty()) return 24
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    /**
     * Filters out narrow micro-furigana (kana-only boxes whose narrow dimension is < 45% of
     * an adjacent Kanji-containing block right beside it) so ruby annotations don't corrupt
     * the main Japanese dialogue sentence.
     */
    private fun filterJapaneseFurigana(boxes: List<RawTextBox>): List<RawTextBox> {
        if (boxes.size <= 1) return boxes
        return boxes.filterIndexed { idx, candidate ->
            if (!isKanaOnly(candidate.text)) return@filterIndexed true
            val candSize = min(candidate.width, candidate.height)
            val isFurigana = boxes.indices.any { otherIdx ->
                if (otherIdx == idx) return@any false
                val other = boxes[otherIdx]
                if (!containsKanji(other.text)) return@any false
                val otherSize = other.estimatedLineHeight.coerceAtLeast(min(other.width, other.height))
                if (candSize >= (otherSize * 0.45f).toInt()) return@any false
                val gapX = max(0, max(candidate.left, other.left) - min(candidate.right, other.right))
                val gapY = max(0, max(candidate.top, other.top) - min(candidate.bottom, other.bottom))
                gapX <= (otherSize * 0.6f).toInt() && gapY <= (otherSize * 0.6f).toInt()
            }
            !isFurigana
        }
    }

    private fun isKanaOnly(text: String): Boolean {
        var hasKana = false
        for (ch in text) {
            if (ch.isWhitespace()) continue
            val isKana = ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF' || ch == '\u30FC'
            if (!isKana) return false
            hasKana = true
        }
        return hasKana
    }

    private fun containsKanji(text: String): Boolean {
        return text.any { it in '\u4E00'..'\u9FFF' }
    }
}
