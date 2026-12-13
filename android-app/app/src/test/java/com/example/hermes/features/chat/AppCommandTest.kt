package com.example.hermes.features.chat

import com.example.hermes.core.model.CommandInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppCommandTest {
    private val known = listOf("new", "/undo", "/retry", "/stop", "/title", "/compress", "/usage", "/model").map { CommandInfo(name = it, description = "") }

    @Test
    fun `commands the app runs are recognised`() {
        assertEquals(AppCommand.Stop, appCommandOf("/stop", known))
        assertEquals(AppCommand.Undo, appCommandOf(" /UNDO ", known))
        assertEquals(AppCommand.Retry, appCommandOf("/retry", known))
        assertEquals(AppCommand.Title("Prospects Morbihan"), appCommandOf("/title Prospects Morbihan", known))
    }

    @Test
    fun `a title needs a name`() {
        assertEquals(AppCommand.Unsupported("title"), appCommandOf("/title", known))
    }

    @Test
    fun `a known command the app cannot run is refused instead of reaching the agent`() {
        assertEquals(AppCommand.Unsupported("compress"), appCommandOf("/compress the start", known))
        assertEquals(AppCommand.Unsupported("usage"), appCommandOf("/usage", known))
    }

    @Test
    fun `ordinary text and unknown slashes go to the agent as before`() {
        assertNull(appCommandOf("undo the last change", known))
        assertNull(appCommandOf("/home/yoann/notes.md is the file", known))
        assertNull(appCommandOf("/prospection-skill", known))
    }

    @Test
    fun `suggestions only offer what the app can run`() {
        val offered = commandsTheAppRuns(known + CommandInfo(name = "/goal", description = "") + CommandInfo(name = "/restart", description = ""))
        assertEquals(listOf("/new", "/undo", "/retry", "/stop", "/title", "/goal", "/restart"), offered.map { it.name })
    }

    @Test
    fun `a command listed by the server and by the app is offered once, with its slash`() {
        val both = listOf(CommandInfo(name = "goal", description = "server"), CommandInfo(name = "/goal", description = "app"))
        assertEquals(listOf("/goal"), commandsTheAppRuns(both).map { it.name })
    }
}
