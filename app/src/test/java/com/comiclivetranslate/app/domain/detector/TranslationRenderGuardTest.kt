package com.comiclivetranslate.app.domain.detector

import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationRenderGuardTest {

    @Test
    fun `drops stale translation result when generationId changed mid-flight`() {
        val guard = TranslationRenderGuard()
        val startedGen = guard.currentGeneration()

        // Simulate user scrolling while OCR/translation was running
        guard.invalidate()

        val decision = guard.decide(
            startedGeneration = startedGen,
            isMoving = false,
            isPaused = false,
            isOwnAppForeground = false,
            bubbleCount = 3,
        )
        assertEquals(RenderDecision.DROP_STALE, decision)
    }

    @Test
    fun `clears overlay when OCR returns zero bubbles on empty artwork panel`() {
        val guard = TranslationRenderGuard()
        val startedGen = guard.currentGeneration()

        val decision = guard.decide(
            startedGeneration = startedGen,
            isMoving = false,
            isPaused = false,
            isOwnAppForeground = false,
            bubbleCount = 0,
        )
        assertEquals(RenderDecision.CLEAR_EMPTY, decision)
    }

    @Test
    fun `renders bubbles when generation matches and state is active`() {
        val guard = TranslationRenderGuard()
        val startedGen = guard.currentGeneration()

        val decision = guard.decide(
            startedGeneration = startedGen,
            isMoving = false,
            isPaused = false,
            isOwnAppForeground = false,
            bubbleCount = 2,
        )
        assertEquals(RenderDecision.RENDER_BUBBLES, decision)
    }
}
