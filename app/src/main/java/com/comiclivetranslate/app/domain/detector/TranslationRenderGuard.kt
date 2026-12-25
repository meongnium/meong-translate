package com.comiclivetranslate.app.domain.detector

import java.util.concurrent.atomic.AtomicLong

enum class RenderDecision {
    RENDER_BUBBLES,
    CLEAR_EMPTY,
    DROP_STALE,
}

/**
 * Prevents stale in-flight OCR/translation jobs from rendering old bubbles onto a newly
 * scrolled or empty artwork panel.
 */
class TranslationRenderGuard {

    private val generation = AtomicLong(0L)

    fun currentGeneration(): Long = generation.get()

    fun invalidate(): Long = generation.incrementAndGet()

    fun decide(
        startedGeneration: Long,
        isMoving: Boolean,
        isPaused: Boolean,
        isOwnAppForeground: Boolean,
        bubbleCount: Int,
    ): RenderDecision {
        if (startedGeneration != generation.get() || isMoving || isPaused || isOwnAppForeground) {
            return RenderDecision.DROP_STALE
        }
        return if (bubbleCount <= 0) {
            RenderDecision.CLEAR_EMPTY
        } else {
            RenderDecision.RENDER_BUBBLES
        }
    }
}
