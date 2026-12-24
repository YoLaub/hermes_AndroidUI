package com.example.hermes.atelier

import com.example.hermes.atelier.data.Connection
import com.example.hermes.atelier.data.connectionFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionFormTest {
    @Test fun `the address is cleaned and the token trimmed`() =
        assertEquals(Connection("https://relay.example", "abc"), connectionFrom(" https://relay.example/ ", " abc\n"))

    @Test fun `only https goes over the network`() {
        for (url in listOf("http://relay.example", "relay.example", "https://", "", "ftp://x", "http://localhost.evil.example"))
            assertNull(url, connectionFrom(url, "abc"))
    }

    @Test fun `the phone itself may be plain, for tests over USB`() =
        assertEquals(Connection("http://localhost:8765", "abc"), connectionFrom("http://localhost:8765", "abc"))

    @Test fun `a token is needed and holds no space`() {
        assertNull(connectionFrom("https://relay.example", "  "))
        assertNull(connectionFrom("https://relay.example", "a b"))
    }
}
