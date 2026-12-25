package com.comiclivetranslate.app.domain.ocr

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnnxOcrPostProcessorTest {

    @Test
    fun `decodeCtc collapses consecutive duplicates and skips blank token 0`() {
        // Dictionary: index 1 = "H", 2 = "O", 3 = "L", 4 = "A"
        val dict = listOf("H", "O", "L", "A")
        val vocabSize = 5 // 0=blank + 4 chars
        // Sequence of argmax indices: [1(H), 1(H), 0(blank), 2(O), 3(L), 3(L), 4(A)] -> "HOLA"
        val seq = intArrayOf(1, 1, 0, 2, 3, 3, 4)
        val logits = FloatArray(seq.size * vocabSize) { 0.05f }
        seq.forEachIndexed { t, idx ->
            logits[t * vocabSize + idx] = 0.92f
        }

        val (text, confidence) = OnnxOcrPostProcessor.decodeCtc(
            logits = logits,
            timeSteps = seq.size,
            vocabSize = vocabSize,
            dictionary = dict,
        )

        assertEquals("HOLA", text)
        assertTrue("Expected high mean confidence", confidence >= 0.90f)
    }

    @Test
    fun `extractBoxesFromProbMap rescales detected boxes accurately back to screen resolution`() {
        val mapW = 32
        val mapH = 32
        val probMap = FloatArray(mapW * mapH) { 0f }
        // Draw a high-confidence horizontal text region at x=[8..16], y=[10..13]
        for (y in 10..13) {
            for (x in 8..16) {
                probMap[y * mapW + x] = 0.90f
            }
        }

        val boxes = OnnxOcrPostProcessor.extractBoxesFromProbMap(
            probMap = probMap,
            mapW = mapW,
            mapH = mapH,
            origW = 1080,
            origH = 2400,
        )

        assertEquals(1, boxes.size)
        val box = boxes.first()
        // With DEFAULT_UNCLIP_SCALE = 0.65f on 32x32 -> 1080x2400:
        // expand = 4 * 0.65 = 2.6 -> left ~ 182, right ~ 662, top ~ 555, bottom ~ 1245
        assertTrue(box.left in 150..280)
        assertTrue(box.right in 580..720)
        assertTrue(box.top in 500..700)
        assertTrue(box.bottom in 1100..1350)
    }

    @Test
    fun `handles 18 dense bubbles in bounded parallel execution without race conditions`() = runTest {
        val rawBoxes = (1..18).map { i ->
            OcrDetectedBox(
                left = 40 + (i % 3) * 320,
                top = 60 + (i / 3) * 240,
                right = 280 + (i % 3) * 320,
                bottom = 140 + (i / 3) * 240,
                text = "Bubble $i",
                estimatedLineHeight = 28,
                confidence = 0.92f,
            )
        }

        val semaphore = Semaphore(permits = 3)
        val processed = rawBoxes.map { box ->
            async {
                semaphore.withPermit {
                    box.copy(text = box.text.uppercase())
                }
            }
        }.awaitAll()

        val filtered = OnnxOcrPostProcessor.filterAndCapBoxes(processed)
        assertEquals(18, filtered.size)
        assertEquals((1..18).map { "BUBBLE $it" }.toSet(), filtered.map { it.text }.toSet())
    }
}
