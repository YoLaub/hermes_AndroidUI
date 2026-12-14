package com.example.hermes.tdah.overview

import com.example.hermes.tdah.data.Item
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Overview list: nothing hidden, abandoned items reachable, each state with its words. */
class SectionsTest {
    private val sunday = LocalDate.of(2026, 12, 13)

    private fun item(title: String, state: String = "open", due: String? = null, reason: String? = null,
                     until: String? = null, kind: String = "task", group: String? = null) =
        Item(id = title, kind = kind, title = title, dueAt = due, state = state, stateReason = reason,
            postponedUntil = until, groupId = group)

    @Test
    fun statesComeInAFixedOrderAndEmptyOnesAreLeftOut() {
        val sections = Sections.of(listOf(item("a", "abandoned"), item("b"), item("c", "postponed")), sunday)
        assertEquals(listOf("À faire", "Reporté", "Abandonné"), sections.map { it.title })
    }

    @Test
    fun openItemsWithADateComeFirstNearestFirst() {
        val open = Sections.of(listOf(item("sans"), item("loin", due = "2026-12-30"), item("proche", due = "2026-12-15")),
            sunday).single()
        assertEquals(listOf("proche", "loin", "sans"), open.rows.map { it.title })
        assertEquals("Mardi 15", open.rows[0].detail)
    }

    @Test
    fun eachStateSaysWhy() {
        val rows = Sections.of(listOf(
            item("r", "postponed", reason = "Pas le moment", until = "2026-12-19"),
            item("p", "postponed"),
            item("x", "abandoned", reason = "Plus utile"),
        ), sunday).flatMap { it.rows }
        assertEquals(listOf("Reporté à samedi 19 · pas le moment", "Reporté", "Raison : plus utile"), rows.map { it.detail })
    }

    @Test
    fun openIdeasHaveTheirOwnSectionRightAfterToDo() {
        val sections = Sections.of(listOf(item("semis", kind = "idea"), item("garage"), item("x", "abandoned"),
            item("vieille idée", "abandoned", kind = "idea")), sunday)
        assertEquals(listOf("À faire", "Idées", "Abandonné"), sections.map { it.title })
        assertEquals(listOf("garage"), sections[0].rows.map { it.title })
        assertEquals(listOf("semis"), sections[1].rows.map { it.title })
        assertEquals(listOf("x", "vieille idée"), sections[2].rows.map { it.title })
    }

    @Test
    fun aGroupedItemSaysItsGroupAfterItsOtherDetail() {
        val groups = mapOf("g1" to "Garage")
        val rows = Sections.of(listOf(item("pneus", due = "2026-12-15", group = "g1"), item("vidange", group = "g1"),
            item("x", "abandoned", reason = "Plus utile", group = "g1"), item("seul"), item("perdu", group = "g9")),
            sunday, groups = groups).flatMap { it.rows }.associate { it.title to it.detail }
        assertEquals("Mardi 15 · Groupe : Garage", rows["pneus"])
        assertEquals("Groupe : Garage", rows["vidange"])
        assertEquals("Raison : plus utile · Groupe : Garage", rows["x"])
        assertEquals(null, rows["seul"])
        assertEquals(null, rows["perdu"])
    }

    @Test
    fun onlineADelegatedItemSaysWhoTakesIt() {
        val section = Sections.of(listOf(item("garage", "delegated").copy(delegatedTo = "Léa")), sunday).single()
        assertEquals("Délégué", section.title)
        assertEquals(listOf("Léa"), section.rows.map { it.detail })
    }

    @Test
    fun offlineADelegatedItemIsOnlyItsLastKnownState() {
        val items = listOf(
            Item(id = "a", kind = "task", title = "Comparer", state = "delegated", delegatedTo = "l’agent"),
            Item(id = "b", kind = "task", title = "Photos", state = "delegated"),
        )
        assertEquals(listOf("l’agent", null), Sections.of(items, sunday).single().rows.map { it.detail })
        assertEquals(listOf("Dernier état connu : confié à l’agent", "Dernier état connu : délégué"),
            Sections.of(items, sunday, offline = true).single().rows.map { it.detail })
    }
}
