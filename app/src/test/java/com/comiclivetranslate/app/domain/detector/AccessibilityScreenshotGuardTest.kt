package com.comiclivetranslate.app.domain.detector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityScreenshotGuardTest {

    private fun solidFrame(luma: Int): ByteArray =
        ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { luma.toByte() }

    @Test
    fun `enforces at least 350ms throttle between screenshot attempts`() {
        val guard = AccessibilityScreenshotGuard()

        assertEquals(0L, guard.computeWaitMs(1000L))
        guard.recordAttempt(1000L)

        assertEquals(350L, guard.computeWaitMs(1000L))
        assertEquals(150L, guard.computeWaitMs(1200L))
        assertEquals(0L, guard.computeWaitMs(1350L))
        assertEquals(0L, guard.computeWaitMs(1500L))
    }

    @Test
    fun `zero-redundant luma guard skips OCR when diff is under 1_5 percent and runs when changed`() {
        val guard = AccessibilityScreenshotGuard()
        val page1 = solidFrame(100)
        val almostIdentical = page1.copyOf().apply {
            // 20 changed pixels out of 4096 (~0.49% < 1.5%)
            for (i in 0 until 20) this[i] = 240.toByte()
        }
        val page2 = solidFrame(210)

        assertFalse(guard.isRedundantCleanFrame(page1))
        guard.recordCleanFrame(page1)

        assertTrue(guard.isRedundantCleanFrame(almostIdentical))
        assertFalse(guard.isRedundantCleanFrame(page2))
    }

    @Test
    fun `clearLastCleanFrame resets luma baseline without bypassing 350ms throttle`() {
        val guard = AccessibilityScreenshotGuard()
        val page1 = solidFrame(80)

        guard.recordAttempt(2000L)
        guard.recordCleanFrame(page1)
        assertTrue(guard.isRedundantCleanFrame(page1))

        guard.clearLastCleanFrame()
        assertFalse(guard.isRedundantCleanFrame(page1))
        assertEquals(250L, guard.computeWaitMs(2100L))
    }
}
