package com.example.hermes.atelier

import com.example.hermes.atelier.data.Outbox
import com.example.hermes.atelier.data.PendingIdea
import com.example.hermes.atelier.data.StoryApi
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** An idea dropped without the network stays on the phone and leaves later, once (spec §6, scenario 5). */
class OutboxTest {
    private var saved: String? = null
    private val outbox = Outbox({ saved }, { saved = it })
    private val a = PendingIdea("1", "une idée", "text")
    private val b = PendingIdea("2", "une autre", "voice")

    @Test fun `ideas survive a restart in their order`() = runTest {
        outbox.add(a); outbox.add(b)
        assertEquals(listOf(a, b), Outbox({ saved }, { saved = it }).all())
    }

    @Test fun `what was sent leaves, what was not stays`() = runTest {
        outbox.add(a); outbox.add(b)
        val failure = runCatching { outbox.flush { if (it == b) throw IOException("down") } }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(listOf(b), outbox.all())
        outbox.flush { }
        assertEquals(emptyList<PendingIdea>(), outbox.all())
    }

    @Test fun `an idea the relay refuses never blocks the others and is not lost`() = runTest {
        outbox.add(a); outbox.add(b)
        val sent = mutableListOf<PendingIdea>()
        outbox.flush { if (it == a) throw StoryApi.Refused("INVALID_ARGUMENTS", 400) else sent += it }
        assertEquals(listOf(b), sent)
        assertEquals(listOf(a), outbox.all())
    }

    @Test fun `an unreadable file is not overwritten`() = runTest {
        saved = "{broken"
        assertThrows(Exception::class.java) { runTest { outbox.add(a) } }
        assertEquals("{broken", saved)
    }
}
