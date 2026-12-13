package com.example.hermes.tdah.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionFormTest {
    @Test
    fun addressesMustBeHttpsAndAreTrimmed() {
        val form = ConnectionForm("http://webui", " https://relay.test/ ", "", "")
        assertEquals(setOf(ConnectionForm.Field.WebUi, ConnectionForm.Field.Password), form.errors())
        val ok = ConnectionForm("https://webui.test/", "https://relay.test", " pw ", "  ").validate().getOrThrow()
        assertEquals(Connection("https://webui.test", "https://relay.test", " pw ", null), ok)
    }

    @Test
    fun theTokenIsOptionalAtFirst() {
        assertNull(ConnectionForm("https://w.test", "https://r.test", "pw", "").validate().getOrThrow().tdahToken)
        assertTrue(ConnectionForm("https://w.test", "https://r.test", "pw", "t").validate().isSuccess)
    }
}
