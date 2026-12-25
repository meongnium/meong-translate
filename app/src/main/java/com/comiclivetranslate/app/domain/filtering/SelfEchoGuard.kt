package com.comiclivetranslate.app.domain.filtering

/**
 * Prevents the self-capture feedback loop by rejecting OCR text that matches or strongly
 * overlaps with English translations recently rendered by our own overlay.
 */
object SelfEchoGuard {

    private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    fun isSelfEcho(
        ocrText: String,
        recentlyRenderedEnglish: Collection<String>,
    ): Boolean {
        if (recentlyRenderedEnglish.isEmpty()) return false
        val candidate = normalize(ocrText)
        if (candidate.length < 3) return false
        val candidateTokens = candidate.split(' ').filter { it.length >= 2 }.toSet()

        for (rendered in recentlyRenderedEnglish) {
            val target = normalize(rendered)
            if (target.length < 3) continue

            if (candidate == target) return true
            if (candidate.length >= 6 && (target.contains(candidate) || candidate.contains(target))) {
                return true
            }

            if (candidateTokens.isNotEmpty()) {
                val targetTokens = target.split(' ').filter { it.length >= 2 }.toSet()
                if (targetTokens.isNotEmpty()) {
                    val intersection = candidateTokens.intersect(targetTokens).size
                    val minSize = minOf(candidateTokens.size, targetTokens.size)
                    if (intersection.toFloat() / minSize.toFloat() >= 0.65f) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun normalize(text: String): String {
        return text.lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }
}
