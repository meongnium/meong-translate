package com.comiclivetranslate.app.domain.detector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenStabilityTrackerTest {

    private fun solidFrame(luma: Int): ByteArray =
        ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { luma.toByte() }

    private fun frameWithChangedPixels(base: ByteArray, count: Int, newLuma: Int = 220): ByteArray {
        val copy = base.copyOf()
        for (i in 0 until count.coerceAtMost(copy.size)) {
            copy[i] = newLuma.toByte()
        }
        return copy
    }

    @Test
    fun `default 400ms settle delay triggers translate cleanly`() {
        val tracker = ScreenStabilityTracker()
        assertEquals(400L, tracker.settleDelayMs)
        val page1 = solidFrame(40)

        assertEquals(TrackerAction.NONE, tracker.onFrameSample(page1, 0L).action)
        assertEquals(TrackerAction.NONE, tracker.onFrameSample(page1, 200L).action)
        assertEquals(TrackerAction.TRANSLATE, tracker.onFrameSample(page1, 400L).action)
        assertEquals(TrackerAction.NONE, tracker.onFrameSample(page1, 600L).action)
    }

    @Test
    fun `post-overlay baseline stays in TRANSLATED_IDLE under minor jitter with zero rescan loop`() {
        val tracker = ScreenStabilityTracker(initialSettleDelayMs = 400L)
        val page1 = solidFrame(40)
        val page1WithOverlay = solidFrame(90)
        // 70 changed pixels out of 4096 (~1.7% < 2.2% idle threshold)
        val minorJitter = frameWithChangedPixels(page1WithOverlay, 70)

        tracker.onFrameSample(page1, 0L)
        assertEquals(TrackerAction.TRANSLATE, tracker.onFrameSample(page1, 400L).action)
        tracker.onTranslationRendered(page1WithOverlay)

        val step1 = tracker.onFrameSample(minorJitter, 500L)
        assertEquals(TrackerAction.NONE, step1.action)
        assertEquals(StabilityPhase.TRANSLATED_IDLE, step1.phase)

        val step2 = tracker.onFrameSample(minorJitter, 1500L)
        assertEquals(TrackerAction.NONE, step2.action)
        assertEquals(StabilityPhase.TRANSLATED_IDLE, step2.phase)
        assertFalse(tracker.isReadyToTranslate(minorJitter))
    }

    @Test
    fun `instant hide triggers immediately when over 2_2 percent pixels move after translation`() {
        val tracker = ScreenStabilityTracker(initialSettleDelayMs = 400L)
        val page1 = solidFrame(40)
        val page1WithOverlay = solidFrame(90)
        // 120 changed pixels out of 4096 (~2.9% >= 2.2% idle threshold)
        val realScroll = frameWithChangedPixels(page1WithOverlay, 120)

        tracker.onFrameSample(page1, 0L)
        assertEquals(TrackerAction.TRANSLATE, tracker.onFrameSample(page1, 400L).action)
        tracker.onTranslationRendered(page1WithOverlay)

        val moveStep = tracker.onFrameSample(realScroll, 500L)
        assertEquals(TrackerAction.HIDE_OVERLAY, moveStep.action)
        assertEquals(StabilityPhase.MOVING, moveStep.phase)
    }

    @Test
    fun `clearUntilNextScroll holds auto-scan idle until genuine scroll occurs`() {
        val tracker = ScreenStabilityTracker(initialSettleDelayMs = 400L)
        val page1 = solidFrame(50)
        val page2 = solidFrame(180)

        tracker.onFrameSample(page1, 0L)
        assertEquals(TrackerAction.TRANSLATE, tracker.onFrameSample(page1, 400L).action)
        tracker.onTranslationRendered(page1)

        // User taps Clear button
        tracker.clearUntilNextScroll(page1)

        // Screen stays still past settle delay -> must NOT re-scan!
        val stillStep = tracker.onFrameSample(page1, 1000L)
        assertEquals(TrackerAction.NONE, stillStep.action)
        assertEquals(StabilityPhase.TRANSLATED_IDLE, stillStep.phase)
        assertFalse(tracker.isReadyToTranslate(page1))

        // User scrolls to page 2 -> resumes scanning after settle
        val moveStep = tracker.onFrameSample(page2, 1200L)
        assertEquals(StabilityPhase.MOVING, moveStep.phase)
        val settledStep = tracker.onFrameSample(page2, 1650L)
        assertEquals(TrackerAction.TRANSLATE, settledStep.action)
    }

    @Test
    fun `onEmptyPanelSettled keeps empty artwork panel idle without rescan`() {
        val tracker = ScreenStabilityTracker(initialSettleDelayMs = 400L)
        val artwork = solidFrame(120)

        tracker.onFrameSample(artwork, 0L)
        assertEquals(TrackerAction.TRANSLATE, tracker.onFrameSample(artwork, 400L).action)
        tracker.onEmptyPanelSettled(artwork)

        val next = tracker.onFrameSample(artwork, 1200L)
        assertEquals(TrackerAction.NONE, next.action)
        assertEquals(StabilityPhase.TRANSLATED_IDLE, next.phase)
        assertFalse(tracker.isReadyToTranslate(artwork))
    }

    @Test
    fun `event-driven isReadyToTranslate returns true once after settle and false on duplicate`() {
        val tracker = ScreenStabilityTracker(initialSettleDelayMs = 400L)
        val page1 = solidFrame(60)

        tracker.onFrameSample(page1, 0L)
        assertTrue(tracker.isReadyToTranslate(page1))
        tracker.onTranslationRendered(page1)
        assertFalse(tracker.isReadyToTranslate(page1))
    }

    @Test
    fun `force translate bypasses debounce and cleared state immediately`() {
        val tracker = ScreenStabilityTracker(initialSettleDelayMs = 1000L)
        val page = solidFrame(70)

        tracker.onFrameSample(page, 0L)
        tracker.clearUntilNextScroll(page)
        tracker.requestForceTranslate()

        val step = tracker.onFrameSample(page, 100L)
        assertEquals(TrackerAction.TRANSLATE, step.action)
    }
}
