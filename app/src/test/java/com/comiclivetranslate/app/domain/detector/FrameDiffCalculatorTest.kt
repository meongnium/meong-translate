package com.comiclivetranslate.app.domain.detector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameDiffCalculatorTest {

    @Test
    fun `identical frames produce zero changed fraction`() {
        val frameA = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { 100.toByte() }
        val frameB = frameA.copyOf()

        val fraction = FrameDiffCalculator.computeChangedPixelFraction(frameA, frameB)
        assertEquals(0f, fraction, 0.0001f)
        assertFalse(FrameDiffCalculator.isDifferent(frameA, frameB))
    }

    @Test
    fun `status bar timer changes inside top exclusion zone are ignored`() {
        val frameA = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { 50.toByte() }
        val frameB = frameA.copyOf()

        // Mutate top 5 rows (~7.8% of screen, simulating ticking MediaProjection red timer in status bar)
        for (sy in 0 until 5) {
            for (sx in 0 until FrameDiffCalculator.SAMPLE_SIZE) {
                frameB[sy * FrameDiffCalculator.SAMPLE_SIZE + sx] = 240.toByte()
            }
        }

        val statusBarZone = NormalizedRect(left = 0f, top = 0f, right = 1f, bottom = 0.08f)
        val diff = FrameDiffCalculator.computeChangedPixelFraction(
            previous = frameA,
            current = frameB,
            exclusionZones = listOf(statusBarZone),
        )
        assertEquals(0f, diff, 0.0001f)
        assertFalse(FrameDiffCalculator.isDifferent(frameA, frameB, exclusionZones = listOf(statusBarZone)))
    }

    @Test
    fun `floating control pill animation inside exclusion zone is ignored`() {
        val frameA = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { 40.toByte() }
        val frameB = frameA.copyOf()

        // Mutate pill area on right edge (sx 48..63, sy 16..24)
        for (sy in 16 until 24) {
            for (sx in 48 until 64) {
                frameB[sy * FrameDiffCalculator.SAMPLE_SIZE + sx] = 230.toByte()
            }
        }

        val pillZone = NormalizedRect(left = 0.72f, top = 0.24f, right = 1.0f, bottom = 0.40f)
        assertFalse(FrameDiffCalculator.isDifferent(frameA, frameB, exclusionZones = listOf(pillZone)))
    }

    @Test
    fun `scroll inside active reading zone is detected even with exclusion zones`() {
        val frameA = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { 30.toByte() }
        val frameB = frameA.copyOf()

        // Mutate middle comic panel rows (sy 20..40)
        for (sy in 20 until 40) {
            for (sx in 0 until FrameDiffCalculator.SAMPLE_SIZE) {
                frameB[sy * FrameDiffCalculator.SAMPLE_SIZE + sx] = 210.toByte()
            }
        }

        val zones = listOf(
            NormalizedRect(0f, 0f, 1f, 0.08f),
            NormalizedRect(0f, 0.92f, 1f, 1f),
        )
        assertTrue(FrameDiffCalculator.isDifferent(frameA, frameB, exclusionZones = zones))
    }

    @Test
    fun `detects FLAG_SECURE pure black screen inside reading zone even when status bar is bright`() {
        val sample = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { 0 }
        // Make top 4 rows (status bar) bright white
        for (sy in 0 until 4) {
            for (sx in 0 until FrameDiffCalculator.SAMPLE_SIZE) {
                sample[sy * FrameDiffCalculator.SAMPLE_SIZE + sx] = 240.toByte()
            }
        }
        val statusBarZone = NormalizedRect(0f, 0f, 1f, 0.08f)
        assertTrue(FrameDiffCalculator.isBlackSecureScreen(sample, listOf(statusBarZone)))

        // Normal dark comic panel (luma = 18, not pure 0) must NOT be flagged as FLAG_SECURE
        val darkPanel = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { 18.toByte() }
        assertFalse(FrameDiffCalculator.isBlackSecureScreen(darkPanel, listOf(statusBarZone)))
    }

    @Test
    fun `unsigned byte luma values above 127 are compared accurately`() {
        val frameA = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { 250.toByte() }
        val frameB = ByteArray(FrameDiffCalculator.SAMPLE_BYTE_COUNT) { 245.toByte() }

        assertFalse(FrameDiffCalculator.isDifferent(frameA, frameB))
    }
}
