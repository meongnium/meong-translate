package com.comiclivetranslate.app.domain.grouping

import com.comiclivetranslate.app.domain.filtering.SpanishTextNormalizer
import com.comiclivetranslate.app.domain.model.SourceLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextBlockGrouperTest {

    @Test
    fun `joins hyphenated Spanish words across line breaks without breaking inline hyphens`() {
        val joined = TextBlockGrouper.normalizeClusterText(
            rawParts = listOf("ESTE MISTE-\nRIOSO ANUNCIO"),
            sourceLanguage = SourceLanguage.SPANISH,
        )
        assertEquals("ESTE MISTERIOSO ANUNCIO", joined)
        assertEquals(
            "Este misterioso anuncio",
            SpanishTextNormalizer.normalizeForTextTranslation(joined),
        )

        val inlineHyphen = TextBlockGrouper.normalizeClusterText(
            rawParts = listOf("Un anti-héroe real"),
            sourceLanguage = SourceLanguage.SPANISH,
        )
        assertEquals("Un anti-héroe real", inlineHyphen)
    }

    @Test
    fun `captures short centered tail line at bottom of speech bubble like MIMI`() {
        val mainBody = RawTextBox(
            left = 100,
            top = 200,
            right = 460,
            bottom = 290,
            text = "LO ÚNICO QUE LOGRAMOS SACAR FUE UNI",
            estimatedLineHeight = 30,
        )
        // Centered short tail word ("MIMI") with vertical gap 34px (~1.13x medianLineHeight 30px)
        val tailWord = RawTextBox(
            left = 230,
            top = 324,
            right = 330,
            bottom = 354,
            text = "MIMI",
            estimatedLineHeight = 30,
        )

        val clusters = TextBlockGrouper.group(
            boxes = listOf(mainBody, tailWord),
            sourceLanguage = SourceLanguage.SPANISH,
            frameWidth = 1080,
            frameHeight = 2400,
            barrierChecker = VisualBarrierChecker { _, _ -> false },
        )

        assertEquals(1, clusters.size)
        assertEquals("LO ÚNICO QUE LOGRAMOS SACAR FUE UNI MIMI", clusters.first().combinedText)
    }

    @Test
    fun `captures single-word closing line at bottom of bubble like OPINION`() {
        val mainBody = RawTextBox(
            left = 100,
            top = 200,
            right = 460,
            bottom = 320,
            text = "NO ME IMPORTA PARA NADA TU",
            estimatedLineHeight = 30,
        )
        // Single-word closing line ("OPINIÓN.") with vertical gap 39px (1.30x medianLineHeight 30px)
        val closingWord = RawTextBox(
            left = 200,
            top = 359,
            right = 360,
            bottom = 389,
            text = "OPINIÓN.",
            estimatedLineHeight = 30,
        )

        val clusters = TextBlockGrouper.group(
            boxes = listOf(mainBody, closingWord),
            sourceLanguage = SourceLanguage.SPANISH,
            frameWidth = 1080,
            frameHeight = 2400,
            barrierChecker = VisualBarrierChecker { _, _ -> false },
        )

        assertEquals(1, clusters.size)
        assertEquals("NO ME IMPORTA PARA NADA TU OPINIÓN.", clusters.first().combinedText)
    }

    @Test
    fun `merges adjacent vertical Japanese manga columns right to left`() {
        val rightColumn = RawTextBox(
            left = 200,
            top = 100,
            right = 230,
            bottom = 260,
            text = "お前",
            estimatedLineHeight = 28,
        )
        val leftColumn = RawTextBox(
            left = 160,
            top = 105,
            right = 190,
            bottom = 255,
            text = "誰だ",
            estimatedLineHeight = 28,
        )

        val clusters = TextBlockGrouper.group(
            boxes = listOf(leftColumn, rightColumn),
            sourceLanguage = SourceLanguage.JAPANESE,
            frameWidth = 1080,
            frameHeight = 2400,
        )

        assertEquals(1, clusters.size)
        assertTrue(clusters.first().isVertical)
        assertEquals("お前誰だ", clusters.first().combinedText)
    }

    @Test
    fun `barrier checker prevents merging dark browser bar with white speech bubble below`() {
        val browserTab = RawTextBox(
            left = 100,
            top = 40,
            right = 340,
            bottom = 72,
            text = "웹툰 보기",
            estimatedLineHeight = 32,
        )
        val comicBubble = RawTextBox(
            left = 110,
            top = 88,
            right = 330,
            bottom = 120,
            text = "안녕!",
            estimatedLineHeight = 32,
        )

        // Without barrier checker they are close enough (16px <= 1.1 * 32) to merge
        val mergedWithoutBarrier = TextBlockGrouper.group(
            boxes = listOf(browserTab, comicBubble),
            sourceLanguage = SourceLanguage.KOREAN,
            frameWidth = 1080,
            frameHeight = 2000,
            barrierChecker = null,
        )
        assertEquals(1, mergedWithoutBarrier.size)

        // With barrier checker reporting a visual barrier (dark bar -> white canvas), merge is forbidden
        val separatedWithBarrier = TextBlockGrouper.group(
            boxes = listOf(browserTab, comicBubble),
            sourceLanguage = SourceLanguage.KOREAN,
            frameWidth = 1080,
            frameHeight = 2000,
            barrierChecker = VisualBarrierChecker { a, b ->
                (a.top < 80 && b.top >= 80) || (b.top < 80 && a.top >= 80)
            },
        )
        assertEquals(2, separatedWithBarrier.size)
    }

    @Test
    fun `strips internal newlines and joins with spaces for Korean and Spanish, no spaces for Japanese`() {
        val koJoined = TextBlockGrouper.normalizeClusterText(
            rawParts = listOf(", 내가\n뭘\n잘못했어?"),
            sourceLanguage = SourceLanguage.KOREAN,
        )
        assertEquals("내가 뭘 잘못했어?", koJoined)

        val esJoined = TextBlockGrouper.normalizeClusterText(
            rawParts = listOf("¿Qué\npasa\naquí?"),
            sourceLanguage = SourceLanguage.SPANISH,
        )
        assertEquals("¿Qué pasa aquí?", esJoined)

        val jpJoined = TextBlockGrouper.normalizeClusterText(
            rawParts = listOf("お前\n誰だ"),
            sourceLanguage = SourceLanguage.JAPANESE,
        )
        assertEquals("お前誰だ", jpJoined)
    }

    @Test
    fun `keeps figure-8 connected Spanish double bubbles separated as two boxes`() {
        val upperBubble = RawTextBox(
            left = 120,
            top = 200,
            right = 380,
            bottom = 260,
            text = "ENTONCES, ¿QUÉ PASA?",
            estimatedLineHeight = 28,
        )
        // 42px vertical gap (> 1.0x lineHeight 28px) in figure-8 double bubble
        val lowerBubble = RawTextBox(
            left = 140,
            top = 302,
            right = 420,
            bottom = 362,
            text = "¿USTEDES TAMBIÉN VINIERON TRAS DE MÍ?",
            estimatedLineHeight = 28,
        )

        val clusters = TextBlockGrouper.group(
            boxes = listOf(upperBubble, lowerBubble),
            sourceLanguage = SourceLanguage.SPANISH,
            frameWidth = 1080,
            frameHeight = 2400,
        )

        assertEquals(2, clusters.size)
    }

    @Test
    fun `keeps distant speech bubbles separate`() {
        val topBubble = RawTextBox(100, 100, 300, 140, "Hola", 24)
        val bottomBubble = RawTextBox(100, 900, 320, 940, "Adios", 24)

        val clusters = TextBlockGrouper.group(
            boxes = listOf(topBubble, bottomBubble),
            sourceLanguage = SourceLanguage.SPANISH,
            frameWidth = 1080,
            frameHeight = 2400,
        )

        assertEquals(2, clusters.size)
    }
}
