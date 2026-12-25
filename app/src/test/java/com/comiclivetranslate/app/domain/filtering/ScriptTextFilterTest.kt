package com.comiclivetranslate.app.domain.filtering

import com.comiclivetranslate.app.domain.model.SourceLanguage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptTextFilterTest {

    @Test
    fun `korean filter accepts Hangul and rejects English UI, URLs, and clocks`() {
        assertTrue(ScriptTextFilter.shouldTranslate("안녕하세요!", SourceLanguage.KOREAN))
        assertTrue(ScriptTextFilter.shouldTranslate("ㅋㅋㅋ", SourceLanguage.KOREAN))
        assertFalse(ScriptTextFilter.shouldTranslate("Chrome", SourceLanguage.KOREAN))
        assertFalse(ScriptTextFilter.shouldTranslate("https://comic.naver.com/webtoon", SourceLanguage.KOREAN))
        assertFalse(ScriptTextFilter.shouldTranslate("10:48", SourceLanguage.KOREAN))
        assertFalse(ScriptTextFilter.shouldTranslate("00:09", SourceLanguage.KOREAN))
    }

    @Test
    fun `japanese filter accepts Hiragana, Katakana, and Kanji and rejects Latin noise`() {
        assertTrue(ScriptTextFilter.shouldTranslate("お前は誰だ", SourceLanguage.JAPANESE))
        assertTrue(ScriptTextFilter.shouldTranslate("ドキドキ", SourceLanguage.JAPANESE))
        assertTrue(ScriptTextFilter.shouldTranslate("ありがとう", SourceLanguage.JAPANESE))
        assertFalse(ScriptTextFilter.shouldTranslate("Chapter 12", SourceLanguage.JAPANESE))
        assertFalse(ScriptTextFilter.shouldTranslate("www.manga.jp", SourceLanguage.JAPANESE))
        assertFalse(ScriptTextFilter.shouldTranslate("12:30", SourceLanguage.JAPANESE))
    }

    @Test
    fun `spanish filter accepts Spanish dialogue and rejects English VPN or UI text, Korean SFX, URLs, and clocks`() {
        assertTrue(ScriptTextFilter.shouldTranslate("¡Vamos a luchar!", SourceLanguage.SPANISH))
        assertTrue(ScriptTextFilter.shouldTranslate("ENTONCES, ¿QUÉ PASA?", SourceLanguage.SPANISH))
        assertTrue(ScriptTextFilter.shouldTranslate("NO... NO ES ESO...", SourceLanguage.SPANISH))
        assertTrue(ScriptTextFilter.shouldTranslate("¿Español, niño, pingüino?", SourceLanguage.SPANISH))
        // English system / VPN / echoed overlay strings MUST be rejected in Spanish mode
        assertFalse(ScriptTextFilter.shouldTranslate("Connected", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("Your Internet Is Private.", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("Post-quantum encrypted", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("What's wrong?", SourceLanguage.SPANISH))
        // Leftover Korean / Japanese SFX MUST be rejected in Spanish mode
        assertFalse(ScriptTextFilter.shouldTranslate("띠-", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("으아악", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("ドキドキ", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("https://webtoons.com/es", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("www.example.com", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("10:48", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("00:09", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("12345", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("?", SourceLanguage.SPANISH))
    }

    @Test
    fun `rejects vertical edge scanlation watermarks like TEMPLESCANESP_NET and Emplesc anespne`() {
        // Text-pattern watermark rejection even when dots are dropped by OCR
        assertFalse(ScriptTextFilter.shouldTranslate("TEMPLESCANESP.NET", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("Emplesc anespne", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("ASURASCANS", SourceLanguage.SPANISH))
        // Horizontal scanlation promo banners
        assertFalse(ScriptTextFilter.shouldTranslate("LEE ANTES EN : NEXUSSCANLATION.COM", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("Read before N: Meviissranlation com", SourceLanguage.SPANISH))
        assertFalse(ScriptTextFilter.shouldTranslate("LEIA ANTES EM MEUSCAN.NET", SourceLanguage.PORTUGUESE))
        assertFalse(ScriptTextFilter.shouldTranslate("READ FIRST AT OLYMPUSSCANLATION COM", SourceLanguage.SPANISH))

        // Extreme vertical Latin bounding box (height > 2.2 * width) on side margin
        assertFalse(
            ScriptTextFilter.shouldTranslate(
                rawText = "SIDEWATERMARK",
                sourceLanguage = SourceLanguage.SPANISH,
                boxLeft = 10,
                boxTop = 300,
                boxRight = 50,
                boxBottom = 600,
                frameWidth = 1080,
            ),
        )
    }

    @Test
    fun `supports Portuguese, French, and Italian accented dialogue while rejecting English UI`() {
        assertTrue(ScriptTextFilter.shouldTranslate("Não sei o que fazer, você está bem?", SourceLanguage.PORTUGUESE))
        assertTrue(ScriptTextFilter.shouldTranslate("C'est incroyable, où allons-nous ?", SourceLanguage.FRENCH))
        assertTrue(ScriptTextFilter.shouldTranslate("Perché non mi ascolti? Così non va!", SourceLanguage.ITALIAN))

        assertFalse(ScriptTextFilter.shouldTranslate("Your Internet Is Private.", SourceLanguage.PORTUGUESE))
        assertFalse(ScriptTextFilter.shouldTranslate("Connected", SourceLanguage.FRENCH))
        assertFalse(ScriptTextFilter.shouldTranslate("으아악", SourceLanguage.ITALIAN))
    }
}
