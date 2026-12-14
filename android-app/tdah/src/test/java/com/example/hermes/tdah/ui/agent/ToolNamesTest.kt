package com.example.hermes.tdah.ui.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolNamesTest {
    @Test
    fun aDropStoredInOneCallHasItsOwnLabelEvenWithTheHermesPrefix() {
        assertEquals("Dépôt trié", ToolNames.label("tdah_add_capture_with_items"))
        assertEquals("Dépôt trié", ToolNames.label("mcp_tdah_tdah_add_capture_with_items"))
        assertEquals("Dépôt enregistré", ToolNames.label("mcp_tdah_tdah_add_capture"))
    }

    @Test
    fun theGroupToolsReadAsWords() {
        assertEquals("Regroupement", ToolNames.label("mcp_tdah_tdah_group_items"))
        assertEquals("Lecture des groupes", ToolNames.label("mcp_tdah_tdah_list_groups"))
    }
}
