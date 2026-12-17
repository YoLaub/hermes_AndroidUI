package com.example.hermes.tdah.project

import com.example.hermes.tdah.data.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Screen 10 (mock-up `Idee-jardinage`): the idea sheet, five labelled fields, exploring commits to nothing. */
class IdeaSheetTest {
    private val garden = Project(id = "p1", title = "App de jardinage", kind = "idea",
        interest = "Suivre mes semis.", benefits = "Moins d’oublis.", constraints = "Peu de temps.",
        unknowns = "Quelles plantes ?", firstAction = "Lister cinq plantes.")

    @Test
    fun theSheetShowsTheFiveFieldsInTheMockUpOrderWithTheirFrenchLabels() {
        val sheet = IdeaSheet.of(garden)
        assertEquals("App de jardinage", sheet.title)
        assertEquals(listOf("Intérêt", "Bénéfices", "Contraintes", "Inconnues", "Première action"),
            sheet.fields.map { it.label })
        assertEquals(listOf("Suivre mes semis.", "Moins d’oublis.", "Peu de temps.", "Quelles plantes ?",
            "Lister cinq plantes."), sheet.fields.map { it.text })
        assertTrue(sheet.fields.all { it.explored })
    }

    @Test
    fun anEmptyFieldStaysOnTheSheetAsNotYetExplored() {
        val sheet = IdeaSheet.of(garden.copy(benefits = "", unknowns = "   "))
        assertEquals(5, sheet.fields.size)
        val benefits = sheet.fields[1]
        assertFalse(benefits.explored)
        assertEquals(IdeaSheet.NOT_EXPLORED, benefits.text)
        assertFalse(sheet.fields[3].explored)
        assertEquals(IdeaSheet.NOT_EXPLORED, sheet.fields[3].text)
    }

    @Test
    fun theSheetSaysExploringCommitsToNothingInTheMockUpWords() {
        assertEquals("Explorer n’engage à rien", IdeaSheet.of(garden).promise)
    }

    @Test
    fun theNotExploredWordingIsShortAndDoesNotBlame() {
        assertEquals("Pas encore exploré.", IdeaSheet.NOT_EXPLORED)
    }

    @Test
    fun eachMapBranchPointsToItsFieldOfTheSheet() {
        assertEquals(listOf(0, 1, 2, 3, 4),
            listOf("interest", "benefits", "constraints", "unknowns", "first_action").map { IdeaSheet.fieldOf(it) })
        assertEquals(null, IdeaSheet.fieldOf("other"))
    }
}
