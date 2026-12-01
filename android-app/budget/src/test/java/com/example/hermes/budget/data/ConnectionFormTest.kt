package com.example.hermes.budget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionFormTest {

    private fun form(
        webui: String = "https://hermes.example.org",
        relay: String = "https://relay.example.org",
        password: String = "secret",
        token: String = "",
    ) = ConnectionForm(webui, relay, password, token)

    @Test
    fun aValidFormGivesANormalizedConnection() {
        val connection = form(webui = "  https://hermes.example.org/  ", relay = "https://relay.example.org//",
            token = " tok ").validate().getOrThrow()
        assertEquals("https://hermes.example.org", connection.webuiUrl)
        assertEquals("https://relay.example.org", connection.relayUrl)
        assertEquals("tok", connection.budgetToken)
    }

    @Test
    fun addressesMustBeHttps() {
        val errors = form(webui = "http://hermes.example.org", relay = "relay.example.org").errors()
        assertEquals(setOf(ConnectionForm.Field.WebUi, ConnectionForm.Field.Relay), errors)
    }

    @Test
    fun anAddressNeedsAHost() {
        assertEquals(setOf(ConnectionForm.Field.WebUi), form(webui = "https://").errors())
    }

    @Test
    fun thePasswordIsRequiredButNotTrimmed() {
        assertEquals(setOf(ConnectionForm.Field.Password), form(password = "").errors())
        assertEquals(" pw ", form(password = " pw ").validate().getOrThrow().password)
    }

    @Test
    fun theBudgetTokenIsOptionalAtFirstSoTheAgentTabWorksAlone() {
        assertTrue(form(token = "").validate().isSuccess)
        assertEquals(null, form(token = "  ").validate().getOrThrow().budgetToken)
    }
}
