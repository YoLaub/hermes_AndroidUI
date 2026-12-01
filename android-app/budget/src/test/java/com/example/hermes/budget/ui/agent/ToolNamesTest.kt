package com.example.hermes.budget.ui.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolNamesTest {
    @Test
    fun hermesPrefixesMcpToolsWithTheServerName() {
        // Seen on a device: the WebUI reports "mcp_budget_budget_add_transaction".
        assertEquals("Ajout d'une opération", ToolNames.label("mcp_budget_budget_add_transaction"))
        assertEquals("Ajout d'une opération", ToolNames.label("budget_add_transaction"))
    }

    @Test
    fun theLongestMatchingToolWins() {
        assertEquals("Import d'un relevé", ToolNames.label("mcp_budget_budget_add_transactions_from_import"))
    }

    @Test
    fun otherToolsKeepTheirName() {
        assertEquals("execute_code", ToolNames.label("execute_code"))
    }
}
