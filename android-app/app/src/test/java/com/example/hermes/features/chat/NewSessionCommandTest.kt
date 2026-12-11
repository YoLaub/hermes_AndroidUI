package com.example.hermes.features.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewSessionCommandTest {
    @Test
    fun `slash new starts a new conversation`() {
        assertTrue(isNewSessionCommand("/new"))
        assertTrue(isNewSessionCommand("  /NEW "))
    }

    @Test
    fun `other text is not the new command`() {
        assertFalse(isNewSessionCommand("/news"))
        assertFalse(isNewSessionCommand("/new session please"))
        assertFalse(isNewSessionCommand("start a /new one"))
        assertFalse(isNewSessionCommand("/restart"))
    }
}
