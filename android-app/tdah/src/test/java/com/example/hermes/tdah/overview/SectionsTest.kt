package com.example.hermes.tdah.overview

import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.offline.PendingCapture
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
            sunday).single { it.state == "open" }
        assertEquals(listOf("proche", "loin", "sans"), open.rows.map { it.title })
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
            sunday, groups = groups).filter { it.pill }.flatMap { it.rows }.associate { it.title to it.detail }
        assertEquals("Groupe : Garage", rows["pneus"])
        assertEquals("Groupe : Garage", rows["vidange"])
        assertEquals("Raison : plus utile · Groupe : Garage", rows["x"])
        assertEquals(null, rows["seul"])
        assertEquals("Lundi 1 févr. · Groupe : Garage",
            Sections.of((1..5).map { item("p$it", due = "2026-12-${15 + it}") } +
                item("loin", due = "2027-02-01", group = "g1"), sunday, groups = groups)
                .single { it.state == "open" }.rows.single { it.title == "loin" }.detail)
        assertEquals(null, rows["perdu"])
    }

    @Test
    fun onlineADelegatedItemSaysWhoTakesIt() {
        val section = Sections.of(listOf(item("garage", "delegated").copy(delegatedTo = "Léa")), sunday).single()
        assertEquals("Délégué", section.title)
        // #65 W4, mock-up « Vue d’ensemble »: a sentence (« Confié hier »), not a bare name.
        assertEquals(listOf("Confié à Léa"), section.rows.map { it.detail })
    }

    @Test
    fun offlineADelegatedItemIsOnlyItsLastKnownState() {
        val items = listOf(
            Item(id = "a", kind = "task", title = "Comparer", state = "delegated", delegatedTo = "l’agent"),
            Item(id = "b", kind = "task", title = "Photos", state = "delegated"),
        )
        assertEquals(listOf("Confié à l’agent", null), Sections.of(items, sunday).single().rows.map { it.detail })
        assertEquals(listOf("Dernier état connu : confié à l’agent", "Dernier état connu : délégué"),
            Sections.of(items, sunday, offline = true).single().rows.map { it.detail })
    }

    @Test
    fun nearDeadlinesComeFirstAsTheFiveNearestOpenDatedItemsLateOnesFirst() {
        val items = listOf(item("sans"), item("retard", due = "2026-12-10"), item("a", due = "2026-12-17"),
            item("b", due = "2026-12-18"), item("c", due = "2026-12-20"), item("d", due = "2026-12-24"),
            item("e", due = "2027-01-05"), item("fait", "done", due = "2026-12-14"),
            item("idée", kind = "idea", due = "2026-12-16"))
        val first = Sections.of(items, sunday).first()
        assertEquals(Sections.DEADLINES, first.state)
        assertEquals("Échéances proches", first.title)
        assertFalse(first.pill)
        assertEquals(listOf("retard", "idée", "a", "b", "c"), first.rows.map { it.title })
        assertEquals(listOf("Jeudi 10", "Mercredi 16", "Jeudi 17", "Vendredi 18", "Dimanche 20"), first.rows.map { it.day })
    }

    @Test
    fun aToDoRowListedInNearDeadlinesDropsItsDateOthersKeepIt() {
        val items = listOf(item("proche", due = "2026-12-15"), item("floue").copy(dueUncertainFlag = 1)) +
            (1..5).map { item("p$it", due = "2026-12-${15 + it}") } + item("loin", due = "2027-02-01")
        val toDo = Sections.of(items, sunday).single { it.state == "open" }.rows.associate { it.title to it.detail }
        assertEquals(null, toDo["proche"])
        assertEquals(null, toDo["p4"])
        assertEquals("Lundi 1 févr.", toDo["loin"])
        assertEquals("Date incertaine", toDo["floue"])
    }

    @Test
    fun noNearDeadlinesSectionWithoutADatedOpenItem() {
        assertEquals(listOf("À faire"), Sections.of(listOf(item("sans")), sunday).map { it.title })
    }

    @Test
    fun capturesWaitingOnThePhoneComeFirstAndSayWhenTheyLeave() {
        val waiting = listOf(PendingCapture("c1", "Appeler le garage", 1L))
        val online = Sections.of(listOf(item("x", due = "2026-12-15")), sunday, waiting = waiting)
        assertEquals(listOf("En attente d’envoi", "Échéances proches", "À faire"), online.map { it.title })
        assertTrue(online[0].pill)
        assertEquals(listOf(Row("c1", "Appeler le garage", "Gardé sur ce téléphone, il part dès que l’agent répond.")),
            online[0].rows)
        val offline = Sections.of(emptyList(), sunday, offline = true, waiting = waiting).single()
        assertEquals("Gardé sur ce téléphone, il part dès que le réseau revient.", offline.rows.single().detail)
    }

    @Test
    fun onlyTheDoneSectionStartsCollapsed() {
        val sections = Sections.of(listOf(item("a"), item("b", "done"), item("c", "abandoned")), sunday)
        assertEquals(listOf("done"), sections.filter { it.collapsed }.map { it.state })
    }
}
