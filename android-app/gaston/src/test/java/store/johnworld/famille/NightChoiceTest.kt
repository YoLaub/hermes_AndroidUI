package store.johnworld.famille

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightChoiceTest {
    private var kept: Boolean? = null

    private fun opened() = NightChoice(kept) { kept = it }

    @Test
    fun `follows the phone until the parent chooses`() {
        assertTrue(isNight(opened().chosen.value, phone = true))
        assertFalse(isNight(opened().chosen.value, phone = false))
    }

    @Test
    fun `the choice wins over the phone and is found again when the app reopens`() {
        opened().choose(true)
        assertEquals(true, kept)
        assertTrue(isNight(opened().chosen.value, phone = false))

        opened().choose(false)
        assertFalse(isNight(opened().chosen.value, phone = true))
    }

    @Test
    fun `a choice shows at once`() {
        val choice = opened()
        choice.choose(true)
        assertEquals(true, choice.chosen.value)
    }
}
