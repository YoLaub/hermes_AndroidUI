package com.example.hermes.features.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClarifyAnswerTest {
    @Test
    fun `a typed answer is sent trimmed`() {
        assertEquals("Le mardi", clarifyFreeTextAnswer("  Le mardi \n"))
        assertEquals("ligne 1\nligne 2", clarifyFreeTextAnswer("ligne 1\nligne 2"))
    }

    @Test
    fun `an empty or blank answer cannot be sent`() {
        assertNull(clarifyFreeTextAnswer(""))
        assertNull(clarifyFreeTextAnswer("   \n\t"))
    }
}
