package com.comiclivetranslate.app.domain.filtering

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfEchoGuardTest {

    @Test
    fun `rejects exact and near-duplicate English translations recently rendered by overlay`() {
        val recent = listOf(
            "So, what's wrong?",
            "Did you also come after me?",
            "Your Internet Is Private.",
        )

        assertTrue(SelfEchoGuard.isSelfEcho("So, what's wrong?", recent))
        assertTrue(SelfEchoGuard.isSelfEcho("What's wrong?", recent))
        assertTrue(SelfEchoGuard.isSelfEcho("Did You Also Come After Me", recent))
        assertTrue(SelfEchoGuard.isSelfEcho("Your Internet Is Private", recent))
    }

    @Test
    fun `allows genuine new Spanish and Korean comic dialogue`() {
        val recent = listOf("So, what's wrong?", "Did you also come after me?")

        assertFalse(SelfEchoGuard.isSelfEcho("ENTONCES, ¿QUÉ PASA?", recent))
        assertFalse(SelfEchoGuard.isSelfEcho("NO... NO ES ESO...", recent))
        assertFalse(SelfEchoGuard.isSelfEcho("안녕하세요!", recent))
    }
}
