package com.example.hermes.tdah.project

import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.data.IdeaMap
import com.example.hermes.tdah.data.MapBranch
import com.example.hermes.tdah.data.MapNode
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.offline.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The « Carte mentale » view's data: what the relay gave, or offline the last map read, never a fake success. */
class MapStateTest {
    private val garden = IdeaMap("p1", "Jardin", count = 1,
        branches = listOf(MapBranch("unknowns", "Inconnues", listOf(MapNode("n1", "Photos ?")))))
    private val branch = MapTarget.Branch("unknowns", "Inconnues")

    @Test
    fun aLoadedMapIsWritable() {
        val state = MapState("p1").loaded(garden, at = 5)
        assertEquals(garden, state.map)
        assertFalse(state.loading)
        assertFalse(state.offline)
        assertEquals(5L, state.syncedAt)
        assertTrue(state.canWrite)
        assertFalse(state.copy(busy = true).canWrite)
        assertFalse(MapState("p1").canWrite)
    }

    @Test
    fun offlineTheMapShownStaysVisibleButReadOnly() {
        val shown = MapState("p1").loaded(garden, at = 5).failed(Problem.Network, kept = null)
        assertEquals(garden, shown.map)
        assertTrue(shown.offline)
        assertFalse(shown.canWrite)
        assertEquals(OfflineText.GESTURES_OFF, shown.offers(branch).first().why)
        assertTrue(shown.offers(branch).last().enabled) // « Voir la rubrique » needs no network
    }

    @Test
    fun offlineWithNothingShownTheLastMapKeptOnThePhoneComesBack() {
        val shown = MapState("p1").failed(Problem.Network, kept = Snapshot(garden, savedAt = 3))
        assertEquals(garden, shown.map)
        assertTrue(shown.offline)
        assertEquals(3L, shown.syncedAt)
        assertFalse(shown.loading)
    }

    @Test
    fun offlineWithNoMapEverReadItSaysSoAndShowsNoFakeMap() {
        val shown = MapState("p1").failed(Problem.Network, kept = null)
        assertNull(shown.map)
        assertEquals(Problem.Network, shown.problem)
        assertFalse(shown.offline)
    }

    @Test
    fun aRejectedTokenIsToldNotShownAsOffline() {
        val shown = MapState("p1").loaded(garden, at = 5).failed(Problem.TokenRejected, kept = Snapshot(garden, 3))
        assertEquals(Problem.TokenRejected, shown.problem)
        assertFalse(shown.offline)
        assertFalse(shown.canWrite)
    }

    @Test
    fun aRefusedReadIsToldInTheRelaysWords() {
        val shown = MapState("p1").refused("Lecture impossible : introuvable.")
        assertEquals("Lecture impossible : introuvable.", shown.refusal)
        assertFalse(shown.loading)
        assertFalse(shown.canWrite)
    }

    @Test
    fun aWriteLocksTheEditsUntilTheMapIsReadAgainAndItsToastStaysOnItsIdea() {
        val writing = MapState("p1").loaded(garden, at = 5).writing()
        assertFalse(writing.canWrite)
        assertFalse(writing.offers(branch).first().enabled)
        val told = writing.written("p1", Toast("Ajouté : « x »", "g1"))
        assertEquals(Toast("Ajouté : « x »", "g1"), told.toast)
        assertEquals(writing, writing.written("p2", Toast("autre", "g2")))
    }

    @Test
    fun aFullMapOffersNoAddition() {
        val full = MapState("p1").loaded(garden.copy(count = 30), at = 5)
        assertEquals(MapEdit.FULL, full.offers(branch).first().why)
        assertTrue(full.full)
        assertFalse(MapState("p1").loaded(garden, at = 5).full)
    }

    @Test
    fun annulerSendsTheGroupOnceAndOfflineSaysWhy() {
        val told = MapState("p1").loaded(garden, at = 5).copy(toast = Toast("Ajouté", "g1"))
        val (sending, group) = told.startUndo()
        assertEquals("g1", group)
        assertTrue(sending.busy)
        assertNull(sending.startUndo().second)
        val (offline, none) = told.copy(offline = true).startUndo()
        assertNull(none)
        assertEquals(Toast(OfflineText.GESTURES_OFF), offline.toast)
        assertEquals(null to null, told.copy(toast = Toast("Refusé")).startUndo().let { it.first.toast to it.second })
    }

    @Test
    fun theUndoAnswerIsSaid() {
        val state = MapState("p1").loaded(garden, at = 5).copy(busy = true)
        assertEquals(Toast("Annulé : c’est revenu comme avant."), state.undone("p1", failure = null).toast)
        assertEquals(Toast("Annulation impossible"), state.undone("p1", Toast("Annulation impossible")).toast)
    }
}
