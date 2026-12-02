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

    @Test
    fun everyToolMarioHasOnTheRelayHasALabel() {
        // Mirrors the relay's budget_tools.TOOLS (budget_confirm is app-only).
        val relayTools = listOf("upsert_account", "add_transaction", "update_transaction",
            "add_transactions_from_import", "create_category", "update_category", "merge_categories",
            "delete_category", "reclassify", "upsert_recurring", "upsert_goal", "add_category_rule", "undo",
            "list_categories", "list_accounts", "query_transactions", "get_forecast").map { "mcp_budget_budget_$it" }
        assertEquals(emptyList<String>(), relayTools.filter { ToolNames.label(it) == it })
    }
}
